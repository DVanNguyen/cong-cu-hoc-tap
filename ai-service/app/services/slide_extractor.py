import hashlib
import io
import json
import logging
import re
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Any, Dict, List, Optional, Union
import fitz  # PyMuPDF
from pptx import Presentation

logger = logging.getLogger("slide_extractor")

_CTRL_CHARS_RE = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f\xad\ufffd]")
_PUA_SYMBOL_MAP = {
    "\uf0a5": "∞",
    "\uf0a3": "≤",
    "\uf0b3": "≥",
    "\uf0b9": "≠",
    "\uf0b1": "±",
    "\uf0ae": "→",
    "\uf0ac": "←",
    "\uf0de": "⇒",
    "\uf0db": "⇔",
    "\uf0b4": "×",
    "\uf0b8": "÷",
    "\uf0d7": "·",
    "\uf0ce": "∈",
    "\uf0cf": "∉",
}
_PUA_RE = re.compile(r"[\ue000-\uf8ff]")
_NORMAL_TOKEN_EXEMPT_RE = re.compile(
    r"^(?:https?://\S+|www\.\S+|arXiv:[0-9.\u2019']+|\$[0-9]+(?:[.,][0-9]+)*[KMBT]?|[0-9]+(?:[.,:/\-][0-9]+)*%?\*?|[0-9]+[\-][A-Za-z][A-Za-z0-9]*|[A-Za-z]+\d{1,3}|\d+\.[A-Za-z]\d+(?:/[A-Za-z0-9.]+)?|\[Hình|họa\]:?|[a-zA-Z0-9._%+\-]+@[a-zA-Z0-9.\-]+\.[A-Za-z]{2,})$",
    flags=re.IGNORECASE,
)
_GARBLED_CMAP_CHAR_RE = re.compile(r"[0-9/<>;:@^_`~#$*)\]\[]")
_BOILERPLATE_SKIP_RE = re.compile(
    r"(?:source un[kl]nown\.?\s*all rights reserved"
    r"|excluded from our creative commons"
    r"|ocw\.mit\.edu/(?:help/faq-fair-use|terms)"
    r"|for information about citing these materials"
    r"|courtesy of .+ public domain)",
    flags=re.IGNORECASE,
)
_LIST_MARKER_START_RE = re.compile(
    r"^(?:[•\-\*\+\u2022\u25cf\u25aa–—]|\d{1,2}[\.\)]|[a-zA-Z][\.\)]|[IVX]{1,4}\.)\s+"
)
_HANGING_END_WORD_RE = re.compile(
    r"\b(?:and|or|of|in|to|for|with|from|by|on|at|the|a|an|is|are|was|were|that|which|how|will|can|"
    r"và|hoặc|của|trong|với|từ|cho|để|là|các|những|theo|trên|dưới|khi|nếu)$",
    flags=re.IGNORECASE,
)

# Danh sách từ tiếng Việt không dấu/từ thông dụng để không nhận nhầm làm thuật ngữ tiếng Anh
VI_STOPWORDS_ASCII = {
    "va", "cua", "cac", "trong", "la", "co", "duoc", "cho", "voi", "tu", "theo",
    "mot", "nhung", "khi", "de", "khong", "tren", "nay", "den", "ve", "nhu",
    "bai", "chuong", "phan", "vi", "du", "he", "thong", "thuat", "toan", "slide",
    "page", "trang", "nam", "hoc", "khoa", "dai", "cntt", "vku",
    # Các từ tiếng Việt đơn âm phổ biến hay gặp trong slide kỹ thuật
    "khai", "dung", "nhau", "kieu", "bien", "bang", "tam", "gia", "tri", "lenh",
    "thuc", "thi", "nhap", "xuat", "kiem", "tra", "dieu", "kien", "vong", "lap",
    "chua", "biet", "chay", "xem", "doc", "viet", "xoa", "sua", "them", "moi"
}

# Các từ tiếng Anh thông dụng thường viết HOA toàn bộ trên tiêu đề slide (TODAY, TOPICS, LECTURE...)
# Cần loại để tránh nhận nhầm thành từ viết tắt chuyên ngành hoặc tự động IN HOA giữa câu transcript.
COMMON_EN_UPPER_STOPWORDS = {
    "NOTE", "NOTES", "TODAY", "WELCOME", "LECTURE", "LECTURES", "TOPICS", "TOPIC",
    "SUMMARY", "REVIEW", "EXAMPLE", "EXAMPLES", "EXERCISE", "EXERCISES",
    "AGENDA", "OVERVIEW", "OUTLINE", "ROADMAP", "PLAN", "GOALS", "GOAL", "RECAP",
    "WARNING", "TIP", "TIPS", "QUIZ", "EXAM", "HOMEWORK", "PROJECT", "PROJECTS",
    "PART", "SECTION", "CHAPTER", "SLIDE", "SLIDES", "PAGE", "INTRO", "INTRODUCTION",
    "WHAT", "WHY", "HOW", "WHEN", "WHERE", "WHO", "THIS", "THAT", "THESE", "THOSE",
    "WITH", "FROM", "INTO", "ONLY", "ALSO", "NEXT", "LAST", "FIRST", "SECOND", "THIRD",
    "GOOD", "LUCK", "THANK", "THANKS", "QUESTIONS", "QUESTION", "ANSWER", "ANSWERS",
    "READ", "WRITE", "DOING", "DONE", "MORE", "MOST", "SOME", "MANY", "MUCH", "VERY",
    "TRUE", "FALSE", "NONE", "NULL", "TEST", "CODE", "DATA", "TYPE", "TYPES", "LIST",
}

SUPPORTED_SLIDE_EXTENSIONS = {".pdf", ".pptx", ".ppt", ".docx", ".doc", ".txt", ".md"}

_WORD_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
_MATH_NS = "http://schemas.openxmlformats.org/officeDocument/2006/math"

_MAJOR_SECTION_HEADER_RE = re.compile(
    r"^(?:(?:phần|chương|bài(?:\s+toán|\s+tập)?|câu|mục|chủ\s+đề|section|problem|exercise|part|chapter)\s*[0-9IVXLC]+"
    r"|[IVX]{1,4}\.\s+\S+)",
    flags=re.IGNORECASE,
)


def extract_slide_terms_and_bilingual_pairs(raw_text: str) -> Dict[str, Any]:
    """
    Trích xuất:
    1. domain_terms: Các thuật ngữ chuyên ngành tiếng Anh/Việt, công thức toán, từ viết tắt (PEAS, BFS, DFS), ký hiệu (A*, O(n)).
    2. bilingual_pairs: Các cặp thuật ngữ song ngữ dạng 'Tiếng Việt (English Term)' trên tài liệu.
    """
    domain_terms = set()
    bilingual_pairs = []

    def _clean_and_validate_term(term: str) -> Optional[str]:
        if not term:
            return None
        cleaned = re.sub(r"\s+", " ", term).strip(" -•:;,.'\"()[]{}")
        if not cleaned or "\n" in cleaned or "\r" in cleaned:
            return None
        if cleaned.lower() in VI_STOPWORDS_ASCII:
            return None
        words = cleaned.split()
        if len(words) == 1:
            if cleaned.upper() in COMMON_EN_UPPER_STOPWORDS:
                return None
            if (
                len(cleaned) < 4
                and not (cleaned.isupper() and len(cleaned) >= 2)
                and not cleaned.endswith("*")
                and not any(ch in cleaned for ch in ("Δ", "π", "∑", "∫", "√", "^", "²", "³"))
            ):
                return None
        return cleaned

    all_alpha_words = re.findall(r"[A-Za-zÀ-ỹ]+", raw_text)
    ascii_word_ratio = (
        sum(1 for w in all_alpha_words if w.isascii()) / len(all_alpha_words)
        if all_alpha_words else 0.0
    )
    is_predominantly_english = ascii_word_ratio > 0.80

    # 1. Bắt các thuật toán có dấu * như A*, IDA*, AO* và ký hiệu độ phức tạp O(...)
    for star_term in re.findall(r"\b[A-Z]{1,4}\*(?:\s+[A-Za-z]+)?\b", raw_text):
        c = _clean_and_validate_term(star_term)
        if c:
            domain_terms.add(c)

    for big_o in re.findall(r"\bO\([A-Za-z0-9\s\^\*\+\-\_log]+\)", raw_text):
        if len(big_o) <= 24:
            domain_terms.add(big_o.strip())

    # 2. Bắt cặp song ngữ dạng: Cụm tiếng Việt (Cụm tiếng Anh) — chỉ áp dụng trên tài liệu tiếng Việt/song ngữ
    if not is_predominantly_english:
        paren_pattern = re.compile(r"([A-ZÀ-Ỹa-zà-ỹ\s]{3,45})\s*\(([A-Za-z0-9\-\*\s]{2,45})\)")
        for vi_part, en_part in paren_pattern.findall(raw_text):
            vi_clean = " ".join(vi_part.split()).strip(" -•:")
            en_clean = _clean_and_validate_term(en_part)
            if en_clean and not en_clean.isdigit():
                domain_terms.add(en_clean)
                if len(vi_clean) >= 3:
                    bilingual_pairs.append({"vi": vi_clean, "en": en_clean})

        # Bắt tên khái niệm tiếng Việt đứng đầu dòng trước dấu hai chấm (VD: "Định lý Viète:", "Đạo hàm:", "Quy hoạch động:")
        for line in raw_text.splitlines():
            m_head = re.match(r"^(?:[0-9IVX]+[\.\)]\s*|[•\-\*]\s*)?([A-ZÀ-Ỹ][A-Za-zÀ-ỹ0-9\-\s]{2,36})\s*:", line.strip())
            if m_head:
                cand_vi = " ".join(m_head.group(1).split()).strip()
                if 1 <= len(cand_vi.split()) <= 5 and cand_vi.lower() not in {"ví dụ", "lưu ý", "chú ý", "bài giải", "lời giải", "kết luận", "tóm tắt", "cách giải"}:
                    domain_terms.add(cand_vi)

    # 3. Bắt từ viết tắt chuyên ngành in hoa (giới hạn <= 6 ký tự trên slide thuần tiếng Anh)
    acronym_re = r"\b[A-Z]{2,6}\b" if is_predominantly_english else r"\b[A-Z]{2,8}\b"
    for acronym in re.findall(acronym_re, raw_text):
        c = _clean_and_validate_term(acronym)
        if c:
            domain_terms.add(c)

    # 4. Trích xuất thuật ngữ chuyên ngành / định danh code
    if is_predominantly_english:
        code_patterns = [
            r"\b[A-Za-z]*[a-z][A-Z][A-Za-z0-9]*\b",
            r"\b[a-zA-Z_][a-zA-Z0-9_]*\(\)",
            r"\b[a-zA-Z]+_[a-zA-Z0-9_]+\b",
            r"\b[A-Z0-9]+-[A-Za-z0-9]+\b",
        ]
        for pat in code_patterns:
            for match in re.findall(pat, raw_text):
                cleaned_tok = match.strip()
                if cleaned_tok.endswith("()"):
                    if len(cleaned_tok) >= 4:
                        domain_terms.add(cleaned_tok)
                else:
                    c = _clean_and_validate_term(cleaned_tok)
                    if c:
                        domain_terms.add(c)
    else:
        for phrase in re.findall(r"\b[A-Za-z][A-Za-z\-]+(?:\s+[A-Za-z][A-Za-z\-]+){0,2}\b", raw_text):
            if phrase.isascii():
                c = _clean_and_validate_term(phrase)
                if c:
                    domain_terms.add(c)

    return {
        "domain_terms": sorted(domain_terms),
        "bilingual_pairs": bilingual_pairs
    }


def _normalize_slide_symbols(s: str) -> str:
    """Chuyển ký hiệu Symbol/Wingdings (Private-Use Unicode) từ PDF PowerPoint sang Unicode chuẩn."""
    if not s:
        return ""
    for src, dst in _PUA_SYMBOL_MAP.items():
        if src in s:
            s = s.replace(src, dst)
    return _PUA_RE.sub("", s)


def _strip_control_chars(s: str) -> str:
    if not s:
        return ""
    return _normalize_slide_symbols(_CTRL_CHARS_RE.sub("", s))


def _merge_wrapped_slide_lines(lines: List[str], is_pdf_block: bool = False) -> List[str]:
    """
    Gom các dòng bị ngắt mềm giữa chừng câu (đặc biệt khi kết thúc bằng dấu ',' hoặc dòng sau bắt đầu bằng chữ thường)
    mà vẫn giữ riêng các mục bullet, mã nguồn, công thức và nhãn trục đơn ký tự (x, y, z).
    """
    if not lines:
        return []
    try:
        from app.modules.lecture_notes.inline_block_aligner import is_strict_code_line
    except Exception:
        def is_strict_code_line(_s: str) -> bool:
            return False

    merged: List[str] = []
    for raw_ln in lines:
        raw_s = " ".join(_strip_control_chars(raw_ln).split()).strip()
        if not raw_s:
            continue
        if not merged:
            merged.append(raw_s)
            continue

        prev = merged[-1]
        starts_list = bool(_LIST_MARKER_START_RE.match(raw_s)) or raw_s.startswith("[Hình minh họa]")
        if starts_list or prev.startswith("[Hình minh họa]"):
            merged.append(raw_s)
            continue
        # Giữ nguyên nhãn trục đơn ký tự (x, y, z) trên sơ đồ 3D
        if len(raw_s) <= 1 or len(prev) <= 1:
            merged.append(raw_s)
            continue
        if is_strict_code_line(prev) or is_strict_code_line(raw_s):
            merged.append(raw_s)
            continue

        is_prev_title_slot = (len(merged) == 1 and not is_pdf_block)
        # 1. Nối từ bị gạch nối cuối dòng (VD: "identi-" + "fying" -> "identifying")
        if re.search(r"[a-zà-ỹ]-$", prev) and raw_s[0].islower() and len(prev) >= 3:
            merged[-1] = prev[:-1] + raw_s
            continue

        ends_comma = prev.endswith(",")
        ends_terminal = prev.endswith((".", "?", "!", ";", ":"))
        starts_lower = raw_s[0].islower()
        starts_clause_cont = starts_lower or raw_s[0].isdigit() or raw_s[0] in "($~%'\"“"
        ends_hanging = bool(_HANGING_END_WORD_RE.search(prev))

        should_merge = False
        if ends_comma and (starts_clause_cont or is_pdf_block):
            should_merge = True
        elif not ends_terminal:
            if is_prev_title_slot:
                should_merge = ends_comma or ends_hanging or (starts_lower and len(prev) <= 75)
            elif starts_lower or (is_pdf_block and ends_hanging):
                should_merge = True

        if should_merge:
            merged[-1] = f"{prev} {raw_s}"
        else:
            merged.append(raw_s)

    return merged


def _is_garbled_pdf_page_text(raw_page_text: str) -> bool:
    """
    Phát hiện trang PDF bị lỗi font nhúng / thiếu bảng ToUnicode CMap (như slide MIT OCW qua Acrobat):
    - Loại bỏ dòng footer bản quyền trước khi chấm để không pha loãng tiêu đề bị lỗi font (P26, P27).
    - Chứa ký tự điều khiển thô (\x01, \x0f, \x10, \x1b, \ufffd) >= 2 ký tự, HOẶC
    - Có bất kỳ token không phải URL dài >= 10 ký tự bị trộn >= 3 ký tự mã hóa CMap, HOẶC
    - Tỷ lệ token bị trộn ký tự chữ và dấu/số dị dạng >= 28%.
    """
    if not raw_page_text:
        return False

    non_bp_lines = [
        ln for ln in raw_page_text.splitlines()
        if ln.strip() and not _BOILERPLATE_SKIP_RE.search(ln)
    ]
    cleaned_page = "\n".join(non_bp_lines)
    if not cleaned_page:
        return False

    ctrl_count = len(_CTRL_CHARS_RE.findall(cleaned_page))
    if ctrl_count >= 2:
        return True

    tokens = [tok.strip(".,;:!?\"'()") for tok in cleaned_page.split()]
    candidates = [tok for tok in tokens if len(tok) >= 4]
    if len(candidates) < 2:
        return False

    garbled_count = 0
    for tok in candidates:
        if _NORMAL_TOKEN_EXEMPT_RE.match(tok):
            continue
        # Chuỗi dài không dấu cách bị dịch bảng ký tự (VD: "ªTPVSDFVOLOPXO...")
        if len(tok) >= 28 and not tok.lower().startswith(("http://", "https://", "www.")):
            upper_or_punct = sum(1 for ch in tok if ch.isupper() or (not ch.isalnum()))
            if upper_or_punct / float(len(tok)) >= 0.60:
                return True
        has_alpha = any("a" <= ch.lower() <= "z" for ch in tok)
        if not has_alpha:
            continue
        cmap_hits = len(_GARBLED_CMAP_CHAR_RE.findall(tok))
        if cmap_hits > 0:
            if re.match(r"^[A-Za-z]+/[A-Za-z]+$", tok):
                continue
            if re.match(r"^[A-Za-z_][A-Za-z0-9_]*\(\)$", tok):
                continue
            if re.match(r"^[a-zA-Z]+_[a-zA-Z0-9_]+$", tok):
                continue
            if re.match(r"^[A-Za-z]+(?:-[A-Za-z]+)+$", tok):
                continue
            if re.match(r"^[A-Za-z0-9\-]+\.[A-Za-z]{2,4}$", tok):
                continue
            # Chỉ đánh dấu garbled ngay khi token chứa ký tự đặc biệt CMap phi học thuật (ngoài chữ/số/gạch ngang/dấu chấm)
            punct_cmap = sum(1 for ch in tok if ch in "<>;:@^_`~#$*)]\[/")
            if len(tok) >= 10 and cmap_hits >= 3 and punct_cmap >= 2:
                return True
            garbled_count += 1

    return (garbled_count / float(len(candidates))) >= 0.28


def _filter_garbled_lines_fallback(lines: List[str]) -> List[str]:
    cleaned_out: List[str] = []
    for ln in lines:
        s = " ".join(_strip_control_chars(ln).split()).strip()
        if not s or s.isdigit():
            continue
        if _is_garbled_pdf_page_text(s):
            continue
        # Loại bỏ dòng ngắn toàn ký tự mã hóa CMap (VD: "#5-)9/68-5@:F-193")
        alpha = sum(1 for c in s if ("a" <= c.lower() <= "z") or c.isalpha())
        weird = sum(1 for c in s if c in "<>;:@^_`~#$*)=+/")
        if weird >= 3 and weird >= alpha * 0.3:
            continue
        # Loại bỏ chuỗi dài không có dấu cách bị dịch bảng ký tự (VD: "ªTPVSDFVOLOPXO...")
        skip_caesar = False
        for tok in s.split():
            if len(tok) >= 32 and not tok.lower().startswith(("http://", "https://", "www.")):
                upper_or_punct = sum(1 for ch in tok if ch.isupper() or (not ch.isalnum()))
                if upper_or_punct / float(len(tok)) >= 0.60:
                    skip_caesar = True
                    break
        if skip_caesar:
            continue
        cleaned_out.append(s)
    return cleaned_out or ["[Trang chứa hình ảnh / font nhúng đặc biệt]"]


def _ocr_single_image_bytes_gemini(
    client: Any,
    image_bytes: bytes,
    mime_type: str,
    page_num: int,
    include_diagram_caption: bool = True,
) -> List[str]:
    from google.genai import types
    from app.llm.client import is_model_on_cooldown, record_model_error

    cache_dir = Path(__file__).resolve().parents[2] / "cache" / "pdf_ocr"
    img_hash = hashlib.sha256(image_bytes).hexdigest()
    suffix = "_v2" if include_diagram_caption else ""
    cache_file = cache_dir / f"{img_hash}{suffix}.json"
    if cache_file.exists():
        try:
            cached = json.loads(cache_file.read_text(encoding="utf-8"))
            if isinstance(cached, list) and cached:
                return [str(x) for x in cached if str(x).strip()]
        except Exception:
            pass

    if include_diagram_caption:
        prompt = (
            "Analyze this lecture slide / document image carefully:\n"
            "1. Extract all readable headings, bullet points, table rows, and mathematical formulas "
            "(using clean readable notation like y = wx + b, Δ = b^2 - 4ac, ∑, ≤, ≥, √) in top-to-bottom reading order. "
            "Merge soft-wrapped lines belonging to the same sentence into ONE line.\n"
            "2. If there is an educational diagram, chart, medical scan, workflow, or figure (not decorative logos), "
            "append ONE concise summary line starting with '[Hình minh họa]: ' describing what it shows (match the slide language or Vietnamese).\n"
            "3. Return plain text lines only, NO markdown fences, NO extra commentary, NO standalone page numbers, "
            "and SKIP copyright/fair-use boilerplate notices."
        )
    else:
        prompt = (
            "Extract all readable text lines from this lecture slide image in reading order "
            "(top to bottom: main heading first, then bullets, diagram labels, and short captions). "
            "Return plain text lines only, one line per bullet or label, with NO markdown fences, NO commentary, "
            "and NO page number. Skip tiny placeholder copyright / fair-use boilerplate notices."
        )

    candidate_models = ["gemini-3.5-flash-lite", "gemini-3.1-flash-lite", "gemini-3.5-flash"]
    last_err: Optional[Exception] = None
    for m_name in candidate_models:
        if is_model_on_cooldown(m_name):
            continue
        try:
            resp = client.models.generate_content(
                model=m_name,
                contents=[
                    types.Part.from_bytes(data=image_bytes, mime_type=mime_type or "image/jpeg"),
                    prompt,
                ],
                config=types.GenerateContentConfig(temperature=0.0),
            )
            raw_out = (resp.text or "").strip()
            if not raw_out:
                continue
            lines: List[str] = []
            for ln in raw_out.splitlines():
                s = " ".join(_strip_control_chars(ln).split()).strip()
                s = re.sub(r"^[\-\*•]+\s*", "", s).strip()
                if not s or s.isdigit():
                    continue
                if _BOILERPLATE_SKIP_RE.search(s):
                    continue
                lines.append(s)
            lines = _merge_wrapped_slide_lines(lines, is_pdf_block=False)
            if lines:
                try:
                    cache_dir.mkdir(parents=True, exist_ok=True)
                    cache_file.write_text(json.dumps(lines, ensure_ascii=False, indent=2), encoding="utf-8")
                except Exception:
                    pass
                return lines
        except Exception as err:
            last_err = err
            record_model_error(m_name, err)
            logger.warning(f"Gemini Vision OCR failed on page {page_num} with {m_name}: {err}")

    if last_err:
        logger.warning(f"All Gemini Vision OCR models failed on page {page_num}: {last_err}")
    return []


def _ocr_single_pdf_page_gemini(client: Any, jpeg_bytes: bytes, page_num: int) -> List[str]:
    return _ocr_single_image_bytes_gemini(
        client=client,
        image_bytes=jpeg_bytes,
        mime_type="image/jpeg",
        page_num=page_num,
        include_diagram_caption=True,
    )


def _create_gemini_vision_client() -> Any:
    try:
        from app.core.config import settings
        if settings.LLM_PROVIDER.lower() == "mock" or not settings.GEMINI_API_KEY:
            return None
        from google import genai
        from google.genai import types

        return genai.Client(
            api_key=settings.GEMINI_API_KEY,
            http_options=types.HttpOptions(timeout=60000),
        )
    except Exception as init_err:
        logger.warning(f"Gemini Vision OCR unavailable: {init_err}")
        return None


def _ocr_embedded_images_batch(items: List[tuple[int, bytes, str]]) -> Dict[int, List[str]]:
    if not items:
        return {}
    client = _create_gemini_vision_client()
    if client is None:
        return {}

    results: Dict[int, List[str]] = {}
    with ThreadPoolExecutor(max_workers=min(4, len(items))) as pool:
        futs = {
            pool.submit(_ocr_single_image_bytes_gemini, client, blob, mime, pno, True): pno
            for pno, blob, mime in items
        }
        for fut, pno in futs.items():
            try:
                ocr_lines = fut.result()
                if ocr_lines:
                    results[pno] = ocr_lines
            except Exception as err:
                logger.warning(f"Embedded image Vision OCR worker error on page {pno}: {err}")
    return results


def _ocr_garbled_pdf_pages_gemini(doc: Any, page_numbers_1based: List[int]) -> Dict[int, List[str]]:
    if not page_numbers_1based:
        return {}
    client = _create_gemini_vision_client()
    if client is None:
        return {}

    rendered: List[tuple[int, bytes]] = []
    for pno in page_numbers_1based:
        try:
            pix = doc[pno - 1].get_pixmap(dpi=130)
            rendered.append((pno, pix.tobytes("jpeg", jpg_quality=85)))
        except Exception as ren_err:
            logger.warning(f"Failed to render PDF page {pno} for OCR: {ren_err}")

    if not rendered:
        return {}

    results: Dict[int, List[str]] = {}
    with ThreadPoolExecutor(max_workers=min(4, len(rendered))) as pool:
        futs = {
            pool.submit(_ocr_single_pdf_page_gemini, client, jpg, pno): pno
            for pno, jpg in rendered
        }
        for fut, pno in futs.items():
            try:
                ocr_lines = fut.result()
                if ocr_lines:
                    results[pno] = ocr_lines
            except Exception as err:
                logger.warning(f"Vision OCR worker error on page {pno}: {err}")
    return results


def _build_slide_dict(page_idx: int, lines: List[str], default_prefix: str = "Slide") -> Dict[str, Any]:
    clean_lines = [
        " ".join(_strip_control_chars(ln).split()).strip()
        for ln in lines
        if ln and _strip_control_chars(ln).strip()
    ]
    clean_lines = _merge_wrapped_slide_lines(clean_lines, is_pdf_block=False)
    title = clean_lines[0] if clean_lines else f"{default_prefix} {page_idx}"
    bullets = clean_lines[1:] if len(clean_lines) > 1 else clean_lines
    raw_text = "\n".join(clean_lines)
    term_info = extract_slide_terms_and_bilingual_pairs(raw_text)
    return {
        "slide_number": page_idx,
        "title": title[:500],
        "raw_text": raw_text,
        "bullets": bullets,
        "extracted_terms": term_info["domain_terms"],
        "bilingual_pairs": term_info["bilingual_pairs"],
        "qdrant_point_id": str(uuid.uuid4()),
    }


def extract_pdf_slide_deck(pdf_source: Union[str, bytes, io.BytesIO]) -> List[Dict[str, Any]]:
    """
    Đọc file PDF (từ đường dẫn hoặc bytes):
    - Chuẩn hóa ký hiệu Wingdings/Symbol & ghép dòng ngắt mềm / dấu phẩy.
    - Lọc bỏ footer bản quyền MIT/OCW.
    - Tự động gọi Gemini Vision (có cache SHA-256) cho trang lỗi font CMap HOẶC trang chủ yếu là ảnh/biểu đồ/ảnh chụp công thức.
    """
    if isinstance(pdf_source, (bytes, bytearray)):
        doc = fitz.open(stream=bytes(pdf_source), filetype="pdf")
    elif isinstance(pdf_source, io.BytesIO):
        doc = fitz.open(stream=pdf_source.getvalue(), filetype="pdf")
    else:
        doc = fitz.open(pdf_source)

    page_lines_raw: List[List[str]] = []
    garbled_pages: set[int] = set()
    visual_only_pages: List[int] = []
    pages_to_ocr: List[int] = []

    for page_idx, page in enumerate(doc, start=1):
        blocks = sorted(page.get_text("blocks"), key=lambda b: (round(b[1], 1), round(b[0], 1)))
        lines: List[str] = []
        raw_chunks: List[str] = []
        boilerplate_backup: List[str] = []
        for b in blocks:
            if b[6] == 0:
                raw_chunks.append(b[4])
                block_lines: List[str] = []
                for line in b[4].splitlines():
                    cleaned = " ".join(_strip_control_chars(line).split()).strip()
                    if not cleaned or cleaned.isdigit():
                        continue
                    if _BOILERPLATE_SKIP_RE.search(cleaned):
                        boilerplate_backup.append(cleaned)
                        continue
                    block_lines.append(cleaned)
                lines.extend(_merge_wrapped_slide_lines(block_lines, is_pdf_block=True))

        raw_page_text = "\n".join(raw_chunks)
        is_garbled = _is_garbled_pdf_page_text(raw_page_text)

        # Tính tổng diện tích ảnh có ý nghĩa (bỏ logo/icon nhỏ < 4% diện tích trang)
        rect_area = max(1.0, float(page.rect.width * page.rect.height))
        img_area_ratio = 0.0
        try:
            for inf in page.get_image_info():
                bb = inf.get("bbox")
                if bb and len(bb) == 4:
                    item_ratio = max(0.0, (bb[2] - bb[0]) * (bb[3] - bb[1])) / rect_area
                    if item_ratio >= 0.04:
                        img_area_ratio += item_ratio
        except Exception:
            img_area_ratio = 0.0

        # Chỉ giữ dòng boilerplate nếu trang hoàn toàn trống VÀ không có ảnh lớn
        if not lines and boilerplate_backup and img_area_ratio < 0.14:
            lines = boilerplate_backup[:2]

        page_lines_raw.append(lines)
        clean_char_len = sum(len(x) for x in lines)

        if is_garbled:
            garbled_pages.add(page_idx)
            pages_to_ocr.append(page_idx)
        elif img_area_ratio >= 0.14 and len(lines) <= 2 and clean_char_len < 110 and len(visual_only_pages) < 18:
            visual_only_pages.append(page_idx)
            pages_to_ocr.append(page_idx)

    ocr_map: Dict[int, List[str]] = {}
    if pages_to_ocr:
        logger.info(
            f"Running Vision OCR on {len(pages_to_ocr)} PDF page(s): "
            f"garbled={sorted(garbled_pages)}, visual_only={visual_only_pages}"
        )
        ocr_map = _ocr_garbled_pdf_pages_gemini(doc, pages_to_ocr)

    slides: List[Dict[str, Any]] = []
    for page_idx, raw_lines in enumerate(page_lines_raw, start=1):
        if page_idx in garbled_pages:
            if page_idx in ocr_map and ocr_map[page_idx]:
                final_lines = ocr_map[page_idx]
            else:
                final_lines = _filter_garbled_lines_fallback(raw_lines)
        elif page_idx in ocr_map and ocr_map[page_idx]:
            # Trang chủ yếu là ảnh/biểu đồ: giữ tiêu đề sạch (nếu OCR chưa chứa nó) rồi nối nội dung + [Hình minh họa]
            ocr_lines = ocr_map[page_idx]
            if len(raw_lines) == 1:
                head_norm = raw_lines[0].lower().strip()
                if ocr_lines and (head_norm in ocr_lines[0].lower() or ocr_lines[0].lower() in head_norm):
                    final_lines = ocr_lines
                else:
                    final_lines = [raw_lines[0]] + ocr_lines
            else:
                final_lines = ocr_lines
        else:
            final_lines = raw_lines or [f"[Trang {page_idx}: Nội dung hình ảnh / sơ đồ]"]
        slides.append(_build_slide_dict(page_idx, final_lines, default_prefix="Slide"))

    doc.close()
    return slides


def extract_pptx_slide_deck(pptx_source: Union[str, bytes, io.BytesIO]) -> List[Dict[str, Any]]:
    """Đọc file PPTX (từ đường dẫn hoặc bytes), tách cấu trúc từng trang và OCR ảnh/biểu đồ lớn nếu slide ít chữ."""
    if isinstance(pptx_source, (bytes, bytearray)):
        prs = Presentation(io.BytesIO(pptx_source))
    else:
        prs = Presentation(pptx_source)

    raw_slides_lines: List[List[str]] = []
    img_jobs: List[tuple[int, bytes, str]] = []

    for page_idx, slide in enumerate(prs.slides, start=1):
        title = (
            slide.shapes.title.text.strip()
            if (slide.shapes.title and slide.shapes.title.text)
            else f"Slide {page_idx}"
        )
        lines: List[str] = []
        if title:
            lines.append(" ".join(_strip_control_chars(title).split()).strip())

        best_blob: Optional[bytes] = None
        best_mime = "image/png"
        for shape in slide.shapes:
            if shape.has_text_frame:
                for para in shape.text_frame.paragraphs:
                    cleaned = " ".join(_strip_control_chars(para.text).split()).strip()
                    if cleaned and not cleaned.isdigit() and cleaned != lines[0]:
                        lines.append(cleaned)
            else:
                try:
                    img = getattr(shape, "image", None)
                    if img is not None and img.blob and len(img.blob) >= 18000:
                        if best_blob is None or len(img.blob) > len(best_blob):
                            best_blob = img.blob
                            best_mime = img.content_type or "image/png"
                except Exception:
                    pass

        body_len = sum(len(x) for x in lines if x != f"Slide {page_idx}")
        if best_blob is not None and body_len < 90 and len(img_jobs) < 12:
            img_jobs.append((page_idx, best_blob, best_mime))
        raw_slides_lines.append(lines)

    ocr_map = _ocr_embedded_images_batch(img_jobs) if img_jobs else {}
    slides = []
    for page_idx, lines in enumerate(raw_slides_lines, start=1):
        extra = ocr_map.get(page_idx) or []
        if extra:
            if len(lines) == 1 and lines[0] == f"Slide {page_idx}":
                lines = extra
            else:
                existing_low = {ln.lower() for ln in lines}
                for ex in extra:
                    if ex.lower() not in existing_low:
                        lines.append(ex)
        slides.append(_build_slide_dict(page_idx, lines, default_prefix="Slide"))

    return slides


def _local_tag(elem) -> str:
    tag = getattr(elem, "tag", "")
    if isinstance(tag, str) and "}" in tag:
        return tag.split("}", 1)[1]
    return str(tag)


def _render_omml_math(elem) -> str:
    """Chuyển biểu thức toán học OMML (<m:oMath>) trong Word sang ký hiệu toán học dễ đọc."""
    tag = _local_tag(elem)

    if tag == "t":
        return elem.text or ""

    if tag == "f":  # Phân số <m:f><m:num>...</m:num><m:den>...</m:den></m:f>
        num = ""
        den = ""
        for ch in elem:
            ctag = _local_tag(ch)
            if ctag == "num":
                num = _render_omml_math(ch).strip()
            elif ctag == "den":
                den = _render_omml_math(ch).strip()
        return f"({num})/({den})" if (num or den) else ""

    if tag == "sSup":  # Số mũ <m:sSup><m:e>x</m:e><m:sup>2</m:sup></m:sSup>
        base, sup = "", ""
        for ch in elem:
            ctag = _local_tag(ch)
            if ctag == "e":
                base = _render_omml_math(ch).strip()
            elif ctag == "sup":
                sup = _render_omml_math(ch).strip()
        return f"{base}^{sup}" if len(sup) == 1 else f"{base}^({sup})"

    if tag == "sSub":  # Chỉ số dưới <m:sSub><m:e>x</m:e><m:sub>1</m:sub></m:sSub>
        base, sub = "", ""
        for ch in elem:
            ctag = _local_tag(ch)
            if ctag == "e":
                base = _render_omml_math(ch).strip()
            elif ctag == "sub":
                sub = _render_omml_math(ch).strip()
        return f"{base}_{sub}" if len(sub) == 1 else f"{base}_({sub})"

    if tag == "sSubSup":
        base, sub, sup = "", "", ""
        for ch in elem:
            ctag = _local_tag(ch)
            if ctag == "e":
                base = _render_omml_math(ch).strip()
            elif ctag == "sub":
                sub = _render_omml_math(ch).strip()
            elif ctag == "sup":
                sup = _render_omml_math(ch).strip()
        return f"{base}_{sub}^{sup}"

    if tag == "rad":  # Căn bậc <m:rad><m:deg>...</m:deg><m:e>...</m:e></m:rad>
        deg, body = "", ""
        for ch in elem:
            ctag = _local_tag(ch)
            if ctag == "deg":
                deg = _render_omml_math(ch).strip()
            elif ctag == "e":
                body = _render_omml_math(ch).strip()
        if deg and deg != "2":
            return f"root({deg}, {body})"
        return f"√({body})"

    if tag == "nary":  # Tích phân / Tổng sigma
        sym = "∑"
        sub, sup, body = "", "", ""
        for ch in elem:
            ctag = _local_tag(ch)
            if ctag == "naryPr":
                for p in ch:
                    if _local_tag(p) == "chr":
                        val = p.attrib.get(f"{{{_MATH_NS}}}val") or p.attrib.get("val")
                        if val:
                            sym = val
            elif ctag == "sub":
                sub = _render_omml_math(ch).strip()
            elif ctag == "sup":
                sup = _render_omml_math(ch).strip()
            elif ctag == "e":
                body = _render_omml_math(ch).strip()
        bounds = ""
        if sub and sup:
            bounds = f"_({sub})^({sup})"
        elif sub:
            bounds = f"_({sub})"
        elif sup:
            bounds = f"^({sup})"
        return f"{sym}{bounds} {body}".strip()

    if tag == "d":  # Ngoặc bao <m:d>
        inner_parts = [_render_omml_math(ch).strip() for ch in elem if _local_tag(ch) == "e"]
        return f"({', '.join(p for p in inner_parts if p)})"

    if tag == "eqArr":  # Hệ phương trình
        eqs = [_render_omml_math(ch).strip() for ch in elem if _local_tag(ch) == "e"]
        return " ; ".join(e for e in eqs if e)

    return "".join(_render_omml_math(ch) for ch in elem)


def _extract_paragraph_text_and_meta(p_elem) -> Dict[str, Any]:
    """Đọc văn bản đầy đủ của đoạn <w:p> gồm cả công thức toán OMML, ngắt trang và cấp tiêu đề."""
    style_val = ""
    has_page_break = False
    is_list_item = False

    pPr = p_elem.find(f"{{{_WORD_NS}}}pPr")
    if pPr is not None:
        pStyle = pPr.find(f"{{{_WORD_NS}}}pStyle")
        if pStyle is not None:
            style_val = (pStyle.attrib.get(f"{{{_WORD_NS}}}val") or "").lower()
        if pPr.find(f"{{{_WORD_NS}}}numPr") is not None:
            is_list_item = True
        if pPr.find(f"{{{_WORD_NS}}}pageBreakBefore") is not None:
            has_page_break = True

    chunks: List[str] = []

    def _walk_p(node):
        nonlocal has_page_break
        ltag = _local_tag(node)
        if ltag in ("oMath", "oMathPara"):
            math_str = _render_omml_math(node).strip()
            if math_str:
                chunks.append(f" {math_str} ")
            return
        if ltag == "br":
            br_type = node.attrib.get(f"{{{_WORD_NS}}}type") or node.attrib.get("type") or ""
            if br_type == "page":
                has_page_break = True
            else:
                chunks.append("\n")
            return
        if ltag == "lastRenderedPageBreak":
            # Chỉ đánh dấu gợi ý ngắt trang mềm
            return
        if ltag == "tab":
            chunks.append(" ")
            return
        if ltag == "t" and node.tag.startswith(f"{{{_WORD_NS}}}"):
            if node.text:
                chunks.append(node.text)
            return
        for child in node:
            _walk_p(child)

    _walk_p(p_elem)
    raw = "".join(chunks)
    lines = [" ".join(ln.split()).strip() for ln in raw.splitlines() if " ".join(ln.split()).strip()]
    joined = "\n".join(lines).strip()

    is_major_heading = (
        style_val in {"title", "heading1", "heading2", "heading 1", "heading 2"}
        or (bool(joined) and len(joined) <= 95 and bool(_MAJOR_SECTION_HEADER_RE.match(joined)))
    )
    is_sub_heading = style_val in {"heading3", "heading 3", "subtitle"}

    return {
        "text": joined,
        "lines": lines,
        "has_page_break": has_page_break,
        "is_major_heading": is_major_heading,
        "is_sub_heading": is_sub_heading,
        "is_list_item": is_list_item,
    }


def _split_long_prose_into_blocks(line: str, max_chars: int = 175) -> List[str]:
    """
    Nếu người dùng viết 1 đoạn văn dài trên Word (chứa nhiều câu giải thích khái niệm / giả thiết bài toán),
    tách thông minh theo ranh giới câu để giao diện hiển thị từng ý rõ ràng và gắn note đúng câu.
    """
    cleaned = " ".join(line.split()).strip()
    if len(cleaned) <= max_chars:
        return [cleaned] if cleaned else []

    # Tách theo dấu chấm câu / chấm phẩy khi theo sau là chữ hoa hoặc số
    parts = re.split(r"(?<=[\.\?\!;])\s+(?=[A-ZÀ-Ỹ0-9\(])", cleaned)
    if len(parts) <= 1:
        return [cleaned]

    grouped: List[str] = []
    buf = ""
    for part in parts:
        part = part.strip()
        if not part:
            continue
        if not buf:
            buf = part
        elif len(buf) + 1 + len(part) <= max_chars:
            buf = f"{buf} {part}"
        else:
            grouped.append(buf)
            buf = part
    if buf:
        grouped.append(buf)
    return grouped


def extract_docx_slide_deck(docx_source: Union[str, bytes, io.BytesIO]) -> List[Dict[str, Any]]:
    """
    Đọc tệp Microsoft Word (.docx) gồm văn bản, tiêu đề, danh sách, bảng biểu và công thức toán OMML (<m:oMath>),
    sau đó phân tách thông minh thành các trang/phần logic tương thích hoàn toàn với cấu trúc Slide của StudyAI.
    """
    from docx import Document

    if isinstance(docx_source, (bytes, bytearray)):
        doc = Document(io.BytesIO(docx_source))
    else:
        doc = Document(docx_source)

    sections: List[List[str]] = []
    section_img_blobs: List[List[tuple[bytes, str]]] = []
    current_lines: List[str] = []
    current_imgs: List[tuple[bytes, str]] = []
    _draw_ns = "http://schemas.openxmlformats.org/drawingml/2006/main"
    _rel_ns = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    def _collect_paragraph_images(elem) -> List[tuple[bytes, str]]:
        found: List[tuple[bytes, str]] = []
        for blip in elem.iter(f"{{{_draw_ns}}}blip"):
            rid = blip.attrib.get(f"{{{_rel_ns}}}embed")
            if rid and rid in doc.part.related_parts:
                try:
                    part = doc.part.related_parts[rid]
                    blob = part.blob
                    if blob and len(blob) >= 18000:
                        found.append((blob, part.content_type or "image/png"))
                except Exception:
                    pass
        return found

    def _flush_current():
        nonlocal current_lines, current_imgs
        if current_lines or current_imgs:
            sections.append(current_lines)
            section_img_blobs.append(current_imgs)
            current_lines = []
            current_imgs = []

    body = doc.element.body
    for child in body:
        ltag = _local_tag(child)
        if ltag == "p":
            meta = _extract_paragraph_text_and_meta(child)
            if meta["has_page_break"] and (current_lines or current_imgs):
                _flush_current()
            p_imgs = _collect_paragraph_images(child)
            if p_imgs:
                current_imgs.extend(p_imgs)
            if not meta["lines"]:
                continue

            # Nếu gặp tiêu đề phần lớn mới (Heading 1/2, Bài 1, Câu 1, Phần 1...) và phần hiện tại đã có nội dung (>= 2 dòng)
            if meta["is_major_heading"] and len(current_lines) >= 2:
                _flush_current()

            for idx_l, ln in enumerate(meta["lines"]):
                if meta["is_major_heading"] or meta["is_sub_heading"] or meta["is_list_item"]:
                    current_lines.append(ln)
                else:
                    current_lines.extend(_split_long_prose_into_blocks(ln))

            # Nếu 1 phần không có tiêu đề kéo quá dài (>= 10 khối ý), ngắt sang trang/phần tiếp theo để dễ theo dõi
            if len(current_lines) >= 10 and not meta["is_major_heading"]:
                _flush_current()

        elif ltag == "tbl":
            for tr in child.findall(f"{{{_WORD_NS}}}tr"):
                cells_txt = []
                for tc in tr.findall(f"{{{_WORD_NS}}}tc"):
                    cell_parts = []
                    for p in tc.findall(f"{{{_WORD_NS}}}p"):
                        p_meta = _extract_paragraph_text_and_meta(p)
                        if p_meta["text"]:
                            cell_parts.append(p_meta["text"].replace("\n", " "))
                    cell_joined = " ".join(cell_parts).strip()
                    if cell_joined:
                        cells_txt.append(cell_joined)
                if cells_txt:
                    row_line = " | ".join(cells_txt)
                    if row_line not in current_lines:
                        current_lines.append(row_line)

    _flush_current()

    img_jobs: List[tuple[int, bytes, str]] = []
    for idx, (sec_lines, imgs) in enumerate(zip(sections, section_img_blobs), start=1):
        text_len = sum(len(x) for x in sec_lines)
        if imgs and text_len < 90 and len(img_jobs) < 10:
            best_blob, best_mime = max(imgs, key=lambda pair: len(pair[0]))
            img_jobs.append((idx, best_blob, best_mime))
    ocr_map = _ocr_embedded_images_batch(img_jobs) if img_jobs else {}

    # Nếu tài liệu chỉ có 1 dòng ngắn duy nhất (VD: 1 đề bài toán ngắn), tách tên đề bài và nội dung để luôn có heading + nội dung
    slides: List[Dict[str, Any]] = []
    for idx, sec_lines in enumerate(sections, start=1):
        normalized_lines = list(sec_lines)
        extra_ocr = ocr_map.get(idx) or []
        if extra_ocr:
            existing_low = {ln.lower() for ln in normalized_lines}
            for ex in extra_ocr:
                if ex.lower() not in existing_low:
                    normalized_lines.append(ex)
        if not normalized_lines:
            continue
        if len(normalized_lines) == 1 and len(normalized_lines[0]) >= 65:
            single = normalized_lines[0]
            colon_pos = single.find(":")
            if 3 <= colon_pos <= 60:
                normalized_lines = [single[:colon_pos].strip(), single[colon_pos + 1 :].strip()]
            else:
                normalized_lines = [f"Phần {idx}: Nội dung chính", single]
        slides.append(_build_slide_dict(idx, normalized_lines, default_prefix="Phần"))

    return slides


def extract_text_slide_deck(text_source: Union[str, bytes, io.BytesIO]) -> List[Dict[str, Any]]:
    """Đọc tệp văn bản thuần (.txt / .md) phục vụ kiểm thử nhanh."""
    if isinstance(text_source, (bytes, bytearray)):
        raw = bytes(text_source).decode("utf-8", errors="replace")
    elif isinstance(text_source, io.BytesIO):
        raw = text_source.getvalue().decode("utf-8", errors="replace")
    else:
        raw = Path(text_source).read_text(encoding="utf-8", errors="replace")

    sections: List[List[str]] = []
    curr: List[str] = []
    for ln in raw.splitlines():
        cleaned = " ".join(ln.split()).strip()
        if not cleaned:
            continue
        is_md_h = cleaned.startswith("# ") or cleaned.startswith("## ") or bool(_MAJOR_SECTION_HEADER_RE.match(cleaned))
        cleaned_no_hash = cleaned.lstrip("#").strip()
        if is_md_h and len(curr) >= 2:
            sections.append(curr)
            curr = []
        curr.extend(_split_long_prose_into_blocks(cleaned_no_hash))
        if len(curr) >= 10 and not is_md_h:
            sections.append(curr)
            curr = []
    if curr:
        sections.append(curr)

    return [_build_slide_dict(idx, s_lines, default_prefix="Phần") for idx, s_lines in enumerate(sections, start=1)]


def extract_doc_legacy_fallback(doc_path_or_bytes: Union[str, bytes]) -> List[Dict[str, Any]]:
    """Hỗ trợ dự phòng nếu người dùng chọn tệp .doc cũ hoặc .docx đổi đuôi."""
    data = doc_path_or_bytes if isinstance(doc_path_or_bytes, (bytes, bytearray)) else Path(doc_path_or_bytes).read_bytes()
    # Nếu bên trong thực chất là ZIP OOXML (.docx)
    if data[:4] == b"PK\x03\x04":
        return extract_docx_slide_deck(data)
    # Thử dùng PyMuPDF (hỗ trợ mở một số định dạng văn bản/XPS/HTML) hoặc giải mã chuỗi UTF-16/UTF-8
    try:
        doc = fitz.open(stream=bytes(data), filetype="doc")
        slides = []
        for idx, page in enumerate(doc, start=1):
            lines = [" ".join(ln.split()).strip() for ln in (page.get_text() or "").splitlines() if ln.strip()]
            if lines:
                slides.append(_build_slide_dict(idx, lines, default_prefix="Phần"))
        doc.close()
        if slides:
            return slides
    except Exception:
        pass
    raise ValueError("Tệp .doc nhị phân cũ (Word 97-2003) không đọc được trực tiếp — vui lòng lưu dạng .docx hoặc .pdf.")


def extract_slide_deck_from_bytes(content: bytes, filename: str) -> List[Dict[str, Any]]:
    """Điểm vào thống nhất cho mọi UploadFile (PDF, DOCX, PPTX, TXT, MD)."""
    ext = Path(filename or "document.pdf").suffix.lower()
    if ext == ".pdf" or content[:4] == b"%PDF":
        return extract_pdf_slide_deck(content)
    if ext == ".docx":
        return extract_docx_slide_deck(content)
    if ext in (".pptx", ".ppt"):
        return extract_pptx_slide_deck(content)
    if ext == ".doc":
        return extract_doc_legacy_fallback(content)
    if ext in (".txt", ".md"):
        return extract_text_slide_deck(content)
    # Tự động nhận diện theo magic bytes nếu tệp tạm mất phần mở rộng
    if content[:4] == b"PK\x03\x04":
        try:
            return extract_docx_slide_deck(content)
        except Exception:
            return extract_pptx_slide_deck(content)
    raise ValueError(f"Định dạng tài liệu không hỗ trợ: {ext or 'unknown'}. Hỗ trợ: .pdf, .docx, .pptx, .txt, .md")


def extract_slide_deck(file_path: str) -> List[Dict[str, Any]]:
    """Điểm vào thống nhất theo đường dẫn tệp trên ổ cứng (PDF, DOCX, PPTX, TXT, MD)."""
    path_obj = Path(file_path)
    ext = path_obj.suffix.lower()
    if ext == ".pdf":
        return extract_pdf_slide_deck(file_path)
    if ext == ".docx":
        return extract_docx_slide_deck(file_path)
    if ext in (".pptx", ".ppt"):
        return extract_pptx_slide_deck(file_path)
    if ext == ".doc":
        return extract_doc_legacy_fallback(file_path)
    if ext in (".txt", ".md"):
        return extract_text_slide_deck(file_path)

    raw_bytes = path_obj.read_bytes()
    return extract_slide_deck_from_bytes(raw_bytes, path_obj.name)

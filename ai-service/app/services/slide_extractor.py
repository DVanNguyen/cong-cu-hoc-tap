import base64
import hashlib
import io
import json
import logging
import re
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple, Union
import fitz  # PyMuPDF
from PIL import Image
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


_MD_TABLE_SEP_RE = re.compile(r"^\|\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?$")


def _is_markdown_table_block(text: str) -> bool:
    s = (text or "").strip()
    if "\n" not in s or not s.startswith("|"):
        return False
    rows = [ln.strip() for ln in s.splitlines() if ln.strip()]
    if len(rows) < 2:
        return False
    return all(r.startswith("|") for r in rows) and bool(_MD_TABLE_SEP_RE.match(rows[1]))


def _escape_md_table_cell(val: Any) -> str:
    cleaned = _strip_control_chars(str(val if val is not None else ""))
    cleaned = re.sub(r"[\r\n\t]+", " ", cleaned)
    cleaned = re.sub(r" {2,}", " ", cleaned).strip()
    return cleaned.replace("|", r"\|")


def _format_2d_rows_as_markdown_table(rows: List[List[Any]]) -> Optional[str]:
    if not rows or len(rows) < 2:
        return None
    col_count = max((len(r) for r in rows if r is not None), default=0)
    if col_count < 2:
        return None

    cleaned_rows: List[List[str]] = []
    for r in rows:
        if r is None:
            continue
        padded = list(r) + [""] * max(0, col_count - len(r))
        c_row = [_escape_md_table_cell(cell) for cell in padded[:col_count]]
        if any(cell for cell in c_row):
            cleaned_rows.append(c_row)

    if len(cleaned_rows) < 2:
        return None

    total_cells = len(cleaned_rows) * col_count
    non_empty_cells = sum(1 for row in cleaned_rows for cell in row if cell)
    if (non_empty_cells / max(1, total_cells)) < 0.45:
        return None

    max_cell_len = max((len(cell) for row in cleaned_rows for cell in row), default=0)
    if max_cell_len >= 240:
        return None

    active_col_indices = [
        c_idx for c_idx in range(col_count) if any(row[c_idx] for row in cleaned_rows)
    ]
    if len(active_col_indices) < 2:
        return None
    if len(active_col_indices) < col_count:
        cleaned_rows = [[row[c_idx] for c_idx in active_col_indices] for row in cleaned_rows]
        col_count = len(active_col_indices)

    header = "| " + " | ".join(cleaned_rows[0]) + " |"
    sep = "| " + " | ".join(["---"] * col_count) + " |"
    body = ["| " + " | ".join(r) + " |" for r in cleaned_rows[1:]]
    return "\n".join([header, sep] + body)


def _clean_line_preserving_table(ln: str) -> str:
    if not ln:
        return ""
    if "\n" in ln and _is_markdown_table_block(ln):
        sublines = [
            " ".join(_strip_control_chars(sub).split()).strip()
            for sub in ln.splitlines()
            if _strip_control_chars(sub).strip()
        ]
        return "\n".join(sublines)
    return " ".join(_strip_control_chars(ln).split()).strip()


def _average_hash_8x8(pil_img: Image.Image) -> str:
    gray = pil_img.convert("L").resize((8, 8), Image.Resampling.LANCZOS)
    pixels = list(gray.getdata())
    avg = sum(pixels) / max(1, len(pixels))
    bits = 0
    for px in pixels:
        bits = (bits << 1) | (1 if px >= avg else 0)
    return f"{bits:016x}"


def _compress_pil_or_bytes_to_slide_jpeg(
    img_input: Union[bytes, Image.Image],
    max_dim: int = 1080,
    quality: int = 78,
) -> Optional[Dict[str, Any]]:
    try:
        if isinstance(img_input, (bytes, bytearray)):
            if not img_input or len(img_input) > 25 * 1024 * 1024:
                return None
            img = Image.open(io.BytesIO(img_input))
            img.load()
        else:
            img = img_input

        w, h = img.size
        if w < 90 or h < 90:
            return None
        if (max(w, h) / max(1.0, float(min(w, h)))) > 9.5 and min(w, h) < 110:
            return None

        if img.mode in ("RGBA", "LA") or (img.mode == "P" and "transparency" in img.info):
            rgba = img.convert("RGBA")
            bg = Image.new("RGB", rgba.size, (255, 255, 255))
            bg.paste(rgba, mask=rgba.split()[3])
            rgb_img = bg
        elif img.mode != "RGB":
            rgb_img = img.convert("RGB")
        else:
            rgb_img = img

        if rgb_img.width > max_dim or rgb_img.height > max_dim:
            scale = min(max_dim / float(rgb_img.width), max_dim / float(rgb_img.height))
            new_w = max(1, int(round(rgb_img.width * scale)))
            new_h = max(1, int(round(rgb_img.height * scale)))
            rgb_img = rgb_img.resize((new_w, new_h), Image.Resampling.LANCZOS)

        ahash = _average_hash_8x8(rgb_img)
        buf = io.BytesIO()
        rgb_img.save(buf, format="JPEG", quality=quality, optimize=True)
        jpg_bytes = buf.getvalue()
        if not jpg_bytes:
            return None
        return {
            "jpeg_b64": base64.b64encode(jpg_bytes).decode("ascii"),
            "width": rgb_img.width,
            "height": rgb_img.height,
            "ahash": ahash,
        }
    except Exception as err:
        logger.debug(f"Skip slide image compression: {err}")
        return None


def _bbox_area(bb: Tuple[float, float, float, float]) -> float:
    return max(0.0, bb[2] - bb[0]) * max(0.0, bb[3] - bb[1])


def _bbox_intersection_area(
    a: Tuple[float, float, float, float], b: Tuple[float, float, float, float]
) -> float:
    ix0 = max(a[0], b[0])
    iy0 = max(a[1], b[1])
    ix1 = min(a[2], b[2])
    iy1 = min(a[3], b[3])
    return max(0.0, ix1 - ix0) * max(0.0, iy1 - iy0)


def _merge_nearby_bboxes(
    bboxes: List[Tuple[float, float, float, float]], gap: float = 18.0
) -> List[Tuple[float, float, float, float]]:
    if not bboxes:
        return []
    merged = [tuple(float(v) for v in bb) for bb in bboxes]
    changed = True
    while changed:
        changed = False
        out: List[Tuple[float, float, float, float]] = []
        used = [False] * len(merged)
        for i in range(len(merged)):
            if used[i]:
                continue
            cur = merged[i]
            used[i] = True
            for j in range(i + 1, len(merged)):
                if used[j]:
                    continue
                other = merged[j]
                if not (
                    other[2] + gap < cur[0]
                    or other[0] - gap > cur[2]
                    or other[3] + gap < cur[1]
                    or other[1] - gap > cur[3]
                ):
                    cur = (
                        min(cur[0], other[0]),
                        min(cur[1], other[1]),
                        max(cur[2], other[2]),
                        max(cur[3], other[3]),
                    )
                    used[j] = True
                    changed = True
            out.append(cur)
        merged = out
    return merged


def _strip_ahash_and_dedup_deck_images(
    raw_images_by_page: Dict[int, List[Dict[str, Any]]],
    total_pages: int,
    max_total_images: int = 30,
) -> Dict[int, List[Dict[str, Any]]]:
    ahash_pages: Dict[str, set[int]] = {}
    if total_pages >= 3:
        for p_idx, items in raw_images_by_page.items():
            for it in items:
                ah = it.get("ahash")
                if ah:
                    ahash_pages.setdefault(ah, set()).add(p_idx)
    repeating_hashes = {ah for ah, pages in ahash_pages.items() if len(pages) >= 3}

    candidates: List[Tuple[int, int, Dict[str, Any]]] = []
    for p_idx in sorted(raw_images_by_page.keys()):
        for it in raw_images_by_page[p_idx]:
            if it.get("ahash") in repeating_hashes:
                continue
            score = int(it.get("width", 0)) * int(it.get("height", 0))
            candidates.append((score, p_idx, it))

    if len(candidates) > max_total_images:
        candidates.sort(key=lambda x: (-x[0], x[1]))
        candidates = candidates[:max_total_images]

    candidates.sort(key=lambda x: x[1])
    out: Dict[int, List[Dict[str, Any]]] = {}
    for _, p_idx, it in candidates:
        bucket = out.setdefault(p_idx, [])
        bucket.append(
            {
                "index": len(bucket) + 1,
                "jpeg_b64": it["jpeg_b64"],
                "width": it["width"],
                "height": it["height"],
            }
        )
    return out


def _merge_wrapped_slide_lines(lines: List[str], is_pdf_block: bool = False) -> List[str]:
    """
    Gom các dòng bị ngắt mềm giữa chừng câu (đặc biệt khi kết thúc bằng dấu ',' hoặc dòng sau bắt đầu bằng chữ thường)
    mà vẫn giữ riêng các mục bullet, bảng Markdown, mã nguồn, công thức và nhãn trục đơn ký tự (x, y, z).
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
        raw_s = _clean_line_preserving_table(raw_ln)
        if not raw_s:
            continue
        if not merged:
            merged.append(raw_s)
            continue

        prev = merged[-1]
        if raw_s.startswith("|") or prev.startswith("|") or "\n" in raw_s or "\n" in prev:
            merged.append(raw_s)
            continue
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


def _build_slide_dict(
    page_idx: int,
    lines: List[str],
    default_prefix: str = "Slide",
    images: Optional[List[Dict[str, Any]]] = None,
) -> Dict[str, Any]:
    clean_lines = [
        _clean_line_preserving_table(ln)
        for ln in lines
        if ln and _clean_line_preserving_table(ln)
    ]
    clean_lines = _merge_wrapped_slide_lines(clean_lines, is_pdf_block=False)
    first_non_table = next((ln for ln in clean_lines if not ln.startswith("|")), None)
    title = first_non_table if first_non_table else f"{default_prefix} {page_idx}"
    bullets = clean_lines[1:] if (clean_lines and clean_lines[0] == title and len(clean_lines) > 1) else clean_lines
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
        "images": images or [],
    }


def _extract_pdf_table_rows_via_clip(page: Any, tab: Any) -> List[List[str]]:
    """
    Trích xuất text từng ô bảng PDF bằng `page.get_text("text", clip=cell_rect)` thay vì `tab.extract()`.
    Lý do: `tab.extract()` của PyMuPDF sắp xếp lại ký tự theo y0 ở mức glyph, khiến chữ tiếng Việt có dấu
    (VD: "Ưu điểm", "Mạng P2P...") bị lệch baseline nhẹ và bị xáo trộn ký tự ("ể Ư đi u m").
    """
    rows_attr = getattr(tab, "rows", None)
    if not rows_attr:
        try:
            return tab.extract() or []
        except Exception:
            return []

    seen_cell_keys: set[Tuple[float, float, float, float]] = set()
    extracted_rows: List[List[str]] = []
    for row in rows_attr:
        row_cells: List[str] = []
        for cell_bb in getattr(row, "cells", []) or []:
            if cell_bb is None or len(cell_bb) != 4:
                row_cells.append("")
                continue
            key = (
                round(float(cell_bb[0]), 2),
                round(float(cell_bb[1]), 2),
                round(float(cell_bb[2]), 2),
                round(float(cell_bb[3]), 2),
            )
            if key in seen_cell_keys:
                row_cells.append("")
                continue
            seen_cell_keys.add(key)
            rect = fitz.Rect(cell_bb)
            if rect.is_empty or rect.width < 1.0 or rect.height < 1.0:
                row_cells.append("")
                continue
            cell_txt = page.get_text("text", clip=rect) or ""
            row_cells.append(cell_txt)
        extracted_rows.append(row_cells)
    return extracted_rows


def extract_pdf_slide_deck(pdf_source: Union[str, bytes, io.BytesIO]) -> List[Dict[str, Any]]:
    """
    Đọc file PDF (từ đường dẫn hoặc bytes):
    - Chuẩn hóa ký hiệu Wingdings/Symbol & ghép dòng ngắt mềm / dấu phẩy.
    - Trích xuất bảng Markdown (`find_tables()`) không trùng lặp văn bản nằm trong bbox bảng.
    - Trích xuất & nén JPEG ảnh minh họa lớn (loại bỏ logo/nền lặp >= 3 trang qua xref + average-hash).
    - Lọc bỏ footer bản quyền MIT/OCW.
    - Giữ nguyên logic Gemini Vision OCR (có cache SHA-256 _v2) để không tốn thêm quota.
    """
    if isinstance(pdf_source, (bytes, bytearray)):
        doc = fitz.open(stream=bytes(pdf_source), filetype="pdf")
    elif isinstance(pdf_source, io.BytesIO):
        doc = fitz.open(stream=pdf_source.getvalue(), filetype="pdf")
    else:
        doc = fitz.open(pdf_source)

    total_pages = len(doc)
    xref_page_sets: Dict[int, set[int]] = {}
    if total_pages >= 3:
        for p_idx, pg in enumerate(doc, start=1):
            try:
                for img_tuple in pg.get_images(full=True):
                    xref = int(img_tuple[0]) if img_tuple else 0
                    if xref > 0:
                        xref_page_sets.setdefault(xref, set()).add(p_idx)
            except Exception:
                pass
    repeating_xrefs = {xr for xr, pages in xref_page_sets.items() if len(pages) >= 3}

    page_lines_raw: List[List[str]] = []
    raw_images_by_page: Dict[int, List[Dict[str, Any]]] = {}
    garbled_pages: set[int] = set()
    visual_only_pages: List[int] = []
    pages_to_ocr: List[int] = []

    for page_idx, page in enumerate(doc, start=1):
        # 1. Trích xuất bảng Markdown thực thụ trước để loại trừ chữ trùng lặp trong bbox bảng
        table_bboxes: List[Tuple[float, float, float, float]] = []
        page_items: List[Tuple[float, float, str]] = []
        try:
            tbl_finder = page.find_tables()
            for tab in (tbl_finder.tables if tbl_finder is not None else []):
                try:
                    raw_tbl_rows = _extract_pdf_table_rows_via_clip(page, tab)
                    md_tbl = _format_2d_rows_as_markdown_table(raw_tbl_rows)
                    if md_tbl and tab.bbox and len(tab.bbox) == 4:
                        tx0, ty0, tx1, ty1 = (float(v) for v in tab.bbox)
                        table_bboxes.append((tx0 - 4.0, ty0 - 4.0, tx1 + 4.0, ty1 + 4.0))
                        page_items.append((round(ty0, 1), round(tx0, 1), md_tbl))
                except Exception:
                    continue
        except Exception:
            pass

        blocks = sorted(page.get_text("blocks"), key=lambda b: (round(b[1], 1), round(b[0], 1)))
        raw_chunks: List[str] = []
        boilerplate_backup: List[str] = []
        for b in blocks:
            if b[6] == 0:
                raw_chunks.append(b[4])
                bx0, by0, bx1, by1 = float(b[0]), float(b[1]), float(b[2]), float(b[3])
                cx, cy = 0.5 * (bx0 + bx1), 0.5 * (by0 + by1)
                b_area = max(1.0, _bbox_area((bx0, by0, bx1, by1)))
                inside_table = False
                for tbb in table_bboxes:
                    if (tbb[0] <= cx <= tbb[2] and tbb[1] <= cy <= tbb[3]) or (
                        _bbox_intersection_area((bx0, by0, bx1, by1), tbb) / b_area >= 0.60
                    ):
                        inside_table = True
                        break
                if inside_table:
                    continue

                block_lines: List[str] = []
                for line in b[4].splitlines():
                    cleaned = " ".join(_strip_control_chars(line).split()).strip()
                    if not cleaned or cleaned.isdigit():
                        continue
                    if _BOILERPLATE_SKIP_RE.search(cleaned):
                        boilerplate_backup.append(cleaned)
                        continue
                    block_lines.append(cleaned)
                for m_ln in _merge_wrapped_slide_lines(block_lines, is_pdf_block=True):
                    page_items.append((round(by0, 1), round(bx0, 1), m_ln))

        page_items.sort(key=lambda it: (it[0], it[1]))
        lines = [it[2] for it in page_items]

        raw_page_text = "\n".join(raw_chunks)
        is_garbled = _is_garbled_pdf_page_text(raw_page_text)

        # Tính tổng diện tích ảnh có ý nghĩa (bỏ logo/icon nhỏ < 4% diện tích trang)
        # đồng thời gom vùng ảnh (không lặp >= 3 trang) để crop giữ mũi tên vector / tránh lỗi CMYK
        page_rect = page.rect
        rect_area = max(1.0, float(page_rect.width * page_rect.height))
        img_area_ratio = 0.0
        candidate_img_bboxes: List[Tuple[float, float, float, float]] = []
        try:
            try:
                img_infos = page.get_image_info(xrefs=True)
            except TypeError:
                img_infos = page.get_image_info()
            for inf in img_infos:
                bb = inf.get("bbox")
                if not bb or len(bb) != 4:
                    continue
                clipped = (
                    max(float(page_rect.x0), float(bb[0])),
                    max(float(page_rect.y0), float(bb[1])),
                    min(float(page_rect.x1), float(bb[2])),
                    min(float(page_rect.y1), float(bb[3])),
                )
                c_area = _bbox_area(clipped)
                item_ratio = c_area / rect_area
                if item_ratio < 0.04:
                    continue
                img_area_ratio += item_ratio
                xref = int(inf.get("xref") or 0)
                if xref > 0 and xref in repeating_xrefs:
                    continue
                if any(_bbox_intersection_area(clipped, tbb) / max(1.0, c_area) >= 0.85 for tbb in table_bboxes):
                    continue
                candidate_img_bboxes.append(clipped)
        except Exception:
            img_area_ratio = 0.0

        # Chỉ giữ dòng boilerplate nếu trang hoàn toàn trống VÀ không có ảnh lớn
        if not lines and boilerplate_backup and img_area_ratio < 0.14:
            lines = boilerplate_backup[:2]

        if candidate_img_bboxes:
            merged_bboxes = _merge_nearby_bboxes(candidate_img_bboxes, gap=18.0)
            merged_bboxes.sort(key=lambda bb: (round(bb[1], 1), round(bb[0], 1)))
            if len(merged_bboxes) > 2:
                # Ưu tiên 2 vùng ảnh lớn nhất trên trang, rồi sắp lại từ trên xuống dưới
                merged_bboxes = sorted(merged_bboxes, key=lambda bb: -_bbox_area(bb))[:2]
                merged_bboxes.sort(key=lambda bb: (round(bb[1], 1), round(bb[0], 1)))
            page_compressed: List[Dict[str, Any]] = []
            for mb in merged_bboxes:
                try:
                    clip_rect = fitz.Rect(mb) & page_rect
                    if clip_rect.is_empty or clip_rect.width < 40 or clip_rect.height < 40:
                        continue
                    pix = page.get_pixmap(clip=clip_rect, dpi=150, alpha=False)
                    pil_crop = Image.frombytes("RGB", [pix.width, pix.height], pix.samples)
                    comp = _compress_pil_or_bytes_to_slide_jpeg(pil_crop, max_dim=1080, quality=78)
                    if comp is not None:
                        page_compressed.append(comp)
                except Exception as crop_err:
                    logger.debug(f"Skip PDF crop on page {page_idx}: {crop_err}")
            if page_compressed:
                raw_images_by_page[page_idx] = page_compressed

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

    page_images_map = _strip_ahash_and_dedup_deck_images(
        raw_images_by_page, total_pages=total_pages, max_total_images=30
    )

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
        slides.append(
            _build_slide_dict(
                page_idx,
                final_lines,
                default_prefix="Slide",
                images=page_images_map.get(page_idx, []),
            )
        )

    doc.close()
    return slides


def extract_pptx_slide_deck(pptx_source: Union[str, bytes, io.BytesIO]) -> List[Dict[str, Any]]:
    """Đọc file PPTX (từ đường dẫn hoặc bytes), trích bảng Markdown, nén ảnh lớn (bỏ nền/logo lặp >= 3 trang) và giữ nguyên Vision OCR."""
    if isinstance(pptx_source, (bytes, bytearray)):
        prs = Presentation(io.BytesIO(pptx_source))
    else:
        prs = Presentation(pptx_source)

    total_slides = len(prs.slides)
    sha_slide_sets: Dict[str, set[int]] = {}
    if total_slides >= 3:
        for page_idx, slide in enumerate(prs.slides, start=1):
            for shape in slide.shapes:
                try:
                    img = getattr(shape, "image", None)
                    if img is not None and img.blob and len(img.blob) >= 18000:
                        sha_slide_sets.setdefault(hashlib.sha256(img.blob).hexdigest(), set()).add(page_idx)
                except Exception:
                    pass
    repeating_shas = {h for h, pages in sha_slide_sets.items() if len(pages) >= 3}

    raw_slides_lines: List[List[str]] = []
    raw_images_by_page: Dict[int, List[Dict[str, Any]]] = {}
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
        slide_img_blobs: List[bytes] = []
        for shape in slide.shapes:
            if shape.has_text_frame:
                for para in shape.text_frame.paragraphs:
                    cleaned = " ".join(_strip_control_chars(para.text).split()).strip()
                    if cleaned and not cleaned.isdigit() and cleaned != lines[0]:
                        lines.append(cleaned)
            elif getattr(shape, "has_table", False):
                try:
                    tbl = shape.table
                    col_count = len(tbl.columns)
                    seen_tcs: set[Any] = set()
                    tbl_rows: List[List[str]] = []
                    for row in tbl.rows:
                        r_cells: List[str] = []
                        row_cells_ref = list(row.cells)
                        for c_idx in range(min(col_count, len(row_cells_ref))):
                            cell = row_cells_ref[c_idx]
                            tc_obj = getattr(cell, "_tc", None)
                            if tc_obj is not None:
                                if tc_obj in seen_tcs:
                                    r_cells.append("")
                                else:
                                    seen_tcs.add(tc_obj)
                                    r_cells.append(cell.text or "")
                            else:
                                r_cells.append(cell.text or "")
                        tbl_rows.append(r_cells)
                    md_tbl = _format_2d_rows_as_markdown_table(tbl_rows)
                    if md_tbl:
                        lines.append(md_tbl)
                    else:
                        for r_cells in tbl_rows:
                            non_emp = [c.strip().replace("\n", " ") for c in r_cells if c and c.strip()]
                            if non_emp:
                                lines.append(" — ".join(non_emp))
                except Exception as tbl_err:
                    logger.debug(f"Skip PPTX table on slide {page_idx}: {tbl_err}")
            else:
                try:
                    img = getattr(shape, "image", None)
                    if img is not None and img.blob and len(img.blob) >= 18000:
                        blob_sha = hashlib.sha256(img.blob).hexdigest()
                        if best_blob is None or len(img.blob) > len(best_blob):
                            best_blob = img.blob
                            best_mime = img.content_type or "image/png"
                        if blob_sha not in repeating_shas:
                            slide_img_blobs.append(img.blob)
                except Exception:
                    pass

        if slide_img_blobs:
            slide_img_blobs.sort(key=len, reverse=True)
            page_comp: List[Dict[str, Any]] = []
            for blob in slide_img_blobs[:2]:
                comp = _compress_pil_or_bytes_to_slide_jpeg(blob, max_dim=1080, quality=78)
                if comp is not None:
                    page_comp.append(comp)
            if page_comp:
                raw_images_by_page[page_idx] = page_comp

        body_len = sum(len(x) for x in lines if x != f"Slide {page_idx}")
        if best_blob is not None and body_len < 90 and len(img_jobs) < 12:
            img_jobs.append((page_idx, best_blob, best_mime))
        raw_slides_lines.append(lines)

    ocr_map = _ocr_embedded_images_batch(img_jobs) if img_jobs else {}
    page_images_map = _strip_ahash_and_dedup_deck_images(
        raw_images_by_page, total_pages=total_slides, max_total_images=30
    )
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
        slides.append(
            _build_slide_dict(
                page_idx,
                lines,
                default_prefix="Slide",
                images=page_images_map.get(page_idx, []),
            )
        )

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
    _vml_ns = "urn:schemas-microsoft-com:vml"
    _office_ns = "urn:schemas-microsoft-com:office:office"

    def _collect_paragraph_images(elem) -> List[tuple[bytes, str]]:
        found: List[tuple[bytes, str]] = []
        seen_rids: set[str] = set()
        rids: List[str] = []
        for blip in elem.iter(f"{{{_draw_ns}}}blip"):
            rid = blip.attrib.get(f"{{{_rel_ns}}}embed")
            if rid and rid not in seen_rids:
                seen_rids.add(rid)
                rids.append(rid)
        for vimg in elem.iter(f"{{{_vml_ns}}}imagedata"):
            rid = vimg.attrib.get(f"{{{_rel_ns}}}id") or vimg.attrib.get(f"{{{_office_ns}}}relid")
            if rid and rid not in seen_rids:
                seen_rids.add(rid)
                rids.append(rid)
        for rid in rids:
            if rid in doc.part.related_parts:
                try:
                    part = doc.part.related_parts[rid]
                    blob = part.blob
                    if blob and 18000 <= len(blob) <= 25 * 1024 * 1024:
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
            tbl_imgs = _collect_paragraph_images(child)
            if tbl_imgs:
                current_imgs.extend(tbl_imgs)
            tbl_rows: List[List[str]] = []
            fallback_lines: List[str] = []
            for tr in child.findall(f"{{{_WORD_NS}}}tr"):
                row_cells: List[str] = []
                for tc in tr.findall(f"{{{_WORD_NS}}}tc"):
                    tcPr = tc.find(f"{{{_WORD_NS}}}tcPr")
                    span = 1
                    is_vmerge_cont = False
                    if tcPr is not None:
                        gs = tcPr.find(f"{{{_WORD_NS}}}gridSpan")
                        if gs is not None:
                            try:
                                span = max(1, int(gs.attrib.get(f"{{{_WORD_NS}}}val") or gs.attrib.get("val") or "1"))
                            except Exception:
                                span = 1
                        vm = tcPr.find(f"{{{_WORD_NS}}}vMerge")
                        if vm is not None:
                            vm_val = (vm.attrib.get(f"{{{_WORD_NS}}}val") or vm.attrib.get("val") or "").lower()
                            if vm_val != "restart":
                                is_vmerge_cont = True

                    if is_vmerge_cont:
                        cell_joined = ""
                    else:
                        cell_parts = []
                        for p in tc.findall(f"{{{_WORD_NS}}}p"):
                            p_meta = _extract_paragraph_text_and_meta(p)
                            if p_meta["text"]:
                                cell_parts.append(p_meta["text"].replace("\n", " "))
                        cell_joined = " ".join(cell_parts).strip()

                    row_cells.append(cell_joined)
                    if span > 1:
                        row_cells.extend([""] * (span - 1))

                if any(c for c in row_cells):
                    tbl_rows.append(row_cells)
                    non_emp = [c for c in row_cells if c]
                    if non_emp:
                        fallback_lines.append(" — ".join(non_emp))

            md_tbl = _format_2d_rows_as_markdown_table(tbl_rows)
            if md_tbl:
                current_lines.append(md_tbl)
            else:
                for fl in fallback_lines:
                    if fl not in current_lines:
                        current_lines.append(fl)

    _flush_current()

    total_sections = len(sections)
    sha_sec_sets: Dict[str, set[int]] = {}
    if total_sections >= 3:
        for s_idx, imgs in enumerate(section_img_blobs, start=1):
            for blob, _mime in imgs:
                sha_sec_sets.setdefault(hashlib.sha256(blob).hexdigest(), set()).add(s_idx)
    repeating_shas = {h for h, pages in sha_sec_sets.items() if len(pages) >= 3}

    raw_images_by_page: Dict[int, List[Dict[str, Any]]] = {}
    img_jobs: List[tuple[int, bytes, str]] = []
    for idx, (sec_lines, imgs) in enumerate(zip(sections, section_img_blobs), start=1):
        text_len = sum(len(x) for x in sec_lines)
        if imgs:
            uniq_imgs = [
                pair for pair in imgs if hashlib.sha256(pair[0]).hexdigest() not in repeating_shas
            ]
            uniq_imgs.sort(key=lambda pair: len(pair[0]), reverse=True)
            page_comp: List[Dict[str, Any]] = []
            for blob, _mime in uniq_imgs[:2]:
                comp = _compress_pil_or_bytes_to_slide_jpeg(blob, max_dim=1080, quality=78)
                if comp is not None:
                    page_comp.append(comp)
            if page_comp:
                raw_images_by_page[idx] = page_comp
            if text_len < 90 and len(img_jobs) < 10:
                best_blob, best_mime = max(imgs, key=lambda pair: len(pair[0]))
                img_jobs.append((idx, best_blob, best_mime))

    ocr_map = _ocr_embedded_images_batch(img_jobs) if img_jobs else {}
    page_images_map = _strip_ahash_and_dedup_deck_images(
        raw_images_by_page, total_pages=total_sections, max_total_images=30
    )

    # Nếu tài liệu chỉ có 1 dòng ngắn duy nhất (VD: 1 đề bài toán ngắn), tách tên đề bài và nội dung để luôn có heading + nội dung
    slides: List[Dict[str, Any]] = []
    for idx, sec_lines in enumerate(sections, start=1):
        normalized_lines = list(sec_lines)
        sec_images = page_images_map.get(idx, [])
        extra_ocr = ocr_map.get(idx) or []
        if extra_ocr:
            existing_low = {ln.lower() for ln in normalized_lines}
            for ex in extra_ocr:
                if ex.lower() not in existing_low:
                    normalized_lines.append(ex)
        if not normalized_lines:
            if sec_images:
                normalized_lines = [f"Phần {idx}: Hình minh họa"]
            else:
                continue
        if len(normalized_lines) == 1 and len(normalized_lines[0]) >= 65 and not normalized_lines[0].startswith("|"):
            single = normalized_lines[0]
            colon_pos = single.find(":")
            if 3 <= colon_pos <= 60:
                normalized_lines = [single[:colon_pos].strip(), single[colon_pos + 1 :].strip()]
            else:
                normalized_lines = [f"Phần {idx}: Nội dung chính", single]
        slides.append(
            _build_slide_dict(
                idx,
                normalized_lines,
                default_prefix="Phần",
                images=sec_images,
            )
        )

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
    raw_lines = raw.splitlines()
    i = 0
    while i < len(raw_lines):
        cleaned = " ".join(raw_lines[i].split()).strip()
        if not cleaned:
            i += 1
            continue
        if cleaned.startswith("|"):
            tbl_buf: List[str] = []
            while i < len(raw_lines):
                sub = " ".join(raw_lines[i].split()).strip()
                if sub.startswith("|"):
                    tbl_buf.append(sub)
                    i += 1
                else:
                    break
            if len(tbl_buf) >= 2 and _MD_TABLE_SEP_RE.match(tbl_buf[1]):
                curr.append("\n".join(tbl_buf))
            else:
                curr.extend(tbl_buf)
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
        i += 1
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

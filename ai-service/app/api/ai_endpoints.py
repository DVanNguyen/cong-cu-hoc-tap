import asyncio
import os
import re
from typing import Any, Dict, List, Optional
from urllib.parse import quote

import httpx
from fastapi import APIRouter, File, HTTPException, UploadFile
from pydantic import BaseModel

from app.core.config import settings
from app.llm.client import get_llm_client
from app.modules.lecture_notes.inline_block_aligner import SlideBlock, split_slide_into_blocks
from app.modules.living_dictionary.reference_expander import fetch_wikipedia_reference
from app.services.slide_extractor import (
    COMMON_EN_UPPER_STOPWORDS,
    SUPPORTED_SLIDE_EXTENSIONS,
    extract_slide_deck_from_bytes,
)

router = APIRouter(tags=["AI StudyAI Endpoints"])


def extract_terms_from_text(text: str) -> List[str]:
    """Trích xuất thuật ngữ kỹ thuật, từ viết tắt in hoa hoặc định danh code (lọc từ tiếng Anh thường)."""
    terms = set()
    acronyms = re.findall(r"\b[A-Z]{2,8}(?:\-[A-Z0-9]+)?\b", text)
    for a in acronyms:
        if a.upper() not in COMMON_EN_UPPER_STOPWORDS:
            terms.add(a)

    all_alpha = re.findall(r"[A-Za-zÀ-ỹ]+", text)
    ascii_ratio = sum(1 for w in all_alpha if w.isascii()) / len(all_alpha) if all_alpha else 0.0
    if ascii_ratio <= 0.80:
        capitalized = re.findall(r"\b[A-Z][a-z0-9]+(?:\s+[A-Z][a-z0-9]+)*\b", text)
        for c in capitalized:
            if len(c) > 3 and c.upper() not in COMMON_EN_UPPER_STOPWORDS and c.lower() not in {"slide", "chapter", "trang", "bài giảng", "chương", "phần"}:
                terms.add(c)
    else:
        camel_or_code = re.findall(r"\b[A-Za-z]*[a-z][A-Z][A-Za-z0-9]*\b|\b[a-zA-Z]+_[a-zA-Z0-9_]+\b", text)
        for c in camel_or_code:
            if len(c) >= 3 and c.upper() not in COMMON_EN_UPPER_STOPWORDS:
                terms.add(c)
    return sorted(terms)[:30]


@router.post("/parse-slide-blocks")
async def parse_slide_blocks_endpoint(slide_file: UploadFile = File(...)):
    filename = slide_file.filename or "document.pdf"
    content = await slide_file.read()
    if not content:
        raise HTTPException(status_code=400, detail="Tệp tài liệu rỗng")

    ext = os.path.splitext(filename.lower())[1]
    if ext and ext not in SUPPORTED_SLIDE_EXTENSIONS:
        raise HTTPException(
            status_code=400,
            detail="Chỉ hỗ trợ file định dạng .pdf, .docx, .doc, .pptx, .ppt, .txt, .md",
        )

    all_blocks: List[SlideBlock] = []
    page_texts: List[str] = []

    try:
        slides_data = extract_slide_deck_from_bytes(content, filename)
        for sl in slides_data:
            page_idx = int(sl.get("slide_number", len(page_texts) + 1))
            raw_text = sl.get("raw_text") or ""
            page_texts.append(raw_text)
            all_blocks.extend(split_slide_into_blocks(page_idx, raw_text))
    except ValueError as ve:
        raise HTTPException(status_code=400, detail=str(ve))
    except Exception as e:
        raise HTTPException(status_code=500, detail=f"Lỗi khi đọc file tài liệu: {str(e)}")

    full_text = " ".join(page_texts)
    return {
        "page_count": len(page_texts),
        "total_blocks": len(all_blocks),
        "blocks": [b.model_dump() for b in all_blocks],
        "slide_terms": extract_terms_from_text(full_text),
    }


class LivingDictionaryLookupRequest(BaseModel):
    selected_text: str
    surrounding_sentence: Optional[str] = ""
    course_title: Optional[str] = ""
    origin_label: Optional[str] = ""


class LivingDictionaryLLMSchema(BaseModel):
    ai_explanation: str
    code_example: Optional[str] = None
    simple_followup: str
    pitfall_followup: str


def _build_trusted_sources_for_term(
    term: str,
    context_sentence: str,
    course_title: str,
    wiki_items: Optional[List[Dict[str, Any]]] = None,
) -> List[Dict[str, str]]:
    combined = f"{term} {context_sentence} {course_title}".lower()
    encoded = quote(term.strip())
    sources: List[Dict[str, str]] = []

    if any(k in combined for k in ("sql", "tsql", "t-sql", "trancount", "declare", "select", "stored proc", "trigger", "transaction", "varchar", "nvarchar", "datetime")):
        sources.append({
            "domain": "Microsoft Learn",
            "badge": "Tài liệu chính thức",
            "title": f"{term} (Transact-SQL) — SQL Server Docs",
            "excerpt": f"Tài liệu kỹ thuật chính thức của Microsoft về cú pháp, hành vi runtime và quy tắc sử dụng {term} trong SQL Server / T-SQL.",
            "url": f"https://learn.microsoft.com/en-us/search/?terms={encoded}&scope=SQL",
        })
    if any(k in combined for k in ("postgres", "psql", "pg_", "jsonb", "mvcc", "vacuum")):
        sources.append({
            "domain": "PostgreSQL Docs",
            "badge": "Tài liệu chính thức",
            "title": f"{term} — PostgreSQL Documentation",
            "excerpt": f"Đặc tả chi tiết và ví dụ truy vấn chuẩn cho {term} trong PostgreSQL.",
            "url": f"https://www.postgresql.org/search/?q={encoded}",
        })
    if any(k in combined for k in ("injection", "xss", "csrf", "auth", "token", "owasp", "hash", "encrypt", "jwt", "security", "bảo mật", "mã hóa")):
        sources.append({
            "domain": "OWASP Foundation",
            "badge": "Chuẩn bảo mật",
            "title": f"{term} — OWASP Security Guide & Cheat Sheet",
            "excerpt": f"Khuyến nghị phòng chống lỗ hổng và thực hành bảo mật chuẩn quốc tế liên quan đến {term}.",
            "url": f"https://owasp.org/search/?searchString={encoded}",
        })
    if any(k in combined for k in ("http", "html", "css", "js", "javascript", "dom", "api", "rest", "fetch", "cors", "async", "promise", "browser")):
        sources.append({
            "domain": "MDN Web Docs",
            "badge": "Tài liệu chuẩn Web",
            "title": f"{term} — MDN Web Docs Reference",
            "excerpt": f"Tham chiếu chuẩn Web, đặc tả giao thức và ví dụ tương thích trình duyệt cho {term}.",
            "url": f"https://developer.mozilla.org/en-US/search?q={encoded}",
        })
    if any(k in combined for k in ("python", "def ", "list", "dict", "numpy", "pytorch", "heuristic", "a*", "bfs", "dfs", "algorithm", "recursion")):
        sources.append({
            "domain": "Python Docs",
            "badge": "Tài liệu chính thức",
            "title": f"{term} — Python & CS Reference",
            "excerpt": f"Tài liệu ngôn ngữ Python và thư viện chuẩn minh họa cách hoạt động của {term}.",
            "url": f"https://docs.python.org/3/search.html?q={encoded}",
        })

    if wiki_items:
        for w in wiki_items[:2]:
            url = w.get("url") or ""
            if url:
                sources.append({
                    "domain": "Wikipedia",
                    "badge": w.get("citation_badge", "Bách khoa mở"),
                    "title": w.get("title", f"{term} — Wikipedia"),
                    "excerpt": w.get("snippet_summary", f"Khái niệm tổng quan về {term}."),
                    "url": url,
                })

    if not sources or len(sources) < 2:
        sources.append({
            "domain": "Wikipedia",
            "badge": "Bách khoa học thuật",
            "title": f"{term} — Wikipedia",
            "excerpt": f"Định nghĩa tổng quan, lịch sử thuật ngữ và khái niệm liên quan tới {term}.",
            "url": f"https://en.wikipedia.org/wiki/Special:Search?search={encoded}",
        })
        if len(sources) < 2:
            sources.append({
                "domain": "Microsoft Learn",
                "badge": "Tài liệu kỹ thuật",
                "title": f"Tra cứu tài liệu kỹ thuật: {term}",
                "excerpt": f"Hướng dẫn kiến trúc và ví dụ áp dụng thực tế cho {term}.",
                "url": f"https://learn.microsoft.com/en-us/search/?terms={encoded}",
            })

    seen = set()
    unique = []
    for s in sources:
        if s["url"] not in seen:
            seen.add(s["url"])
            unique.append(s)
    return unique[:4]


@router.post("/living-dictionary/lookup")
async def living_dictionary_lookup_endpoint(req: LivingDictionaryLookupRequest):
    term = (req.selected_text or "").strip()
    if not term:
        raise HTTPException(status_code=400, detail="selected_text không được để trống")

    surrounding = (req.surrounding_sentence or "").strip() or term
    course_title = (req.course_title or "").strip() or "Khoa học Máy tính"

    ai_explanation = ""
    code_example: Optional[str] = None
    simple_followup = ""
    pitfall_followup = ""

    provider = settings.LLM_PROVIDER.lower()
    can_call_llm = provider != "mock" and (provider != "gemini" or bool(settings.GEMINI_API_KEY))
    if can_call_llm:
        try:
            prompt = (
                f"Môn học: {course_title}\n"
                f"Thuật ngữ/Cụm từ sinh viên vừa bôi đen: \"{term}\"\n"
                f"Ngữ cảnh xuất hiện: \"{surrounding}\"\n\n"
                "Hãy trả về JSON tiếng Việt ngắn gọn, rõ ràng gồm 4 trường:\n"
                "- ai_explanation: Giải thích 2-4 câu bám sát đúng ngữ cảnh trên, dễ hiểu cho sinh viên.\n"
                "- code_example: 1 đoạn code hoặc công thức ngắn minh họa trực quan (hoặc null nếu là khái niệm thuần lý thuyết).\n"
                "- simple_followup: Trả lời ngắn câu hỏi 'Ví dụ đời thường?' bằng phép ẩn dụ quen thuộc.\n"
                "- pitfall_followup: Trả lời ngắn câu hỏi 'Lỗi hay gặp khi thi?' nêu bẫy lý thuyết hoặc lỗi thực hành."
            )
            llm_client = get_llm_client()
            structured = await asyncio.to_thread(
                llm_client.generate_structured,
                prompt,
                LivingDictionaryLLMSchema,
                "Bạn là trợ giảng đại học xuất sắc, giải thích súc tích, chuẩn xác bằng tiếng Việt.",
            )
            ai_explanation = (structured.ai_explanation or "").strip()
            code_example = structured.code_example.strip() if structured.code_example else None
            simple_followup = (structured.simple_followup or "").strip()
            pitfall_followup = (structured.pitfall_followup or "").strip()
        except Exception:
            pass

    if not ai_explanation:
        is_sql = any(k in f"{term} {surrounding} {course_title}".lower() for k in ("sql", "trancount", "declare", "select", "begin", "rollback", "table", "varchar", "date"))
        ai_explanation = (
            f"\"{term}\" là một khái niệm/thành phần quan trọng trong môn {course_title}, xuất hiện trong câu ngữ cảnh: \"{surrounding}\". "
            "Thành phần này giúp kiểm soát trạng thái, dữ liệu hoặc luồng thực thi chính xác theo bài giảng."
        )
        if is_sql and not code_example:
            code_example = f"-- Minh họa nhanh với {term}\nBEGIN TRY\n    PRINT N'Kiểm tra {term}';\nEND TRY\nBEGIN CATCH\n    IF @@TRANCOUNT > 0 ROLLBACK TRAN;\nEND CATCH;"
        simple_followup = simple_followup or f"Hãy hình dung \"{term}\" giống như chốt kiểm soát an toàn trước khi xác nhận một bước xử lý quan trọng."
        pitfall_followup = pitfall_followup or f"Sinh viên thường nhầm phạm vi tác dụng hoặc quên kiểm tra điều kiện biên trước khi dùng \"{term}\"."

    wiki_items: List[Dict[str, Any]] = []
    try:
        async with httpx.AsyncClient(headers={"User-Agent": "StudyAI/3.0"}, timeout=4.5) as client:
            vi_res, en_res = await asyncio.gather(
                fetch_wikipedia_reference(client, term, "vi"),
                fetch_wikipedia_reference(client, term, "en"),
                return_exceptions=True,
            )
            if isinstance(vi_res, list):
                wiki_items.extend(vi_res)
            if isinstance(en_res, list):
                wiki_items.extend(en_res)
    except Exception:
        pass

    trusted_sources = _build_trusted_sources_for_term(
        term=term,
        context_sentence=surrounding,
        course_title=course_title,
        wiki_items=wiki_items,
    )

    return {
        "term": term,
        "origin_label": req.origin_label or "Từ điển sống",
        "context_quote": surrounding,
        "ai_explanation": ai_explanation,
        "code_example": code_example,
        "simple_followup": simple_followup,
        "pitfall_followup": pitfall_followup,
        "trusted_sources": trusted_sources,
    }

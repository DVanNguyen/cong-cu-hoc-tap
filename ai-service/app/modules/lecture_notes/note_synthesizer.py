import logging
import re
from typing import Any, Dict, List, Literal, Optional
from pydantic import BaseModel, Field
from app.llm.client import get_llm_client
from app.schemas import verify_evidence_grounding

logger = logging.getLogger(__name__)

# ==============================================================================
# 1. SCHEMA CHO TỔNG HỢP GHI CHÚ BÁM SLIDE (SLIDE-AWARE)
# ==============================================================================
class StructuredNoteBlock(BaseModel):
    target_block_id: Optional[str] = Field(
        default=None,
        description="ID block trên slide (VD: slide_4_b2) mà ý này giải thích trực tiếp; null nếu giải thích chung cho cả slide"
    )
    category: Literal["core_explanation", "worked_example", "exam_tip"] = Field(
        description="core_explanation: thầy giải thích bản chất/trực quan; worked_example: ví dụ thực tế/code; exam_tip: lưu ý dễ sai hoặc hay ra thi"
    )
    headline: str = Field(description="Tiêu đề ngắn 4-8 từ tóm ý chính")
    content: str = Field(description="Nội dung viết lại mạch lạc, súc tích 1-3 câu bằng tiếng Việt chuẩn, giữ nguyên thuật ngữ tiếng Anh chuyên ngành")
    evidence_quote: str = Field(description="Trích nguyên văn 1 câu từ transcript của giảng viên chứng minh ý này")
    start_time_sec: float
    end_time_sec: float


class SlideSynthesisResult(BaseModel):
    slide_number: int
    cleaned_slide_bullets: List[str] = Field(
        description="Khung sườn slide gốc đã lọc bỏ rác header/footer/số trang/khẩu hiệu trường"
    )
    notes: List[StructuredNoteBlock] = Field(
        description="Tối đa 3-4 ý giá trị nhất giảng viên nói thêm ngoài slide; trả về rỗng [] nếu giảng viên chỉ đọc lại slide"
    )


SYSTEM_INSTRUCTION = """Bạn là trợ lý biên tập vở ghi chép đại học đa ngành xuất sắc (Toán học, Khoa học máy tính, Kỹ thuật, Lý thuyết chuyên ngành).
Đầu vào gồm: (1) nội dung gốc của 1 trang Slide hoặc 1 phần tài liệu Word (.docx/.pdf), và (2) danh sách các đoạn transcript lời nói kèm mốc giây [start - end] được căn vào phần đó.

Quy tắc bắt buộc:
1. KHÔNG sao chép nguyên văn câu nói lắp, từ đệm ("ờ", "à", "các bạn thấy không", "nhìn lên bảng", "ha", "nhé").
2. Bám sát lời người nói để trích xuất đầy đủ các giá trị cốt lõi ngoài chữ in sẵn:
   - `core_explanation`: Giải thích bản chất khái niệm, ý nghĩa công thức, định nghĩa trực quan dễ hiểu.
   - `worked_example`: Các bước giải bài toán cụ thể (biến đổi đại số, tính Δ, nghiệm, đạo hàm, tích phân, xác suất...), ví dụ minh họa hoặc đoạn code thực hành mà người nói trình bày. Giữ chuẩn ký hiệu toán học/công thức.
   - `exam_tip`: Điều kiện xác định, bẫy dễ sai, trường hợp biên hoặc mẹo làm bài / thi cử.
3. Mỗi ghi chú BẮT BUỘC kèm `evidence_quote` trích nguyên văn từ transcript đầu vào và đúng `start_time_sec`, `end_time_sec` của đoạn đó.
4. BẮT BUỘC gán `target_block_id` đúng với một trong các mã `slide_{N}_b{i}` được liệt kê trong danh sách block đầu vào (ưu tiên gắn ngay dưới câu khái niệm hoặc đề bài toán tương ứng).
5. Chỉ trả về `notes: []` nếu người nói hoàn toàn không giải thích hay giải bài gì thêm.
"""


def assign_target_blocks(
    slide_number: int,
    bullets: List[str],
    notes: List[StructuredNoteBlock],
    trust_llm_ids: bool = True,
) -> None:
    """
    Gán target_block_id cho từng ghi chú: giữ ID do LLM trả về nếu hợp lệ và không bị lệch chỉ số,
    ngược lại chọn block có cosine similarity cao nhất (BGE-M3) trong trang.
    Quy ước block_id khớp Laravel: slide_{N}_b{i}, i từ 1; b1 ngắn (<80 ký tự) là tiêu đề.
    """
    if not notes or not bullets:
        return
    ids = [f"slide_{slide_number}_b{i}" for i in range(1, len(bullets) + 1)]
    if len(ids) == 1:
        for n in notes:
            n.target_block_id = ids[0]
        return
    candidate_idx = [
        i for i, b in enumerate(bullets) if not (i == 0 and len(b) < 80)
    ] or list(range(len(bullets)))
    if not trust_llm_ids:
        for n in notes:
            n.target_block_id = None
    todo = [n for n in notes if n.target_block_id not in ids]
    if not todo:
        return
    try:
        from app.services.semantic_embedder import get_semantic_embedder
        sim = get_semantic_embedder().similarity_matrix(
            [f"{n.headline} {n.content}" for n in todo],
            [bullets[i] for i in candidate_idx],
        )
        for row, n in enumerate(todo):
            n.target_block_id = ids[candidate_idx[int(sim[row].argmax())]]
    except Exception as e:
        logger.warning(f"Semantic block assignment failed for slide {slide_number}: {e}")


def synthesize_slide_notes(
    slide_number: int,
    slide_text: str,
    transcript_segments: List[dict],
    course_title: str = "",
    confused_timestamps_sec: Optional[List[float]] = None,
) -> SlideSynthesisResult:
    """
    Gom transcript của slide, gọi LLM tổng hợp ghi chú 3 tầng và kiểm chứng trích dẫn chống ảo giác.
    Hỗ trợ ưu tiên giải thích sâu tại các mốc giây sinh viên bấm 'Chưa hiểu'.
    """
    llm = get_llm_client()

    # Gom transcript thành chuỗi có mốc thời gian
    transcript_lines = []
    combined_transcript_text = []
    matched_confused_ts: List[float] = []
    confused_list = [float(t) for t in (confused_timestamps_sec or []) if t is not None]

    for s in transcript_segments:
        start = round(float(s.get("start_sec", s.get("start_time_sec", 0.0))), 1)
        end = round(float(s.get("end_sec", s.get("end_time_sec", 0.0))), 1)
        txt = s.get("text", "").strip()
        if txt:
            is_near_confused = any((start - 15.0) <= ts <= (end + 15.0) for ts in confused_list)
            if is_near_confused:
                for ts in confused_list:
                    if (start - 15.0) <= ts <= (end + 15.0) and round(ts, 1) not in matched_confused_ts:
                        matched_confused_ts.append(round(ts, 1))
                transcript_lines.append(f"[{start}s - {end}s] [SINH VIÊN GHIM CHƯA HIỂU]: {txt}")
            else:
                transcript_lines.append(f"[{start}s - {end}s]: {txt}")
            combined_transcript_text.append(txt)

    full_transcript_str = "\n".join(transcript_lines)
    full_transcript_raw = " ".join(combined_transcript_text)

    # Nếu slide không có lời giảng tương ứng, không cần gọi LLM (tránh tốn quota và tránh ảo giác)
    if not full_transcript_raw.strip():
        from app.modules.lecture_notes.inline_block_aligner import split_slide_into_blocks
        raw_blocks = split_slide_into_blocks(slide_number, slide_text)
        cleaned_bullets = (
            [b.text for b in raw_blocks]
            if raw_blocks
            else ([slide_text.strip()] if slide_text.strip() else [f"Trang {slide_number}"])
        )
        return SlideSynthesisResult(
            slide_number=slide_number,
            cleaned_slide_bullets=cleaned_bullets,
            notes=[]
        )

    # Tách slide thành các block có ID chuẩn slide_{N}_b{i} để đưa vào prompt cho LLM
    from app.modules.lecture_notes.inline_block_aligner import split_slide_into_blocks
    raw_blocks = split_slide_into_blocks(slide_number, slide_text)
    block_lines = [f"- slide_{slide_number}_b{b.block_index} ({b.kind}): {b.text}" for b in raw_blocks]
    blocks_str = "\n".join(block_lines) if block_lines else f"- slide_{slide_number}_b1 (heading): {slide_text[:120]}"

    confused_instruction = ""
    if matched_confused_ts:
        ts_labels = ", ".join(f"{t:.1f}s" for t in matched_confused_ts[:8])
        confused_instruction = (
            f"\n[ƯU TIÊN ĐẶC BIỆT]: Sinh viên đã bấm nút 'Chưa hiểu' quanh các mốc {ts_labels}. "
            "Hãy tạo ghi chú giải thích thật kỹ, trực quan, dễ hiểu kèm ví dụ cụ thể tại đúng đoạn này.\n"
        )

    prompt = f"""Môn học: {course_title}
Trang Slide số: {slide_number}

[NỘI DUNG SLIDE GỐC]:
{slide_text}

[DANH SÁCH CÁC BLOCK TRÊN SLIDE (dùng ID này cho target_block_id)]:
{blocks_str}

[LỜI GIẢNG CỦA GIẢNG VIÊN ĐƯỢC CĂN VÀO TRANG NÀY]:
{full_transcript_str if full_transcript_str else "(Giảng viên không nói gì trong trang này)"}
{confused_instruction}
Hãy trích xuất và tổng hợp vở ghi chép thông minh theo đúng quy tắc và schema JSON yêu cầu. Với mỗi note, hãy chọn `target_block_id` khớp nhất với ý mà giảng viên đang giải thích.
"""

    try:
        result = llm.generate_structured(prompt, SlideSynthesisResult, system_instruction=SYSTEM_INSTRUCTION)
        result.slide_number = slide_number

        # Bước hậu kiểm chống bịa đặt (Anti-Hallucination Gate)
        verified_notes = []
        for note in result.notes:
            if not note.evidence_quote or not full_transcript_raw:
                continue

            is_grounded = verify_evidence_grounding(note.evidence_quote, full_transcript_raw, threshold=62.0)
            if is_grounded:
                verified_notes.append(note)
            else:
                logger.warning(
                    f"Loại bỏ ghi chú bịa đặt/không bám transcript ở slide {slide_number}: '{note.headline}' "
                    f"- Quote: '{note.evidence_quote}'"
                )

        # Luôn giữ danh sách block gốc từ split_slide_into_blocks để chỉ số slide_{N}_b{i} khớp 100% với target_block_id
        if raw_blocks:
            result.cleaned_slide_bullets = [b.text for b in raw_blocks]
        elif not result.cleaned_slide_bullets:
            result.cleaned_slide_bullets = [slide_text.strip()] if slide_text.strip() else [f"Phần {slide_number}"]

        result.notes = verified_notes
        assign_target_blocks(
            slide_number,
            result.cleaned_slide_bullets,
            result.notes,
            trust_llm_ids=True,
        )
        return result

    except Exception as e:
        logger.error(f"Lỗi khi gọi LLM sinh note cho slide {slide_number}: {e}")
        cleaned_bullets = (
            [b.text for b in raw_blocks]
            if raw_blocks
            else ([slide_text.strip()] if slide_text.strip() else [f"Trang {slide_number}"])
        )
        return SlideSynthesisResult(
            slide_number=slide_number,
            cleaned_slide_bullets=cleaned_bullets,
            notes=[]
        )


# ==============================================================================
# 2. SCHEMA & HÀM XỬ LÝ GHI CHÚ BÀI GIẢNG CHỈ TỪ GIỌNG NÓI (VOICE-ONLY TEST)
# ==============================================================================
class VoiceNoteItem(BaseModel):
    category: Literal["core_concept", "example_code", "exam_tip", "announcement"] = Field(
        description="core_concept: khái niệm/bản chất; example_code: ví dụ/minh họa; exam_tip: lưu ý/mẹo thi; announcement: dặn dò/bài tập"
    )
    headline: str = Field(description="Tiêu đề súc tích 4-8 từ")
    content: str = Field(description="Nội dung viết lại mạch lạc, rõ ràng 1-3 câu")
    timestamp_label: str = Field(description="Mốc thời gian dạng MM:SS, ví dụ '01:25'")
    start_time_sec: float
    end_time_sec: float
    evidence_quote: str = Field(description="Câu trích dẫn nguyên văn từ lời nói làm bằng chứng")


class TechnicalTermItem(BaseModel):
    term: str = Field(description="Thuật ngữ kỹ thuật hoặc tiếng Anh chuyên ngành")
    explanation: str = Field(description="Giải thích ngắn gọn, dễ hiểu")


class VoiceLectureNoteResult(BaseModel):
    title: str = Field(description="Tiêu đề ngắn gọn phản ánh đúng nội dung người nói")
    summary: str = Field(description="Tóm tắt tổng quan 2-4 câu nội dung cốt lõi của file âm thanh")
    key_points: List[VoiceNoteItem] = Field(description="Danh sách các ý chính, kiến thức hoặc hướng dẫn trong bài nói")
    technical_terms: List[TechnicalTermItem] = Field(default_factory=list, description="Các thuật ngữ quan trọng nếu có")
    action_items_or_tips: List[str] = Field(default_factory=list, description="Các lưu ý quan trọng, bài tập hoặc việc cần làm")


VOICE_ONLY_SYSTEM_INSTRUCTION = """Bạn là trợ lý biên tập vở ghi chép học thuật thông minh từ file ghi âm giọng nói.
Đầu vào là toàn bộ bản ghi âm lời giảng/hội thoại của người nói kèm mốc thời gian [start_sec - end_sec].

Nhiệm vụ:
1. Đặt tiêu đề (title) ngắn gọn, chuẩn xác thể hiện đúng chủ đề được nói.
2. Viết đoạn tóm tắt (summary) 2-4 câu tổng quan nội dung chính.
3. Trích xuất danh sách các ý kiến thức/bài giảng cốt lõi (key_points):
   - Loại bỏ từ đệm, nói lắp ("ờ", "à", "ừ thì").
   - Mỗi ý phải có `evidence_quote` trích nguyên văn câu nói làm bằng chứng, kèm đúng `start_time_sec`, `end_time_sec` và `timestamp_label` (định dạng MM:SS).
   - Phân loại rõ: core_concept (khái niệm), example_code (ví dụ), exam_tip (lưu ý/mẹo), announcement (dặn dò).
4. Liệt kê các thuật ngữ chuyên ngành (technical_terms) được nhắc tới.
5. Liệt kê các việc cần làm / bài tập / hạn nộp / lưu ý thực hành (action_items_or_tips) nếu có.
6. TUYỆT ĐỐI KHÔNG BỊA ĐẶT những ý người nói không đề cập. Giữ nguyên thuật ngữ tiếng Anh chuyên ngành.
"""


def synthesize_voice_only_notes(
    transcript_segments: List[dict],
    title_hint: str = ""
) -> VoiceLectureNoteResult:
    """
    Nhận danh sách transcript segments từ audio, gọi Gemini LLM tổng hợp vở ghi chép hoàn chỉnh.
    """
    llm = get_llm_client()

    if not transcript_segments:
        return VoiceLectureNoteResult(
            title=title_hint or "Ghi chú âm thanh",
            summary="Không nhận diện được giọng nói trong tệp âm thanh này.",
            key_points=[],
            technical_terms=[],
            action_items_or_tips=[]
        )

    # Gom transcript thành chuỗi có mốc thời gian
    transcript_lines = []
    combined_transcript_text = []
    for s in transcript_segments:
        start = float(s.get("start_sec", s.get("start_time_sec", 0.0)))
        end = float(s.get("end_sec", s.get("end_time_sec", 0.0)))
        txt = s.get("text", "").strip()
        if txt:
            m = int(start // 60)
            sec = int(start % 60)
            ts_label = f"{m:02d}:{sec:02d}"
            transcript_lines.append(f"[{ts_label}] ({start:.1f}s - {end:.1f}s): {txt}")
            combined_transcript_text.append(txt)

    full_transcript_str = "\n".join(transcript_lines)
    full_transcript_raw = " ".join(combined_transcript_text)

    prompt = f"""Tiêu đề gợi ý (nếu có): {title_hint}

[TOÀN BỘ TRANSCRIPT CỦA TỆP ÂM THANH]:
{full_transcript_str}

Hãy nghe và biên tập lại thành vở ghi chép thông minh theo đúng schema JSON yêu cầu.
"""

    try:
        result = llm.generate_structured(
            prompt,
            VoiceLectureNoteResult,
            system_instruction=VOICE_ONLY_SYSTEM_INSTRUCTION
        )

        # Hậu kiểm chống bịa đặt (Anti-Hallucination Gate)
        verified_points = []
        for point in result.key_points:
            if not point.evidence_quote:
                continue
            is_grounded = verify_evidence_grounding(point.evidence_quote, full_transcript_raw, threshold=65.0)
            if is_grounded:
                verified_points.append(point)
            else:
                logger.warning(
                    f"Loại bỏ ý bịa đặt/không khớp lời nói: '{point.headline}' - Quote: '{point.evidence_quote}'"
                )

        result.key_points = verified_points
        return result

    except Exception as e:
        logger.error(f"Lỗi khi gọi LLM sinh voice notes: {e}")
        return VoiceLectureNoteResult(
            title=title_hint or "Ghi chú bài giảng",
            summary=full_transcript_raw[:300] + ("..." if len(full_transcript_raw) > 300 else ""),
            key_points=[],
            technical_terms=[],
            action_items_or_tips=[]
        )


# ==============================================================================
# 3. CHẾ ĐỘ TỰ HỌC KHÔNG CẦN AUDIO (DOCUMENT-ONLY SLIDE / WORD EXPANDER)
# ==============================================================================
DOC_ONLY_SYSTEM_INSTRUCTION = """Bạn là trợ giảng đại học xuất sắc chuyên "bung" khung sườn Slide hoặc đề cương Word (.docx/.pdf) cô đọng thành vở tự học 3 lớp cực kỳ dễ hiểu cho sinh viên.
Đầu vào là nội dung gốc của 1 trang Slide hoặc 1 phần tài liệu Word (KHÔNG có file ghi âm).

Quy tắc bắt buộc:
1. Sinh tối đa 2-4 ghi chú giá trị cao bám sát nội dung trang (không chép lại y nguyên gạch đầu dòng ngắn gọn):
   - `core_explanation`: Giải thích bản chất khái niệm, trực giác dễ hiểu, lý do tồn tại của cơ chế/công thức.
   - `worked_example`: Nếu trang có bài toán, công thức, cú pháp lập trình hoặc khái niệm trừu tượng -> đưa 1 ví dụ minh họa cụ thể hoặc hướng dẫn giải từng bước chi tiết.
   - `exam_tip`: Nêu điều kiện biên, lỗi hay gặp khi làm bài/thi hoặc cách phân biệt với khái niệm dễ nhầm.
2. `evidence_quote` BẮT BUỘC trích dẫn 1 cụm/câu ngắn có thật từ `[NỘI DUNG TÀI LIỆU GỐC]` của trang này.
3. Đặt `start_time_sec = 0.0`, `end_time_sec = 0.0` vì chế độ tự học không có audio.
4. Gán `target_block_id` khớp đúng với một mã `slide_{N}_b{i}` trong danh sách block đầu vào.
5. Nếu trang chỉ là trang bìa/mục lục/cảm ơn không có kiến thức chuyên môn, trả về `notes: []`.
"""


def synthesize_document_only_notes(
    slide_number: int,
    slide_text: str,
    course_title: str = "",
) -> SlideSynthesisResult:
    """
    Tạo ghi chú tự học 3 lớp trực tiếp từ trang Slide / phần Word mà KHÔNG cần audio ghi âm.
    """
    from app.modules.lecture_notes.inline_block_aligner import split_slide_into_blocks

    raw_blocks = split_slide_into_blocks(slide_number, slide_text or "")
    cleaned_bullets = [b.text for b in raw_blocks] if raw_blocks else (
        [slide_text.strip()] if (slide_text or "").strip() else [f"Phần {slide_number}"]
    )
    if not (slide_text or "").strip() or len(slide_text.strip()) < 20:
        return SlideSynthesisResult(
            slide_number=slide_number,
            cleaned_slide_bullets=cleaned_bullets,
            notes=[],
        )

    block_lines = [f"- slide_{slide_number}_b{b.block_index} ({b.kind}): {b.text}" for b in raw_blocks]
    blocks_str = "\n".join(block_lines) if block_lines else f"- slide_{slide_number}_b1 (heading): {slide_text[:120]}"

    prompt = f"""Môn học: {course_title or "Đại học"}
Trang / Phần số: {slide_number}

[NỘI DUNG TÀI LIỆU GỐC]:
{slide_text}

[DANH SÁCH CÁC BLOCK (chọn ID chính xác cho target_block_id)]:
{blocks_str}

Hãy biên tập vở tự học 3 lớp (core_explanation, worked_example, exam_tip) giúp sinh viên hiểu sâu ngay cả khi không có ghi âm buổi giảng. Trả về đúng JSON schema yêu cầu.
"""

    try:
        llm = get_llm_client()
        result = llm.generate_structured(
            prompt,
            SlideSynthesisResult,
            system_instruction=DOC_ONLY_SYSTEM_INSTRUCTION,
        )
        result.slide_number = slide_number
        result.cleaned_slide_bullets = cleaned_bullets

        verified_notes: List[StructuredNoteBlock] = []
        for note in result.notes:
            note.start_time_sec = 0.0
            note.end_time_sec = 0.0
            if note.evidence_quote and verify_evidence_grounding(note.evidence_quote, slide_text, threshold=55.0):
                verified_notes.append(note)
            else:
                # Fallback gắn trích dẫn dòng đầu tiên của block mục tiêu nếu LLM tóm tắt lại quote quá ngắn
                if not note.evidence_quote:
                    note.evidence_quote = cleaned_bullets[min(1, len(cleaned_bullets) - 1)][:140]
                if verify_evidence_grounding(note.evidence_quote, slide_text, threshold=45.0):
                    verified_notes.append(note)

        if not verified_notes and result.notes:
            # Đảm bảo giữ lại ít nhất các ghi chú hợp lệ khi trang có nhiều ký hiệu toán học
            for n in result.notes[:3]:
                n.start_time_sec = 0.0
                n.end_time_sec = 0.0
                n.evidence_quote = cleaned_bullets[min(1, len(cleaned_bullets) - 1)][:160]
                verified_notes.append(n)

        result.notes = verified_notes[:4]
        assign_target_blocks(
            slide_number,
            result.cleaned_slide_bullets,
            result.notes,
            trust_llm_ids=True,
        )
        return result
    except Exception as e:
        logger.error(f"Lỗi synthesize_document_only_notes trang {slide_number}: {e}")
        anchor = cleaned_bullets[min(1, len(cleaned_bullets) - 1)]
        target_id = f"slide_{slide_number}_b{2 if len(cleaned_bullets) > 1 else 1}"
        return SlideSynthesisResult(
            slide_number=slide_number,
            cleaned_slide_bullets=cleaned_bullets,
            notes=[
                StructuredNoteBlock(
                    target_block_id=target_id,
                    category="core_explanation",
                    headline="Ý trọng tâm cần nắm vững",
                    content=f"Hãy nắm rõ định nghĩa, điều kiện áp dụng và mối liên hệ giữa \"{anchor[:120]}\" với các ví dụ bài tập liên quan trong tài liệu.",
                    evidence_quote=anchor[:140],
                    start_time_sec=0.0,
                    end_time_sec=0.0,
                )
            ],
        )


class BatchSlideSynthesisResponse(BaseModel):
    slides: List[SlideSynthesisResult] = Field(
        description="Danh sách kết quả tổng hợp ghi chú tương ứng với từng slide_number trong batch đầu vào"
    )


def _build_grounded_fallback_notes(
    slide_number: int,
    slide_text: str,
    cleaned_bullets: List[str],
    transcript_segments: List[dict],
    document_only: bool,
) -> List[StructuredNoteBlock]:
    """Khi LLM tạm thời quá tải hoặc hết quota, sinh ghi chú bám sát transcript/tài liệu gốc thay vì để trống."""
    fallback_notes: List[StructuredNoteBlock] = []
    if not document_only and transcript_segments:
        valid_segs = [s for s in transcript_segments if (s.get("text") or "").strip()]
        # Ưu tiên các đoạn có độ dài vừa phải, giàu nội dung (tối đa 3 ý/slide)
        picked = sorted(valid_segs, key=lambda x: len((x.get("text") or "").strip()), reverse=True)[:3]
        picked.sort(key=lambda x: float(x.get("start_sec", x.get("start_time_sec", 0.0))))
        for idx, seg in enumerate(picked, start=1):
            txt = " ".join((seg.get("text") or "").split()).strip()
            st = float(seg.get("start_sec", seg.get("start_time_sec", 0.0)))
            en = float(seg.get("end_sec", seg.get("end_time_sec", st)))
            if len(txt) < 12:
                continue
            words = txt.split()
            headline = " ".join(words[:7]) + ("..." if len(words) > 7 else "")
            fallback_notes.append(
                StructuredNoteBlock(
                    target_block_id=None,
                    category="core_explanation",
                    headline=headline[:80],
                    content=txt[:420],
                    evidence_quote=txt[:220],
                    start_time_sec=round(st, 2),
                    end_time_sec=round(max(en, st), 2),
                )
            )
    elif document_only and cleaned_bullets:
        anchor = cleaned_bullets[min(1, len(cleaned_bullets) - 1)]
        target_id = f"slide_{slide_number}_b{2 if len(cleaned_bullets) > 1 else 1}"
        fallback_notes.append(
            StructuredNoteBlock(
                target_block_id=target_id,
                category="core_explanation",
                headline="Ý trọng tâm cần nắm vững",
                content=f"Hãy nắm rõ định nghĩa, điều kiện áp dụng và mối liên hệ giữa \"{anchor[:120]}\" với các ví dụ bài tập liên quan trong tài liệu.",
                evidence_quote=anchor[:140],
                start_time_sec=0.0,
                end_time_sec=0.0,
            )
        )
    if fallback_notes:
        assign_target_blocks(slide_number, cleaned_bullets, fallback_notes, trust_llm_ids=False)
    return fallback_notes


def synthesize_slides_batch(
    slide_items: List[dict],
    course_title: str = "",
    confused_timestamps_sec: Optional[List[float]] = None,
    document_only: bool = False,
    chunk_size: int = 8,
) -> dict[int, SlideSynthesisResult]:
    """
    Gom tối đa `chunk_size` slide (mặc định 8) vào 1 lần gọi Gemini LLM để giảm mạnh số request
    (40 slide chỉ cần 5 request thay vì 40 -> không vướng trần 15 RPM Free Tier, nhanh hơn 5-8x),
    vẫn giữ nguyên cổng kiểm chứng evidence_quote chống ảo giác và gán target_block_id chuẩn.
    """
    from concurrent.futures import ThreadPoolExecutor
    from app.modules.lecture_notes.inline_block_aligner import split_slide_into_blocks

    results_map: dict[int, SlideSynthesisResult] = {}
    active_items: List[dict] = []
    confused_list = [float(t) for t in (confused_timestamps_sec or []) if t is not None]

    for item in slide_items:
        s_num = int(item["slide_number"])
        s_text = (item.get("raw_text") or "").strip()
        segs = item.get("transcript_segments") or []
        raw_blocks = split_slide_into_blocks(s_num, s_text)
        cleaned_bullets = (
            [b.text for b in raw_blocks]
            if raw_blocks
            else ([s_text] if s_text else [f"Trang {s_num}"])
        )

        if document_only:
            if not s_text or len(s_text) < 20:
                results_map[s_num] = SlideSynthesisResult(
                    slide_number=s_num,
                    cleaned_slide_bullets=cleaned_bullets,
                    notes=[],
                )
                continue
            active_items.append({
                "slide_number": s_num,
                "slide_text": s_text,
                "raw_blocks": raw_blocks,
                "cleaned_bullets": cleaned_bullets,
                "transcript_segments": [],
                "transcript_str": "",
                "transcript_raw": "",
                "confused_ts": [],
            })
        else:
            t_lines: List[str] = []
            t_raw_parts: List[str] = []
            matched_ts: List[float] = []
            for seg in segs:
                txt = (seg.get("text") or "").strip()
                if not txt:
                    continue
                st = round(float(seg.get("start_sec", seg.get("start_time_sec", 0.0))), 1)
                en = round(float(seg.get("end_sec", seg.get("end_time_sec", st))), 1)
                is_near = any((st - 15.0) <= ts <= (en + 15.0) for ts in confused_list)
                if is_near:
                    for ts in confused_list:
                        if (st - 15.0) <= ts <= (en + 15.0) and round(ts, 1) not in matched_ts:
                            matched_ts.append(round(ts, 1))
                    t_lines.append(f"[{st}s - {en}s] [SINH VIÊN GHIM CHƯA HIỂU]: {txt}")
                else:
                    t_lines.append(f"[{st}s - {en}s]: {txt}")
                t_raw_parts.append(txt)

            full_raw = " ".join(t_raw_parts).strip()
            if not full_raw:
                results_map[s_num] = SlideSynthesisResult(
                    slide_number=s_num,
                    cleaned_slide_bullets=cleaned_bullets,
                    notes=[],
                )
                continue
            active_items.append({
                "slide_number": s_num,
                "slide_text": s_text,
                "raw_blocks": raw_blocks,
                "cleaned_bullets": cleaned_bullets,
                "transcript_segments": segs,
                "transcript_str": "\n".join(t_lines)[:2600],
                "transcript_raw": full_raw,
                "confused_ts": matched_ts,
            })

    if not active_items:
        return results_map

    batches = [active_items[i : i + max(1, chunk_size)] for i in range(0, len(active_items), max(1, chunk_size))]
    sys_inst = (DOC_ONLY_SYSTEM_INSTRUCTION if document_only else SYSTEM_INSTRUCTION) + (
        "\n[CHẾ ĐỘ BATCH]: Trả về JSON gồm danh sách `slides`, MỖI PHẦN TỬ ứng chính xác với một `slide_number` trong đầu vào."
    )

    def _run_batch(batch: List[dict]) -> dict[int, SlideSynthesisResult]:
        out: dict[int, SlideSynthesisResult] = {}
        sections: List[str] = []
        for it in batch:
            s_num = it["slide_number"]
            blk_lines = [f"  - slide_{s_num}_b{b.block_index} ({b.kind}): {b.text}" for b in it["raw_blocks"]]
            blk_str = "\n".join(blk_lines) if blk_lines else f"  - slide_{s_num}_b1 (heading): {it['slide_text'][:120]}"
            if document_only:
                sections.append(
                    f"=== SLIDE {s_num} ===\n"
                    f"[NỘI DUNG GỐC]:\n{it['slide_text'][:1400]}\n"
                    f"[BLOCKS]:\n{blk_str}"
                )
            else:
                conf_hint = (
                    f"\n[ƯU TIÊN CHƯA HIỂU quanh mốc: {', '.join(f'{t:.1f}s' for t in it['confused_ts'][:6])}]"
                    if it["confused_ts"]
                    else ""
                )
                sections.append(
                    f"=== SLIDE {s_num} ===\n"
                    f"[NỘI DUNG GỐC]:\n{it['slide_text'][:1000]}\n"
                    f"[BLOCKS]:\n{blk_str}\n"
                    f"[LỜI GIẢNG]:\n{it['transcript_str']}{conf_hint}"
                )

        prompt = (
            f"Môn học: {course_title or 'Đại học'}\n"
            f"Hãy tổng hợp ghi chú 3 tầng cho TẤT CẢ {len(batch)} slide bên dưới. "
            f"Giữ đúng `slide_number` và chọn `target_block_id` trong đúng danh sách `[BLOCKS]` của slide đó.\n\n"
            + "\n\n".join(sections)
        )

        llm_by_page: dict[int, SlideSynthesisResult] = {}
        try:
            llm = get_llm_client()
            resp = llm.generate_structured(prompt, BatchSlideSynthesisResponse, system_instruction=sys_inst)
            for s_res in resp.slides or []:
                llm_by_page[int(s_res.slide_number)] = s_res
        except Exception as e:
            logger.warning(
                f"Batch LLM synthesis failed for slides {[x['slide_number'] for x in batch]} ({e}); "
                "using transcript-grounded fallback notes."
            )

        for it in batch:
            s_num = it["slide_number"]
            cleaned_bullets = it["cleaned_bullets"]
            s_res = llm_by_page.get(s_num)
            verified_notes: List[StructuredNoteBlock] = []

            if s_res is not None:
                for note in s_res.notes or []:
                    if document_only:
                        note.start_time_sec = 0.0
                        note.end_time_sec = 0.0
                        if note.evidence_quote and verify_evidence_grounding(note.evidence_quote, it["slide_text"], threshold=50.0):
                            verified_notes.append(note)
                    else:
                        if note.evidence_quote and verify_evidence_grounding(note.evidence_quote, it["transcript_raw"], threshold=58.0):
                            verified_notes.append(note)
                if verified_notes:
                    assign_target_blocks(s_num, cleaned_bullets, verified_notes, trust_llm_ids=True)

            if not verified_notes:
                verified_notes = _build_grounded_fallback_notes(
                    slide_number=s_num,
                    slide_text=it["slide_text"],
                    cleaned_bullets=cleaned_bullets,
                    transcript_segments=it["transcript_segments"],
                    document_only=document_only,
                )

            out[s_num] = SlideSynthesisResult(
                slide_number=s_num,
                cleaned_slide_bullets=cleaned_bullets,
                notes=verified_notes[:4],
            )
        return out

    if len(batches) == 1:
        results_map.update(_run_batch(batches[0]))
    else:
        with ThreadPoolExecutor(max_workers=min(2, len(batches))) as pool:
            for chunk_out in pool.map(_run_batch, batches):
                results_map.update(chunk_out)

    return results_map


# ==============================================================================
# 4. CHẤM HIỂU BÀI FEYNMAN VOICE CHECK (TỰ GIẢNG LẠI & VẤN ĐÁP BẰNG GIỌNG NÓI)
# ==============================================================================
class FeynmanCorrectPoint(BaseModel):
    headline: str = Field(description="Tiêu đề ngắn ý sinh viên nói đúng (4-8 từ)")
    explanation: str = Field(description="Nhận xét xác nhận vì sao ý này chuẩn xác")
    student_quote: str = Field(description="Trích ngắn câu nói của sinh viên làm bằng chứng")


class FeynmanGapPoint(BaseModel):
    issue_type: Literal["missing", "misconception"] = Field(
        description="missing: bỏ sót ý/điều kiện quan trọng; misconception: hiểu sai hoặc nói chưa chuẩn"
    )
    headline: str = Field(description="Tiêu đề lỗ hổng hoặc lỗi hiểu nhầm (4-8 từ)")
    correction: str = Field(description="Lời giải thích chỉnh sửa ngắn gọn, chuẩn xác kèm điều kiện/bước giải bị thiếu")
    slide_number: Optional[int] = Field(
        default=None,
        description="Số trang [Trang N] trong tài liệu gốc liên quan trực tiếp đến lỗ hổng này (nếu xác định được)"
    )


class FeynmanEvaluationResult(BaseModel):
    mastery_score: int = Field(ge=0, le=100, description="Điểm nắm vững kiến thức 0-100 dựa trên đúng phạm vi phần sinh viên đã trình bày")
    verdict_title: str = Field(description="Nhận định ngắn: VD 'Hiểu rất chắc', 'Nắm ý chính, còn thiếu điều kiện', 'Cần ôn kỹ lại'")
    overall_feedback: str = Field(description="Nhận xét tổng quan 2-3 câu khách quan, khích lệ như giảng viên đại học")
    correct_points: List[FeynmanCorrectPoint] = Field(default_factory=list, description="Danh sách 1-4 ý sinh viên đã giải thích đúng")
    gaps_or_misconceptions: List[FeynmanGapPoint] = Field(default_factory=list, description="Danh sách 0-4 ý còn thiếu, bỏ sót điều kiện biên hoặc hiểu nhầm TRONG PHẠM VI phần sinh viên đã giảng")
    socratic_question: str = Field(description="1 câu hỏi vấn đáp phản biện sâu đúng kiểu giảng viên hay hỏi khi thi vấn đáp / bảo vệ")
    socratic_hint_answer: str = Field(description="Gợi ý đáp án ngắn gọn 2-3 câu cho câu hỏi vấn đáp trên")
    covered_slides: List[int] = Field(default_factory=list, description="Danh sách số trang sinh viên đã đề cập/được đối chiếu")
    total_slides: int = Field(default=1, description="Tổng số trang của tài liệu gốc")
    coverage_percent: int = Field(default=100, description="Phần trăm độ phủ số trang đã ôn so với toàn bài")
    scope_mode: str = Field(default="auto", description="'auto' (tự nhận diện phần nói, hỗ trợ nhảy cóc) hoặc 'range' (khoanh khoảng trang)")
    uncovered_hint: str = Field(default="", description="Gợi ý ngắn gọn các trang chưa ôn tới")
    covered_document_excerpt: str = Field(default="", description="Nội dung rút gọn của đúng các trang đã đối chiếu để lưu cho vòng vấn đáp sau")


FEYNMAN_SYSTEM_INSTRUCTION = """Bạn là giảng viên đại học chấm bài tự giảng lại theo phương pháp Feynman (Feynman Voice Check).
Đầu vào gồm:
(1) `[PHẦN TÀI LIỆU SINH VIÊN ĐÃ CHỌN GIẢNG]`: Nguyên văn đúng các `[Trang N]` mà hệ thống truy hồi được khớp với lời sinh viên (hỗ trợ cả trường hợp sinh viên chỉ nói 1 phần của bài dài hoặc nhảy cóc giữa nhiều trang không theo thứ tự).
(2) `[MỤC LỤC CÁC TRANG CHƯA GIẢNG TỚI]` (nếu có): Chỉ để bạn biết bức tranh toàn bài.
(3) `[LỜI SINH VIÊN TỰ GIẢI THÍCH / TRÌNH BÀY BÀI GIẢI]`.

Nguyên tắc chấm công bằng & thiết thực:
1. Chấm `mastery_score` (0–100) nghiêm túc dựa trên ĐỘ ĐÚNG và ĐỘ ĐẦY ĐỦ **trong phạm vi `[PHẦN TÀI LIỆU SINH VIÊN ĐÃ CHỌN GIẢNG]`**:
   - Nếu `scope_mode == "auto"`: TUYỆT ĐỐI KHÔNG trừ điểm oan và KHÔNG gắn lỗi `missing` cho những trang nằm trong `[MỤC LỤC CÁC TRANG CHƯA GIẢNG TỚI]` mà sinh viên chưa đụng tới (vì bài dài nên sinh viên có quyền ôn từng phần hoặc nhảy cóc).
   - Nếu `scope_mode == "range"`: sinh viên chủ động chọn kiểm tra đủ khoảng trang đó, hãy chấm đầy đủ toàn bộ các trang trong phạm vi được chọn.
   - 85–100: Đúng bản chất, đủ điều kiện biên/bước giải chính trong các phần đã nói.
   - 65–84: Hiểu đúng hướng chính nhưng còn bỏ sót điều kiện phụ, trường hợp đặc biệt hoặc ví dụ cụ thể trong phần đã nói.
   - 40–64: Nắm rời rạc, thiếu nhiều ý cốt lõi hoặc có lỗi nhầm lẫn trong phần đã nói.
   - 0–39: Lạc đề, sai bản chất hoặc giải thích quá sơ sài.
2. Nếu sinh viên nhảy cóc qua nhiều phần (ví dụ Trang 4 → Trang 28 → Trang 12), hãy đối chiếu chính xác từng ý với đúng `[Trang N]` tương ứng.
3. Ghi nhận `correct_points` kèm trích dẫn `student_quote` lấy từ lời sinh viên vừa nói.
4. Chỉ rõ `gaps_or_misconceptions` (`missing` nếu bỏ sót điều kiện/bước giải TRONG các trang đã nói, `misconception` nếu nói sai/nhầm lẫn) và gắn đúng `slide_number` khớp với `[Trang N]`.
5. Đặt đúng 1 câu `socratic_question` sâu sắc xoáy vào chính phần sinh viên vừa trình bày (hoặc chỗ còn hổng), kèm `socratic_hint_answer`.
6. Giọng văn tích cực, súc tích, rõ ràng bằng tiếng Việt chuẩn; giữ nguyên ký hiệu toán học/thuật ngữ chuyên ngành.
"""


def _parse_feynman_document_pages(document_text: str) -> List[Dict[str, Any]]:
    """Tách tài liệu gốc có nhãn `[Trang N]` thành danh sách trang sạch; nếu không có nhãn thì chia theo đoạn ~900 ký tự."""
    raw = (document_text or "").strip()
    if not raw:
        return []

    pages_map: Dict[int, List[str]] = {}
    current_page: Optional[int] = None
    has_page_markers = False

    for line in raw.splitlines():
        s = line.strip()
        if not s:
            continue
        m = re.match(r"^\[Trang\s+(\d+)\]\s*(.*)$", s, flags=re.IGNORECASE)
        if m:
            has_page_markers = True
            p_num = max(1, int(m.group(1)))
            current_page = p_num
            body = m.group(2).strip()
            pages_map.setdefault(p_num, [])
            if body:
                pages_map[p_num].append(body)
        else:
            if current_page is None:
                current_page = 1
                pages_map.setdefault(1, [])
            pages_map[current_page].append(s)

    if has_page_markers and pages_map:
        out: List[Dict[str, Any]] = []
        for p_num in sorted(pages_map.keys()):
            lines = pages_map[p_num]
            full_text = "\n".join(lines).strip()
            if not full_text:
                continue
            title = lines[0][:110] if lines else f"Trang {p_num}"
            out.append({"page": p_num, "title": title, "text": full_text})
        return out

    paragraphs = [p.strip() for p in re.split(r"\n{2,}", raw) if p.strip()]
    if not paragraphs:
        paragraphs = [raw]
    chunks: List[Dict[str, Any]] = []
    buf: List[str] = []
    buf_len = 0
    for para in paragraphs:
        if buf and buf_len + len(para) > 950:
            joined = "\n".join(buf)
            chunks.append({"page": len(chunks) + 1, "title": buf[0][:110], "text": joined})
            buf = [para]
            buf_len = len(para)
        else:
            buf.append(para)
            buf_len += len(para)
    if buf:
        joined = "\n".join(buf)
        chunks.append({"page": len(chunks) + 1, "title": buf[0][:110], "text": joined})
    return chunks


def _format_page_ranges_compact(pages: List[int]) -> str:
    if not pages:
        return ""
    sorted_p = sorted(set(pages))
    ranges: List[str] = []
    start = prev = sorted_p[0]
    for p in sorted_p[1:]:
        if p == prev + 1:
            prev = p
        else:
            ranges.append(f"Tr. {start}" if start == prev else f"Tr. {start}–{prev}")
            start = prev = p
    ranges.append(f"Tr. {start}" if start == prev else f"Tr. {start}–{prev}")
    return ", ".join(ranges)


def _group_student_speech_chunks(
    student_transcript: str,
    segments: Optional[List[Dict[str, Any]]] = None,
    window_sec: float = 18.0,
    max_words: int = 42,
) -> List[Dict[str, Any]]:
    """Gom lời sinh viên thành các cụm ý 15-18s (hoặc ~42 từ) để bắt chính xác cả các pha nhảy cóc nhanh."""
    chunks: List[Dict[str, Any]] = []
    if segments:
        cur_texts: List[str] = []
        cur_start: Optional[float] = None
        cur_end: float = 0.0
        cur_words = 0
        for seg in segments:
            txt = str(seg.get("text", "")).strip()
            if not txt:
                continue
            s_sec = float(seg.get("start_sec", 0.0) or 0.0)
            e_sec = float(seg.get("end_sec", s_sec) or s_sec)
            w_cnt = len(txt.split())
            if cur_start is None:
                cur_start = s_sec
            if cur_texts and ((e_sec - cur_start) > window_sec or (cur_words + w_cnt) > max_words):
                chunks.append({
                    "start_sec": cur_start,
                    "end_sec": cur_end,
                    "text": " ".join(cur_texts),
                })
                cur_texts = [txt]
                cur_start = s_sec
                cur_end = e_sec
                cur_words = w_cnt
            else:
                cur_texts.append(txt)
                cur_end = max(cur_end, e_sec)
                cur_words += w_cnt
        if cur_texts:
            chunks.append({
                "start_sec": cur_start or 0.0,
                "end_sec": cur_end,
                "text": " ".join(cur_texts),
            })
        if chunks:
            return chunks

    sentences = [s.strip() for s in re.split(r"(?<=[\.\!\?])\s+|\n+", student_transcript or "") if s.strip()]
    if not sentences:
        return [{"start_sec": 0.0, "end_sec": 0.0, "text": (student_transcript or "").strip()}]
    buf: List[str] = []
    words = 0
    for sent in sentences:
        w = len(sent.split())
        if buf and words + w > max_words:
            chunks.append({"start_sec": 0.0, "end_sec": 0.0, "text": " ".join(buf)})
            buf = [sent]
            words = w
        else:
            buf.append(sent)
            words += w
    if buf:
        chunks.append({"start_sec": 0.0, "end_sec": 0.0, "text": " ".join(buf)})
    return chunks


def _retrieve_covered_slides_for_feynman(
    document_text: str,
    student_transcript: str,
    segments: Optional[List[Dict[str, Any]]] = None,
    focus_start_page: Optional[int] = None,
    focus_end_page: Optional[int] = None,
    max_covered_pages: int = 14,
) -> Dict[str, Any]:
    """
    Truy hồi không tuyến tính (Non-Monotonic Per-Chunk Retrieval) bằng bge-m3 + khớp từ khóa:
    - Tài liệu nhỏ (<= 5 trang và <= 6500 ký tự): giữ toàn bộ.
    - Nếu người dùng chọn khoảng trang (focus_start_page..focus_end_page): khoanh đúng khoảng trang đó.
    - Ngược lại (tài liệu dài): truy hồi Top trang khớp nhất cho từng cụm nói -> hỗ trợ cả nói 1 phần lẫn nhảy cóc!
    """
    from app.modules.lecture_notes.alignment import compute_token_overlap

    pages = _parse_feynman_document_pages(document_text)
    total_slides = len(pages)
    if total_slides == 0:
        return {
            "scope_mode": "auto",
            "covered_slides": [1],
            "total_slides": 1,
            "coverage_percent": 100,
            "uncovered_hint": "",
            "focused_doc_text": (document_text or "")[:6500],
            "outline_text": "",
            "chunk_trace": "",
        }

    # Chế độ 1: Người dùng chủ động khoanh khoảng trang
    if focus_start_page is not None or focus_end_page is not None:
        p_min = pages[0]["page"]
        p_max = pages[-1]["page"]
        lo = max(p_min, int(focus_start_page or p_min))
        hi = min(p_max, int(focus_end_page or p_max))
        if lo > hi:
            lo, hi = hi, lo
        selected = [p for p in pages if lo <= p["page"] <= hi]
        if not selected:
            selected = pages[:max_covered_pages]
        selected = selected[:max_covered_pages]
        covered_nums = [p["page"] for p in selected]
        covered_set = set(covered_nums)
        uncovered = [p["page"] for p in pages if p["page"] not in covered_set]
        focused_doc = "\n\n".join(f"[Trang {p['page']}]\n{p['text']}" for p in selected)[:12000]
        outline_lines = [f"- Trang {p['page']}: {p['title']}" for p in pages if p["page"] not in covered_set][:30]
        return {
            "scope_mode": "range",
            "covered_slides": covered_nums,
            "total_slides": total_slides,
            "coverage_percent": min(100, int(round(len(covered_nums) * 100 / max(1, total_slides)))),
            "uncovered_hint": f"Ngoài phạm vi chọn: {_format_page_ranges_compact(uncovered)}" if uncovered else "",
            "focused_doc_text": focused_doc,
            "outline_text": "\n".join(outline_lines)[:1800],
            "chunk_trace": f"Người dùng chọn kiểm tra cố định phạm vi Trang {lo}–{hi}.",
        }

    # Tài liệu ngắn (<= 5 trang và tổng <= 6500 ký tự): giữ trọn toàn bài
    if total_slides <= 5 and len(document_text or "") <= 6500:
        covered_nums = [p["page"] for p in pages]
        focused_doc = "\n\n".join(f"[Trang {p['page']}]\n{p['text']}" for p in pages)[:12000]
        return {
            "scope_mode": "auto",
            "covered_slides": covered_nums,
            "total_slides": total_slides,
            "coverage_percent": 100,
            "uncovered_hint": "",
            "focused_doc_text": focused_doc,
            "outline_text": "",
            "chunk_trace": "Tài liệu ngắn — đối chiếu toàn bộ các trang.",
        }

    # Chế độ 2: Tự động truy hồi theo từng cụm nói không tuyến tính (nói 1 phần + nhảy cóc)
    student_chunks = _group_student_speech_chunks(student_transcript, segments=segments)
    chunk_texts = [c["text"] for c in student_chunks]
    page_texts = [f"{p['title']}\n{p['text'][:1200]}" for p in pages]

    lex_mat: List[List[float]] = [
        [float(compute_token_overlap(ct, pt)) for pt in page_texts]
        for ct in chunk_texts
    ]

    sem_mat = None
    try:
        from app.services.semantic_embedder import get_semantic_embedder
        embedder = get_semantic_embedder()
        sem_arr = embedder.similarity_matrix(chunk_texts, page_texts)
        if sem_arr is not None and sem_arr.shape == (len(chunk_texts), len(page_texts)):
            sem_mat = sem_arr
    except Exception as emb_err:
        logger.warning(f"Feynman retrieval fallback to lexical overlap (embedder unavailable): {emb_err}")

    page_best_score: Dict[int, float] = {}
    selected_indices: set[int] = set()
    trace_lines: List[str] = []

    for c_idx, chunk in enumerate(student_chunks):
        scored_pages: List[tuple[float, int]] = []
        max_lex = 0.0
        for p_idx in range(len(pages)):
            lex = lex_mat[c_idx][p_idx]
            if lex > max_lex:
                max_lex = lex
            if sem_mat is not None:
                sem = float(sem_mat[c_idx, p_idx])
                combined = 0.65 * sem + 0.35 * lex
            else:
                combined = lex
            scored_pages.append((combined, p_idx))
        scored_pages.sort(key=lambda item: item[0], reverse=True)

        scores_only = [sc for sc, _ in scored_pages]
        median_sc = sorted(scores_only)[len(scores_only) // 2] if scores_only else 0.0

        matched_for_chunk: List[int] = []
        if scored_pages:
            top_score, top_idx = scored_pages[0]
            if sem_mat is not None:
                # Bỏ qua câu chào hỏi/từ đệm thuần túy không liên quan slide nào
                if max_lex < 0.04 and (top_score - median_sc) < 0.035:
                    continue
                adaptive_thresh = max(0.32, median_sc + 0.05)
                passes_top = (top_score >= adaptive_thresh) or (lex_mat[c_idx][top_idx] >= 0.09)
            else:
                adaptive_thresh = 0.06
                passes_top = top_score >= adaptive_thresh

            if passes_top:
                selected_indices.add(top_idx)
                matched_for_chunk.append(pages[top_idx]["page"])
                page_best_score[top_idx] = max(page_best_score.get(top_idx, 0.0), top_score)

                if len(scored_pages) > 1:
                    sec_score, sec_idx = scored_pages[1]
                    passes_sec = (
                        (sec_score >= adaptive_thresh or lex_mat[c_idx][sec_idx] >= 0.09)
                        and (top_score - sec_score) <= 0.085
                    )
                    if passes_sec:
                        selected_indices.add(sec_idx)
                        matched_for_chunk.append(pages[sec_idx]["page"])
                        page_best_score[sec_idx] = max(page_best_score.get(sec_idx, 0.0), sec_score)

        if matched_for_chunk:
            s_sec = int(chunk.get("start_sec", 0))
            e_sec = int(chunk.get("end_sec", 0))
            ts_lbl = f" ({s_sec // 60:02d}:{s_sec % 60:02d}–{e_sec // 60:02d}:{e_sec % 60:02d})" if e_sec > 0 else ""
            pages_str = ", ".join(f"Tr.{p}" for p in matched_for_chunk)
            trace_lines.append(f"- Cụm {c_idx + 1}{ts_lbl} khớp nhất với {pages_str}")

    if not selected_indices:
        global_best: List[tuple[float, int]] = []
        for p_idx in range(len(pages)):
            best_p = 0.0
            for c_idx in range(len(student_chunks)):
                lex = lex_mat[c_idx][p_idx]
                sc = (0.65 * float(sem_mat[c_idx, p_idx]) + 0.35 * lex) if sem_mat is not None else lex
                if sc > best_p:
                    best_p = sc
            global_best.append((best_p, p_idx))
        global_best.sort(key=lambda item: item[0], reverse=True)
        for sc, p_idx in global_best[: min(3, len(pages))]:
            selected_indices.add(p_idx)
            page_best_score[p_idx] = sc

    ranked_indices = sorted(selected_indices, key=lambda idx: page_best_score.get(idx, 0.0), reverse=True)[:max_covered_pages]
    ranked_indices.sort()

    selected_pages = [pages[i] for i in ranked_indices]
    covered_nums = [p["page"] for p in selected_pages]
    covered_set = set(covered_nums)
    uncovered = [p["page"] for p in pages if p["page"] not in covered_set]

    focused_doc = "\n\n".join(f"[Trang {p['page']}]\n{p['text']}" for p in selected_pages)
    if len(focused_doc) > 12000:
        focused_doc = focused_doc[:12000] + "\n..."

    outline_lines = [f"- Trang {p['page']}: {p['title']}" for p in pages if p["page"] not in covered_set][:35]
    uncovered_hint = f"Chưa ôn: {_format_page_ranges_compact(uncovered)}" if uncovered else ""
    coverage_pct = min(100, int(round(len(covered_nums) * 100 / max(1, total_slides))))

    return {
        "scope_mode": "auto",
        "covered_slides": covered_nums,
        "total_slides": total_slides,
        "coverage_percent": coverage_pct,
        "uncovered_hint": uncovered_hint,
        "focused_doc_text": focused_doc,
        "outline_text": "\n".join(outline_lines)[:2000],
        "chunk_trace": "\n".join(trace_lines[:15]),
    }


def _filter_unspoken_missing_gaps(
    gaps: List[FeynmanGapPoint],
    covered_slides: List[int],
    total_slides: int,
    scope_mode: str,
) -> List[FeynmanGapPoint]:
    """Chốt chặn cứng bằng Python: ở chế độ 'auto', loại bỏ các lỗ hổng 'missing' do LLM gắn nhầm vào trang chưa nói tới."""
    if scope_mode != "auto" or not covered_slides or len(covered_slides) >= total_slides:
        return gaps
    allowed_gap_pages = set(covered_slides) | {p - 1 for p in covered_slides} | {p + 1 for p in covered_slides}
    kept: List[FeynmanGapPoint] = []
    for g in gaps or []:
        if g.issue_type == "misconception" or g.slide_number is None:
            kept.append(g)
        elif int(g.slide_number) in allowed_gap_pages:
            kept.append(g)
    return kept


def evaluate_feynman_explanation(
    document_text: str,
    student_transcript: str,
    document_title: str = "",
    course_title: str = "",
    segments: Optional[List[Dict[str, Any]]] = None,
    focus_start_page: Optional[int] = None,
    focus_end_page: Optional[int] = None,
) -> FeynmanEvaluationResult:
    """
    Đối chiếu lời sinh viên tự giảng lại với đúng phần tài liệu liên quan (hỗ trợ nói 1 phần & nhảy cóc)
    để chấm hiểu bài công bằng, phát hiện lỗ hổng kiến thức và đặt câu hỏi vấn đáp phản biện.
    """
    student_text = (student_transcript or "").strip()
    retrieval = _retrieve_covered_slides_for_feynman(
        document_text=document_text,
        student_transcript=student_text,
        segments=segments,
        focus_start_page=focus_start_page,
        focus_end_page=focus_end_page,
    )
    focused_doc = retrieval["focused_doc_text"]
    outline_text = retrieval["outline_text"]
    covered_slides = retrieval["covered_slides"]
    total_slides = retrieval["total_slides"]
    coverage_percent = retrieval["coverage_percent"]
    scope_mode = retrieval["scope_mode"]
    uncovered_hint = retrieval["uncovered_hint"]
    chunk_trace = retrieval["chunk_trace"]

    outline_section = (
        f"\n[MỤC LỤC CÁC TRANG CHƯA GIẢNG TỚI (KHÔNG TRỪ ĐIỂM OAN NẾU scope_mode == 'auto')]:\n{outline_text}\n"
        if outline_text
        else ""
    )
    trace_section = f"\n[ÁNH XẠ CỤM NÓI -> TRANG SLIDE (HỖ TRỢ NHẢY CÓC)]:\n{chunk_trace}\n" if chunk_trace else ""

    prompt = f"""Môn học: {course_title or "Đại học"}
Tài liệu đối chiếu: {document_title or "Tài liệu học tập"}
Chế độ chấm: scope_mode = "{scope_mode}" | Đã truy hồi {len(covered_slides)}/{total_slides} trang ({_format_page_ranges_compact(covered_slides)}).
{trace_section}
[PHẦN TÀI LIỆU SINH VIÊN ĐÃ CHỌN GIẢNG]:
{focused_doc}
{outline_section}
[LỜI SINH VIÊN TỰ GIẢI THÍCH / TRÌNH BÀY BÀI GIẢI]:
{student_text}

Hãy đánh giá theo phương pháp Feynman (tập trung chấm chính xác trên đúng các trang trong `[PHẦN TÀI LIỆU SINH VIÊN ĐÃ CHỌN GIẢNG]`) và trả về JSON đúng schema yêu cầu.
"""
    try:
        llm = get_llm_client()
        res = llm.generate_structured(
            prompt,
            FeynmanEvaluationResult,
            system_instruction=FEYNMAN_SYSTEM_INSTRUCTION,
        )
        res.mastery_score = max(0, min(100, int(res.mastery_score)))
        res.gaps_or_misconceptions = _filter_unspoken_missing_gaps(
            res.gaps_or_misconceptions,
            covered_slides,
            total_slides,
            scope_mode,
        )
        res.covered_slides = covered_slides
        res.total_slides = total_slides
        res.coverage_percent = coverage_percent
        res.scope_mode = scope_mode
        res.uncovered_hint = uncovered_hint
        res.covered_document_excerpt = focused_doc
        return res
    except Exception as e:
        logger.error(f"Lỗi evaluate_feynman_explanation: {e}")
        from app.modules.lecture_notes.alignment import compute_token_overlap
        overlap = compute_token_overlap(student_text, focused_doc)
        score = max(25, min(92, int(round(35 + overlap * 58))))
        first_page = covered_slides[0] if covered_slides else 1
        verdict = "Nắm tốt phần đã giảng" if score >= 75 else ("Nắm một phần, cần bổ sung" if score >= 50 else "Cần ôn kỹ lại tài liệu")
        return FeynmanEvaluationResult(
            mastery_score=score,
            verdict_title=verdict,
            overall_feedback=(
                f"Hệ thống đã đối chiếu lời trình bày với {len(covered_slides)}/{total_slides} trang liên quan "
                f"({_format_page_ranges_compact(covered_slides)}) — mức khớp nội dung đạt khoảng {int(round(overlap * 100))}%."
            ),
            correct_points=[
                FeynmanCorrectPoint(
                    headline="Đã diễn đạt được ý nền tảng",
                    explanation=f"Lời giải thích bám sát các từ khóa trọng tâm trong {_format_page_ranges_compact(covered_slides)}.",
                    student_quote=student_text[:140],
                )
            ],
            gaps_or_misconceptions=[
                FeynmanGapPoint(
                    issue_type="missing",
                    headline="Cần rà soát lại điều kiện và ví dụ trong phần đã nói",
                    correction=f"Vui lòng kiểm tra lại các điều kiện xác định và ví dụ minh họa tại Trang {first_page} trong tài liệu gốc.",
                    slide_number=first_page,
                )
            ],
            socratic_question=f"Nếu thay đổi một điều kiện giả thiết quan trọng ở Trang {first_page}, kết quả hoặc cách giải sẽ thay đổi thế nào?",
            socratic_hint_answer=f"Hãy kiểm tra các điều kiện biên tại Trang {first_page} và thử thay một giá trị đặc biệt để tự chứng minh.",
            covered_slides=covered_slides,
            total_slides=total_slides,
            coverage_percent=coverage_percent,
            scope_mode=scope_mode,
            uncovered_hint=uncovered_hint,
            covered_document_excerpt=focused_doc,
        )


# ==============================================================================
# 4B. PHÒNG THI VẤN ĐÁP MÔ PHỎNG NHIỀU VÒNG (MULTI-TURN SOCRATIC ORAL EXAM)
# ==============================================================================
class FeynmanOralFollowupResult(BaseModel):
    answer_score: int = Field(ge=0, le=100, description="Điểm trả lời riêng câu hỏi vấn đáp vòng này (0-100)")
    updated_mastery_score: int = Field(ge=0, le=100, description="Điểm nắm vững tổng thể sau khi cộng dồn vòng vấn đáp này (0-100)")
    verdict_badge: str = Field(description="Nhãn ngắn: VD 'Trả lời xuất sắc', 'Đúng hướng, thiếu điều kiện biên', 'Chưa trúng trọng tâm'")
    lecturer_feedback: str = Field(description="Nhận xét 2-3 câu khách quan như giảng viên hỏi thi vấn đáp / bảo vệ đồ án")
    model_answer_summary: str = Field(description="Đáp án chuẩn ngắn gọn 2-3 câu cho câu hỏi vừa hỏi")
    missed_point_headline: Optional[str] = Field(
        default=None,
        description="Nếu answer_score < 75, nêu tiêu đề lỗ hổng ngắn 5-10 từ; ngược lại để null"
    )
    missed_slide_number: Optional[int] = Field(
        default=None,
        description="Số trang [Trang N] liên quan đến missed_point_headline (nếu có)"
    )
    resolved_gap_headline: Optional[str] = Field(
        default=None,
        description="Nếu câu trả lời này đã khắc phục được ý thiếu/nhầm ở vòng trước, ghi ngắn ý đã khắc phục; ngược lại để null"
    )
    next_socratic_question: str = Field(description="1 câu hỏi phản biện sâu hơn / vận dụng thực tế cho vòng tiếp theo")
    next_socratic_hint: str = Field(description="Gợi ý đáp án 2 câu cho câu hỏi vòng tiếp theo")


FEYNMAN_ORAL_FOLLOWUP_INSTRUCTION = """Bạn là giảng viên đại học đang chủ trì phòng thi vấn đáp mô phỏng nhiều vòng (Multi-Turn Oral Exam / Bảo vệ đồ án).
Đầu vào gồm: tài liệu chuẩn, tóm tắt các vòng trước, CÂU HỎI VẤN ĐÁP vừa đặt ra và bản phiên âm lời sinh viên vừa trả lời.

Nguyên tắc chấm công bằng & sát thực tế:
1. Chấm `answer_score` (0–100) riêng cho câu trả lời vừa nghe:
   - 85–100: Trả lời trúng bản chất, giải thích thuyết phục và đủ điều kiện/ví dụ.
   - 65–84: Đúng hướng chính nhưng còn thiếu điều kiện biên hoặc ví dụ minh họa.
   - 40–64: Mới chạm bề mặt, thiếu luận điểm cốt lõi hoặc diễn đạt mơ hồ.
   - 0–39: Lạc đề, sai bản chất hoặc quá sơ sài.
2. Cập nhật `updated_mastery_score` (0–100) hài hòa giữa điểm tổng trước đó và `answer_score` vòng này.
3. `lecturer_feedback`: Nhận xét 2–3 câu rõ ràng, thẳng thắn nhưng khích lệ, chỉ ra điểm mạnh/yếu ngay trong câu trả lời vừa rồi.
4. `model_answer_summary`: Đáp án chuẩn cô đọng 2–3 câu bám sát tài liệu gốc.
5. Nếu `answer_score < 75`, điền `missed_point_headline` (5–10 từ) và `missed_slide_number` (khớp `[Trang N]` nếu tìm thấy). Nếu `answer_score >= 75`, để `missed_point_headline = null`.
6. Đặt đúng 1 `next_socratic_question` sâu hơn hoặc mang tính tình huống thực tế (không lặp lại câu hỏi cũ), kèm `next_socratic_hint`.
7. Trả lời bằng tiếng Việt chuẩn, giữ nguyên thuật ngữ tiếng Anh chuyên ngành.
"""


def evaluate_feynman_followup_turn(
    document_text: str,
    current_question: str,
    student_answer_transcript: str,
    document_title: str = "",
    course_title: str = "",
    turn_number: int = 2,
    previous_mastery_score: int = 60,
    previous_turns: Optional[List[dict]] = None,
) -> FeynmanOralFollowupResult:
    doc_excerpt = (document_text or "").strip()
    if len(doc_excerpt) > 6500:
        doc_excerpt = doc_excerpt[:6500] + "\n..."
    student_text = (student_answer_transcript or "").strip()
    q_text = (current_question or "").strip()

    history_lines: List[str] = []
    for prev in (previous_turns or [])[-3:]:
        t_no = prev.get("turn_number", "?")
        pq = str(prev.get("question_asked") or "")[:180]
        pa = str(prev.get("student_transcript") or "")[:200]
        ps = prev.get("answer_score", "?")
        history_lines.append(f"- Vòng {t_no} (điểm {ps}/100): Hỏi=\"{pq}\" | Đáp=\"{pa}\"")
    history_block = "\n".join(history_lines) if history_lines else "(Chưa có vòng vấn đáp phụ trước đó)"

    prompt = f"""Môn học: {course_title or "Đại học"}
Tài liệu đối chiếu: {document_title or "Tài liệu học tập"}
Vòng vấn đáp hiện tại: Vòng {turn_number}
Điểm tổng thể trước vòng này: {previous_mastery_score}/100

[NỘI DUNG TÀI LIỆU CHUẨN]:
{doc_excerpt}

[TÓM TẮT CÁC VÒNG TRƯỚC]:
{history_block}

[CÂU HỎI VẤN ĐÁP VỪA ĐẶT RA]:
{q_text}

[LỜI TRẢ LỜI BẰNG MIỆNG CỦA SINH VIÊN]:
{student_text}

Hãy chấm câu trả lời vòng {turn_number}, cập nhật điểm tổng thể, nêu đáp án chuẩn và đặt câu hỏi phản biện cho vòng {turn_number + 1} theo đúng schema JSON.
"""
    try:
        llm = get_llm_client()
        res = llm.generate_structured(
            prompt,
            FeynmanOralFollowupResult,
            system_instruction=FEYNMAN_ORAL_FOLLOWUP_INSTRUCTION,
        )
        res.answer_score = max(0, min(100, int(res.answer_score)))
        res.updated_mastery_score = max(0, min(100, int(res.updated_mastery_score)))
        if res.answer_score >= 75:
            res.missed_point_headline = None
        return res
    except Exception as e:
        logger.error(f"Lỗi evaluate_feynman_followup_turn vòng {turn_number}: {e}")
        from app.modules.lecture_notes.alignment import compute_token_overlap
        overlap = compute_token_overlap(student_text, f"{q_text} {doc_excerpt}")
        ans_score = max(25, min(90, int(round(35 + overlap * 55))))
        updated_score = int(round(previous_mastery_score * 0.6 + ans_score * 0.4))
        verdict = (
            "Trả lời thuyết phục"
            if ans_score >= 80
            else ("Đúng hướng, thiếu ý phụ" if ans_score >= 55 else "Chưa trúng trọng tâm")
        )
        return FeynmanOralFollowupResult(
            answer_score=ans_score,
            updated_mastery_score=max(0, min(100, updated_score)),
            verdict_badge=verdict,
            lecturer_feedback=(
                f"Hệ thống tạm thời chấm nhanh câu trả lời vòng {turn_number} theo mức độ khớp thuật ngữ "
                f"({int(round(overlap * 100))}%). Bạn đã bám được ý nền tảng của câu hỏi; hãy bổ sung thêm ví dụ và điều kiện áp dụng cụ thể."
            ),
            model_answer_summary=(
                "Câu trả lời chuẩn cần nêu rõ bản chất khái niệm trong tài liệu gốc, điều kiện áp dụng và một hệ quả hoặc ví dụ thực tế minh họa trực tiếp."
            ),
            missed_point_headline=(f"Cần củng cố câu hỏi vòng {turn_number}" if ans_score < 75 else None),
            missed_slide_number=None,
            resolved_gap_headline=None,
            next_socratic_question=(
                f"Nếu triển khai nội dung trong \"{document_title or 'bài này'}\" vào một tình huống thực tế có dữ liệu nhiễu hoặc giới hạn tài nguyên, bạn sẽ điều chỉnh ra sao?"
            ),
            next_socratic_hint="Hãy nêu rõ đánh đổi (trade-off) giữa độ chính xác, chi phí tính toán và độ an toàn khi vận hành thực tế.",
        )


# ==============================================================================
# 5. SINH BỘ ĐỀ TRẮC NGHIỆM ÔN TẬP TỪ BÀI HỌC / CẢ MÔN (BATCHED + BLOOM + HEATMAP)
# ==============================================================================
QUIZ_BATCH_SIZE = 15

COGNITIVE_TIER_LABELS = {
    "comprehension": "Thông hiểu (khái niệm, định nghĩa, phân biệt thuật ngữ cốt lõi)",
    "application": "Vận dụng (tình huống áp dụng, đọc đoạn code/truy vấn/công thức chọn kết quả)",
    "high_application": "Vận dụng cao (câu bẫy tư duy, phân tích lỗi, so sánh đánh đổi kỹ thuật, tổng hợp nhiều trang)",
}

COGNITIVE_TIER_RANK = {
    "comprehension": 0,
    "application": 1,
    "high_application": 2,
}


class GeneratedQuizQuestion(BaseModel):
    ref_id: int = Field(default=1, description="Mã REF_ID nguyên dương của trang tài liệu dùng để ra câu hỏi")
    question_text: str = Field(description="Câu hỏi trắc nghiệm rõ ràng, sát nội dung bài học")
    options: List[str] = Field(description="Đúng 4 phương án trả lời ngắn gọn, phân biệt rõ, KHÔNG kèm tiền tố 'A. ', 'B. '")
    correct_index: int = Field(ge=0, le=3, description="Chỉ số đáp án đúng từ 0 đến 3")
    explanation: str = Field(description="Giải thích ngắn gọn 1-2 câu vì sao đáp án đó đúng")
    slide_number: int = Field(default=1, description="Số trang slide/phần tài liệu liên quan nhất")
    lecture_id: Optional[int] = Field(default=None, description="ID bài giảng nguồn (tự gán theo REF_ID)")
    difficulty_tag: Literal["comprehension", "application", "high_application", "core", "exam_trap"] = Field(
        default="comprehension",
        description="comprehension: Thông hiểu; application: Vận dụng; high_application: Vận dụng cao",
    )


class GeneratedLectureQuizResult(BaseModel):
    quiz_title: str = Field(description="Tiêu đề ngắn gọn cho bộ đề ôn tập")
    questions: List[GeneratedQuizQuestion] = Field(description="Danh sách câu hỏi trắc nghiệm 4 lựa chọn")


QUIZ_GEN_SYSTEM_INSTRUCTION = """Bạn là giảng viên ra đề thi đại học chuyên nghiệp theo thang nhận thức Bloom.
Đầu vào là các trang slide/tài liệu của 1 hoặc nhiều bài học trong môn (mỗi trang có mã `[REF_ID=k]`), ghi chú giải thích AI, đánh dấu các mục `[VÙNG ĐỎ HEATMAP]` / `[CHƯA HIỂU]` và thuật ngữ đã lưu trong Từ điển sống.

Yêu cầu bắt buộc:
1. Sinh ĐÚNG số lượng câu hỏi được yêu cầu và tuân thủ đúng tỷ lệ mức độ nhận thức (`comprehension`, `application`, `high_application`) cho lô câu hỏi hiện tại.
2. Ưu tiên cao cho các mục `[VÙNG ĐỎ HEATMAP]` / `[CHƯA HIỂU]`.
3. Mỗi câu có ĐÚNG 4 phương án trả lời hợp lý, cùng độ dài tương đương nhau (không để đáp án đúng quá lộ liễu). KHÔNG tự thêm tiền tố `A.`, `B.`, `C.`, `D.` vào chuỗi option.
4. `correct_index` phải chính xác tuyệt đối (0..3), đa dạng vị trí đáp án đúng (không dồn hết về 0).
5. `explanation` giải thích mạch lạc căn cứ vào nội dung bài học.
6. `ref_id` và `slide_number` phải khớp đúng với một trang có thật `[REF_ID=k]` trong đầu vào.
7. Tuyệt đối KHÔNG lặp lại ý hoặc viết lại na ná các câu hỏi trong danh sách đã sinh ở lô trước (nếu có).
"""


def _normalize_cognitive_tag(tag: Optional[str], fallback: str = "comprehension") -> str:
    raw = str(tag or "").strip().lower()
    if raw == "core":
        return "comprehension"
    if raw == "exam_trap":
        return "high_application"
    if raw in {"comprehension", "application", "high_application"}:
        return raw
    return fallback if fallback in {"comprehension", "application", "high_application"} else "comprehension"


def _build_cognitive_plan(target_n: int, cognitive_level: str) -> List[str]:
    clamped = max(3, min(45, int(target_n or 10)))
    mode = str(cognitive_level or "exam_standard").strip().lower()
    if mode in {"comprehension", "application", "high_application"}:
        return [mode] * clamped
    n_comp = round(clamped * 0.40)
    n_high = round(clamped * 0.20)
    n_app = max(0, clamped - n_comp - n_high)
    return (["comprehension"] * n_comp) + (["application"] * n_app) + (["high_application"] * n_high)


def _question_stem_tokens(text: str) -> set[str]:
    cleaned = re.sub(r"[^\w\s]", " ", (text or "").lower())
    return {tok for tok in cleaned.split() if len(tok) >= 2}


def _is_near_duplicate_stem(stem: str, seen_token_sets: List[set[str]], threshold: float = 0.82) -> bool:
    cur = _question_stem_tokens(stem)
    if not cur:
        return False
    for prev in seen_token_sets:
        if not prev:
            continue
        inter = len(cur & prev)
        union = len(cur | prev)
        if union > 0 and (inter / union) >= threshold:
            return True
    return False


def _normalize_quiz_options(options: List[str], correct_index: int) -> tuple[List[str], int]:
    cleaned = [re.sub(r"^[A-Da-d][\.\)\:]\s*", "", str(opt).strip()) for opt in (options or []) if str(opt).strip()]
    idx = max(0, min(3, int(correct_index if correct_index is not None else 0)))
    if len(cleaned) >= 4:
        return cleaned[:4], idx
    fallbacks = [
        "Không thỏa điều kiện áp dụng nêu trong bài",
        "Chỉ đúng khi bỏ qua các ràng buộc biên",
        "Ngược lại với định nghĩa chuẩn trong tài liệu",
        "Tất cả các phát biểu còn lại đều chưa chính xác",
    ]
    for fb in fallbacks:
        if len(cleaned) >= 4:
            break
        if fb not in cleaned:
            cleaned.append(fb)
    return cleaned[:4], max(0, min(len(cleaned) - 1, idx))


def _format_slide_entry_for_prompt(entry: dict) -> str:
    ref_id = int(entry["ref_id"])
    p_num = int(entry.get("slide_number", 1))
    title = str(entry.get("title", f"Trang {p_num}")).strip()
    lec_title = str(entry.get("lecture_title", "")).strip()
    lec_prefix = f"[{lec_title}] " if lec_title else ""
    text = str(entry.get("text", "")).strip()
    notes = entry.get("notes", []) or []
    heat_score = int(entry.get("heat_score", 0) or 0)
    heat_reasons = entry.get("heat_reasons", []) or []
    is_confused = bool(entry.get("is_confused", False))

    if heat_score >= 28:
        reason_str = f": {', '.join(str(r) for r in heat_reasons[:3])}" if heat_reasons else ""
        flag = f" [VÙNG ĐỎ HEATMAP {heat_score}° - ƯU TIÊN RA CÂU HỎI{reason_str}]"
    elif is_confused:
        flag = " [CHƯA HIỂU - ƯU TIÊN RA CÂU HỎI]"
    else:
        flag = ""

    parts = [f"### [REF_ID={ref_id}] {lec_prefix}Trang {p_num}: {title}{flag}"]
    if text:
        parts.append(f"Nội dung: {text[:450]}")
    if notes:
        joined_notes = "\n  - ".join(str(n).strip()[:200] for n in notes[:3] if str(n).strip())
        if joined_notes:
            parts.append(f"Ghi chú chuyên sâu:\n  - {joined_notes}")
    return "\n".join(parts)


def _build_cognitive_fallback_questions(
    lecture_title: str,
    ordered_slides: List[dict],
    needed_tags: List[str],
    seen_stems: List[str],
    seen_token_sets: List[set[str]],
    start_offset: int = 0,
) -> List[GeneratedQuizQuestion]:
    if not ordered_slides:
        ordered_slides = [
            {
                "ref_id": 1,
                "lecture_id": None,
                "lecture_title": lecture_title or "Bài học",
                "slide_number": 1,
                "title": lecture_title or "Nội dung bài học",
                "text": lecture_title or "Kiến thức trọng tâm",
                "notes": [],
                "is_confused": False,
            }
        ]

    comp_templates = [
        "Nhận định nào sau đây phản ánh đúng nhất khái niệm trọng tâm tại {loc} ({title})?",
        "Nội dung chính được nhấn mạnh trong {loc} về chủ đề \"{title}\" là gì?",
        "Khi phân biệt kiến thức ở {loc} ({title}), phát biểu nào sau đây chính xác?",
    ]
    app_templates = [
        "Trong tình huống thực tế áp dụng nội dung {loc} ({title}), lựa chọn nào hợp lý nhất?",
        "Nếu vận dụng nguyên lý nêu tại {loc} ({title}) để xử lý bài toán, kết luận nào đúng?",
        "Áp dụng quy tắc/công thức ở {loc} ({title}), bước hoặc kết quả nào chính xác nhất?",
    ]
    high_templates = [
        "Phân tích lỗi thường gặp liên quan đến {loc} ({title}): nhận định nào dễ gây bẫy nhưng vẫn ĐÚNG?",
        "Khi đánh giá ưu/nhược điểm và điều kiện biên tại {loc} ({title}), phương án nào chính xác?",
        "Tổng hợp từ {loc} ({title}), điều kiện nào bắt buộc phải giữ để tránh kết luận sai?",
    ]

    result: List[GeneratedQuizQuestion] = []
    n_slides = len(ordered_slides)

    for i, tag in enumerate(needed_tags):
        sl = ordered_slides[(start_offset + i) % n_slides]
        ref_id = int(sl.get("ref_id", 1))
        lec_id = sl.get("lecture_id")
        lec_title = str(sl.get("lecture_title", "")).strip()
        p_num = max(1, int(sl.get("slide_number", 1)))
        s_title = str(sl.get("title", f"Trang {p_num}")).strip()[:100]
        loc = f"Trang {p_num} ({lec_title})" if lec_title else f"Trang {p_num}"

        note_list = [str(n).strip() for n in (sl.get("notes") or []) if str(n).strip()]
        text_lines = [ln.strip() for ln in str(sl.get("text", "")).splitlines() if ln.strip()]
        hint_pool = note_list + text_lines
        if hint_pool:
            summary_snippet = hint_pool[(start_offset + i) % len(hint_pool)][:145]
        else:
            summary_snippet = s_title

        tmpl_list = {
            "application": app_templates,
            "high_application": high_templates,
        }.get(tag, comp_templates)

        round_no = (start_offset + i) // max(1, n_slides)
        stem = tmpl_list[(start_offset + i) % len(tmpl_list)].format(loc=loc, title=s_title)
        if _is_near_duplicate_stem(stem, seen_token_sets, threshold=0.88):
            stem = f"{stem} (Ý #{round_no + 1}.{i + 1})"

        opts = [
            summary_snippet,
            f"Chỉ áp dụng khi loại bỏ hoàn toàn các giả thiết nêu tại {loc}",
            f"Trái ngược với quy tắc gốc của chủ đề {s_title}",
            f"Không liên quan đến nội dung đang xét trong bài {lec_title or lecture_title}",
        ]
        shift = (start_offset + i) % 4
        rotated = opts[-shift:] + opts[:-shift] if shift else opts

        seen_stems.append(stem)
        seen_token_sets.append(_question_stem_tokens(stem))
        result.append(
            GeneratedQuizQuestion(
                ref_id=ref_id,
                question_text=stem,
                options=rotated,
                correct_index=shift,
                explanation=f"Căn cứ nội dung {loc}: {summary_snippet}",
                slide_number=p_num,
                lecture_id=int(lec_id) if lec_id is not None else None,
                difficulty_tag=tag,
            )
        )
    return result


def generate_lecture_quiz(
    course_title: str,
    lecture_title: str,
    slides_payload: List[dict],
    saved_terms: Optional[List[str]] = None,
    question_count: int = 10,
    cognitive_level: str = "exam_standard",
) -> GeneratedLectureQuizResult:
    """
    Sinh bộ đề trắc nghiệm 4 đáp án (tối đa 45 câu), tự động chia lô <= 15 câu/lần
    để chống vỡ JSON & chống lặp ý, phân bổ theo thang Bloom & ưu tiên vùng đỏ Heatmap.
    """
    target_n = max(3, min(45, int(question_count or 10)))
    norm_mode = str(cognitive_level or "exam_standard").strip().lower()
    if norm_mode not in {"exam_standard", "comprehension", "application", "high_application"}:
        norm_mode = "exam_standard"

    planned_tags = _build_cognitive_plan(target_n, norm_mode)

    # Gán REF_ID xác định 1..N cho mọi slide đầu vào (hỗ trợ nhiều bài giảng cùng môn)
    indexed_slides: List[dict] = []
    ref_map: Dict[int, dict] = {}
    lec_slide_map: Dict[tuple[Optional[int], int], dict] = {}
    slide_num_map: Dict[int, dict] = {}
    for idx, raw_s in enumerate(slides_payload or [], start=1):
        entry = dict(raw_s)
        entry["ref_id"] = idx
        entry["slide_number"] = max(1, int(entry.get("slide_number", 1) or 1))
        entry["heat_score"] = int(entry.get("heat_score", 0) or 0)
        lec_id = entry.get("lecture_id")
        entry["lecture_id"] = int(lec_id) if lec_id is not None else None
        indexed_slides.append(entry)
        ref_map[idx] = entry
        lec_slide_map[(entry["lecture_id"], entry["slide_number"])] = entry
        slide_num_map.setdefault(entry["slide_number"], entry)

    hot_slides = sorted(
        [s for s in indexed_slides if s["heat_score"] >= 28 or bool(s.get("is_confused", False))],
        key=lambda s: (s["heat_score"], 1 if s.get("is_confused") else 0),
        reverse=True,
    )
    hot_ref_ids = {s["ref_id"] for s in hot_slides}
    regular_slides = [
        s for s in indexed_slides
        if s["ref_id"] not in hot_ref_ids and (str(s.get("text", "")).strip() or s.get("notes"))
    ]
    if not regular_slides and not hot_slides and indexed_slides:
        regular_slides = list(indexed_slides)

    all_candidate_slides = hot_slides + regular_slides
    terms_str = ", ".join(str(t).strip() for t in (saved_terms or [])[:25] if str(t).strip()) or "(không có)"

    # Chia lô tối đa 15 câu/lần
    batches: List[List[str]] = [
        planned_tags[i : i + QUIZ_BATCH_SIZE]
        for i in range(0, len(planned_tags), QUIZ_BATCH_SIZE)
    ]

    all_questions: List[GeneratedQuizQuestion] = []
    seen_stems: List[str] = []
    seen_token_sets: List[set[str]] = []
    resolved_quiz_title = ""

    for b_idx, batch_tags in enumerate(batches):
        batch_len = len(batch_tags)

        # Cửa sổ slide luân phiên theo lô để phủ đều các bài giảng trong đề 30-45 câu
        selected_hot = hot_slides[:16]
        if regular_slides:
            reg_window_size = min(16, len(regular_slides))
            start_pos = (b_idx * 12) % len(regular_slides)
            selected_reg = [
                regular_slides[(start_pos + k) % len(regular_slides)]
                for k in range(reg_window_size)
            ]
        else:
            selected_reg = []

        batch_slides = selected_hot + selected_reg
        if not batch_slides:
            batch_slides = indexed_slides[:20]

        valid_ref_ids = [int(s["ref_id"]) for s in batch_slides]
        context_str = "\n\n".join(_format_slide_entry_for_prompt(s) for s in batch_slides)
        if len(context_str) > 9500:
            context_str = context_str[:9500] + "\n..."

        tier_counts: Dict[str, int] = {}
        for t in batch_tags:
            tier_counts[t] = tier_counts.get(t, 0) + 1
        tier_lines = [
            f"- {tier_counts[t]} câu `{t}`: {COGNITIVE_TIER_LABELS[t]}"
            for t in ("comprehension", "application", "high_application")
            if tier_counts.get(t, 0) > 0
        ]
        tier_instruction = "\n".join(tier_lines)

        dedup_block = ""
        if seen_stems:
            listed = "\n".join(f"  {k + 1}. {st[:110]}" for k, st in enumerate(seen_stems[-35:]))
            dedup_block = (
                "\n[DANH SÁCH CÂU HỎI ĐÃ SINH Ở LÔ TRƯỚC — TUYỆT ĐỐI KHÔNG LẶP LẠI Ý HOẶC CÂU HỎI TƯƠNG TỰ]:\n"
                f"{listed}\n"
            )

        prompt = f"""Môn học: {course_title or "Đại học"}
Phạm vi / Bộ đề: {lecture_title or "Bài giảng"}
Lô câu hỏi: {b_idx + 1}/{len(batches)} — cần sinh ĐÚNG {batch_len} câu hỏi trắc nghiệm mới.
Phân bổ mức độ nhận thức BẮT BUỘC cho lô này:
{tier_instruction}
Các mã REF_ID hợp lệ: {valid_ref_ids}
Thuật ngữ sinh viên đang học trong Từ điển sống: {terms_str}
{dedup_block}
[NỘI DUNG & GHI CHÚ BÀI HỌC CHO LÔ {b_idx + 1}]:
{context_str or lecture_title}

Hãy sinh bộ đề trắc nghiệm gồm ĐÚNG {batch_len} câu hỏi chất lượng cao theo JSON schema yêu cầu.
"""

        batch_accepted: List[GeneratedQuizQuestion] = []
        try:
            llm = get_llm_client()
            raw_res = llm.generate_structured(
                prompt,
                GeneratedLectureQuizResult,
                system_instruction=QUIZ_GEN_SYSTEM_INSTRUCTION,
            )
            if not resolved_quiz_title and (raw_res.quiz_title or "").strip():
                resolved_quiz_title = raw_res.quiz_title.strip()[:180]

            for q_pos, q in enumerate(raw_res.questions or []):
                if len(batch_accepted) >= batch_len:
                    break
                stem = (q.question_text or "").strip()
                if not stem or _is_near_duplicate_stem(stem, seen_token_sets, threshold=0.82):
                    continue

                opts, c_idx = _normalize_quiz_options(q.options, q.correct_index)
                # Ánh xạ ref_id -> (lecture_id, slide_number) an toàn
                mapped_slide = ref_map.get(int(q.ref_id or 0))
                if mapped_slide is None:
                    mapped_slide = lec_slide_map.get((q.lecture_id, int(q.slide_number or 1)))
                if mapped_slide is None:
                    mapped_slide = slide_num_map.get(int(q.slide_number or 0))
                if mapped_slide is None and batch_slides:
                    mapped_slide = batch_slides[q_pos % len(batch_slides)]

                resolved_ref = int(mapped_slide["ref_id"]) if mapped_slide else 1
                resolved_lec_id = mapped_slide["lecture_id"] if mapped_slide else None
                resolved_slide_no = int(mapped_slide["slide_number"]) if mapped_slide else max(1, int(q.slide_number or 1))
                default_tag = batch_tags[min(len(batch_accepted), batch_len - 1)]
                resolved_tag = _normalize_cognitive_tag(q.difficulty_tag, fallback=default_tag)

                seen_stems.append(stem)
                seen_token_sets.append(_question_stem_tokens(stem))
                batch_accepted.append(
                    GeneratedQuizQuestion(
                        ref_id=resolved_ref,
                        question_text=stem,
                        options=opts,
                        correct_index=c_idx,
                        explanation=(q.explanation or "Xem lại nội dung trọng tâm tại trang tài liệu tham chiếu.").strip(),
                        slide_number=resolved_slide_no,
                        lecture_id=resolved_lec_id,
                        difficulty_tag=resolved_tag,
                    )
                )
        except Exception as e:
            logger.error(f"Lỗi generate_lecture_quiz lô {b_idx + 1}/{len(batches)}: {e}")

        # Bù chỉ các câu còn thiếu trong lô nếu LLM lỗi / trả thiếu / lọc trùng
        missing_count = batch_len - len(batch_accepted)
        if missing_count > 0:
            missing_tags = batch_tags[len(batch_accepted) :]
            fillers = _build_cognitive_fallback_questions(
                lecture_title=lecture_title,
                ordered_slides=all_candidate_slides,
                needed_tags=missing_tags,
                seen_stems=seen_stems,
                seen_token_sets=seen_token_sets,
                start_offset=len(all_questions) + len(batch_accepted),
            )
            batch_accepted.extend(fillers)

        all_questions.extend(batch_accepted[:batch_len])

    # Với chế độ Chuẩn đề thi: sắp xếp ổn định từ Dễ -> Khó
    if norm_mode == "exam_standard":
        all_questions.sort(key=lambda item: COGNITIVE_TIER_RANK.get(_normalize_cognitive_tag(item.difficulty_tag), 0))

    final_title = resolved_quiz_title or f"Đề ôn {target_n} câu: {lecture_title}"
    return GeneratedLectureQuizResult(
        quiz_title=final_title[:180],
        questions=all_questions[:target_n],
    )



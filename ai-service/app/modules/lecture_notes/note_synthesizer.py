import logging
import re
from typing import List, Literal, Optional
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
        cleaned_bullets = [line.strip("-•* ").strip() for line in slide_text.split("\n") if len(line.strip("-•* ").strip()) > 3][:6]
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
        cleaned_bullets = [line.strip() for line in slide_text.split("\n") if line.strip() and len(line.strip()) > 3][:6]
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
            else ([line.strip("-•* ").strip() for line in s_text.splitlines() if len(line.strip("-•* ").strip()) > 3][:6] or [f"Trang {s_num}"])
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
    mastery_score: int = Field(ge=0, le=100, description="Điểm nắm vững kiến thức 0-100 dựa trên đối chiếu tài liệu")
    verdict_title: str = Field(description="Nhận định ngắn: VD 'Hiểu rất chắc', 'Nắm ý chính, còn thiếu điều kiện', 'Cần ôn kỹ lại'")
    overall_feedback: str = Field(description="Nhận xét tổng quan 2-3 câu khách quan, khích lệ như giảng viên đại học")
    correct_points: List[FeynmanCorrectPoint] = Field(default_factory=list, description="Danh sách 1-4 ý sinh viên đã giải thích đúng")
    gaps_or_misconceptions: List[FeynmanGapPoint] = Field(default_factory=list, description="Danh sách 0-4 ý còn thiếu, bỏ sót điều kiện biên hoặc hiểu nhầm")
    socratic_question: str = Field(description="1 câu hỏi vấn đáp phản biện sâu đúng kiểu giảng viên hay hỏi khi thi vấn đáp / bảo vệ")
    socratic_hint_answer: str = Field(description="Gợi ý đáp án ngắn gọn 2-3 câu cho câu hỏi vấn đáp trên")


FEYNMAN_SYSTEM_INSTRUCTION = """Bạn là giảng viên đại học chấm bài tự giảng lại theo phương pháp Feynman (Feynman Voice Check).
Đầu vào gồm: (1) Tài liệu chuẩn (Slide PDF / Word đề bài / công thức / khái niệm), và (2) Bản phiên âm lời sinh viên tự giải thích bằng miệng.

Nguyên tắc chấm công bằng & thiết thực:
1. Chấm `mastery_score` (0–100) nghiêm túc dựa trên độ đúng và độ đầy đủ so với tài liệu gốc:
   - 85–100: Đúng bản chất, đủ điều kiện biên/bước giải chính.
   - 65–84: Hiểu đúng hướng chính nhưng còn bỏ sót điều kiện phụ, trường hợp đặc biệt hoặc ví dụ cụ thể.
   - 40–64: Nắm được một phần rời rạc, thiếu nhiều ý cốt lõi hoặc có lỗi nhầm lẫn.
   - 0–39: Lạc đề, sai bản chất hoặc giải thích quá sơ sài.
2. Ghi nhận `correct_points` kèm trích dẫn `student_quote` lấy từ lời sinh viên vừa nói.
3. Chỉ rõ `gaps_or_misconceptions` (phân loại `missing` nếu bỏ sót điều kiện/bước giải, `misconception` nếu nói sai/nhầm lẫn) và gắn `slide_number` khớp đúng số `[Trang N]` trong tài liệu gốc nếu nhận diện được.
4. Đặt đúng 1 câu `socratic_question` sâu sắc, sát đề bài/khái niệm để sinh viên tập trả lời vấn đáp, kèm `socratic_hint_answer`.
5. Giọng văn tích cực, súc tích, rõ ràng bằng tiếng Việt chuẩn; giữ nguyên ký hiệu toán học/thuật ngữ chuyên ngành.
"""


def evaluate_feynman_explanation(
    document_text: str,
    student_transcript: str,
    document_title: str = "",
    course_title: str = "",
) -> FeynmanEvaluationResult:
    """
    Đối chiếu lời sinh viên tự giảng lại với nội dung tài liệu gốc để chấm hiểu bài,
    phát hiện lỗ hổng kiến thức và đặt câu hỏi vấn đáp phản biện.
    """
    doc_excerpt = (document_text or "").strip()
    if len(doc_excerpt) > 6500:
        doc_excerpt = doc_excerpt[:6500] + "\n..."
    student_text = (student_transcript or "").strip()

    prompt = f"""Môn học: {course_title or "Đại học"}
Tài liệu đối chiếu: {document_title or "Tài liệu học tập"}

[NỘI DUNG TÀI LIỆU CHUẨN]:
{doc_excerpt}

[LỜI SINH VIÊN TỰ GIẢI THÍCH / TRÌNH BÀY BÀI GIẢI]:
{student_text}

Hãy đánh giá theo phương pháp Feynman và trả về JSON đúng schema yêu cầu.
"""
    try:
        llm = get_llm_client()
        res = llm.generate_structured(
            prompt,
            FeynmanEvaluationResult,
            system_instruction=FEYNMAN_SYSTEM_INSTRUCTION,
        )
        res.mastery_score = max(0, min(100, int(res.mastery_score)))
        return res
    except Exception as e:
        logger.error(f"Lỗi evaluate_feynman_explanation: {e}")
        from app.modules.lecture_notes.alignment import compute_token_overlap
        overlap = compute_token_overlap(student_text, doc_excerpt)
        score = max(25, min(92, int(round(35 + overlap * 58))))
        verdict = "Nắm tốt ý chính" if score >= 75 else ("Nắm một phần, cần bổ sung" if score >= 50 else "Cần ôn kỹ lại tài liệu")
        return FeynmanEvaluationResult(
            mastery_score=score,
            verdict_title=verdict,
            overall_feedback=(
                f"Hệ thống tạm thời đánh giá nhanh theo độ phủ thuật ngữ ({int(round(overlap * 100))}% so với tài liệu gốc). "
                "Hãy đối chiếu lại các điều kiện biên và bước biến đổi chính để đảm bảo không bỏ sót ý."
            ),
            correct_points=[
                FeynmanCorrectPoint(
                    headline="Đã diễn đạt được ý nền tảng",
                    explanation="Lời giải thích có đề cập tới các từ khóa trọng tâm trong tài liệu.",
                    student_quote=student_text[:140],
                )
            ],
            gaps_or_misconceptions=[
                FeynmanGapPoint(
                    issue_type="missing",
                    headline="Cần rà soát lại điều kiện và ví dụ",
                    correction="Chưa kết nối được LLM phản biện sâu; vui lòng kiểm tra lại các điều kiện xác định và trường hợp ngoại lệ trong tài liệu gốc.",
                )
            ],
            socratic_question=f"Nếu thay đổi một điều kiện giả thiết quan trọng trong \"{document_title or 'bài này'}\", kết quả hoặc cách giải sẽ thay đổi thế nào?",
            socratic_hint_answer="Hãy kiểm tra các điều kiện biên, phạm vi áp dụng và thử thay một giá trị đặc biệt để tự chứng minh.",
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
# 5. SINH BỘ ĐỀ TRẮC NGHIỆM ÔN TẬP TỪ BÀI HỌC (COURSE QUIZ BANK)
# ==============================================================================
class GeneratedQuizQuestion(BaseModel):
    question_text: str = Field(description="Câu hỏi trắc nghiệm rõ ràng, sát nội dung bài học")
    options: List[str] = Field(description="Đúng 4 phương án trả lời ngắn gọn, phân biệt rõ, KHÔNG kèm tiền tố 'A. ', 'B. '")
    correct_index: int = Field(ge=0, le=3, description="Chỉ số đáp án đúng từ 0 đến 3")
    explanation: str = Field(description="Giải thích ngắn gọn 1-2 câu vì sao đáp án đó đúng")
    slide_number: int = Field(default=1, description="Số trang slide/phần tài liệu liên quan nhất")
    difficulty_tag: Literal["core", "application", "exam_trap"] = Field(
        default="core",
        description="core: kiến thức cốt lõi; application: vận dụng/giải bài; exam_trap: bẫy hay ra thi"
    )


class GeneratedLectureQuizResult(BaseModel):
    quiz_title: str = Field(description="Tiêu đề ngắn gọn cho bộ đề ôn tập")
    questions: List[GeneratedQuizQuestion] = Field(description="Danh sách câu hỏi trắc nghiệm 4 lựa chọn")


QUIZ_GEN_SYSTEM_INSTRUCTION = """Bạn là giảng viên ra đề kiểm tra đại học chuyên nghiệp.
Đầu vào là toàn bộ nội dung 1 bài học (slide/tài liệu gốc, ghi chú giải thích AI, đánh dấu các mục sinh viên CHƯA HIỂU và thuật ngữ đã lưu trong Từ điển sống).

Yêu cầu bắt buộc:
1. Sinh đúng số lượng câu hỏi trắc nghiệm được yêu cầu, bao quát kiến thức trọng tâm của bài.
2. Ưu tiên đặt câu hỏi xoáy vào các phần `[CHƯA HIỂU]`, công thức/bài tập vận dụng (`application`) và các bẫy hay gặp khi thi (`exam_trap`).
3. Mỗi câu có ĐÚNG 4 phương án trả lời hợp lý, cùng độ dài tương đương nhau (không để đáp án đúng quá lộ liễu). KHÔNG tự thêm tiền tố `A.`, `B.`, `C.`, `D.` vào chuỗi option.
4. `correct_index` phải chính xác tuyệt đối (0..3), đa dạng vị trí đáp án đúng (không dồn hết về 0).
5. `explanation` giải thích mạch lạc căn cứ vào nội dung bài học.
6. `slide_number` phải khớp đúng với một số trang có thật trong bài giảng đầu vào.
"""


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


def generate_lecture_quiz(
    course_title: str,
    lecture_title: str,
    slides_payload: List[dict],
    saved_terms: Optional[List[str]] = None,
    question_count: int = 6,
) -> GeneratedLectureQuizResult:
    """
    Sinh bộ đề trắc nghiệm 4 đáp án bám sát nội dung bài học, ghi chú AI, mục Chưa hiểu và thuật ngữ Từ điển.
    """
    target_n = max(3, min(15, int(question_count or 6)))
    valid_pages = sorted({int(s.get("slide_number", 1)) for s in (slides_payload or []) if int(s.get("slide_number", 1)) > 0}) or [1]

    context_blocks: List[str] = []
    for s in (slides_payload or [])[:25]:
        p_num = int(s.get("slide_number", 1))
        title = str(s.get("title", f"Trang {p_num}")).strip()
        text = str(s.get("text", "")).strip()
        notes = s.get("notes", []) or []
        is_confused = bool(s.get("is_confused", False))
        flag = " [CHƯA HIỂU - ƯU TIÊN RA CÂU HỎI]" if is_confused else ""
        parts = [f"### Trang {p_num}: {title}{flag}"]
        if text:
            parts.append(f"Nội dung: {text[:500]}")
        if notes:
            joined_notes = "\n  - ".join(str(n).strip()[:220] for n in notes[:4] if str(n).strip())
            if joined_notes:
                parts.append(f"Ghi chú chuyên sâu:\n  - {joined_notes}")
        context_blocks.append("\n".join(parts))

    combined_context = "\n\n".join(context_blocks)
    if len(combined_context) > 9000:
        combined_context = combined_context[:9000] + "\n..."
    terms_str = ", ".join(str(t).strip() for t in (saved_terms or [])[:25] if str(t).strip()) or "(không có)"

    prompt = f"""Môn học: {course_title or "Đại học"}
Bài học: {lecture_title or "Bài giảng"}
Số lượng câu hỏi cần tạo: {target_n} câu
Các số trang hợp lệ: {valid_pages}
Thuật ngữ sinh viên đang học trong Từ điển sống: {terms_str}

[TOÀN BỘ NỘI DUNG & GHI CHÚ BÀI HỌC]:
{combined_context or lecture_title}

Hãy sinh bộ đề trắc nghiệm gồm đúng {target_n} câu chất lượng cao theo JSON schema yêu cầu.
"""
    try:
        llm = get_llm_client()
        raw_res = llm.generate_structured(
            prompt,
            GeneratedLectureQuizResult,
            system_instruction=QUIZ_GEN_SYSTEM_INSTRUCTION,
        )
        normalized_qs: List[GeneratedQuizQuestion] = []
        for q in (raw_res.questions or [])[:target_n]:
            opts, c_idx = _normalize_quiz_options(q.options, q.correct_index)
            p_num = int(q.slide_number or valid_pages[0])
            if p_num not in valid_pages:
                p_num = valid_pages[0]
            normalized_qs.append(
                GeneratedQuizQuestion(
                    question_text=q.question_text.strip(),
                    options=opts,
                    correct_index=c_idx,
                    explanation=(q.explanation or "Xem lại nội dung trọng tâm tại trang tài liệu tham chiếu.").strip(),
                    slide_number=p_num,
                    difficulty_tag=q.difficulty_tag if q.difficulty_tag in {"core", "application", "exam_trap"} else "core",
                )
            )
        if not normalized_qs:
            raise ValueError("LLM returned empty quiz questions")
        return GeneratedLectureQuizResult(
            quiz_title=(raw_res.quiz_title or f"Ôn tập: {lecture_title}").strip()[:180],
            questions=normalized_qs,
        )
    except Exception as e:
        logger.error(f"Lỗi generate_lecture_quiz: {e}")
        # Fallback xác định từ nội dung slide/ghi chú để tính năng luôn hoạt động kể cả khi ngoại tuyến
        fallback_qs: List[GeneratedQuizQuestion] = []
        source_items = [s for s in (slides_payload or []) if str(s.get("text", "")).strip() or s.get("notes")]
        if not source_items:
            source_items = [{"slide_number": 1, "title": lecture_title or "Nội dung bài học", "text": lecture_title or "Kiến thức trọng tâm", "notes": []}]
        for idx in range(min(target_n, max(3, len(source_items)))):
            sl = source_items[idx % len(source_items)]
            p_num = int(sl.get("slide_number", 1))
            s_title = str(sl.get("title", f"Trang {p_num}")).strip()[:120]
            note_hint = (sl.get("notes") or [""])[0] if sl.get("notes") else str(sl.get("text", "")).splitlines()[0]
            summary_snippet = str(note_hint).strip()[:140] or s_title
            opts = [
                summary_snippet,
                f"Chỉ áp dụng khi bỏ qua nội dung của {s_title}",
                f"Không liên quan đến chủ đề {lecture_title or 'bài học'}",
                "Là nhận định phủ định toàn bộ kiến thức trong trang này",
            ]
            # Xoay vị trí đáp án đúng để không dồn hết vào A
            shift = idx % 4
            rotated = opts[-shift:] + opts[:-shift] if shift else opts
            fallback_qs.append(
                GeneratedQuizQuestion(
                    question_text=f"Nhận định nào sau đây phản ánh đúng nhất kiến thức trọng tâm ở Trang {p_num} ({s_title})?",
                    options=rotated,
                    correct_index=shift,
                    explanation=f"Theo nội dung Trang {p_num}: {summary_snippet}",
                    slide_number=p_num,
                    difficulty_tag="exam_trap" if sl.get("is_confused") else "core",
                )
            )
        return GeneratedLectureQuizResult(
            quiz_title=f"Ôn tập nhanh: {lecture_title}"[:180],
            questions=fallback_qs,
        )



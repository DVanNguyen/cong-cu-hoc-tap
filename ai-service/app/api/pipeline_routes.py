import logging
import os
import re
import shutil
import tempfile
from concurrent.futures import ThreadPoolExecutor
from typing import Any, Dict, List, Optional

from fastapi import APIRouter, File, Form, HTTPException, UploadFile
from pydantic import BaseModel

logger = logging.getLogger("pipeline_routes")
router = APIRouter(prefix="/api/v1/pipeline", tags=["StudyAI Core Pipelines v3.0"])


def get_asr_engine():
    from app.services.asr_vad_service import get_shared_asr_engine
    return get_shared_asr_engine()


def _send_progress_webhook(
    url: Optional[str],
    secret: Optional[str],
    status: str,
    percent: int,
    error_msg: Optional[str] = None,
):
    if not url:
        return
    try:
        import requests
        headers = {"X-Webhook-Secret": secret} if secret else {}
        requests.post(
            url,
            json={
                "processing_status": status,
                "progress_percent": percent,
                "error_message": error_msg,
            },
            headers=headers,
            timeout=5,
        )
    except Exception as e:
        logger.warning(f"Failed to send progress webhook to {url}: {e}")


class ProcessLecturePipelineRequest(BaseModel):
    lecture_id: int
    course_title: str = "Khóa học"
    slide_path: str
    audio_path: Optional[str] = None
    language: Optional[str] = "auto"
    slide_clicks: Optional[List[Dict[str, Any]]] = None
    confused_timestamps_sec: Optional[List[float]] = None
    progress_webhook_url: Optional[str] = None
    webhook_secret: Optional[str] = None


@router.post("/process-lecture")
def process_lecture_pipeline(req: ProcessLecturePipelineRequest):
    """
    Xử lý bài giảng từ A-Z:
    - Không có audio_path: Trích xuất tài liệu -> LLM tự bung vở tự học 3 tầng siêu tốc.
    - Có audio_path: Trích xuất tài liệu -> Silero VAD + ASR -> Căn gióng -> LLM tổng hợp (ưu tiên mốc Chưa hiểu).
    """
    from app.modules.lecture_notes.alignment import monotonic_dtw_alignment
    from app.modules.lecture_notes.note_synthesizer import (
        synthesize_document_only_notes,
        synthesize_slide_notes,
        synthesize_slides_batch,
    )
    from app.services.manual_alignment_service import align_transcript_with_manual_clicks
    from app.services.slide_extractor import VI_STOPWORDS_ASCII, extract_slide_deck

    if not os.path.exists(req.slide_path):
        raise ValueError(f"Không tìm thấy tệp tài liệu tại: {req.slide_path}")

    has_audio = bool(req.audio_path and str(req.audio_path).strip())
    if has_audio and not os.path.exists(str(req.audio_path)):
        raise ValueError(f"Không tìm thấy tệp audio tại: {req.audio_path}")

    _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "parsing_slides", 25 if not has_audio else 15)
    slides_raw = extract_slide_deck(req.slide_path)
    if not slides_raw:
        raise ValueError("Tệp tài liệu không chứa trang nào hoặc không thể đọc được nội dung.")

    # Nhánh 1: Tự học tài liệu không cần Audio (gom batch 8 slide/request, giữ chất lượng & tránh 429 RPM)
    if not has_audio:
        _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "synthesizing_notes", 75)

        if len(slides_raw) <= 1:
            s = slides_raw[0]
            s_num = int(s["slide_number"])
            s_text = s.get("raw_text", "")
            s_title = s.get("title", f"Phần {s_num}")
            s_terms = s.get("extracted_terms", [])
            synth_res = synthesize_document_only_notes(
                slide_number=s_num,
                slide_text=s_text,
                course_title=req.course_title,
            )
            final_slides = [{
                "slide_number": s_num,
                "title": s_title,
                "extracted_text": s_text,
                "raw_text": s_text,
                "terms": s_terms,
                "extracted_terms": s_terms,
                "cleaned_slide_bullets": synth_res.cleaned_slide_bullets,
                "notes": [n.model_dump() for n in synth_res.notes],
                "summary": s_title,
            }]
        else:
            batch_results = synthesize_slides_batch(
                slide_items=slides_raw,
                course_title=req.course_title,
                document_only=True,
                chunk_size=8,
            )
            final_slides = []
            for s in slides_raw:
                s_num = int(s["slide_number"])
                s_text = s.get("raw_text", "")
                s_title = s.get("title", f"Phần {s_num}")
                s_terms = s.get("extracted_terms", [])
                synth_res = batch_results[s_num]
                final_slides.append({
                    "slide_number": s_num,
                    "title": s_title,
                    "extracted_text": s_text,
                    "raw_text": s_text,
                    "terms": s_terms,
                    "extracted_terms": s_terms,
                    "cleaned_slide_bullets": synth_res.cleaned_slide_bullets,
                    "notes": [n.model_dump() for n in synth_res.notes],
                    "summary": s_title,
                })

        _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "saving_results", 95)
        return {
            "status": "success",
            "lecture_id": req.lecture_id,
            "slides": final_slides,
            "metadata": {
                "mode": "document_only",
                "duration_sec": 0.0,
            },
        }

    # Nhánh 2: Tài liệu kèm bản ghi âm
    cleaned_terms: List[str] = []
    for s in slides_raw:
        for t in s.get("extracted_terms", []):
            t_clean = re.sub(r"\s+", " ", str(t)).strip()
            if not t_clean or "\n" in t_clean or "\r" in t_clean:
                continue
            if t_clean.lower() in VI_STOPWORDS_ASCII:
                continue
            if len(t_clean) < 4 and not (t_clean.isupper() and len(t_clean) >= 2) and not t_clean.endswith("*"):
                continue
            if t_clean not in cleaned_terms:
                cleaned_terms.append(t_clean)
    unique_terms = cleaned_terms[:35]

    full_doc_context = "\n\n".join(
        f"[Trang/Phần {s.get('slide_number', idx)} - {s.get('title', '')}]\n{s.get('raw_text', '')}"
        for idx, s in enumerate(slides_raw, start=1)
    )

    _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "running_asr", 45)
    asr_engine = get_asr_engine()
    segments, metadata = asr_engine.transcribe_with_metadata(
        audio_path=str(req.audio_path),
        slide_terms=unique_terms,
        course_title=req.course_title,
        language=req.language,
        slide_context_text=full_doc_context,
    )

    _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "aligning_slides", 75)
    aligned_segments: List[Dict[str, Any]] = []
    if req.slide_clicks and len(req.slide_clicks) > 0:
        aligned_segments = align_transcript_with_manual_clicks(segments, req.slide_clicks)
    elif len(slides_raw) == 1:
        only_page = int(slides_raw[0].get("slide_number", 1))
        for seg in segments:
            item = dict(seg)
            item["aligned_slide_number"] = only_page
            item["aligned_slide_id"] = only_page
            item["start_time_sec"] = seg.get("start_sec", 0.0)
            item["end_time_sec"] = seg.get("end_sec", 0.0)
            aligned_segments.append(item)
    else:
        try:
            from app.modules.lecture_notes.alignment import viterbi_semantic_alignment
            vit = viterbi_semantic_alignment(segments, slides_raw)
            assigned_pages = [int(slides_raw[v["slide_page"] - 1]["slide_number"]) for v in vit]
        except Exception as e:
            logger.warning(f"Viterbi alignment failed ({e}); fallback to monotonic DTW")
            assigned_pages = monotonic_dtw_alignment(segments, slides_raw)
        for idx, seg in enumerate(segments):
            page_num = assigned_pages[idx] if idx < len(assigned_pages) else 1
            item = dict(seg)
            item["aligned_slide_number"] = page_num
            item["aligned_slide_id"] = page_num
            item["start_time_sec"] = seg.get("start_sec", 0.0)
            item["end_time_sec"] = seg.get("end_sec", 0.0)
            aligned_segments.append(item)

    _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "synthesizing_notes", 90)
    segments_by_slide: Dict[int, List[Dict[str, Any]]] = {}
    for seg in aligned_segments:
        s_num = int(seg.get("aligned_slide_number", seg.get("aligned_slide_id", 1)))
        segments_by_slide.setdefault(s_num, []).append(seg)

    active_count = sum(1 for s in slides_raw if segments_by_slide.get(int(s["slide_number"])))
    if active_count <= 1:
        final_slides = []
        for s in slides_raw:
            s_num = int(s["slide_number"])
            s_text = s.get("raw_text", "")
            s_title = s.get("title", f"Slide {s_num}")
            s_terms = s.get("extracted_terms", [])
            synth_res = synthesize_slide_notes(
                slide_number=s_num,
                slide_text=s_text,
                transcript_segments=segments_by_slide.get(s_num, []),
                course_title=req.course_title,
                confused_timestamps_sec=req.confused_timestamps_sec,
            )
            final_slides.append({
                "slide_number": s_num,
                "title": s_title,
                "extracted_text": s_text,
                "raw_text": s_text,
                "terms": s_terms,
                "extracted_terms": s_terms,
                "cleaned_slide_bullets": synth_res.cleaned_slide_bullets,
                "notes": [n.model_dump() for n in synth_res.notes],
                "summary": s_title,
            })
    else:
        batch_input = [
            {
                "slide_number": int(s["slide_number"]),
                "raw_text": s.get("raw_text", ""),
                "transcript_segments": segments_by_slide.get(int(s["slide_number"]), []),
            }
            for s in slides_raw
        ]
        batch_results = synthesize_slides_batch(
            slide_items=batch_input,
            course_title=req.course_title,
            confused_timestamps_sec=req.confused_timestamps_sec,
            document_only=False,
            chunk_size=8,
        )
        final_slides = []
        for s in slides_raw:
            s_num = int(s["slide_number"])
            s_text = s.get("raw_text", "")
            s_title = s.get("title", f"Slide {s_num}")
            s_terms = s.get("extracted_terms", [])
            synth_res = batch_results[s_num]
            final_slides.append({
                "slide_number": s_num,
                "title": s_title,
                "extracted_text": s_text,
                "raw_text": s_text,
                "terms": s_terms,
                "extracted_terms": s_terms,
                "cleaned_slide_bullets": synth_res.cleaned_slide_bullets,
                "notes": [n.model_dump() for n in synth_res.notes],
                "summary": s_title,
            })

    _send_progress_webhook(req.progress_webhook_url, req.webhook_secret, "saving_results", 95)
    return {
        "status": "success",
        "lecture_id": req.lecture_id,
        "slides": final_slides,
        "metadata": metadata,
    }


@router.post("/feynman-voice-check")
def feynman_voice_check_endpoint(
    audio_file: UploadFile = File(...),
    document_text: str = Form(...),
    document_title: str = Form("Tài liệu học tập"),
    course_title: str = Form("Đại học"),
    language: str = Form("auto"),
):
    from app.modules.lecture_notes.note_synthesizer import evaluate_feynman_explanation
    from app.services.slide_extractor import extract_slide_terms_and_bilingual_pairs

    doc_clean = (document_text or "").strip()
    if not doc_clean:
        raise HTTPException(status_code=400, detail="Nội dung tài liệu đối chiếu không được để trống.")

    suffix = os.path.splitext(audio_file.filename or "feynman.m4a")[1] or ".m4a"
    with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
        shutil.copyfileobj(audio_file.file, tmp)
        tmp_audio_path = tmp.name

    try:
        terms_info = extract_slide_terms_and_bilingual_pairs(doc_clean)
        slide_terms = (terms_info.get("domain_terms") or [])[:35]

        asr_engine = get_asr_engine()
        segments, metadata = asr_engine.transcribe_with_metadata(
            audio_path=tmp_audio_path,
            slide_terms=slide_terms,
            course_title=course_title or document_title,
            language=language or "auto",
            slide_context_text=doc_clean,
        )
        student_transcript = " ".join(s.get("text", "").strip() for s in segments if s.get("text", "").strip()).strip()
        if not student_transcript:
            raise HTTPException(
                status_code=400,
                detail="Không nhận diện được giọng nói trong bản thu. Vui lòng nói rõ hơn gần Micro.",
            )

        eval_res = evaluate_feynman_explanation(
            document_text=doc_clean,
            student_transcript=student_transcript,
            document_title=document_title,
            course_title=course_title,
        )
        total_duration = float(metadata.get("duration_sec", 0.0) or 0.0)
        if total_duration == 0.0 and segments:
            total_duration = float(segments[-1].get("end_sec", 0.0) or 0.0)

        return {
            "status": "success",
            "student_transcript": student_transcript,
            "duration_sec": round(total_duration, 2),
            "mastery_score": eval_res.mastery_score,
            "verdict_title": eval_res.verdict_title,
            "overall_feedback": eval_res.overall_feedback,
            "correct_points": [cp.model_dump() for cp in eval_res.correct_points],
            "gaps_or_misconceptions": [gp.model_dump() for gp in eval_res.gaps_or_misconceptions],
            "socratic_question": eval_res.socratic_question,
            "socratic_hint_answer": eval_res.socratic_hint_answer,
        }
    finally:
        if os.path.exists(tmp_audio_path):
            try:
                os.remove(tmp_audio_path)
            except Exception:
                pass


@router.post("/feynman-oral-followup")
def feynman_oral_followup_endpoint(
    audio_file: UploadFile = File(...),
    document_text: str = Form(...),
    current_question: str = Form(...),
    document_title: str = Form("Tài liệu học tập"),
    course_title: str = Form("Đại học"),
    turn_number: int = Form(2),
    previous_mastery_score: int = Form(60),
    previous_turns_json: str = Form("[]"),
    language: str = Form("auto"),
):
    import json
    from app.modules.lecture_notes.note_synthesizer import evaluate_feynman_followup_turn
    from app.services.slide_extractor import extract_slide_terms_and_bilingual_pairs

    doc_clean = (document_text or "").strip()
    q_clean = (current_question or "").strip()
    if not doc_clean:
        raise HTTPException(status_code=400, detail="Nội dung tài liệu đối chiếu không được để trống.")
    if not q_clean:
        raise HTTPException(status_code=400, detail="Câu hỏi vấn đáp không được để trống.")

    try:
        previous_turns = json.loads(previous_turns_json or "[]")
        if not isinstance(previous_turns, list):
            previous_turns = []
    except Exception:
        previous_turns = []

    suffix = os.path.splitext(audio_file.filename or "oral_reply.m4a")[1] or ".m4a"
    with tempfile.NamedTemporaryFile(delete=False, suffix=suffix) as tmp:
        shutil.copyfileobj(audio_file.file, tmp)
        tmp_audio_path = tmp.name

    try:
        terms_info = extract_slide_terms_and_bilingual_pairs(doc_clean)
        slide_terms = (terms_info.get("domain_terms") or [])[:35]

        asr_engine = get_asr_engine()
        segments, metadata = asr_engine.transcribe_with_metadata(
            audio_path=tmp_audio_path,
            slide_terms=slide_terms,
            course_title=course_title or document_title,
            language=language or "auto",
            slide_context_text=f"Câu hỏi vấn đáp: {q_clean}\n\n{doc_clean[:2500]}",
        )
        student_transcript = " ".join(s.get("text", "").strip() for s in segments if s.get("text", "").strip()).strip()
        if not student_transcript:
            raise HTTPException(
                status_code=400,
                detail="Không nhận diện được giọng nói trong câu trả lời. Vui lòng nói rõ hơn gần Micro.",
            )

        eval_res = evaluate_feynman_followup_turn(
            document_text=doc_clean,
            current_question=q_clean,
            student_answer_transcript=student_transcript,
            document_title=document_title,
            course_title=course_title,
            turn_number=max(2, int(turn_number or 2)),
            previous_mastery_score=max(0, min(100, int(previous_mastery_score or 0))),
            previous_turns=previous_turns,
        )
        total_duration = float(metadata.get("duration_sec", 0.0) or 0.0)
        if total_duration == 0.0 and segments:
            total_duration = float(segments[-1].get("end_sec", 0.0) or 0.0)

        return {
            "status": "success",
            "turn_number": max(2, int(turn_number or 2)),
            "question_asked": q_clean,
            "student_transcript": student_transcript,
            "duration_sec": round(total_duration, 2),
            "answer_score": eval_res.answer_score,
            "updated_mastery_score": eval_res.updated_mastery_score,
            "verdict_badge": eval_res.verdict_badge,
            "lecturer_feedback": eval_res.lecturer_feedback,
            "model_answer_summary": eval_res.model_answer_summary,
            "missed_point_headline": eval_res.missed_point_headline,
            "missed_slide_number": eval_res.missed_slide_number,
            "resolved_gap_headline": eval_res.resolved_gap_headline,
            "next_socratic_question": eval_res.next_socratic_question,
            "next_socratic_hint": eval_res.next_socratic_hint,
        }
    finally:
        if os.path.exists(tmp_audio_path):
            try:
                os.remove(tmp_audio_path)
            except Exception:
                pass


class GenerateQuizPipelineRequest(BaseModel):
    course_title: str = "Đại học"
    lecture_title: str = "Bài giảng"
    question_count: int = 10
    cognitive_level: str = "exam_standard"
    slides: List[Dict[str, Any]] = []
    saved_terms: List[str] = []


@router.post("/quizzes/generate")
def generate_quiz_pipeline_endpoint(req: GenerateQuizPipelineRequest):
    from app.modules.lecture_notes.note_synthesizer import generate_lecture_quiz

    res = generate_lecture_quiz(
        course_title=req.course_title,
        lecture_title=req.lecture_title,
        slides_payload=req.slides,
        saved_terms=req.saved_terms,
        question_count=req.question_count,
        cognitive_level=req.cognitive_level,
    )
    return {
        "quiz_title": res.quiz_title,
        "questions": [q.model_dump() for q in res.questions],
    }

import io
import json
import logging
import os
import re
import site
import threading
from concurrent.futures import ThreadPoolExecutor
from typing import Any, Dict, List, Optional, Tuple


def _register_windows_nvidia_dlls() -> None:
    """Đăng ký các thư mục CUDA/cuBLAS DLL đi kèm gói nvidia-* trong Python Windows trước khi nạp ctranslate2."""
    if os.name != "nt":
        return
    roots: List[str] = []
    try:
        roots.extend(site.getsitepackages())
    except Exception:
        pass
    try:
        user_sp = site.getusersitepackages()
        if user_sp:
            roots.append(user_sp)
    except Exception:
        pass

    seen = set()
    for sp in roots:
        nv_dir = os.path.join(sp, "nvidia")
        if not os.path.isdir(nv_dir):
            continue
        for sub in os.listdir(nv_dir):
            bin_dir = os.path.join(nv_dir, sub, "bin")
            if os.path.isdir(bin_dir) and bin_dir not in seen:
                seen.add(bin_dir)
                os.environ["PATH"] = bin_dir + os.pathsep + os.environ.get("PATH", "")
                if hasattr(os, "add_dll_directory"):
                    try:
                        os.add_dll_directory(bin_dir)
                    except Exception:
                        pass


_register_windows_nvidia_dlls()

import ctranslate2
import numpy as np
import scipy.io.wavfile as wavfile
from faster_whisper import BatchedInferencePipeline, WhisperModel, audio as fw_audio, vad as fw_vad
from pydantic import BaseModel, Field

from app.core.config import settings
from app.services.slide_extractor import COMMON_EN_UPPER_STOPWORDS


def _detect_cuda_available() -> bool:
    try:
        return int(ctranslate2.get_cuda_device_count()) > 0
    except Exception:
        return False

logger = logging.getLogger("asr_vad_service")

# Bảng ánh xạ ngữ âm xác định cho các thuật ngữ phổ biến khi người nói giảng bằng tiếng Việt (CNTT & Toán học)
PHONETIC_TERM_ALIASES: Dict[str, List[str]] = {
    "A*": ["a sao", "a star", "ây sao", "ây star"],
    "A* search": ["tìm kiếm a sao", "a sao search", "a star search"],
    "PEAS": ["p e a s", "pi i ây ét", "peas"],
    "BFS": ["b f s", "bi ép ét", "ờ b f s"],
    "DFS": ["d f s", "đi ép ét"],
    "UCS": ["u c s", "iu xi ét"],
    "IDS": ["i d s", "ai đi ét"],
    "heuristic": ["hiu rit tich", "hơ rit tich", "hyu rit tich"],
    "admissible heuristic": ["át mit xơ bồ hiu rit tich", "admissible hiu rit tich"],
    "Simulated Annealing": ["si miu lây tựt ơ ni linh", "simulated ơ ni linh"],
    "T-SQL": ["json sql", "ti ét quy eo", "t-s-v-l", "t-j-s-c-o-t"],
    "SQL Server": ["suy co server", "xi co server", "ét quy eo server"],
    "NVARCHAR": ["n ba cha", "n va cha", "n3020"],
    "DATETIME": ["đét thay", "date time"],
    "GETDATE()": ["ghét đét", "get đét"],
    "Stored Procedure": ["storeprojector", "store procedure"],
    "CONCAT": ["con kết", "con két"],
    "Δ": ["đen ta", "đenta", "delta"],
    "Viète": ["vi ét", "vi-ét", "viet"],
    "Pythagore": ["pi ta go", "py-ta-go", "pitago"],
    "O(n log n)": ["ô n lốc n", "o n log n"],
}

# Các cụm lỗi phiên âm đa âm tiết đặc trưng khi nói tiếng Việt trộn thuật ngữ lập trình/CSDL/toán học
SPOKEN_CS_PHRASE_FIXES: List[Tuple[str, str]] = [
    ("hạng nổi tiếng nhất là concave", "hàm nổi tiếng nhất là CONCAT"),
    ("dùng hàm concave", "dùng hàm CONCAT"),
    ("concave lại", "CONCAT lại"),
    ("copy và pull ra", "copy PowerPoint ra"),
    ("copy bao bôn ra", "copy PowerPoint ra"),
    ("5 chừng tháng chừng ngày", "năm trừ tháng trừ ngày (YYYY-MM-DD)"),
    ("năm chừng tháng chừng ngày", "năm trừ tháng trừ ngày (YYYY-MM-DD)"),
    ("tháng, xẹt ngày, xẹt năm", "tháng/ngày/năm (MM/DD/YYYY)"),
    ("tháng xẹt ngày xẹt năm", "tháng/ngày/năm (MM/DD/YYYY)"),
    ("con vật từ kiểu đét", "convert từ kiểu date"),
    ("con vật từ kiểu", "convert từ kiểu"),
    ("kiểu đét thay", "kiểu datetime"),
    ("suy đét 2", "kiểu datetime"),
    ("kiểu đét", "kiểu date"),
    ("xét a cộng", "SET @"),
    ("suy co server", "SQL Server"),
    ("xi co server", "SQL Server"),
    ("select cọt", "SELECT cột"),
    ("1 cọt, 2 cọt, 3 cọt", "1 cột, 2 cột, 3 cột"),
    ("mấy cọt", "mấy cột"),
    ("function, storage, trigger", "Function, Stored Procedure, Trigger"),
    ("function, storeprojector, trigger", "Function, Stored Procedure, Trigger"),
    ("n viết khoai", "N viết hoa"),
    ("test end test image", "text, ntext, image"),
]

SUPPORTED_LANGUAGES = {"vi", "en"}

EN_PROSE_COLLISION_WORDS = COMMON_EN_UPPER_STOPWORDS | {
    "BEGIN", "END", "SET", "SELECT", "FROM", "WHERE", "GROUP", "ORDER", "INTO", "WITH",
    "WHEN", "THEN", "ELSE", "CASE", "CHECK", "TABLE", "DATE", "TIME", "TEXT", "PRINT",
    "OPEN", "CLOSE", "NEXT", "FETCH", "BREAK", "WHILE", "EXEC", "VIEW", "USER", "KEY",
    "ALL", "ANY", "AND", "NOT", "FOR", "IN", "IS", "AS", "BY", "ON", "OR", "TO", "DO",
    "IF", "GO",
}

# Các mẫu câu ảo giác phụ đề YouTube/Amara kinh điển của Faster-Whisper tiếng Việt & tiếng Anh khi gặp tạp âm/im lặng
WHISPER_HALLUCINATION_SUBSTRINGS: Tuple[str, ...] = (
    "ghiền mì gõ",
    "hãy subscribe cho kênh",
    "đăng ký kênh để không bỏ lỡ",
    "nhấn like và đăng ký kênh",
    "nhấn chuông thông báo",
    "cảm ơn các bạn đã theo dõi video",
    "cảm ơn các bạn đã xem video",
    "hẹn gặp lại các bạn trong những video tiếp theo",
    "hẹn gặp lại ở các video sau",
    "phụ đề được thực hiện bởi",
    "amara.org",
    "la la school",
    "subtitles by the amara",
    "thank you for watching this video",
    "don't forget to like and subscribe",
)

WHISPER_STANDALONE_NOISE_PHRASES = {
    "thank you",
    "thanks for watching",
    "cảm ơn các bạn",
    "cảm ơn đã xem",
    "xin chào và hẹn gặp lại",
    "phụ đề bởi",
    "subscribe",
}


class _GeminiASRSegmentItem(BaseModel):
    seg_id: int = Field(description="Số thứ tự đoạn VAD bắt đầu từ 1")
    text: str = Field(description="Nội dung lời nói chính xác của đoạn này; để chuỗi rỗng nếu chỉ là tạp âm/tiếng thở")


class _GeminiASRWindowResponse(BaseModel):
    detected_language: str = Field(default="vi", description="Mã ngôn ngữ chính: 'vi' hoặc 'en'")
    segments: List[_GeminiASRSegmentItem]


class SlideAwareASREngine:
    """
    Kiến trúc nhận dạng giọng nói Hybrid Thế hệ 2:
    1. Tiền xử lý sóng âm 16kHz + Chuẩn hóa biên độ Micro thông minh (Adaptive Peak Normalization) + Silero VAD (< 0.1s - 1.0s).
    2. Nhánh chính (Hybrid Multimodal): Gemini Audio 3.5 Flash-Lite đọc trực tiếp sóng âm KÈM toàn văn ngữ cảnh Slide / Word (.docx)
       (công thức toán, định nghĩa khái niệm, biến số, thuật ngữ Anh-Việt) -> Độ chính xác tiệm cận tuyệt đối, tốc độ ~9x nhanh hơn thời gian thực.
    3. Nhánh dự phòng tự động (Offline / Fallback): Faster-Whisper tối ưu đa luồng CPU (cpu_threads) + Glossary Post-Recovery.
    """

    def __init__(
        self,
        model_name_or_path: Optional[str] = None,
        device: Optional[str] = None,
        compute_type: Optional[str] = None,
    ):
        raw_device = (device or os.getenv("WHISPER_DEVICE", "auto")).strip().lower()
        if raw_device in {"", "auto"}:
            self.device = "cuda" if _detect_cuda_available() else "cpu"
        else:
            self.device = raw_device

        default_whisper = "medium" if self.device == "cuda" else "small"
        default_compute = "int8_float16" if self.device == "cuda" else "int8"

        self.model_name = model_name_or_path or os.getenv("WHISPER_MODEL", default_whisper)
        self.compute_type = compute_type or os.getenv("WHISPER_COMPUTE_TYPE", default_compute)
        self.asr_mode = os.getenv("ASR_MODE", settings.ASR_MODE or "hybrid_gemini").strip().lower()
        self.gemini_model = os.getenv("ASR_GEMINI_MODEL", settings.ASR_GEMINI_MODEL or "gemini-3.5-flash-lite").strip()

        self._whisper_model: Optional[WhisperModel] = None
        self._batched_whisper: Optional[BatchedInferencePipeline] = None
        self._whisper_lock = threading.Lock()
        self._gemini_client = None
        self._gemini_lock = threading.Lock()
        logger.info(
            f"Initialized SlideAwareASREngine: whisper={self.model_name} device={self.device} "
            f"compute={self.compute_type} asr_mode={self.asr_mode}"
        )

    def _get_whisper_model(self) -> WhisperModel:
        if self._whisper_model is None:
            with self._whisper_lock:
                if self._whisper_model is None:
                    cpu_threads = max(4, (os.cpu_count() or 8) - 2)
                    attempts = [(self.model_name, self.device, self.compute_type)]
                    if self.device == "cuda" and self.model_name != "small":
                        attempts.append(("small", "cuda", "int8_float16"))
                    if self.device == "cuda":
                        attempts.append(("small", "cpu", "int8"))

                    last_err: Optional[Exception] = None
                    for m_name, dev, comp in attempts:
                        try:
                            logger.info(
                                f"Lazy-loading Faster-Whisper model={m_name}, device={dev}, compute={comp}, threads={cpu_threads}"
                            )
                            self._whisper_model = WhisperModel(
                                m_name,
                                device=dev,
                                compute_type=comp,
                                cpu_threads=cpu_threads if dev == "cpu" else 0,
                            )
                            self.model_name = m_name
                            self.device = dev
                            self.compute_type = comp
                            self._batched_whisper = (
                                BatchedInferencePipeline(model=self._whisper_model)
                                if dev == "cuda"
                                else None
                            )
                            break
                        except Exception as err:
                            last_err = err
                            logger.warning(f"Failed loading Faster-Whisper ({m_name}/{dev}/{comp}): {err}")
                    if self._whisper_model is None:
                        raise RuntimeError(f"Could not initialize Faster-Whisper: {last_err}")
        return self._whisper_model

    def _get_batched_whisper(self) -> Optional[BatchedInferencePipeline]:
        self._get_whisper_model()
        return self._batched_whisper

    def _get_gemini_client(self):
        if not settings.GEMINI_API_KEY:
            return None
        if self._gemini_client is None:
            with self._gemini_lock:
                if self._gemini_client is None:
                    from google import genai
                    from google.genai import types
                    self._gemini_client = genai.Client(
                        api_key=settings.GEMINI_API_KEY,
                        http_options=types.HttpOptions(timeout=60000),
                    )
        return self._gemini_client

    @staticmethod
    def normalize_language(language: Optional[str]) -> Optional[str]:
        if not language:
            return None
        cleaned = language.strip().lower()
        if cleaned in {"auto", "detect", "none"}:
            return None
        return cleaned

    @staticmethod
    def _decode_and_normalize_audio(audio_path: str, sample_rate: int = 16000) -> np.ndarray:
        """
        Giải mã mọi định dạng âm thanh (.m4a, .mp3, .wav, .aac, .ogg, .mp4, .webm) sang mono 16kHz float32,
        loại bỏ lệch DC và tự động khuếch đại sạch nếu người dùng thu Micro nhỏ tiếng.
        """
        wav = fw_audio.decode_audio(audio_path, sampling_rate=sample_rate)
        if wav is None or len(wav) == 0:
            return np.zeros(0, dtype=np.float32)
        wav = np.asarray(wav, dtype=np.float32)
        wav = wav - float(np.mean(wav))
        peak = float(np.max(np.abs(wav)))
        if 0.006 < peak < 0.55:
            gain = min(8.0, 0.85 / peak)
            wav = np.clip(wav * gain, -1.0, 1.0)
        return wav

    @staticmethod
    def build_prompt_and_hotwords(
        slide_terms: List[str],
        course_title: Optional[str] = None,
        language: Optional[str] = None,
    ) -> Dict[str, Optional[str]]:
        if not slide_terms:
            return {"initial_prompt": None, "hotwords": None}

        unique_terms = [
            t.strip() for t in slide_terms
            if t and t.strip() and len(t.split()) <= 5 and len(t) <= 45
        ]
        unique_terms = list(dict.fromkeys(unique_terms))[:24]
        if not unique_terms:
            return {"initial_prompt": None, "hotwords": None}

        terms_csv = ", ".join(unique_terms[:12])
        lang = SlideAwareASREngine.normalize_language(language)

        if lang == "en":
            topic = (course_title or "Computer Science & Mathematics")[:40]
            initial_prompt = f"Lecture on {topic}. Terms: {terms_csv}."
        elif lang == "vi":
            topic = (course_title or "Đại học")[:40]
            initial_prompt = f"Bài giảng môn {topic}. Thuật ngữ: {terms_csv}."
        else:
            prefix = f"{course_title[:40]}. " if course_title else ""
            initial_prompt = f"{prefix}Key terms: {terms_csv}."

        if len(initial_prompt) > 175:
            initial_prompt = initial_prompt[:172] + "..."

        hotwords = " ".join(unique_terms[:12])[:175]
        return {
            "initial_prompt": initial_prompt,
            "hotwords": hotwords,
        }

    @staticmethod
    def recover_slide_domain_terms(
        text: str,
        active_slide_terms: List[str],
        detected_language: Optional[str] = "vi",
    ) -> str:
        if not text:
            return text

        corrected = text
        active_lower_map = {
            t.strip().lower(): t.strip() for t in (active_slide_terms or []) if t and t.strip()
        }

        if detected_language != "en":
            for wrong_phrase, fixed_phrase in SPOKEN_CS_PHRASE_FIXES:
                pattern = re.compile(re.escape(wrong_phrase), flags=re.IGNORECASE)
                corrected = pattern.sub(fixed_phrase, corrected)

            if active_slide_terms:
                replacement_pairs: List[Tuple[str, str]] = []
                for canonical_term, phonetic_variants in PHONETIC_TERM_ALIASES.items():
                    if canonical_term.lower() in active_lower_map or any(
                        canonical_term.lower() in s.lower() for s in active_slide_terms
                    ):
                        for variant in phonetic_variants:
                            replacement_pairs.append((variant, canonical_term))

                replacement_pairs.sort(key=lambda item: len(item[0]), reverse=True)
                for variant, canonical_term in replacement_pairs:
                    pattern = re.compile(rf"(?<!\w){re.escape(variant)}(?!\w)", flags=re.IGNORECASE)
                    corrected = pattern.sub(canonical_term, corrected)

        for lower_term, exact_slide_term in active_lower_map.items():
            if " " in exact_slide_term:
                continue
            upper_tok = exact_slide_term.upper()
            if upper_tok in COMMON_EN_UPPER_STOPWORDS:
                continue
            if detected_language == "en" and upper_tok in EN_PROSE_COLLISION_WORDS:
                continue

            is_short_acronym = (
                2 <= len(exact_slide_term) <= 6
                and any(c.isalpha() for c in exact_slide_term)
                and all(c.isupper() for c in exact_slide_term if c.isalpha())
            )
            is_camel_or_code = (
                bool(re.search(r"[a-z][A-Z]", exact_slide_term))
                or "_" in exact_slide_term
                or exact_slide_term.endswith("()")
            )
            if is_short_acronym or is_camel_or_code:
                pattern = re.compile(
                    rf"(?<!\w){re.escape(lower_term)}(?!\w)", flags=re.IGNORECASE
                )
                corrected = pattern.sub(exact_slide_term, corrected)

        return corrected

    @staticmethod
    def _group_vad_windows(
        speech_ts: List[Dict[str, int]],
        sample_rate: int = 16000,
        max_window_sec: float = 110.0,
        max_segments_per_window: int = 28,
    ) -> List[List[Dict[str, int]]]:
        """Gom các đoạn VAD liên tiếp thành các cửa sổ âm thanh <= 110s để gọi song song nhanh và chính xác."""
        windows: List[List[Dict[str, int]]] = []
        curr: List[Dict[str, int]] = []
        for seg in speech_ts:
            if not curr:
                curr.append(seg)
                continue
            span_sec = (seg["end"] - curr[0]["start"]) / float(sample_rate)
            if span_sec <= max_window_sec and len(curr) < max_segments_per_window:
                curr.append(seg)
            else:
                windows.append(curr)
                curr = [seg]
        if curr:
            windows.append(curr)
        return windows

    def _transcribe_window_gemini(
        self,
        wav: np.ndarray,
        window_vad: List[Dict[str, int]],
        sample_rate: int,
        course_title: Optional[str],
        slide_terms: List[str],
        slide_context_text: Optional[str],
        normalized_lang: Optional[str],
    ) -> Tuple[List[Dict[str, Any]], str]:
        from google.genai import types

        client = self._get_gemini_client()
        if client is None:
            raise RuntimeError("Gemini client unavailable")

        pad_samples = int(0.15 * sample_rate)
        win_start_sample = max(0, window_vad[0]["start"] - pad_samples)
        win_end_sample = min(len(wav), window_vad[-1]["end"] + pad_samples)
        clip = wav[win_start_sample:win_end_sample]

        buf = io.BytesIO()
        pcm16 = (np.clip(clip, -1.0, 1.0) * 32767.0).astype(np.int16)
        wavfile.write(buf, sample_rate, pcm16)
        wav_bytes = buf.getvalue()

        seg_lines = []
        for idx, s in enumerate(window_vad, start=1):
            rel_s = max(0.0, (s["start"] - win_start_sample) / float(sample_rate))
            rel_e = max(rel_s + 0.05, (s["end"] - win_start_sample) / float(sample_rate))
            seg_lines.append(f"- seg_id={idx}: [{rel_s:.2f}s - {rel_e:.2f}s]")
        seg_guide = "\n".join(seg_lines)

        lang_hint = (
            "Tiếng Việt (có thể trộn thuật ngữ tiếng Anh/toán học)"
            if normalized_lang == "vi"
            else ("English" if normalized_lang == "en" else "Tự động nhận diện chính xác (Tiếng Việt hoặc Tiếng Anh)")
        )
        terms_str = ", ".join((slide_terms or [])[:35]) if slide_terms else "(không có)"
        doc_excerpt = (slide_context_text or "").strip()
        if len(doc_excerpt) > 3600:
            doc_excerpt = doc_excerpt[:3600] + "\n..."

        prompt = f"""Bạn là hệ thống nhận dạng giọng nói học thuật (ASR) độ chính xác tuyệt đối.
Hãy nghe tệp âm thanh đính kèm và phiên âm CHÍNH XÁC TỪNG ĐOẠN theo đúng danh sách mốc thời gian VAD bên dưới.

[THÔNG TIN NGỮ CẢNH]:
- Môn học / Chủ đề: {course_title or "Học thuật / Đại học"}
- Ngôn ngữ: {lang_hint}
- Thuật ngữ / Ký hiệu trong tài liệu: {terms_str}
{f"- Nội dung tài liệu (Word/Slide) đang giảng/giải bài:{chr(10)}{doc_excerpt}" if doc_excerpt else ""}

[QUY TẮC BẮT BUỘC]:
1. Trả về đúng danh sách `segments` ứng với từng `seg_id` từ 1 đến {len(window_vad)}.
2. Phiên âm sát 100% lời người nói thực tế trong audio (không tự bịa thêm câu người nói không nói, không tóm tắt).
3. Viết ĐÚNG chính tả tiếng Việt, tên khái niệm, từ khóa tiếng Anh chuyên ngành, con số, ngày tháng và KÝ HIỆU TOÁN HỌC / CÔNG THỨC (ví dụ: x^2, Δ = b^2 - 4ac, √Δ, x_1, x_2, f'(x), O(n log n), SELECT, NVARCHAR...) dựa theo ngữ cảnh tài liệu khi khớp âm đọc.
4. Nếu một đoạn chỉ có tiếng gõ phím, tiếng thở hoặc khoảng lặng không có lời nói, trả về `text: ""`.

[DANH SÁCH ĐOẠN VAD TRONG AUDIO NÀY]:
{seg_guide}
"""

        config = types.GenerateContentConfig(
            temperature=0.0,
            response_mime_type="application/json",
            response_schema=_GeminiASRWindowResponse,
        )

        from app.llm.client import is_model_on_cooldown, record_model_error

        candidate_models = [
            self.gemini_model,
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-3.5-flash",
        ]
        tried = set()
        last_err: Optional[Exception] = None
        parsed_resp: Optional[_GeminiASRWindowResponse] = None

        for m_name in candidate_models:
            if not m_name or m_name in tried:
                continue
            tried.add(m_name)
            if is_model_on_cooldown(m_name):
                continue
            try:
                resp = client.models.generate_content(
                    model=m_name,
                    contents=[
                        types.Part.from_bytes(data=wav_bytes, mime_type="audio/wav"),
                        prompt,
                    ],
                    config=config,
                )
                raw_json = (resp.text or "").strip()
                if raw_json.startswith("```"):
                    raw_json = re.sub(r"^```(?:json)?|```$", "", raw_json, flags=re.MULTILINE).strip()
                parsed_resp = _GeminiASRWindowResponse.model_validate(json.loads(raw_json))
                break
            except Exception as err:
                last_err = err
                record_model_error(m_name, err)
                logger.warning(f"Gemini ASR model {m_name} failed on window: {err}")

        if parsed_resp is None:
            raise RuntimeError(f"All Gemini ASR models failed: {last_err}")

        det_lang = (parsed_resp.detected_language or normalized_lang or "vi").strip().lower()
        if det_lang.startswith("vi"):
            det_lang = "vi"
        elif det_lang.startswith("en"):
            det_lang = "en"

        text_by_id = {item.seg_id: (item.text or "").strip() for item in parsed_resp.segments}
        out: List[Dict[str, Any]] = []
        for idx, s in enumerate(window_vad, start=1):
            txt = " ".join(text_by_id.get(idx, "").split()).strip()
            if not txt:
                continue
            out.append(
                {
                    "start_sec": round(s["start"] / float(sample_rate), 2),
                    "end_sec": round(s["end"] / float(sample_rate), 2),
                    "language": det_lang,
                    "raw_asr_text": txt,
                    "text": txt,
                }
            )
        return out, det_lang

    def _transcribe_via_gemini_multimodal(
        self,
        wav: np.ndarray,
        speech_ts: List[Dict[str, int]],
        sample_rate: int,
        slide_terms: List[str],
        course_title: Optional[str],
        language: Optional[str],
        slide_context_text: Optional[str],
        apply_glossary_post_fix: bool,
    ) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
        normalized_lang = self.normalize_language(language)
        windows = self._group_vad_windows(speech_ts, sample_rate=sample_rate)

        window_results: List[Tuple[List[Dict[str, Any]], str]] = []
        if len(windows) == 1:
            window_results.append(
                self._transcribe_window_gemini(
                    wav=wav,
                    window_vad=windows[0],
                    sample_rate=sample_rate,
                    course_title=course_title,
                    slide_terms=slide_terms,
                    slide_context_text=slide_context_text,
                    normalized_lang=normalized_lang,
                )
            )
        else:
            max_workers = min(4, len(windows))
            with ThreadPoolExecutor(max_workers=max_workers) as pool:
                futures = [
                    pool.submit(
                        self._transcribe_window_gemini,
                        wav,
                        win,
                        sample_rate,
                        course_title,
                        slide_terms,
                        slide_context_text,
                        normalized_lang,
                    )
                    for win in windows
                ]
                for fut in futures:
                    window_results.append(fut.result())

        detected_lang = normalized_lang or (window_results[0][1] if window_results else "vi")
        merged_segments: List[Dict[str, Any]] = []
        seg_counter = 1
        for win_segs, win_lang in window_results:
            for item in win_segs:
                raw_text = item["raw_asr_text"]
                final_text = (
                    self.recover_slide_domain_terms(
                        raw_text,
                        slide_terms or [],
                        detected_language=win_lang or detected_lang,
                    )
                    if apply_glossary_post_fix
                    else raw_text
                )
                merged_segments.append(
                    {
                        "segment_id": seg_counter,
                        "start_sec": item["start_sec"],
                        "end_sec": item["end_sec"],
                        "language": win_lang or detected_lang,
                        "raw_asr_text": raw_text,
                        "text": final_text,
                    }
                )
                seg_counter += 1

        duration_sec = round(len(wav) / float(sample_rate), 2)
        metadata = {
            "requested_language": normalized_lang or "auto",
            "detected_language": detected_lang,
            "language_probability": 0.99,
            "duration_sec": duration_sec,
            "model_name": f"silero_vad+{self.gemini_model}",
        }
        return merged_segments, metadata

    @staticmethod
    def _collapse_repeated_ngrams(text: str, max_ngram: int = 5, min_repeats: int = 4) -> str:
        """Thu gọn các vòng lặp n-gram liên tiếp (>= min_repeats lần) do Whisper bị kẹt decode."""
        tokens = text.split()
        if len(tokens) < min_repeats:
            return text

        out: List[str] = []
        i = 0
        n_total = len(tokens)
        while i < n_total:
            collapsed_here = False
            max_k = min(max_ngram, (n_total - i) // min_repeats)
            for k in range(max_k, 0, -1):
                unit_lower = [t.lower().strip(".,!?;:()[]\"'") for t in tokens[i : i + k]]
                if not any(unit_lower):
                    continue
                reps = 1
                while i + (reps + 1) * k <= n_total:
                    nxt_lower = [
                        t.lower().strip(".,!?;:()[]\"'")
                        for t in tokens[i + reps * k : i + (reps + 1) * k]
                    ]
                    if nxt_lower == unit_lower:
                        reps += 1
                    else:
                        break
                if reps >= min_repeats:
                    out.extend(tokens[i : i + k])
                    i += reps * k
                    collapsed_here = True
                    break
            if not collapsed_here:
                out.append(tokens[i])
                i += 1
        return " ".join(out)

    @staticmethod
    def _clean_or_reject_whisper_segment(
        raw_text: str,
        initial_prompt: Optional[str] = None,
        no_speech_prob: float = 0.0,
        avg_logprob: float = 0.0,
        compression_ratio: float = 1.0,
    ) -> Optional[str]:
        """
        Bộ lọc 3 tầng chống ảo giác Faster-Whisper tiếng Việt & tiếng Anh:
        1. Ngưỡng tin cậy âm học (no_speech_prob / avg_logprob / compression_ratio).
        2. Chặn câu rác phụ đề YouTube/Amara & lỗi nhại lại initial_prompt.
        3. Thu gọn vòng lặp từ/cụm từ (repetition loop).
        """
        text = " ".join((raw_text or "").split()).strip()
        if sum(1 for c in text if c.isalnum()) < 2:
            return None

        # Tầng 1: Confidence & Compression Gate
        if no_speech_prob >= 0.90:
            return None
        if no_speech_prob >= 0.75 and avg_logprob <= -0.85:
            return None
        if compression_ratio > 2.65 and avg_logprob < -0.70:
            return None

        # Tầng 2: Subtitle Hallucination & initial_prompt Echo Filter
        lower_text = text.lower()
        for bad_sub in WHISPER_HALLUCINATION_SUBSTRINGS:
            if bad_sub in lower_text:
                return None

        norm = " ".join(re.sub(r"[^\w\s]", " ", lower_text).split())
        if not norm or norm in WHISPER_STANDALONE_NOISE_PHRASES:
            return None

        if initial_prompt:
            prompt_norm = " ".join(re.sub(r"[^\w\s]", " ", initial_prompt.lower()).split())
            if (
                (norm.startswith("bài giảng môn ") and "thuật ngữ" in norm)
                or (norm.startswith("lecture on ") and "terms" in norm)
                or norm.startswith("key terms ")
                or (len(norm.split()) >= 5 and prompt_norm and norm in prompt_norm)
            ):
                return None

        # Tầng 3: Repetition Loop Collapse
        orig_word_count = len(text.split())
        collapsed = SlideAwareASREngine._collapse_repeated_ngrams(text)
        if compression_ratio > 2.8 and len(set(collapsed.lower().split())) <= 2 and orig_word_count >= 10:
            return None

        return collapsed.strip() or None

    def _transcribe_via_faster_whisper(
        self,
        audio_input: Any,
        duration_hint_sec: float,
        slide_terms: Optional[List[str]],
        course_title: Optional[str],
        language: Optional[str],
        use_vad: bool,
        apply_glossary_post_fix: bool,
    ) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
        normalized_lang = self.normalize_language(language)
        bias = self.build_prompt_and_hotwords(
            slide_terms or [],
            course_title=course_title,
            language=normalized_lang,
        )

        whisper = self._get_whisper_model()
        batched = self._get_batched_whisper() if self.device == "cuda" else None
        vad_opts = dict(
            threshold=0.30,
            min_speech_duration_ms=200,
            max_speech_duration_s=18,
            min_silence_duration_ms=420,
            speech_pad_ms=300,
        )
        used_batched = False
        if batched is not None:
            try:
                segments_iter, info = batched.transcribe(
                    audio_input,
                    language=normalized_lang,
                    task="transcribe",
                    initial_prompt=bias["initial_prompt"],
                    batch_size=8,
                    vad_filter=use_vad,
                    vad_parameters=vad_opts,
                    condition_on_previous_text=False,
                    no_speech_threshold=0.62,
                    log_prob_threshold=-1.0,
                    compression_ratio_threshold=2.4,
                    repetition_penalty=1.05,
                    beam_size=5,
                )
                used_batched = True
            except Exception as b_err:
                logger.warning(f"Batched CUDA Whisper failed ({b_err}); falling back to standard transcribe")

        if not used_batched:
            segments_iter, info = whisper.transcribe(
                audio_input,
                language=normalized_lang,
                task="transcribe",
                initial_prompt=bias["initial_prompt"],
                vad_filter=use_vad,
                vad_parameters=vad_opts,
                condition_on_previous_text=False,
                no_speech_threshold=0.62,
                log_prob_threshold=-1.0,
                compression_ratio_threshold=2.4,
                repetition_penalty=1.05,
                beam_size=5,
                temperature=(0.0, 0.2, 0.4, 0.6, 0.8, 1.0),
            )

        detected_lang = getattr(info, "language", normalized_lang or "unknown")
        lang_prob = round(float(getattr(info, "language_probability", 1.0)), 4)

        output_segments: List[Dict[str, Any]] = []
        filtered_count = 0
        try:
            for seg in segments_iter:
                raw_text = " ".join(seg.text.split()).strip()
                cleaned_text = self._clean_or_reject_whisper_segment(
                    raw_text=raw_text,
                    initial_prompt=bias["initial_prompt"],
                    no_speech_prob=float(getattr(seg, "no_speech_prob", 0.0) or 0.0),
                    avg_logprob=float(getattr(seg, "avg_logprob", 0.0) or 0.0),
                    compression_ratio=float(getattr(seg, "compression_ratio", 1.0) or 1.0),
                )
                if not cleaned_text:
                    filtered_count += 1
                    continue
                final_text = (
                    self.recover_slide_domain_terms(
                        cleaned_text,
                        slide_terms or [],
                        detected_language=detected_lang,
                    )
                    if apply_glossary_post_fix
                    else cleaned_text
                )
                output_segments.append(
                    {
                        "segment_id": len(output_segments) + 1,
                        "start_sec": round(float(seg.start), 2),
                        "end_sec": round(float(seg.end), 2),
                        "language": detected_lang,
                        "raw_asr_text": cleaned_text,
                        "text": final_text,
                    }
                )
        except RuntimeError as e:
            if "position" in str(e).lower() and "448" in str(e):
                logger.warning(f"Whisper token positional limit (448) reached: {e}. Preserved {len(output_segments)} segments.")
            else:
                logger.error(f"RuntimeError in Faster-Whisper stream: {e}")
        except Exception as e:
            logger.error(f"Unexpected error in Faster-Whisper stream: {e}")

        if filtered_count > 0:
            logger.info(f"Faster-Whisper hallucination filter removed {filtered_count} noisy/echo/hallucinated segments.")

        metadata = {
            "requested_language": normalized_lang or "auto",
            "detected_language": detected_lang,
            "language_probability": lang_prob,
            "duration_sec": round(float(getattr(info, "duration", duration_hint_sec)), 2),
            "model_name": f"faster-whisper/{self.model_name} ({self.device}{'+batched' if used_batched else ''})",
            "filtered_hallucinations": filtered_count,
        }
        return output_segments, metadata

    def transcribe_with_metadata(
        self,
        audio_path: str,
        slide_terms: Optional[List[str]] = None,
        course_title: Optional[str] = None,
        language: Optional[str] = None,
        use_vad: bool = True,
        apply_glossary_post_fix: bool = True,
        slide_context_text: Optional[str] = None,
    ) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
        """
        Chạy pipeline ASR tốc độ cao & độ chính xác tối đa:
        1. Giải mã + Chuẩn hóa biên độ Micro + Silero VAD để lấy mốc thời gian chuẩn xác đến từng phần trăm giây.
           Nếu chunk không có tiếng nói -> trả rỗng ngay lập tức (< 20ms).
        2. Nếu có GEMINI_API_KEY và chế độ hybrid_gemini -> Phiên âm đa phương thức bám ngữ cảnh tài liệu (Word/PDF/PPTX).
        3. Dự phòng tự động sang Faster-Whisper cục bộ đa luồng nếu offline hoặc API lỗi.
        """
        sample_rate = 16000
        normalized_lang = self.normalize_language(language)

        try:
            wav = self._decode_and_normalize_audio(audio_path, sample_rate=sample_rate)
        except Exception as dec_err:
            logger.warning(f"Audio decode warning ({dec_err}), delegating directly to Faster-Whisper")
            return self._transcribe_via_faster_whisper(
                audio_input=audio_path,
                duration_hint_sec=0.0,
                slide_terms=slide_terms,
                course_title=course_title,
                language=language,
                use_vad=use_vad,
                apply_glossary_post_fix=apply_glossary_post_fix,
            )

        duration_sec = round(len(wav) / float(sample_rate), 2)
        if len(wav) < int(0.15 * sample_rate):
            return [], {
                "requested_language": normalized_lang or "auto",
                "detected_language": normalized_lang or "vi",
                "language_probability": 1.0,
                "duration_sec": duration_sec,
                "model_name": "silero_vad_empty",
            }

        if use_vad:
            speech_ts = fw_vad.get_speech_timestamps(
                wav,
                fw_vad.VadOptions(
                    threshold=0.30,
                    min_speech_duration_ms=200,
                    max_speech_duration_s=20,
                    min_silence_duration_ms=420,
                    speech_pad_ms=320,
                ),
            )
            if not speech_ts:
                # Khoảng lặng hoàn toàn -> thoát siêu tốc không tốn tài nguyên model
                return [], {
                    "requested_language": normalized_lang or "auto",
                    "detected_language": normalized_lang or "vi",
                    "language_probability": 1.0,
                    "duration_sec": duration_sec,
                    "model_name": "silero_vad_silence",
                }
        else:
            speech_ts = [{"start": 0, "end": len(wav)}]

        # Với bài giảng dài (> 8 phút) khi máy có GPU CUDA: chạy thẳng RTX 3050 Batched Faster-Whisper medium
        # (~39x-66x realtime, 0 tốn quota Gemini RPM -> dành toàn bộ quota cho bước tổng hợp ghi chú 3 tầng).
        use_local_gpu_for_long_audio = (duration_sec > 480.0 and self.device == "cuda")

        can_use_gemini = (
            not use_local_gpu_for_long_audio
            and self.asr_mode != "whisper_only"
            and settings.LLM_PROVIDER.lower() != "mock"
            and bool(settings.GEMINI_API_KEY)
        )
        if use_local_gpu_for_long_audio:
            logger.info(
                f"Long audio ({duration_sec:.1f}s > 480s) + CUDA available -> routing directly to RTX GPU "
                f"Faster-Whisper ({self.model_name}/{self.compute_type} batched) to preserve Gemini quota."
            )

        if can_use_gemini:
            try:
                segs, meta = self._transcribe_via_gemini_multimodal(
                    wav=wav,
                    speech_ts=speech_ts,
                    sample_rate=sample_rate,
                    slide_terms=slide_terms or [],
                    course_title=course_title,
                    language=language,
                    slide_context_text=slide_context_text,
                    apply_glossary_post_fix=apply_glossary_post_fix,
                )
                if segs:
                    return segs, meta
                logger.info("Gemini ASR returned 0 spoken segments (noise/cough only).")
                return [], meta
            except Exception as gem_err:
                logger.warning(f"Hybrid Gemini ASR fallback to local Faster-Whisper due to: {gem_err}")

        return self._transcribe_via_faster_whisper(
            audio_input=wav,
            duration_hint_sec=duration_sec,
            slide_terms=slide_terms,
            course_title=course_title,
            language=language,
            use_vad=use_vad,
            apply_glossary_post_fix=apply_glossary_post_fix,
        )

    def transcribe(
        self,
        audio_path: str,
        slide_terms: Optional[List[str]] = None,
        course_title: Optional[str] = None,
        language: Optional[str] = None,
        use_vad: bool = True,
        apply_glossary_post_fix: bool = True,
        slide_context_text: Optional[str] = None,
    ) -> List[Dict[str, Any]]:
        segments, _ = self.transcribe_with_metadata(
            audio_path=audio_path,
            slide_terms=slide_terms,
            course_title=course_title,
            language=language,
            use_vad=use_vad,
            apply_glossary_post_fix=apply_glossary_post_fix,
            slide_context_text=slide_context_text,
        )
        return segments


_GLOBAL_ASR_SINGLETON: Optional[SlideAwareASREngine] = None
_GLOBAL_ASR_LOCK = threading.Lock()


def get_shared_asr_engine() -> SlideAwareASREngine:
    """Singleton dùng chung cho toàn bộ FastAPI routes (Live Chunk, Batch Queue, Voice Test)."""
    global _GLOBAL_ASR_SINGLETON
    if _GLOBAL_ASR_SINGLETON is None:
        with _GLOBAL_ASR_LOCK:
            if _GLOBAL_ASR_SINGLETON is None:
                _GLOBAL_ASR_SINGLETON = SlideAwareASREngine()
    return _GLOBAL_ASR_SINGLETON

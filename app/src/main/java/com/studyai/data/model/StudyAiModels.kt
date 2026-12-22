package com.studyai.data.model

import com.google.gson.annotations.SerializedName

// ============================================================================
// 1. MÔN HỌC (COURSES)
// ============================================================================
data class CoursesResponse(
    val courses: List<CourseItemDto>
)

data class CourseItemDto(
    val id: Long,
    val name: String,
    val code: String? = "",
    val lecturer: String? = "",
    @SerializedName("slide_count") val slideCount: Int = 0,
    @SerializedName("lecture_count") val lectureCount: Int = 0,
    @SerializedName("quiz_count") val quizCount: Int = 0,
    @SerializedName("created_at") val createdAt: String? = null
)

data class CourseCreateUpdateRequest(
    val name: String,
    val code: String? = null,
    val lecturer: String? = null
)

// ============================================================================
// 2. KHO LƯU TRỮ TÀI LIỆU / SLIDE THEO MÔN (SLIDE VAULT)
// ============================================================================
data class SlideVaultResponse(
    @SerializedName("course_id") val courseId: Long,
    @SerializedName("slide_vault") val slideVault: List<VaultSlideItemDto>
)

data class VaultSlideItemDto(
    val id: String,
    val fileName: String,
    val pageCount: Int,
    @SerializedName("file_path") val filePath: String? = null,
    @SerializedName("created_at") val createdAt: String? = null
)

data class VaultParsedBlockDto(
    @SerializedName("slide_page") val slidePage: Int = 1,
    val kind: String = "bullet",
    val text: String = ""
)

data class VaultUploadResponse(
    val id: String,
    @SerializedName("course_id") val courseId: Long,
    val fileName: String,
    val pageCount: Int,
    @SerializedName("file_path") val filePath: String? = null,
    val blocks: List<VaultParsedBlockDto>? = null
)

// ============================================================================
// 3. VỞ GHI CHÉP INLINE & BÀI GIẢNG
// ============================================================================
data class AnnotatedSlidePageDto(
    val pageNumber: Int,
    val slideTitle: String,
    val timeRangeLabel: String? = "",
    val blocks: List<SlideDocumentBlockDto>
)

data class SlideDocumentBlockDto(
    val blockId: String,
    val kind: String = "bullet",
    val originalSlideText: String,
    val imageUrl: String? = null,
    val isCurrentlySpoken: Boolean = false,
    val isMarkedConfused: Boolean = false,
    val inlineNotes: List<InlineLecturerNoteDto> = emptyList(),
    val highlights: List<InlineConceptHighlightDto> = emptyList()
)

data class InlineLecturerNoteDto(
    val id: String,
    val explanationText: String,
    val timestampSec: Float,
    val timestampLabel: String = "",
    val category: String? = "core_explanation",
    val evidenceQuote: String? = "",
    val isEdited: Boolean? = false
)

data class InlineConceptHighlightDto(
    val term: String,
    val sourceType: String, // "PREVIOUS_LECTURE" | "ACADEMIC_INTERNET"
    val sourceLabel: String,
    val explanation: String
)

data class ToggleConfusedResponse(
    @SerializedName("block_id") val blockId: String,
    @SerializedName("is_confused") val isConfused: Boolean
)

data class LectureInlineNotesResponse(
    @SerializedName("lecture_id") val lectureId: Long,
    val title: String,
    val pages: List<AnnotatedSlidePageDto>
)

data class CourseLecturesResponse(
    @SerializedName("course_id") val courseId: Long,
    val lectures: List<LectureItemDto>
)

data class LectureItemDto(
    val id: Long,
    val title: String,
    @SerializedName("total_duration_sec") val totalDurationSec: Float = 0f,
    val status: String = "completed",
    @SerializedName("slide_count") val slideCount: Int = 0
)

data class LectureUploadResponse(
    @SerializedName("lecture_id") val lectureId: Long,
    @SerializedName("processing_status") val processingStatus: String,
    @SerializedName("progress_percent") val progressPercent: Int
)

data class LectureStatusResponse(
    @SerializedName("lecture_id") val lectureId: Long,
    @SerializedName("processing_status") val processingStatus: String,
    @SerializedName("progress_percent") val progressPercent: Int,
    @SerializedName("error_message") val errorMessage: String? = null
)

data class UpdateInlineNoteRequest(
    @SerializedName("explanation_text") val explanationText: String
)

data class UpdateInlineNoteResponse(
    val id: String = "",
    @SerializedName("lecture_id") val lectureId: Long = 0L,
    @SerializedName("block_id") val blockId: String? = null,
    val explanationText: String = "",
    @SerializedName("is_edited_by_user") val isEditedByUser: Boolean = true
)

data class DeleteInlineNoteResponse(
    val deleted: Boolean = true,
    val id: String = ""
)

// ============================================================================
// 4. MINDMAP TRI THỨC 3 CẤP
// ============================================================================
data class CourseMindmapResponse(
    @SerializedName("course_id") val courseId: Long = 0L,
    @SerializedName("course_name") val courseName: String = "",
    val branches: List<MindmapBranchDto> = emptyList()
)

data class MindmapBranchDto(
    val id: String = "",
    @SerializedName("lecture_id") val lectureId: Long = 0L,
    @SerializedName("vault_slide_id") val vaultSlideId: Long? = null,
    val title: String = "",
    val tone: String = "TEAL",
    @SerializedName("is_newly_added") val isNewlyAdded: Boolean = false,
    val leaves: List<MindmapLeafDto> = emptyList()
)

data class MindmapLeafDto(
    val id: String = "",
    val title: String = "",
    @SerializedName("slide_ref") val slideRef: String = "Trang 1",
    @SerializedName("lecture_id") val lectureId: Long = 0L,
    @SerializedName("slide_number") val slideNumber: Int = 1,
    @SerializedName("timestamp_sec") val timestampSec: Int = 0,
    val summary: String = "",
    @SerializedName("is_mastered") val isMastered: Boolean = false
)

data class MindmapSeenResponse(
    val id: String = "",
    @SerializedName("is_newly_added") val isNewlyAdded: Boolean = false
)

data class MindmapMasteryResponse(
    val id: String = "",
    @SerializedName("is_mastered") val isMastered: Boolean = false
)

// ============================================================================
// 5. TỪ ĐIỂN SỐNG THEO NGỮ CẢNH
// ============================================================================
data class LivingLookupRequestDto(
    @SerializedName("course_id") val courseId: Long? = null,
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("slide_number") val slideNumber: Int? = null,
    @SerializedName("selected_text") val selectedText: String,
    @SerializedName("surrounding_sentence") val surroundingSentence: String = "",
    @SerializedName("origin_label") val originLabel: String? = null,
)

data class TrustedSourceDocDto(
    val domain: String = "",
    val badge: String = "",
    val title: String = "",
    val excerpt: String = "",
    val url: String = "",
)

data class LivingLookupResponseDto(
    val term: String = "",
    @SerializedName("origin_label") val originLabel: String = "Từ điển sống",
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("slide_number") val slideNumber: Int? = null,
    @SerializedName("context_quote") val contextQuote: String = "",
    @SerializedName("ai_explanation") val aiExplanation: String = "",
    @SerializedName("code_example") val codeExample: String? = null,
    @SerializedName("simple_followup") val simpleFollowup: String? = null,
    @SerializedName("pitfall_followup") val pitfallFollowup: String? = null,
    @SerializedName("trusted_sources") val trustedSources: List<TrustedSourceDocDto> = emptyList(),
)

data class SaveLivingEntryRequestDto(
    @SerializedName("course_id") val courseId: Long? = null,
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("slide_number") val slideNumber: Int? = null,
    @SerializedName("origin_label") val originLabel: String,
    val term: String,
    @SerializedName("context_quote") val contextQuote: String = "",
    @SerializedName("ai_explanation") val aiExplanation: String,
    @SerializedName("code_example") val codeExample: String? = null,
    @SerializedName("simple_followup") val simpleFollowup: String? = null,
    @SerializedName("pitfall_followup") val pitfallFollowup: String? = null,
    @SerializedName("trusted_sources") val trustedSources: List<TrustedSourceDocDto> = emptyList(),
)

data class SavedLivingEntryDto(
    val id: Long = 0L,
    val term: String = "",
    @SerializedName("origin_label") val originLabel: String = "Từ điển sống",
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("slide_number") val slideNumber: Int? = null,
    @SerializedName("context_quote") val contextQuote: String = "",
    @SerializedName("ai_explanation") val aiExplanation: String = "",
    @SerializedName("code_example") val codeExample: String? = null,
    @SerializedName("simple_followup") val simpleFollowup: String? = null,
    @SerializedName("pitfall_followup") val pitfallFollowup: String? = null,
    @SerializedName("trusted_sources") val trustedSources: List<TrustedSourceDocDto> = emptyList(),
    @SerializedName("is_mastered") val isMastered: Boolean = false,
    @SerializedName("is_new") val isNew: Boolean = false,
)

data class SavedLivingEntriesResponseDto(
    @SerializedName("course_id") val courseId: Long = 0L,
    val entries: List<SavedLivingEntryDto> = emptyList(),
)

data class ToggleLivingMasteryResponseDto(
    val id: Long = 0L,
    @SerializedName("is_mastered") val isMastered: Boolean = false,
    @SerializedName("is_new") val isNew: Boolean = false,
)

// ============================================================================
// 6. FEYNMAN VOICE CHECK (TỰ GIẢNG LẠI & VẤN ĐÁP BẰNG GIỌNG NÓI)
// ============================================================================
data class FeynmanCorrectPointDto(
    val headline: String = "",
    val explanation: String = "",
    @SerializedName("student_quote") val studentQuote: String = "",
)

data class FeynmanGapPointDto(
    @SerializedName("issue_type") val issueType: String = "missing", // "missing" | "misconception" | "oral_defense"
    val headline: String = "",
    val correction: String = "",
    @SerializedName("slide_number") val slideNumber: Int? = null,
    val resolved: Boolean = false,
)

data class FeynmanOralTurnDto(
    @SerializedName("turn_number") val turnNumber: Int = 2,
    @SerializedName("question_asked") val questionAsked: String = "",
    @SerializedName("student_transcript") val studentTranscript: String = "",
    @SerializedName("duration_sec") val durationSec: Float = 0f,
    @SerializedName("answer_score") val answerScore: Int = 0,
    @SerializedName("verdict_badge") val verdictBadge: String = "",
    @SerializedName("lecturer_feedback") val lecturerFeedback: String = "",
    @SerializedName("model_answer_summary") val modelAnswerSummary: String = "",
)

data class FeynmanEvalResponseDto(
    val status: String = "success",
    @SerializedName("session_id") val sessionId: Long? = null,
    @SerializedName("turn_count") val turnCount: Int = 1,
    @SerializedName("document_title") val documentTitle: String = "",
    @SerializedName("student_transcript") val studentTranscript: String = "",
    @SerializedName("duration_sec") val durationSec: Float = 0f,
    @SerializedName("mastery_score") val masteryScore: Int = 0,
    @SerializedName("verdict_title") val verdictTitle: String = "",
    @SerializedName("overall_feedback") val overallFeedback: String = "",
    @SerializedName("correct_points") val correctPoints: List<FeynmanCorrectPointDto> = emptyList(),
    @SerializedName("gaps_or_misconceptions") val gapsOrMisconceptions: List<FeynmanGapPointDto> = emptyList(),
    @SerializedName("socratic_question") val socraticQuestion: String = "",
    @SerializedName("socratic_hint_answer") val socraticHintAnswer: String = "",
    @SerializedName("oral_turns") val oralTurns: List<FeynmanOralTurnDto> = emptyList(),
    @SerializedName("covered_slides") val coveredSlides: List<Int> = emptyList(),
    @SerializedName("total_slides") val totalSlides: Int = 0,
    @SerializedName("coverage_percent") val coveragePercent: Int = 100,
    @SerializedName("scope_mode") val scopeMode: String = "auto",
    @SerializedName("uncovered_hint") val uncoveredHint: String = "",
)

// ============================================================================
// 7. KHO ĐỀ TRẮC NGHIỆM ÔN TẬP THEO MÔN HỌC (COURSE QUIZ BANK)
// ============================================================================
data class GenerateQuizRequestDto(
    @SerializedName("question_count") val questionCount: Int = 10,
    @SerializedName("cognitive_level") val cognitiveLevel: String = "exam_standard",
    @SerializedName("prioritize_heatmap") val prioritizeHeatmap: Boolean = true,
)

data class GenerateCourseQuizRequestDto(
    @SerializedName("question_count") val questionCount: Int = 10,
    @SerializedName("cognitive_level") val cognitiveLevel: String = "exam_standard",
    val scope: String = "single", // "single" | "selected" | "course"
    @SerializedName("lecture_ids") val lectureIds: List<Long> = emptyList(),
    @SerializedName("prioritize_heatmap") val prioritizeHeatmap: Boolean = true,
)

data class QuizQuestionDto(
    val id: Long = 0L,
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("lecture_title") val lectureTitle: String? = null,
    @SerializedName("order_index") val orderIndex: Int = 1,
    @SerializedName("question_text") val questionText: String = "",
    val options: List<String> = emptyList(),
    @SerializedName("correct_index") val correctIndex: Int = 0,
    val explanation: String = "",
    @SerializedName("slide_number") val slideNumber: Int? = null,
    @SerializedName("difficulty_tag") val difficultyTag: String = "comprehension",
    @SerializedName("last_selected_index") val lastSelectedIndex: Int? = null,
    @SerializedName("is_last_correct") val isLastCorrect: Boolean? = null,
    @SerializedName("wrong_count") val wrongCount: Int = 0,
)

data class CourseQuizDto(
    val id: Long = 0L,
    @SerializedName("course_id") val courseId: Long = 0L,
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("lecture_title") val lectureTitle: String? = null,
    val title: String = "",
    @SerializedName("source_label") val sourceLabel: String = "",
    @SerializedName("cognitive_level") val cognitiveLevel: String = "exam_standard",
    @SerializedName("question_count") val questionCount: Int = 0,
    @SerializedName("time_limit_minutes") val timeLimitMinutes: Int? = null,
    @SerializedName("attempt_count") val attemptCount: Int = 0,
    @SerializedName("last_score_percent") val lastScorePercent: Int? = null,
    @SerializedName("best_score_percent") val bestScorePercent: Int? = null,
    @SerializedName("last_correct_count") val lastCorrectCount: Int? = null,
    @SerializedName("last_attempted_at") val lastAttemptedAt: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    val questions: List<QuizQuestionDto> = emptyList(),
)

data class CourseQuizzesResponseDto(
    @SerializedName("course_id") val courseId: Long = 0L,
    val quizzes: List<CourseQuizDto> = emptyList(),
)

data class QuizAnswerInputDto(
    @SerializedName("question_id") val questionId: Long,
    @SerializedName("selected_index") val selectedIndex: Int,
)

data class SubmitQuizRequestDto(
    val answers: List<QuizAnswerInputDto>,
    @SerializedName("is_partial_retry") val isPartialRetry: Boolean = false,
)

data class SubmitQuizResponseDto(
    val quiz: CourseQuizDto,
    @SerializedName("correct_count") val correctCount: Int = 0,
    @SerializedName("total_count") val totalCount: Int = 0,
    @SerializedName("score_percent") val scorePercent: Int = 0,
    @SerializedName("mindmap_updated") val mindmapUpdated: Boolean = false,
)

// ============================================================================
// 8. BẢN ĐỒ NHIỆT LỖ HỔNG KIẾN THỨC TRƯỚC KỲ THI (EXAM READINESS HEATMAP)
// ============================================================================
data class ExamReadinessCountsDto(
    @SerializedName("confused_count") val confusedCount: Int = 0,
    @SerializedName("wrong_quiz_count") val wrongQuizCount: Int = 0,
    @SerializedName("feynman_gap_count") val feynmanGapCount: Int = 0,
    @SerializedName("hotspot_slides_count") val hotspotSlidesCount: Int = 0,
)

data class SlideHeatCellDto(
    @SerializedName("slide_number") val slideNumber: Int = 1,
    @SerializedName("heat_score") val heatScore: Int = 0,
    val level: String = "warning", // "critical" | "warning" | "safe"
    @SerializedName("signal_count") val signalCount: Int = 1,
    @SerializedName("timestamp_sec") val timestampSec: Float = 0f,
    @SerializedName("timestamp_label") val timestampLabel: String = "",
)

data class LectureHeatmapDto(
    @SerializedName("lecture_id") val lectureId: Long = 0L,
    @SerializedName("lecture_title") val lectureTitle: String = "",
    @SerializedName("critical_count") val criticalCount: Int = 0,
    @SerializedName("warning_count") val warningCount: Int = 0,
    @SerializedName("hot_slides") val hotSlides: List<SlideHeatCellDto> = emptyList(),
)

data class ExamPriorityItemDto(
    val id: String = "",
    val rank: Int = 1,
    @SerializedName("source_type") val sourceType: String = "",
    val severity: String = "warning", // "critical" | "warning" | "safe"
    @SerializedName("heat_score") val heatScore: Int = 0,
    @SerializedName("badge_label") val badgeLabel: String = "",
    val title: String = "",
    val detail: String = "",
    @SerializedName("lecture_id") val lectureId: Long? = null,
    @SerializedName("lecture_title") val lectureTitle: String = "",
    @SerializedName("slide_number") val slideNumber: Int = 1,
    @SerializedName("timestamp_sec") val timestampSec: Float = 0f,
    @SerializedName("timestamp_label") val timestampLabel: String = "",
    @SerializedName("quiz_id") val quizId: Long? = null,
)

data class CourseExamReadinessResponseDto(
    @SerializedName("course_id") val courseId: Long = 0L,
    @SerializedName("course_name") val courseName: String = "",
    @SerializedName("readiness_score") val readinessScore: Int = 100,
    @SerializedName("readiness_label") val readinessLabel: String = "",
    val counts: ExamReadinessCountsDto = ExamReadinessCountsDto(),
    @SerializedName("lecture_heatmaps") val lectureHeatmaps: List<LectureHeatmapDto> = emptyList(),
    @SerializedName("priority_items") val priorityItems: List<ExamPriorityItemDto> = emptyList(),
)

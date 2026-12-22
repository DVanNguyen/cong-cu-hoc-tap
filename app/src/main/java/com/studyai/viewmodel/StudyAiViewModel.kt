package com.studyai.viewmodel

import android.content.Context
import android.content.Intent
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import java.nio.ByteBuffer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.studyai.data.api.ApiClient
import com.studyai.data.api.StudyAiApiService
import com.studyai.data.model.*
import com.studyai.ui.LectureLanguageMode
import com.studyai.ui.capture.VaultSlideFileUi
import com.studyai.ui.course.CourseUiItem
import com.studyai.ui.dictionary.LivingLookupResult
import com.studyai.ui.dictionary.LivingVaultFilter
import com.studyai.ui.dictionary.SavedLivingEntry
import com.studyai.ui.dictionary.TrustedSourceDoc
import com.studyai.ui.notes.AnnotatedSlidePageUi
import com.studyai.ui.notes.ChapterUiModel
import com.studyai.ui.notes.HighlightSourceType
import com.studyai.ui.notes.InlineConceptHighlight
import com.studyai.ui.notes.InlineLecturerNote
import com.studyai.ui.notes.SlideDocumentBlockUi
import com.studyai.ui.roadmap.BranchTone
import com.studyai.ui.roadmap.CourseMindmapUiState
import com.studyai.ui.roadmap.MasteryFilter
import com.studyai.ui.roadmap.MindmapBranch
import com.studyai.ui.roadmap.MindmapLeafNode
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

private data class LectureOfflineCachePayload(
    val lectureId: Long,
    val title: String,
    val inlineNotes: LectureInlineNotesResponse? = null,
    val cachedAtMs: Long = System.currentTimeMillis(),
)

private data class LivingDictionaryCachePayload(
    val courseId: Long,
    val entries: List<SavedLivingEntry> = emptyList(),
    val cachedAtMs: Long = System.currentTimeMillis(),
)

private data class CourseQuizzesCachePayload(
    val courseId: Long,
    val quizzes: List<CourseQuizDto> = emptyList(),
    val cachedAtMs: Long = System.currentTimeMillis(),
)

class StudyAiViewModel(
    private val apiService: StudyAiApiService,
    private val appContext: Context? = null,
) : ViewModel() {

    companion object {
        private const val TAG = "StudyAiViewModel"
    }

    private val gson = Gson()

    private val _isOfflineMode = MutableStateFlow(false)
    val isOfflineMode: StateFlow<Boolean> = _isOfflineMode.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _languageMode = MutableStateFlow(LectureLanguageMode.AUTO)
    val languageMode: StateFlow<LectureLanguageMode> = _languageMode.asStateFlow()

    // 1. Môn học
    private val _courses = MutableStateFlow<List<CourseUiItem>>(emptyList())
    val courses: StateFlow<List<CourseUiItem>> = _courses.asStateFlow()

    private val _selectedCourseId = MutableStateFlow(0L)
    val selectedCourseId: StateFlow<Long> = _selectedCourseId.asStateFlow()

    // 2. Kho tài liệu theo môn
    private val _slideVault = MutableStateFlow<List<VaultSlideFileUi>>(emptyList())
    val slideVault: StateFlow<List<VaultSlideFileUi>> = _slideVault.asStateFlow()

    // 3. Bài giảng & Vở ghi chép Inline
    private val _chapters = MutableStateFlow<List<ChapterUiModel>>(emptyList())
    val chapters: StateFlow<List<ChapterUiModel>> = _chapters.asStateFlow()

    private val _currentLectureId = MutableStateFlow(0L)
    val currentLectureId: StateFlow<Long> = _currentLectureId.asStateFlow()

    private val _currentLectureTitle = MutableStateFlow("")
    val currentLectureTitle: StateFlow<String> = _currentLectureTitle.asStateFlow()

    private val _inlinePages = MutableStateFlow<List<AnnotatedSlidePageUi>>(emptyList())
    val inlinePages: StateFlow<List<AnnotatedSlidePageUi>> = _inlinePages.asStateFlow()

    private val _targetAudioSec = MutableStateFlow<Float?>(null)
    val targetAudioSec: StateFlow<Float?> = _targetAudioSec.asStateFlow()

    private val _targetSlidePage = MutableStateFlow<Int?>(null)
    val targetSlidePage: StateFlow<Int?> = _targetSlidePage.asStateFlow()

    // 4. Upload & tiến độ xử lý nền
    private val _uploadProgress = MutableStateFlow(0)
    val uploadProgress: StateFlow<Int> = _uploadProgress.asStateFlow()

    private val _uploadStatusText = MutableStateFlow("")
    val uploadStatusText: StateFlow<String> = _uploadStatusText.asStateFlow()

    private val _isProcessingQueue = MutableStateFlow(false)
    val isProcessingQueue: StateFlow<Boolean> = _isProcessingQueue.asStateFlow()

    // 5. Mindmap 3 cấp
    private val _mindmapState = MutableStateFlow(CourseMindmapUiState(courseId = 0L, courseName = "Môn học"))
    val mindmapState: StateFlow<CourseMindmapUiState> = _mindmapState.asStateFlow()

    // 6. Từ điển sống
    private val _savedLivingEntries = MutableStateFlow<List<SavedLivingEntry>>(emptyList())
    val savedLivingEntries: StateFlow<List<SavedLivingEntry>> = _savedLivingEntries.asStateFlow()

    private val _livingVaultFilter = MutableStateFlow(LivingVaultFilter.ALL)
    val livingVaultFilter: StateFlow<LivingVaultFilter> = _livingVaultFilter.asStateFlow()

    private val _activeLivingLookup = MutableStateFlow<LivingLookupResult?>(null)
    val activeLivingLookup: StateFlow<LivingLookupResult?> = _activeLivingLookup.asStateFlow()

    private val _isLookingUpLivingTerm = MutableStateFlow(false)
    val isLookingUpLivingTerm: StateFlow<Boolean> = _isLookingUpLivingTerm.asStateFlow()

    // 7. Feynman Voice Check (Multi-Turn Oral Exam)
    private val _feynmanResult = MutableStateFlow<FeynmanEvalResponseDto?>(null)
    val feynmanResult: StateFlow<FeynmanEvalResponseDto?> = _feynmanResult.asStateFlow()

    private val _isEvaluatingFeynman = MutableStateFlow(false)
    val isEvaluatingFeynman: StateFlow<Boolean> = _isEvaluatingFeynman.asStateFlow()

    private val _isReplyingFeynmanOral = MutableStateFlow(false)
    val isReplyingFeynmanOral: StateFlow<Boolean> = _isReplyingFeynmanOral.asStateFlow()

    // 7b. Bản đồ nhiệt Lỗ hổng kiến thức trước kỳ thi (Exam Readiness Heatmap)
    private val _examReadiness = MutableStateFlow<CourseExamReadinessResponseDto?>(null)
    val examReadiness: StateFlow<CourseExamReadinessResponseDto?> = _examReadiness.asStateFlow()

    // 8. Thư mục Đề trắc nghiệm theo môn học (Course Quiz Bank)
    private val _courseQuizzes = MutableStateFlow<List<CourseQuizDto>>(emptyList())
    val courseQuizzes: StateFlow<List<CourseQuizDto>> = _courseQuizzes.asStateFlow()

    private val _activeQuiz = MutableStateFlow<CourseQuizDto?>(null)
    val activeQuiz: StateFlow<CourseQuizDto?> = _activeQuiz.asStateFlow()

    private val _activeQuizPracticeWrongOnly = MutableStateFlow(false)
    val activeQuizPracticeWrongOnly: StateFlow<Boolean> = _activeQuizPracticeWrongOnly.asStateFlow()

    private val _activeQuizExamMode = MutableStateFlow(false)
    val activeQuizExamMode: StateFlow<Boolean> = _activeQuizExamMode.asStateFlow()

    private val _isGeneratingQuiz = MutableStateFlow(false)
    val isGeneratingQuiz: StateFlow<Boolean> = _isGeneratingQuiz.asStateFlow()

    private val _isSubmittingQuiz = MutableStateFlow(false)
    val isSubmittingQuiz: StateFlow<Boolean> = _isSubmittingQuiz.asStateFlow()

    fun setLanguageMode(mode: LectureLanguageMode) {
        _languageMode.value = mode
    }

    fun clearFeynmanResult() {
        _feynmanResult.value = null
    }

    fun clearTargetAudio() {
        _targetAudioSec.value = null
    }

    fun clearTargetSlidePage() {
        _targetSlidePage.value = null
    }

    // =========================================================================
    // NẠP DỮ LIỆU ĐỒNG BỘ (TỰ ĐỘNG CHỌN ĐÚNG MÔN HỌC ĐANG CÓ TRÊN DB)
    // =========================================================================
    private suspend fun loadCoursesSuspend() {
        val res = apiService.getCourses()
        if (res.isSuccessful && res.body() != null) {
            _courses.value = res.body()!!.courses.map {
                CourseUiItem(
                    id = it.id,
                    name = it.name,
                    code = it.code ?: "",
                    lecturer = it.lecturer ?: "",
                    slideCount = it.slideCount,
                    quizCount = it.quizCount,
                )
            }
        }
    }

    private suspend fun loadSlideVaultSuspend(courseId: Long) {
        try {
            val res = apiService.getSlideVault(courseId)
            if (res.isSuccessful && res.body() != null) {
                _slideVault.value = res.body()!!.slideVault.map {
                    VaultSlideFileUi(
                        id = it.id,
                        fileName = it.fileName,
                        pageCount = it.pageCount,
                        uri = null,
                    )
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadSlideVaultSuspend error: ${e.message}")
        }
    }

    private suspend fun loadLectureInlineNotesSuspend(lectureId: Long) {
        try {
            val res = apiService.getLectureInlineNotes(lectureId)
            if (res.isSuccessful && res.body() != null) {
                val body = res.body()!!
                _inlinePages.value = mapDtoToAnnotatedPages(body.pages)
                if (body.title.isNotBlank()) _currentLectureTitle.value = body.title
                _isOfflineMode.value = false
                saveLectureOfflineCache(lectureId = lectureId, title = body.title, inlineNotes = body)
            } else {
                applyOfflineCacheIfAvailable(lectureId)
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadLectureInlineNotesSuspend error: ${e.message}")
            applyOfflineCacheIfAvailable(lectureId)
        }
    }

    fun loadAllData(courseId: Long? = null, lectureId: Long? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            var fallbackLectureId = lectureId ?: _currentLectureId.value
            try {
                // 1. Lấy danh sách môn trước để luôn trỏ đúng môn có thật (tránh hardcode courseId = 1)
                loadCoursesSuspend()
                val resolvedCourseId = when {
                    courseId != null && courseId > 0L && _courses.value.any { it.id == courseId } -> courseId
                    _selectedCourseId.value > 0L && _courses.value.any { it.id == _selectedCourseId.value } -> _selectedCourseId.value
                    else -> _courses.value.firstOrNull()?.id ?: (courseId ?: 0L)
                }
                _selectedCourseId.value = resolvedCourseId

                if (resolvedCourseId <= 0L) {
                    _slideVault.value = emptyList()
                    _chapters.value = emptyList()
                    _inlinePages.value = emptyList()
                    _currentLectureId.value = 0L
                    _currentLectureTitle.value = ""
                    _mindmapState.value = CourseMindmapUiState(courseId = 0L, courseName = "Chưa có môn học")
                    _savedLivingEntries.value = emptyList()
                    _courseQuizzes.value = emptyList()
                    return@launch
                }

                // 2. Nạp kho tài liệu & danh sách bài giảng của môn
                loadSlideVaultSuspend(resolvedCourseId)

                val lecRes = apiService.getCourseLectures(resolvedCourseId)
                if (lecRes.isSuccessful && lecRes.body() != null) {
                    _chapters.value = lecRes.body()!!.lectures.map {
                        ChapterUiModel(
                            id = it.id,
                            title = it.title,
                            slideCount = it.slideCount,
                        )
                    }
                } else {
                    _chapters.value = emptyList()
                }

                val resolvedLectureId: Long? = when {
                    lectureId != null && _chapters.value.any { it.id == lectureId } -> lectureId
                    _chapters.value.isNotEmpty() -> _chapters.value.first().id // Mới nhất (backend orderByDesc id)
                    else -> null
                }

                if (resolvedLectureId != null) {
                    fallbackLectureId = resolvedLectureId
                    _currentLectureId.value = resolvedLectureId
                    loadLectureInlineNotesSuspend(resolvedLectureId)
                } else {
                    _inlinePages.value = emptyList()
                    _currentLectureId.value = 0L
                    val courseName = _courses.value.find { it.id == resolvedCourseId }?.name ?: "Môn học"
                    _currentLectureTitle.value = "$courseName • Chưa có bài học"
                }

                // 3. Mindmap 3 cấp, Kho Từ điển sống, Kho Đề ôn tập, Bản đồ nhiệt Lỗ hổng
                refreshCourseMindmapSuspend(resolvedCourseId)
                loadSavedLivingEntriesSuspend(resolvedCourseId)
                loadCourseQuizzesSuspend(resolvedCourseId)
                loadExamReadinessSuspend(resolvedCourseId)
            } catch (e: Exception) {
                Log.e(TAG, "loadAllData error", e)
                if (fallbackLectureId <= 0L || !applyOfflineCacheIfAvailable(fallbackLectureId)) {
                    _errorMessage.value = "Lỗi kết nối máy chủ StudyAI: ${e.localizedMessage ?: e.javaClass.simpleName}"
                }
                val cId = _selectedCourseId.value
                if (cId > 0L) {
                    val fallbackBranches = buildFallbackMindmapBranches(cId)
                    if (fallbackBranches.isNotEmpty()) {
                        val cName = _courses.value.find { it.id == cId }?.name ?: _mindmapState.value.courseName
                        _mindmapState.value = _mindmapState.value.copy(courseId = cId, courseName = cName, branches = fallbackBranches)
                    }
                    val cachedLiving = loadLivingDictionaryCache(cId)
                    if (cachedLiving.isNotEmpty()) _savedLivingEntries.value = cachedLiving
                    val cachedQuizzes = loadCourseQuizzesCache(cId)
                    if (cachedQuizzes.isNotEmpty()) _courseQuizzes.value = cachedQuizzes
                    loadExamReadinessCache(cId)?.let { _examReadiness.value = it }
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    // =========================================================================
    // MÔN HỌC (CRUD)
    // =========================================================================
    fun addCourse(name: String, code: String, lecturer: String) {
        viewModelScope.launch {
            try {
                val res = apiService.createCourse(CourseCreateUpdateRequest(name = name, code = code, lecturer = lecturer))
                if (res.isSuccessful && res.body() != null) {
                    val created = res.body()!!
                    val newItem = CourseUiItem(
                        id = created.id,
                        name = created.name,
                        code = created.code ?: "",
                        lecturer = created.lecturer ?: "",
                        slideCount = created.slideCount,
                        quizCount = created.quizCount,
                    )
                    _courses.value = _courses.value + newItem
                    if (_selectedCourseId.value <= 0L) {
                        switchCourse(newItem.id)
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = "Không thể thêm môn học: ${e.message}"
            }
        }
    }

    fun updateCourse(id: Long, name: String, code: String, lecturer: String) {
        viewModelScope.launch {
            try {
                val res = apiService.updateCourse(id, CourseCreateUpdateRequest(name = name, code = code, lecturer = lecturer))
                if (res.isSuccessful) {
                    _courses.value = _courses.value.map {
                        if (it.id == id) it.copy(name = name, code = code, lecturer = lecturer) else it
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = "Không thể cập nhật môn học: ${e.message}"
            }
        }
    }

    fun deleteCourse(id: Long) {
        viewModelScope.launch {
            try {
                val res = apiService.deleteCourse(id)
                if (res.isSuccessful) {
                    val remaining = _courses.value.filterNot { it.id == id }
                    _courses.value = remaining
                    if (_selectedCourseId.value == id) {
                        val nextId = remaining.firstOrNull()?.id
                        loadAllData(courseId = nextId, lectureId = null)
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = "Không thể xóa môn học: ${e.message}"
            }
        }
    }

    fun switchCourse(courseId: Long) {
        _selectedCourseId.value = courseId
        _uploadProgress.value = 0
        _uploadStatusText.value = ""
        loadAllData(courseId = courseId, lectureId = null)
    }

    // =========================================================================
    // KHO TÀI LIỆU / SLIDE
    // =========================================================================
    fun uploadSlideToVault(context: Context, uri: Uri) {
        val courseId = _selectedCourseId.value
        if (courseId <= 0L) {
            _errorMessage.value = "Vui lòng tạo môn học trước khi thêm tài liệu."
            return
        }
        viewModelScope.launch {
            _isLoading.value = true
            var tempSlideFile: File? = null
            try {
                val (part, tmp) = uriToMultipartPart(context, uri, "slide_file")
                tempSlideFile = tmp
                val res = apiService.uploadSlideToVault(courseId, part)
                if (res.isSuccessful && res.body() != null) {
                    val b = res.body()!!
                    val newItem = VaultSlideFileUi(id = b.id, fileName = b.fileName, pageCount = b.pageCount, uri = uri)
                    _slideVault.value = listOf(newItem) + _slideVault.value
                    appendOptimisticSlideBranchToMindmap(b)
                    refreshCourseMindmapSuspend(courseId)
                }
            } catch (e: Exception) {
                _errorMessage.value = "Lỗi khi thêm tài liệu vào kho: ${e.message}"
            } finally {
                tempSlideFile?.delete()
                _isLoading.value = false
            }
        }
    }

    // =========================================================================
    // VỞ GHI CHÉP INLINE, OFFLINE CACHE, CRUD & EXPORT MARKDOWN
    // =========================================================================
    private fun lectureCacheFile(lectureId: Long): File? {
        val ctx = appContext ?: return null
        return File(ctx.filesDir, "cache_lecture_${lectureId}.json")
    }

    private fun saveLectureOfflineCache(
        lectureId: Long,
        title: String? = null,
        inlineNotes: LectureInlineNotesResponse? = null,
    ) {
        val file = lectureCacheFile(lectureId) ?: return
        try {
            val existing = loadLectureOfflineCache(lectureId)
            val merged = LectureOfflineCachePayload(
                lectureId = lectureId,
                title = title ?: inlineNotes?.title ?: existing?.title ?: _currentLectureTitle.value,
                inlineNotes = inlineNotes ?: existing?.inlineNotes,
                cachedAtMs = System.currentTimeMillis(),
            )
            file.writeText(gson.toJson(merged))
        } catch (e: Exception) {
            Log.w(TAG, "Không thể ghi cache offline cho bài học $lectureId: ${e.message}")
        }
    }

    private fun loadLectureOfflineCache(lectureId: Long): LectureOfflineCachePayload? {
        val file = lectureCacheFile(lectureId) ?: return null
        if (!file.exists()) return null
        return try {
            gson.fromJson(file.readText(), LectureOfflineCachePayload::class.java)
        } catch (e: Exception) {
            Log.w(TAG, "Không thể đọc cache offline cho bài học $lectureId: ${e.message}")
            null
        }
    }

    private fun applyOfflineCacheIfAvailable(lectureId: Long): Boolean {
        val cached = loadLectureOfflineCache(lectureId) ?: return false
        val inline = cached.inlineNotes ?: return false
        _inlinePages.value = mapDtoToAnnotatedPages(inline.pages)
        _currentLectureId.value = lectureId
        if (inline.title.isNotBlank()) _currentLectureTitle.value = inline.title
        else if (cached.title.isNotBlank()) _currentLectureTitle.value = cached.title
        _isOfflineMode.value = true
        _errorMessage.value = null
        return true
    }

    private fun persistCurrentInlinePagesToCache() {
        val lectureId = _currentLectureId.value
        if (lectureId <= 0L) return
        val dtoPages = _inlinePages.value.map { page ->
            AnnotatedSlidePageDto(
                pageNumber = page.pageNumber,
                slideTitle = page.slideTitle,
                timeRangeLabel = page.timeRangeLabel,
                blocks = page.blocks.map { b ->
                    SlideDocumentBlockDto(
                        blockId = b.blockId,
                        kind = b.kind,
                        originalSlideText = b.originalSlideText,
                        imageUrl = b.imageUrl,
                        isCurrentlySpoken = b.isCurrentlySpoken,
                        isMarkedConfused = b.isMarkedConfused,
                        inlineNotes = b.inlineNotes.map { n ->
                            InlineLecturerNoteDto(
                                id = n.id,
                                explanationText = n.explanationText,
                                timestampSec = n.timestampSec,
                                timestampLabel = n.timestampLabel,
                                category = n.category,
                                evidenceQuote = n.evidenceQuote,
                                isEdited = n.isEdited,
                            )
                        },
                        highlights = b.highlights.map { h ->
                            InlineConceptHighlightDto(
                                term = h.term,
                                sourceType = if (h.sourceType == HighlightSourceType.PREVIOUS_LECTURE) "PREVIOUS_LECTURE" else "ACADEMIC_INTERNET",
                                sourceLabel = h.sourceLabel,
                                explanation = h.explanation,
                            )
                        },
                    )
                },
            )
        }
        saveLectureOfflineCache(
            lectureId = lectureId,
            title = _currentLectureTitle.value,
            inlineNotes = LectureInlineNotesResponse(
                lectureId = lectureId,
                title = _currentLectureTitle.value,
                pages = dtoPages,
            ),
        )
    }

    fun switchLecture(lectureId: Long, targetSec: Float? = null) {
        viewModelScope.launch {
            _isLoading.value = true
            _errorMessage.value = null
            try {
                _currentLectureId.value = lectureId
                _chapters.value.find { it.id == lectureId }?.let { ch ->
                    _currentLectureTitle.value = ch.title
                }
                loadLectureInlineNotesSuspend(lectureId)
                if (targetSec != null && targetSec > 0f) {
                    _targetAudioSec.value = targetSec
                }
            } finally {
                _isLoading.value = false
            }
        }
    }

    fun jumpToChapterSlide(lectureId: Int, slideNumber: Int, timestampSec: Float) {
        _targetSlidePage.value = slideNumber.coerceAtLeast(1)
        if (lectureId.toLong() == _currentLectureId.value) {
            if (timestampSec > 0f) _targetAudioSec.value = timestampSec
        } else {
            switchLecture(lectureId.toLong(), if (timestampSec > 0f) timestampSec else null)
        }
    }

    fun toggleConfusedBlock(blockId: String) {
        val lectureId = _currentLectureId.value
        if (lectureId <= 0L) return
        viewModelScope.launch {
            try {
                val res = apiService.toggleConfusedBlock(lectureId, blockId)
                val newStatus = if (res.isSuccessful && res.body() != null) {
                    res.body()!!.isConfused
                } else {
                    val cur = _inlinePages.value.flatMap { it.blocks }.find { it.blockId == blockId }
                    !(cur?.isMarkedConfused ?: false)
                }
                _inlinePages.value = _inlinePages.value.map { page ->
                    page.copy(
                        blocks = page.blocks.map { b ->
                            if (b.blockId == blockId) b.copy(isMarkedConfused = newStatus) else b
                        }
                    )
                }
                persistCurrentInlinePagesToCache()
                val cId = _selectedCourseId.value
                if (cId > 0L) loadExamReadinessSuspend(cId)
            } catch (e: Exception) {
                Log.w(TAG, "toggleConfusedBlock error: ${e.message}")
            }
        }
    }

    fun updateInlineNote(noteId: String, newText: String) {
        val cleaned = newText.trim()
        if (cleaned.isEmpty()) return
        _inlinePages.value = _inlinePages.value.map { page ->
            page.copy(
                blocks = page.blocks.map { block ->
                    block.copy(
                        inlineNotes = block.inlineNotes.map { n ->
                            if (n.id == noteId) n.copy(explanationText = cleaned, isEdited = true) else n
                        }
                    )
                }
            )
        }
        persistCurrentInlinePagesToCache()

        val numericId = noteId.removePrefix("note_").toLongOrNull() ?: return
        viewModelScope.launch {
            try {
                val res = apiService.updateInlineNote(numericId, UpdateInlineNoteRequest(cleaned))
                if (res.isSuccessful) {
                    loadLectureInlineNotesSuspend(_currentLectureId.value)
                } else {
                    _errorMessage.value = "Không thể lưu ghi chú lên máy chủ (${res.code()})."
                }
            } catch (e: Exception) {
                if (!_isOfflineMode.value) {
                    _errorMessage.value = "Lỗi kết nối khi cập nhật ghi chú: ${e.message}"
                }
            }
        }
    }

    fun deleteInlineNote(noteId: String) {
        _inlinePages.value = _inlinePages.value.map { page ->
            page.copy(
                blocks = page.blocks.map { block ->
                    block.copy(inlineNotes = block.inlineNotes.filterNot { it.id == noteId })
                }
            )
        }
        persistCurrentInlinePagesToCache()

        val numericId = noteId.removePrefix("note_").toLongOrNull() ?: return
        viewModelScope.launch {
            try {
                val res = apiService.deleteInlineNote(numericId)
                if (res.isSuccessful) {
                    loadLectureInlineNotesSuspend(_currentLectureId.value)
                } else {
                    _errorMessage.value = "Không thể xóa ghi chú trên máy chủ (${res.code()})."
                }
            } catch (e: Exception) {
                if (!_isOfflineMode.value) {
                    _errorMessage.value = "Lỗi kết nối khi xóa ghi chú: ${e.message}"
                }
            }
        }
    }

    fun exportAndShareMarkdown(context: Context, lectureId: Long = _currentLectureId.value) {
        if (lectureId <= 0L) {
            Toast.makeText(context, "Chưa có bài học để xuất.", Toast.LENGTH_SHORT).show()
            return
        }
        viewModelScope.launch {
            val markdown = try {
                val res = apiService.exportLectureMarkdown(lectureId)
                if (res.isSuccessful && res.body() != null) res.body()!!.string() else buildLocalMarkdownFallback()
            } catch (e: Exception) {
                Log.w(TAG, "exportLectureMarkdown offline fallback: ${e.message}")
                buildLocalMarkdownFallback()
            }

            if (markdown.isBlank()) {
                Toast.makeText(context, "Chưa có nội dung ghi chú để xuất.", Toast.LENGTH_SHORT).show()
                return@launch
            }

            runCatching { File(context.filesDir, "lecture_${lectureId}_notes.md").writeText(markdown) }
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_SUBJECT, "${_currentLectureTitle.value} - StudyAI Notes.md")
                putExtra(Intent.EXTRA_TEXT, markdown)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Xuất & Chia sẻ vở ghi chép (.md)"))
        }
    }

    private fun buildLocalMarkdownFallback(): String {
        val sb = StringBuilder()
        sb.appendLine("# ${_currentLectureTitle.value}")
        sb.appendLine()
        _inlinePages.value.forEach { page ->
            sb.appendLine("## Trang ${page.pageNumber}: ${page.slideTitle}")
            sb.appendLine()
            page.blocks.forEach { b ->
                val confused = if (b.isMarkedConfused) " **[Cần xem lại]**" else ""
                val resolvedImg = ApiClient.resolveMediaUrl(b.imageUrl)
                when {
                    !resolvedImg.isNullOrBlank() -> {
                        sb.appendLine("![Hình minh họa Trang ${page.pageNumber}]($resolvedImg)")
                        if (b.originalSlideText.isNotBlank()) {
                            sb.appendLine("*${b.originalSlideText}*$confused")
                        } else if (confused.isNotBlank()) {
                            sb.appendLine(confused.trim())
                        }
                        sb.appendLine()
                    }
                    b.kind == "table" || (b.originalSlideText.contains('\n') && b.originalSlideText.trimStart().startsWith("|")) -> {
                        sb.appendLine()
                        sb.appendLine(b.originalSlideText.trim())
                        if (confused.isNotBlank()) sb.appendLine(confused.trim())
                        sb.appendLine()
                    }
                    b.kind == "heading" && b.originalSlideText.isNotBlank() -> sb.appendLine("### ${b.originalSlideText}$confused")
                    b.kind == "formula" && b.originalSlideText.isNotBlank() -> sb.appendLine("- `${b.originalSlideText}`$confused")
                    b.originalSlideText.isNotBlank() -> sb.appendLine("- ${b.originalSlideText}$confused")
                }
                b.inlineNotes.forEach { n ->
                    if (n.timestampSec > 0f) sb.appendLine("  > **[${n.timestampLabel}]** ${n.explanationText}")
                    else sb.appendLine("  > ${n.explanationText}")
                }
            }
            sb.appendLine()
        }
        return sb.toString()
    }

    // =========================================================================
    // TẠO VỞ GHI CHÉP (TỰ HỌC KHÔNG AUDIO HOẶC KÈM GHI ÂM + MỐC CHƯA HIỂU)
    // =========================================================================
    private suspend fun pollLectureQueueUntilDone(
        lectureId: Long,
        lectureTitle: String,
        onDone: (Long) -> Unit = {},
    ) {
        var isDone = false
        while (!isDone && currentCoroutineContext().isActive) {
            delay(900)
            val statusRes = apiService.getLectureStatus(lectureId)
            if (statusRes.isSuccessful && statusRes.body() != null) {
                val st = statusRes.body()!!
                val (mappedPercent, labelText) = when (st.processingStatus) {
                    "queued" -> 5 to "Đang xếp hàng chờ xử lý..."
                    "parsing_slides" -> 20 to "Đang trích xuất nội dung tài liệu..."
                    "running_asr" -> 45 to "Đang nhận dạng giọng nói chuẩn xác..."
                    "aligning_slides" -> 70 to "Đang căn gióng nội dung theo trang..."
                    "synthesizing_notes" -> 85 to "Đang tạo ghi chú bài học..."
                    "saving_results" -> 95 to "Đang lưu trữ & cập nhật Mindmap..."
                    "completed" -> 100 to "Hoàn tất vở ghi chép (100%)!"
                    "failed" -> 0 to "Xử lý thất bại: ${st.errorMessage ?: "Lỗi không xác định"}"
                    else -> st.progressPercent.coerceIn(5, 99) to "Đang xử lý (${st.progressPercent}%)..."
                }
                _uploadProgress.value = if (st.processingStatus == "failed") 0 else mappedPercent.coerceAtLeast(st.progressPercent)
                _uploadStatusText.value = labelText

                if (st.processingStatus == "completed") {
                    isDone = true
                    _uploadProgress.value = 100
                    _currentLectureId.value = lectureId
                    _currentLectureTitle.value = lectureTitle
                    loadAllData(_selectedCourseId.value, lectureId)
                    onDone(lectureId)
                } else if (st.processingStatus == "failed") {
                    isDone = true
                    _errorMessage.value = st.errorMessage ?: "Xử lý tài liệu thất bại."
                }
            }
        }
    }

    fun uploadAndTrackLecture(
        context: Context,
        slideUri: Uri,
        audioUri: Uri? = null,
        title: String? = null,
        languageMode: LectureLanguageMode = _languageMode.value,
        confusedTimestampsSec: List<Float> = emptyList(),
        onDone: (Long) -> Unit = {}
    ) {
        val courseId = _selectedCourseId.value
        if (courseId <= 0L) {
            _errorMessage.value = "Vui lòng tạo môn học trước khi nạp tài liệu."
            return
        }
        viewModelScope.launch {
            _isProcessingQueue.value = true
            _uploadProgress.value = 5
            _uploadStatusText.value = if (audioUri != null) {
                "Đang tải tài liệu và bản ghi âm lên..."
            } else {
                "Đang tải tài liệu để tạo vở tự học..."
            }
            var tempSlideFile: File? = null
            var tempAudioFile: File? = null
            try {
                val (slidePart, tmpSlide) = uriToMultipartPart(context, slideUri, "slide_file")
                tempSlideFile = tmpSlide
                val audioPair = audioUri?.let { uriToMultipartPart(context, it, "audio_file") }
                val audioPart = audioPair?.first
                tempAudioFile = audioPair?.second
                val lectureTitle = title ?: getFileName(context, slideUri).substringBeforeLast(".")
                val titleBody = lectureTitle.toRequestBody("text/plain".toMediaTypeOrNull())
                val langBody = languageMode.apiCode.toRequestBody("text/plain".toMediaTypeOrNull())
                val confusedBody = if (confusedTimestampsSec.isNotEmpty()) {
                    gson.toJson(confusedTimestampsSec).toRequestBody("text/plain".toMediaTypeOrNull())
                } else null

                val res = apiService.uploadLecture(
                    courseId = courseId,
                    title = titleBody,
                    language = langBody,
                    slideFile = slidePart,
                    audioFile = audioPart,
                    confusedTimestampsJson = confusedBody,
                )

                if (res.isSuccessful && res.body() != null) {
                    val lectureId = res.body()!!.lectureId
                    _uploadProgress.value = res.body()!!.progressPercent.coerceAtLeast(10)
                    _uploadStatusText.value = if (audioUri != null) {
                        "Đang xếp hàng xử lý bài học #$lectureId..."
                    } else {
                        "AI đang phân tích tài liệu #$lectureId..."
                    }
                    pollLectureQueueUntilDone(lectureId, lectureTitle, onDone)
                } else {
                    _uploadProgress.value = 0
                    val detail = parseApiErrorMessage(res.errorBody()?.string())
                    _errorMessage.value = if (detail.isNotBlank()) {
                        "Tải tài liệu thất bại (${res.code()}): $detail"
                    } else {
                        "Tải tài liệu thất bại (${res.code()})."
                    }
                }
            } catch (e: Exception) {
                _uploadProgress.value = 0
                _errorMessage.value = "Lỗi tải tài liệu: ${e.message}"
            } finally {
                tempSlideFile?.delete()
                tempAudioFile?.delete()
                _isProcessingQueue.value = false
            }
        }
    }

    // =========================================================================
    // MINDMAP 3 CẤP
    // =========================================================================
    fun setMindmapZoom(zoom: Float) {
        _mindmapState.value = _mindmapState.value.copy(zoomScale = zoom.coerceIn(0.75f, 1.75f))
    }

    fun setMindmapFilter(filter: MasteryFilter) {
        _mindmapState.value = _mindmapState.value.copy(selectedFilter = filter)
    }

    fun setMindmapSearchQuery(query: String) {
        _mindmapState.value = _mindmapState.value.copy(searchQuery = query)
    }

    fun markMindmapBranchSeen(branchId: String) {
        _mindmapState.value = _mindmapState.value.copy(
            branches = _mindmapState.value.branches.map { br ->
                if (br.id == branchId) br.copy(isNewlyAdded = false) else br
            }
        )
        if (branchId.toLongOrNull() == null) return
        viewModelScope.launch {
            runCatching { apiService.markMindmapBranchSeen(branchId) }
        }
    }

    fun toggleMindmapLeafMastery(leafId: String) {
        _mindmapState.value = _mindmapState.value.copy(
            branches = _mindmapState.value.branches.map { br ->
                br.copy(
                    leaves = br.leaves.map { lf ->
                        if (lf.id == leafId) lf.copy(isMastered = !lf.isMastered) else lf
                    }
                )
            }
        )
        if (leafId.toLongOrNull() == null) return
        viewModelScope.launch {
            try {
                val res = apiService.toggleMindmapLeafMastery(leafId)
                if (res.isSuccessful && res.body() != null) {
                    val serverMastered = res.body()!!.isMastered
                    _mindmapState.value = _mindmapState.value.copy(
                        branches = _mindmapState.value.branches.map { br ->
                            br.copy(
                                leaves = br.leaves.map { lf ->
                                    if (lf.id == leafId) lf.copy(isMastered = serverMastered) else lf
                                }
                            )
                        }
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "toggleMindmapLeafMastery error: ${e.message}")
            }
        }
    }

    private suspend fun refreshCourseMindmapSuspend(courseId: Long) {
        val localCourseName = _courses.value.find { it.id == courseId }?.name
            ?: _mindmapState.value.courseName.ifBlank { "Môn học" }
        try {
            val res = apiService.getCourseMindmap(courseId)
            if (res.isSuccessful && res.body() != null) {
                val body = res.body()!!
                val mappedBranches = body.branches.mapIndexed { idx, br ->
                    val parsedTone = runCatching { BranchTone.valueOf(br.tone.uppercase()) }
                        .getOrDefault(BranchTone.values()[idx % BranchTone.values().size])
                    MindmapBranch(
                        id = br.id.ifBlank { "br_$idx" },
                        lectureId = br.lectureId,
                        title = br.title,
                        tone = parsedTone,
                        isNewlyAdded = br.isNewlyAdded,
                        leaves = br.leaves.mapIndexed { lIdx, lf ->
                            MindmapLeafNode(
                                id = lf.id.ifBlank { "lf_${idx}_$lIdx" },
                                title = lf.title,
                                slideRef = lf.slideRef.ifBlank { "Trang ${lf.slideNumber}" },
                                lectureId = if (lf.lectureId > 0L) lf.lectureId else br.lectureId,
                                slideNumber = lf.slideNumber.coerceAtLeast(1),
                                timestampSec = lf.timestampSec.coerceAtLeast(0),
                                summary = lf.summary,
                                isMastered = lf.isMastered,
                            )
                        },
                    )
                }
                _mindmapState.value = _mindmapState.value.copy(
                    courseId = courseId,
                    courseName = body.courseName.ifBlank { localCourseName },
                    branches = if (mappedBranches.isNotEmpty()) mappedBranches else buildFallbackMindmapBranches(courseId),
                )
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "getCourseMindmap fallback: ${e.message}")
        }
        _mindmapState.value = _mindmapState.value.copy(
            courseId = courseId,
            courseName = localCourseName,
            branches = buildFallbackMindmapBranches(courseId),
        )
    }

    private fun appendOptimisticSlideBranchToMindmap(uploaded: VaultUploadResponse) {
        val tones = BranchTone.values()
        val currentBranches = _mindmapState.value.branches
        val cleanTitle = uploaded.fileName.substringBeforeLast(".").ifBlank { uploaded.fileName }
        val byPage = (uploaded.blocks ?: emptyList()).groupBy { it.slidePage.coerceAtLeast(1) }
        val leaves = if (byPage.isNotEmpty()) {
            byPage.entries.sortedBy { it.key }.take(8).mapIndexed { idx, (pageNum, blocks) ->
                val head = blocks.firstOrNull { it.kind.equals("heading", true) }?.text
                    ?: blocks.firstOrNull()?.text
                    ?: "Trang $pageNum"
                val detail = blocks.filter { it.text != head }.take(2).joinToString(" • ") { it.text }
                MindmapLeafNode(
                    id = "tmp_leaf_${uploaded.id}_$idx",
                    title = head.take(90),
                    slideRef = "Trang $pageNum",
                    lectureId = 0L,
                    slideNumber = pageNum,
                    timestampSec = 0,
                    summary = detail.ifBlank { head },
                    isMastered = false,
                )
            }
        } else {
            listOf(
                MindmapLeafNode(
                    id = "tmp_leaf_${uploaded.id}_0",
                    title = cleanTitle,
                    slideRef = "Trang 1",
                    lectureId = 0L,
                    slideNumber = 1,
                    timestampSec = 0,
                    summary = "${uploaded.pageCount} trang tài liệu mới nạp",
                    isMastered = false,
                )
            )
        }
        val newBranch = MindmapBranch(
            id = "tmp_vault_${uploaded.id}",
            lectureId = 0L,
            title = cleanTitle,
            tone = tones[currentBranches.size % tones.size],
            isNewlyAdded = true,
            leaves = leaves,
        )
        _mindmapState.value = _mindmapState.value.copy(
            branches = currentBranches.filterNot { it.id == newBranch.id } + newBranch
        )
    }

    private fun buildFallbackMindmapBranches(courseId: Long): List<MindmapBranch> {
        val tones = BranchTone.values()
        return _chapters.value.mapIndexed { idx, ch ->
            val chTitleClean = ch.title.substringBeforeLast(".")
            val leaves = if (ch.id == _currentLectureId.value && _inlinePages.value.isNotEmpty()) {
                _inlinePages.value.take(8).mapIndexed { pIdx, p ->
                    val head = p.slideTitle.ifBlank { p.blocks.firstOrNull()?.originalSlideText ?: "Trang ${p.pageNumber}" }
                    val firstTs = p.blocks.flatMap { it.inlineNotes }.firstOrNull()?.timestampSec?.toInt() ?: 0
                    val summary = p.blocks.filter { it.originalSlideText != head }.take(2)
                        .joinToString(" • ") { it.originalSlideText }.ifBlank { head }
                    MindmapLeafNode(
                        id = "fb_${ch.id}_${p.pageNumber}_$pIdx",
                        title = head.take(90),
                        slideRef = "Trang ${p.pageNumber}",
                        lectureId = ch.id,
                        slideNumber = p.pageNumber,
                        timestampSec = firstTs,
                        summary = summary,
                        isMastered = false,
                    )
                }
            } else {
                listOf(
                    MindmapLeafNode(
                        id = "fb_ch_${ch.id}",
                        title = chTitleClean,
                        slideRef = if (ch.slideCount > 1) "Trang 1–${ch.slideCount}" else "Trang 1",
                        lectureId = ch.id,
                        slideNumber = 1,
                        timestampSec = 0,
                        summary = "${ch.slideCount} trang thuộc môn #$courseId",
                        isMastered = false,
                    )
                )
            }
            MindmapBranch(
                id = "fb_br_${ch.id}",
                lectureId = ch.id,
                title = chTitleClean,
                tone = tones[idx % tones.size],
                isNewlyAdded = false,
                leaves = leaves,
            )
        }
    }

    // =========================================================================
    // TỪ ĐIỂN SỐNG TOÀN HỆ THỐNG
    // =========================================================================
    private fun livingDictCacheFile(courseId: Long): File? {
        val ctx = appContext ?: return null
        return File(ctx.filesDir, "cache_living_dict_${courseId}.json")
    }

    private fun saveLivingDictionaryCache(courseId: Long, entries: List<SavedLivingEntry>) {
        val file = livingDictCacheFile(courseId) ?: return
        runCatching { file.writeText(gson.toJson(LivingDictionaryCachePayload(courseId, entries))) }
    }

    private fun loadLivingDictionaryCache(courseId: Long): List<SavedLivingEntry> {
        val file = livingDictCacheFile(courseId) ?: return emptyList()
        if (!file.exists()) return emptyList()
        return runCatching {
            gson.fromJson(file.readText(), LivingDictionaryCachePayload::class.java)?.entries ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private suspend fun loadSavedLivingEntriesSuspend(courseId: Long) {
        try {
            val res = apiService.getSavedLivingEntries(courseId)
            if (res.isSuccessful && res.body() != null) {
                val mapped = res.body()!!.entries.map { it.toUiModel() }
                _savedLivingEntries.value = mapped
                saveLivingDictionaryCache(courseId, mapped)
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadSavedLivingEntriesSuspend error: ${e.message}")
        }
        val cached = loadLivingDictionaryCache(courseId)
        if (cached.isNotEmpty()) _savedLivingEntries.value = cached
    }

    fun loadSavedLivingEntries(courseId: Long = _selectedCourseId.value) {
        viewModelScope.launch {
            loadSavedLivingEntriesSuspend(courseId)
        }
    }

    fun setLivingVaultFilter(filter: LivingVaultFilter) {
        _livingVaultFilter.value = filter
    }

    fun openSavedLivingEntry(entry: SavedLivingEntry) {
        _activeLivingLookup.value = LivingLookupResult(
            id = entry.id,
            term = entry.term,
            originLabel = entry.originLabel,
            lectureId = entry.lectureId,
            slideNumber = entry.slideNumber,
            contextQuote = entry.contextQuote,
            aiExplanation = entry.summary,
            codeExample = entry.codeExample,
            simpleFollowup = entry.simpleFollowup,
            pitfallFollowup = entry.pitfallFollowup,
            trustedSources = entry.trustedSources,
        )
    }

    fun dismissLivingLookup() {
        _activeLivingLookup.value = null
        _isLookingUpLivingTerm.value = false
    }

    fun lookupLivingTerm(
        selectedText: String,
        surroundingSentence: String = selectedText,
        courseId: Long? = _selectedCourseId.value,
        lectureId: Long? = _currentLectureId.value,
        slideNumber: Int? = null,
        originLabel: String? = null,
    ) {
        val cleanTerm = selectedText.trim()
        if (cleanTerm.isEmpty()) return

        val resolvedOrigin = originLabel?.takeIf { it.isNotBlank() }
            ?: if (slideNumber != null) "Trang $slideNumber" else "Từ điển sống"
        val resolvedQuote = surroundingSentence.trim().ifBlank { cleanTerm }
        val existingSaved = _savedLivingEntries.value.find { it.term.equals(cleanTerm, ignoreCase = true) }

        _isLookingUpLivingTerm.value = true
        _activeLivingLookup.value = LivingLookupResult(
            id = existingSaved?.id,
            term = cleanTerm,
            originLabel = resolvedOrigin,
            lectureId = lectureId?.takeIf { it > 0L },
            slideNumber = slideNumber,
            contextQuote = resolvedQuote,
            aiExplanation = existingSaved?.summary?.takeIf { it.isNotBlank() }
                ?: "Đang phân tích ngữ cảnh và tổng hợp ví dụ thực tế cho \"$cleanTerm\"...",
            codeExample = existingSaved?.codeExample,
            simpleFollowup = existingSaved?.simpleFollowup,
            pitfallFollowup = existingSaved?.pitfallFollowup,
            trustedSources = existingSaved?.trustedSources ?: emptyList(),
        )

        viewModelScope.launch {
            try {
                val res = apiService.lookupLivingTerm(
                    LivingLookupRequestDto(
                        courseId = courseId?.takeIf { it > 0L },
                        lectureId = lectureId?.takeIf { it > 0L },
                        slideNumber = slideNumber,
                        selectedText = cleanTerm,
                        surroundingSentence = resolvedQuote,
                        originLabel = resolvedOrigin,
                    )
                )
                if (res.isSuccessful && res.body() != null) {
                    val body = res.body()!!
                    val matchedSaved = _savedLivingEntries.value.find {
                        it.term.equals(body.term.ifBlank { cleanTerm }, ignoreCase = true)
                    }
                    _activeLivingLookup.value = LivingLookupResult(
                        id = matchedSaved?.id,
                        term = body.term.ifBlank { cleanTerm },
                        originLabel = body.originLabel.ifBlank { resolvedOrigin },
                        lectureId = body.lectureId ?: lectureId?.takeIf { it > 0L },
                        slideNumber = body.slideNumber ?: slideNumber,
                        contextQuote = body.contextQuote.ifBlank { resolvedQuote },
                        aiExplanation = body.aiExplanation.ifBlank {
                            matchedSaved?.summary ?: "Thuật ngữ \"$cleanTerm\" xuất hiện trong: $resolvedQuote."
                        },
                        codeExample = body.codeExample,
                        simpleFollowup = body.simpleFollowup,
                        pitfallFollowup = body.pitfallFollowup,
                        trustedSources = body.trustedSources.map { it.toUiModel() },
                    )
                } else {
                    _activeLivingLookup.value = _activeLivingLookup.value?.copy(
                        aiExplanation = existingSaved?.summary
                            ?: "Máy chủ phản hồi mã ${res.code()}. Ngữ cảnh gốc: \"$resolvedQuote\"."
                    )
                }
            } catch (e: Exception) {
                Log.w(TAG, "lookupLivingTerm error: ${e.message}")
                _activeLivingLookup.value = _activeLivingLookup.value?.copy(
                    aiExplanation = existingSaved?.summary
                        ?: "Không thể kết nối máy chủ AI. Ngữ cảnh bạn chọn: \"$resolvedQuote\"."
                )
            } finally {
                _isLookingUpLivingTerm.value = false
            }
        }
    }

    fun saveLivingLookupToVault(result: LivingLookupResult) {
        if (result.term.isBlank()) return
        viewModelScope.launch {
            val activeCourseId = _selectedCourseId.value
            val isExternal = result.originLabel == "Tra cứu ngoài ứng dụng"
            val reqCourseId = if (isExternal) null else activeCourseId.takeIf { it > 0L }
            try {
                val res = apiService.saveLivingDictionaryEntry(
                    SaveLivingEntryRequestDto(
                        courseId = reqCourseId,
                        lectureId = result.lectureId?.takeIf { it > 0L },
                        slideNumber = result.slideNumber,
                        originLabel = result.originLabel.ifBlank { "Từ điển sống" },
                        term = result.term,
                        contextQuote = result.contextQuote,
                        aiExplanation = result.aiExplanation,
                        codeExample = result.codeExample,
                        simpleFollowup = result.simpleFollowup,
                        pitfallFollowup = result.pitfallFollowup,
                        trustedSources = result.trustedSources.map { it.toDto() },
                    )
                )
                if (res.isSuccessful && res.body() != null) {
                    val savedUi = res.body()!!.toUiModel()
                    val updatedList = listOf(savedUi) + _savedLivingEntries.value.filterNot {
                        it.id == savedUi.id || it.term.equals(savedUi.term, ignoreCase = true)
                    }
                    _savedLivingEntries.value = updatedList
                    _activeLivingLookup.value = _activeLivingLookup.value?.let {
                        if (it.term.equals(savedUi.term, ignoreCase = true)) it.copy(id = savedUi.id) else it
                    }
                    saveLivingDictionaryCache(activeCourseId, updatedList)
                    if (!isExternal) {
                        appContext?.let {
                            Toast.makeText(it, "Đã lưu \"${savedUi.term}\" vào Từ điển sống", Toast.LENGTH_SHORT).show()
                        }
                    }
                    return@launch
                }
            } catch (e: Exception) {
                Log.w(TAG, "saveLivingLookupToVault error: ${e.message}")
            }

            val localId = result.id ?: -System.currentTimeMillis()
            val localEntry = SavedLivingEntry(
                id = localId,
                term = result.term,
                originLabel = result.originLabel.ifBlank { "Từ điển sống" },
                lectureId = result.lectureId,
                slideNumber = result.slideNumber,
                contextQuote = result.contextQuote,
                summary = result.aiExplanation,
                isMastered = false,
                isNew = true,
                codeExample = result.codeExample,
                simpleFollowup = result.simpleFollowup,
                pitfallFollowup = result.pitfallFollowup,
                trustedSources = result.trustedSources,
            )
            val updatedList = listOf(localEntry) + _savedLivingEntries.value.filterNot {
                it.term.equals(localEntry.term, ignoreCase = true)
            }
            _savedLivingEntries.value = updatedList
            _activeLivingLookup.value = _activeLivingLookup.value?.copy(id = localId)
            saveLivingDictionaryCache(activeCourseId, updatedList)
        }
    }

    fun toggleSavedLivingMastery(entryId: Long) {
        val activeCourseId = _selectedCourseId.value
        val updated = _savedLivingEntries.value.map {
            if (it.id == entryId) it.copy(isMastered = !it.isMastered, isNew = false) else it
        }
        _savedLivingEntries.value = updated
        saveLivingDictionaryCache(activeCourseId, updated)
        if (entryId <= 0L) return
        viewModelScope.launch {
            runCatching {
                val res = apiService.toggleLivingEntryMastery(entryId)
                if (res.isSuccessful && res.body() != null) {
                    val b = res.body()!!
                    val synced = _savedLivingEntries.value.map {
                        if (it.id == entryId) it.copy(isMastered = b.isMastered, isNew = b.isNew) else it
                    }
                    _savedLivingEntries.value = synced
                    saveLivingDictionaryCache(activeCourseId, synced)
                }
            }
        }
    }

    fun deleteSavedLivingEntry(entryId: Long) {
        val activeCourseId = _selectedCourseId.value
        val remaining = _savedLivingEntries.value.filterNot { it.id == entryId }
        _savedLivingEntries.value = remaining
        saveLivingDictionaryCache(activeCourseId, remaining)
        if (_activeLivingLookup.value?.id == entryId) {
            _activeLivingLookup.value = _activeLivingLookup.value?.copy(id = null)
        }
        if (entryId <= 0L) return
        viewModelScope.launch {
            runCatching { apiService.deleteLivingEntry(entryId) }
        }
    }

    // =========================================================================
    // FEYNMAN VOICE CHECK
    // =========================================================================
    fun evaluateFeynmanVoice(
        context: Context,
        audioUri: Uri,
        vaultSlideId: Long? = null,
        slideUri: Uri? = null,
        lectureId: Long? = null,
        languageMode: LectureLanguageMode = _languageMode.value,
        focusStartPage: Int? = null,
        focusEndPage: Int? = null,
    ) {
        viewModelScope.launch {
            _isEvaluatingFeynman.value = true
            _errorMessage.value = null
            var tempAudioFile: File? = null
            var tempSlideFile: File? = null
            try {
                val (audioPart, tmpAudio) = uriToMultipartPart(context, audioUri, "audio_file")
                tempAudioFile = tmpAudio
                val slidePair = slideUri?.let { uriToMultipartPart(context, it, "slide_file") }
                tempSlideFile = slidePair?.second
                val courseId = _selectedCourseId.value
                val resolvedLectureId = lectureId ?: if (vaultSlideId == null && slideUri == null && _currentLectureId.value > 0L) {
                    _currentLectureId.value
                } else null
                val res = apiService.evaluateFeynmanVoice(
                    audioFile = audioPart,
                    courseId = courseId.takeIf { it > 0L }?.toString()?.toRequestBody("text/plain".toMediaTypeOrNull()),
                    vaultSlideId = vaultSlideId?.takeIf { it > 0L }?.toString()?.toRequestBody("text/plain".toMediaTypeOrNull()),
                    lectureId = resolvedLectureId?.takeIf { it > 0L }?.toString()?.toRequestBody("text/plain".toMediaTypeOrNull()),
                    slideFile = slidePair?.first,
                    language = languageMode.apiCode.toRequestBody("text/plain".toMediaTypeOrNull()),
                    focusStartPage = focusStartPage?.takeIf { it > 0 }?.toString()?.toRequestBody("text/plain".toMediaTypeOrNull()),
                    focusEndPage = focusEndPage?.takeIf { it > 0 }?.toString()?.toRequestBody("text/plain".toMediaTypeOrNull()),
                )
                if (res.isSuccessful && res.body() != null) {
                    _feynmanResult.value = res.body()
                    if (slideUri != null && courseId > 0L) {
                        loadSlideVaultSuspend(courseId)
                    }
                    if (courseId > 0L) {
                        loadExamReadinessSuspend(courseId)
                    }
                } else {
                    val errText = parseApiErrorMessage(runCatching { res.errorBody()?.string() }.getOrNull())
                    _errorMessage.value = "Không thể chấm bài Feynman (${res.code()}): ${errText.take(160)}"
                }
            } catch (e: Exception) {
                Log.e(TAG, "evaluateFeynmanVoice error", e)
                _errorMessage.value = "Lỗi chấm bài tự giảng lại: ${e.message}"
            } finally {
                tempAudioFile?.delete()
                tempSlideFile?.delete()
                _isEvaluatingFeynman.value = false
            }
        }
    }

    fun replyFeynmanOralQuestion(
        context: Context,
        sessionId: Long,
        audioUri: Uri,
        languageMode: LectureLanguageMode = _languageMode.value,
    ) {
        if (sessionId <= 0L) {
            _errorMessage.value = "Phiên vấn đáp chưa sẵn sàng. Hãy chấm vòng 1 trước."
            return
        }
        viewModelScope.launch {
            _isReplyingFeynmanOral.value = true
            _errorMessage.value = null
            var tempAudioFile: File? = null
            try {
                val (audioPart, tmpAudio) = uriToMultipartPart(context, audioUri, "audio_file")
                tempAudioFile = tmpAudio
                val res = apiService.replyFeynmanOralQuestion(
                    sessionId = sessionId,
                    audioFile = audioPart,
                    language = languageMode.apiCode.toRequestBody("text/plain".toMediaTypeOrNull()),
                )
                if (res.isSuccessful && res.body() != null) {
                    _feynmanResult.value = res.body()
                    val cId = _selectedCourseId.value
                    if (cId > 0L) {
                        loadExamReadinessSuspend(cId)
                    }
                } else {
                    val errText = parseApiErrorMessage(runCatching { res.errorBody()?.string() }.getOrNull())
                    _errorMessage.value = "Không thể chấm vòng vấn đáp (${res.code()}): ${errText.take(160)}"
                }
            } catch (e: Exception) {
                Log.e(TAG, "replyFeynmanOralQuestion error", e)
                _errorMessage.value = "Lỗi chấm câu trả lời vấn đáp: ${e.message}"
            } finally {
                tempAudioFile?.delete()
                _isReplyingFeynmanOral.value = false
            }
        }
    }

    // =========================================================================
    // BẢN ĐỒ NHIỆT LỖ HỔNG KIẾN THỨC TRƯỚC KỲ THI (EXAM READINESS HEATMAP)
    // =========================================================================
    private fun examReadinessCacheFile(courseId: Long): File? {
        val ctx = appContext ?: return null
        return File(ctx.filesDir, "cache_exam_readiness_${courseId}.json")
    }

    private fun saveExamReadinessCache(courseId: Long, payload: CourseExamReadinessResponseDto) {
        val file = examReadinessCacheFile(courseId) ?: return
        runCatching { file.writeText(gson.toJson(payload)) }
    }

    private fun loadExamReadinessCache(courseId: Long): CourseExamReadinessResponseDto? {
        val file = examReadinessCacheFile(courseId) ?: return null
        if (!file.exists()) return null
        return runCatching {
            gson.fromJson(file.readText(), CourseExamReadinessResponseDto::class.java)
        }.getOrNull()
    }

    private suspend fun loadExamReadinessSuspend(courseId: Long) {
        if (courseId <= 0L) {
            _examReadiness.value = null
            return
        }
        try {
            val res = apiService.getCourseExamReadiness(courseId)
            if (res.isSuccessful && res.body() != null) {
                val body = res.body()!!
                _examReadiness.value = body
                saveExamReadinessCache(courseId, body)
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadExamReadinessSuspend error: ${e.message}")
        }
        loadExamReadinessCache(courseId)?.let { _examReadiness.value = it }
    }

    fun refreshExamReadiness(courseId: Long = _selectedCourseId.value) {
        if (courseId <= 0L) return
        viewModelScope.launch { loadExamReadinessSuspend(courseId) }
    }

    // =========================================================================
    // KHO ĐỀ TRẮC NGHIỆM ÔN TẬP (COURSE QUIZ BANK)
    // =========================================================================
    private fun courseQuizzesCacheFile(courseId: Long): File? {
        val ctx = appContext ?: return null
        return File(ctx.filesDir, "cache_quizzes_${courseId}.json")
    }

    private fun saveCourseQuizzesCache(courseId: Long, quizzes: List<CourseQuizDto>) {
        val file = courseQuizzesCacheFile(courseId) ?: return
        runCatching { file.writeText(gson.toJson(CourseQuizzesCachePayload(courseId, quizzes))) }
    }

    private fun loadCourseQuizzesCache(courseId: Long): List<CourseQuizDto> {
        val file = courseQuizzesCacheFile(courseId) ?: return emptyList()
        if (!file.exists()) return emptyList()
        return runCatching {
            gson.fromJson(file.readText(), CourseQuizzesCachePayload::class.java)?.quizzes ?: emptyList()
        }.getOrDefault(emptyList())
    }

    private suspend fun loadCourseQuizzesSuspend(courseId: Long) {
        try {
            val res = apiService.getCourseQuizzes(courseId)
            if (res.isSuccessful && res.body() != null) {
                val list = res.body()!!.quizzes
                _courseQuizzes.value = list
                saveCourseQuizzesCache(courseId, list)
                return
            }
        } catch (e: Exception) {
            Log.w(TAG, "loadCourseQuizzesSuspend error: ${e.message}")
        }
        val cached = loadCourseQuizzesCache(courseId)
        if (cached.isNotEmpty()) _courseQuizzes.value = cached
    }

    fun generateQuizForLecture(lectureId: Long = _currentLectureId.value, questionCount: Int = 10) {
        generateCourseOrLectureQuiz(
            questionCount = questionCount,
            cognitiveLevel = "exam_standard",
            scope = "single",
            lectureIds = if (lectureId > 0L) listOf(lectureId) else emptyList(),
            prioritizeHeatmap = true,
            startExamMode = questionCount >= 30,
        )
    }

    fun generateCourseOrLectureQuiz(
        questionCount: Int = 10,
        cognitiveLevel: String = "exam_standard",
        scope: String = "single",
        lectureIds: List<Long> = emptyList(),
        prioritizeHeatmap: Boolean = true,
        startExamMode: Boolean = questionCount >= 30,
    ) {
        val courseId = _selectedCourseId.value
        val fallbackLecId = _currentLectureId.value
        val resolvedIds = when {
            lectureIds.isNotEmpty() -> lectureIds.filter { it > 0L }.distinct()
            scope == "single" && fallbackLecId > 0L -> listOf(fallbackLecId)
            else -> emptyList()
        }
        if (courseId <= 0L && fallbackLecId <= 0L) {
            _errorMessage.value = "Hãy chọn môn học hoặc bài học trước khi sinh đề ôn tập."
            return
        }
        if (scope == "single" && resolvedIds.isEmpty()) {
            _errorMessage.value = "Hãy chọn một bài học hoặc đổi sang phạm vi Tổng hợp cả môn."
            return
        }

        viewModelScope.launch {
            _isGeneratingQuiz.value = true
            _errorMessage.value = null
            try {
                val res = if (courseId > 0L) {
                    apiService.generateCourseQuiz(
                        courseId = courseId,
                        request = GenerateCourseQuizRequestDto(
                            questionCount = questionCount,
                            cognitiveLevel = cognitiveLevel,
                            scope = scope,
                            lectureIds = resolvedIds,
                            prioritizeHeatmap = prioritizeHeatmap,
                        ),
                    )
                } else {
                    apiService.generateLectureQuiz(
                        lectureId = fallbackLecId,
                        request = GenerateQuizRequestDto(
                            questionCount = questionCount,
                            cognitiveLevel = cognitiveLevel,
                            prioritizeHeatmap = prioritizeHeatmap,
                        ),
                    )
                }
                if (res.isSuccessful && res.body() != null) {
                    val created = res.body()!!
                    val updated = listOf(created) + _courseQuizzes.value.filterNot { it.id == created.id }
                    _courseQuizzes.value = updated
                    saveCourseQuizzesCache(courseId, updated)
                    _courses.value = _courses.value.map { c ->
                        if (c.id == courseId) c.copy(quizCount = updated.size) else c
                    }
                    _activeQuizPracticeWrongOnly.value = false
                    _activeQuizExamMode.value = startExamMode
                    _activeQuiz.value = created
                    appContext?.let {
                        Toast.makeText(it, "Đã tạo & lưu \"${created.title}\"", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    _errorMessage.value = "Không thể tạo đề ôn tập (${res.code()})."
                }
            } catch (e: Exception) {
                Log.e(TAG, "generateCourseOrLectureQuiz error", e)
                _errorMessage.value = "Lỗi khi sinh đề ôn tập: ${e.message}"
            } finally {
                _isGeneratingQuiz.value = false
            }
        }
    }

    fun openSavedQuiz(
        quiz: CourseQuizDto,
        wrongOnly: Boolean = false,
        examMode: Boolean = !wrongOnly && quiz.questionCount >= 30,
    ) {
        _activeQuizPracticeWrongOnly.value = wrongOnly
        _activeQuizExamMode.value = if (wrongOnly) false else examMode
        _activeQuiz.value = quiz
    }

    fun dismissActiveQuiz() {
        _activeQuiz.value = null
        _activeQuizPracticeWrongOnly.value = false
        _activeQuizExamMode.value = false
    }

    fun submitQuiz(
        quizId: Long,
        answersMap: Map<Long, Int>,
        isPartialRetry: Boolean = false,
        onResult: (SubmitQuizResponseDto) -> Unit = {},
    ) {
        val currentQuiz = _courseQuizzes.value.find { it.id == quizId } ?: _activeQuiz.value ?: return
        viewModelScope.launch {
            _isSubmittingQuiz.value = true
            try {
                val reqItems = answersMap.entries.map { (qId, selIdx) ->
                    QuizAnswerInputDto(questionId = qId, selectedIndex = selIdx)
                }
                val res = apiService.submitQuizAttempt(
                    quizId,
                    SubmitQuizRequestDto(
                        answers = reqItems,
                        isPartialRetry = isPartialRetry,
                    ),
                )
                if (res.isSuccessful && res.body() != null) {
                    val result = res.body()!!
                    val courseId = _selectedCourseId.value
                    val updatedList = _courseQuizzes.value.map { if (it.id == quizId) result.quiz else it }
                    _courseQuizzes.value = updatedList
                    saveCourseQuizzesCache(courseId, updatedList)
                    _activeQuiz.value = result.quiz
                    if (result.mindmapUpdated || result.scorePercent >= 80) {
                        refreshCourseMindmapSuspend(courseId)
                    }
                    if (courseId > 0L) {
                        loadExamReadinessSuspend(courseId)
                    }
                    onResult(result)
                    return@launch
                }
            } catch (e: Exception) {
                Log.w(TAG, "submitQuiz offline fallback: ${e.message}")
            } finally {
                _isSubmittingQuiz.value = false
            }

            var correct = 0
            val gradedQuestions = currentQuiz.questions.map { q ->
                val wasAnswered = answersMap.containsKey(q.id)
                if (isPartialRetry && !wasAnswered) {
                    if (q.isLastCorrect == true) correct++
                    q
                } else {
                    val sel = answersMap[q.id]?.takeIf { it >= 0 }
                    val ok = sel != null && sel == q.correctIndex
                    if (ok) correct++
                    q.copy(
                        lastSelectedIndex = sel,
                        isLastCorrect = ok,
                        wrongCount = if (!ok) q.wrongCount + 1 else q.wrongCount,
                    )
                }
            }
            val total = gradedQuestions.size
            val pct = if (total > 0) ((correct * 100f) / total).toInt() else 0
            val localQuiz = currentQuiz.copy(
                attemptCount = currentQuiz.attemptCount + 1,
                lastScorePercent = pct,
                bestScorePercent = maxOf(currentQuiz.bestScorePercent ?: 0, pct),
                lastCorrectCount = correct,
                questions = gradedQuestions,
            )
            val courseId = _selectedCourseId.value
            val updatedList = _courseQuizzes.value.map { if (it.id == quizId) localQuiz else it }
            _courseQuizzes.value = updatedList
            saveCourseQuizzesCache(courseId, updatedList)
            _activeQuiz.value = localQuiz
            onResult(SubmitQuizResponseDto(localQuiz, correct, total, pct, false))
        }
    }

    fun deleteQuiz(quizId: Long) {
        val courseId = _selectedCourseId.value
        val remaining = _courseQuizzes.value.filterNot { it.id == quizId }
        _courseQuizzes.value = remaining
        saveCourseQuizzesCache(courseId, remaining)
        _courses.value = _courses.value.map { c ->
            if (c.id == courseId) c.copy(quizCount = remaining.size) else c
        }
        if (_activeQuiz.value?.id == quizId) _activeQuiz.value = null
        if (quizId <= 0L) return
        viewModelScope.launch {
            runCatching { apiService.deleteCourseQuiz(quizId) }
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================
    private fun inferNoteCategory(rawCategory: String?, text: String): String {
        val cleaned = rawCategory?.trim()?.lowercase()
        if (cleaned == "worked_example" || cleaned == "exam_tip") return cleaned
        val lower = text.trim().lowercase()
        if (lower.startsWith("lưu ý") || lower.startsWith("mẹo") || lower.startsWith("cảnh báo") ||
            lower.contains("bắt buộc") || lower.contains("tránh lỗi") || lower.contains("hay ra thi")
        ) return "exam_tip"
        if (lower.startsWith("ví dụ") || lower.startsWith("thực hành") || lower.startsWith("minh họa")) {
            return "worked_example"
        }
        return "core_explanation"
    }

    private fun mapDtoToAnnotatedPages(dtoPages: List<AnnotatedSlidePageDto>): List<AnnotatedSlidePageUi> {
        return dtoPages.map { p ->
            val mappedBlocks = p.blocks.map { b ->
                SlideDocumentBlockUi(
                    blockId = b.blockId,
                    kind = b.kind,
                    originalSlideText = b.originalSlideText,
                    imageUrl = b.imageUrl,
                    isCurrentlySpoken = b.isCurrentlySpoken,
                    isMarkedConfused = b.isMarkedConfused,
                    inlineNotes = b.inlineNotes.map { n ->
                        InlineLecturerNote(
                            id = n.id,
                            explanationText = n.explanationText,
                            timestampSec = n.timestampSec,
                            timestampLabel = n.timestampLabel.ifEmpty { formatSeconds(n.timestampSec) },
                            category = inferNoteCategory(n.category, n.explanationText),
                            evidenceQuote = n.evidenceQuote ?: "",
                            isEdited = n.isEdited == true,
                        )
                    },
                    highlights = b.highlights.map { h ->
                        InlineConceptHighlight(
                            term = h.term,
                            sourceType = if (h.sourceType.equals("previous_lecture", true)) {
                                HighlightSourceType.PREVIOUS_LECTURE
                            } else {
                                HighlightSourceType.ACADEMIC_INTERNET
                            },
                            sourceLabel = h.sourceLabel,
                            explanation = h.explanation,
                        )
                    },
                )
            }
            val resolvedTimeRange = p.timeRangeLabel?.takeIf { it.isNotBlank() } ?: run {
                val noteTimes = mappedBlocks.flatMap { it.inlineNotes }.map { it.timestampSec }.filter { it > 0f }
                if (noteTimes.isEmpty()) "" else {
                    val sStr = formatSeconds(noteTimes.minOrNull() ?: 0f)
                    val eStr = formatSeconds(noteTimes.maxOrNull() ?: 0f)
                    if (eStr != sStr) "$sStr – $eStr" else sStr
                }
            }
            AnnotatedSlidePageUi(
                pageNumber = p.pageNumber,
                slideTitle = p.slideTitle,
                timeRangeLabel = resolvedTimeRange,
                blocks = mappedBlocks,
            )
        }
    }

    private fun TrustedSourceDocDto.toUiModel() = TrustedSourceDoc(domain, badge, title, excerpt, url)
    private fun TrustedSourceDoc.toDto() = TrustedSourceDocDto(domain, badge, title, excerpt, url)

    private fun SavedLivingEntryDto.toUiModel() = SavedLivingEntry(
        id = id,
        term = term,
        originLabel = originLabel.ifBlank { "Từ điển sống" },
        lectureId = lectureId,
        slideNumber = slideNumber,
        contextQuote = contextQuote,
        summary = aiExplanation,
        isMastered = isMastered,
        isNew = isNew,
        codeExample = codeExample,
        simpleFollowup = simpleFollowup,
        pitfallFollowup = pitfallFollowup,
        trustedSources = trustedSources.map { it.toUiModel() },
    )

    private fun inferMimeTypeFromFileName(fileName: String, rawMime: String?): String {
        if (!rawMime.isNullOrBlank() && rawMime != "application/octet-stream") return rawMime
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "doc" -> "application/msword"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "ppt" -> "application/vnd.ms-powerpoint"
            "txt", "md" -> "text/plain"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "webm" -> "audio/webm"
            else -> rawMime ?: "application/octet-stream"
        }
    }

    private fun parseApiErrorMessage(rawBody: String?): String {
        val text = rawBody?.trim().orEmpty()
        if (text.isEmpty()) return ""
        return runCatching {
            val obj = com.google.gson.JsonParser.parseString(text).asJsonObject
            obj.get("error")?.asString?.takeIf { it.isNotBlank() }
                ?: obj.get("message")?.asString?.takeIf { it.isNotBlank() }
                ?: obj.get("detail")?.asString?.takeIf { it.isNotBlank() }
                ?: text.take(160)
        }.getOrElse {
            if (text.startsWith("<")) "Lỗi máy chủ nội bộ" else text.take(160)
        }
    }

    /**
     * Với tệp video MP4/MOV/3GP dung lượng lớn (> 20 MB), tách riêng track âm thanh AAC (không mã hóa lại)
     * sang tệp .m4a nhỏ gọn trước khi tải lên qua Wi-Fi/Ngrok. Trả về null để fallback upload nguyên bản nếu không phù hợp.
     */
    private fun extractAudioOnlyIfLargeVideo(context: Context, sourceFile: File, displayName: String): Pair<File, String>? {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("mp4", "mov", "3gp")) return null
        if (sourceFile.length() <= 20L * 1024L * 1024L) return null

        val baseName = displayName.substringBeforeLast('.').ifBlank { "lecture_audio" }
        val safeBase = baseName.replace(Regex("[^a-zA-Z0-9._\\-À-ỹ]"), "_")
        val outFile = File(context.cacheDir, "demux_${System.currentTimeMillis()}_${safeBase}.m4a")
        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        return runCatching {
            extractor = MediaExtractor().apply { setDataSource(sourceFile.absolutePath) }
            val ex = extractor!!
            var hasVideo = false
            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null

            for (i in 0 until ex.trackCount) {
                val fmt = ex.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    hasVideo = true
                } else if (audioTrackIndex == -1 && mime.startsWith("audio/mp4a")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                }
            }

            if (!hasVideo || audioTrackIndex == -1 || audioFormat == null) {
                return@runCatching null
            }

            ex.selectTrack(audioTrackIndex)
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val mx = muxer!!
            val outTrackIndex = mx.addTrack(audioFormat)
            mx.start()
            muxerStarted = true

            val buffer = ByteBuffer.allocate(256 * 1024)
            val bufferInfo = MediaCodec.BufferInfo()
            while (true) {
                buffer.clear()
                val sampleSize = ex.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                var codecFlags = 0
                if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    codecFlags = codecFlags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                bufferInfo.set(0, sampleSize, ex.sampleTime, codecFlags)
                mx.writeSampleData(outTrackIndex, buffer, bufferInfo)
                ex.advance()
            }

            mx.stop()
            muxerStarted = false
            if (outFile.length() > 1024L && outFile.length() < sourceFile.length()) {
                Log.i(TAG, "Lossless MP4 audio demux: ${sourceFile.length() / 1048576}MB -> ${outFile.length() / 1048576}MB")
                outFile to "${baseName}.m4a"
            } else {
                outFile.delete()
                null
            }
        }.onFailure { err ->
            Log.w(TAG, "extractAudioOnlyIfLargeVideo fallback to original: ${err.message}")
            outFile.delete()
        }.also {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { extractor?.release() }
        }.getOrNull()
    }

    private fun uriToMultipartPart(context: Context, uri: Uri, partName: String): Pair<MultipartBody.Part, File?> {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val localPath = uri.path ?: throw IllegalArgumentException("Đường dẫn tệp ghi âm trống")
            val localFile = File(localPath)
            if (!localFile.exists()) throw IllegalArgumentException("Không tìm thấy tệp ghi âm tại: $localPath")
            val fileName = localFile.name.ifBlank {
                if (partName.contains("audio") || partName.contains("voice")) "recording.m4a" else "document.pdf"
            }
            if (partName == "audio_file") {
                val demuxed = extractAudioOnlyIfLargeVideo(context, localFile, fileName)
                if (demuxed != null) {
                    val (audioFile, audioName) = demuxed
                    return MultipartBody.Part.createFormData(partName, audioName, audioFile.asRequestBody("audio/mp4".toMediaTypeOrNull())) to audioFile
                }
            }
            val mimeType = inferMimeTypeFromFileName(fileName, null)
            return MultipartBody.Part.createFormData(partName, fileName, localFile.asRequestBody(mimeType.toMediaTypeOrNull())) to null
        }
        val contentResolver = context.contentResolver
        val fileName = getFileName(context, uri)
        val mimeType = inferMimeTypeFromFileName(fileName, contentResolver.getType(uri))
        val inputStream = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Không thể mở đường dẫn tệp")
        val safeTempName = fileName.replace(Regex("[^a-zA-Z0-9._\\-À-ỹ]"), "_")
        val tempFile = File(context.cacheDir, "upload_${System.currentTimeMillis()}_$safeTempName")
        tempFile.outputStream().use { out -> inputStream.use { inp -> inp.copyTo(out) } }
        if (partName == "audio_file") {
            val demuxed = extractAudioOnlyIfLargeVideo(context, tempFile, fileName)
            if (demuxed != null) {
                val (audioFile, audioName) = demuxed
                tempFile.delete()
                return MultipartBody.Part.createFormData(partName, audioName, audioFile.asRequestBody("audio/mp4".toMediaTypeOrNull())) to audioFile
            }
        }
        return MultipartBody.Part.createFormData(partName, fileName, tempFile.asRequestBody(mimeType.toMediaTypeOrNull())) to tempFile
    }

    private fun getFileName(context: Context, uri: Uri): String {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            val fileNameFromPath = uri.path?.let { File(it).name }
            if (!fileNameFromPath.isNullOrBlank()) return fileNameFromPath
        }
        var name = "file_${System.currentTimeMillis()}"
        runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) {
                        val cand = cursor.getString(idx)
                        if (!cand.isNullOrBlank()) name = cand
                    }
                }
            }
        }
        return name
    }

    private fun formatSeconds(sec: Float): String {
        val total = sec.toInt().coerceAtLeast(0)
        return "%02d:%02d".format(total / 60, total % 60)
    }
}

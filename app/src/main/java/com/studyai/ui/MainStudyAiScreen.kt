package com.studyai.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.MicNone
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studyai.audio.LectureAudioPlayer
import com.studyai.data.api.ApiClient
import com.studyai.data.model.CourseQuizDto
import com.studyai.data.model.FeynmanEvalResponseDto
import com.studyai.ui.capture.SlideVaultAndCaptureScreen
import com.studyai.ui.capture.VaultSlideFileUi
import com.studyai.ui.course.CourseManagerBottomSheet
import com.studyai.ui.course.CourseUiItem
import com.studyai.ui.dictionary.LivingDictionaryScreen
import com.studyai.ui.dictionary.LivingLookupBottomSheet
import com.studyai.ui.dictionary.LivingLookupResult
import com.studyai.ui.dictionary.LivingVaultFilter
import com.studyai.ui.dictionary.SavedLivingEntry
import com.studyai.ui.graph.KnowledgeRoadmapScreen
import com.studyai.ui.graph.RoadmapViewMode
import com.studyai.ui.notes.AnnotatedSlidePageUi
import com.studyai.ui.notes.ChapterUiModel
import com.studyai.ui.notes.CompactAudioPlayerBar
import com.studyai.ui.notes.InlineSlideNoteDocumentScreen
import com.studyai.ui.quiz.GenerateQuizOptionsDialog
import com.studyai.ui.quiz.InteractiveQuizPlayerDialog
import com.studyai.ui.roadmap.CourseMindmapUiState
import com.studyai.ui.roadmap.MasteryFilter
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette
import com.studyai.ui.theme.StudyAiTokens
import kotlinx.coroutines.launch

enum class StudyAiTab(
    val title: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    NOTES("Ghi chú", Icons.AutoMirrored.Filled.MenuBook, Icons.AutoMirrored.Outlined.MenuBook),
    CAPTURE("Tự học", Icons.Filled.Mic, Icons.Outlined.MicNone),
    ROADMAP("Ôn tập", Icons.Filled.School, Icons.Outlined.School),
    DICTIONARY("Từ điển", Icons.Filled.Bookmarks, Icons.Outlined.Bookmarks),
}

enum class LectureLanguageMode(
    val apiCode: String,
    val shortLabel: String,
    val fullLabel: String,
) {
    AUTO("auto", "Auto", "Tự động (Việt / Anh)"),
    VI("vi", "VI", "Tiếng Việt / Thuật ngữ Anh"),
    EN("en", "EN", "Full English (MIT / CS50...)"),
}

@Composable
fun MainStudyAiScreen(
    currentLectureId: Long = 0L,
    currentLectureTitle: String = "",
    chapters: List<ChapterUiModel> = emptyList(),
    onSelectLecture: (Long) -> Unit = {},
    targetAudioSec: Float? = null,
    onClearTargetAudio: () -> Unit = {},
    targetSlidePage: Int? = null,
    onClearTargetSlidePage: () -> Unit = {},
    mindmapState: CourseMindmapUiState = CourseMindmapUiState(courseId = 0L, courseName = "Môn học"),
    onMindmapZoomChange: (Float) -> Unit = {},
    onMindmapFilterChange: (MasteryFilter) -> Unit = {},
    onMindmapSearchQueryChange: (String) -> Unit = {},
    onToggleMindmapLeafMastery: (String) -> Unit = {},
    onMarkMindmapBranchSeen: (String) -> Unit = {},
    onNavigateToChapterSlide: (Int, Int, Float) -> Unit = { _, _, _ -> },
    courseList: List<CourseUiItem> = emptyList(),
    selectedCourseId: Long = 0L,
    onSelectCourse: (Long) -> Unit = {},
    onAddCourse: (String, String, String) -> Unit = { _, _, _ -> },
    onUpdateCourse: (CourseUiItem) -> Unit = {},
    onDeleteCourse: (CourseUiItem) -> Unit = {},
    slideVault: List<VaultSlideFileUi> = emptyList(),
    inlinePages: List<AnnotatedSlidePageUi> = emptyList(),
    onToggleConfusedBlock: (String) -> Unit = {},
    isProcessingQueue: Boolean = false,
    uploadProgress: Int = 0,
    uploadStatusText: String = "",
    onCreateStudyNotes: (android.net.Uri, android.net.Uri?, List<Float>) -> Unit = { _, _, _ -> },
    feynmanResult: FeynmanEvalResponseDto? = null,
    isEvaluatingFeynman: Boolean = false,
    onEvaluateFeynmanVoice: ((android.net.Uri, Long?, android.net.Uri?) -> Unit)? = null,
    onDismissFeynmanResult: (() -> Unit)? = null,
    courseQuizzes: List<CourseQuizDto> = emptyList(),
    activeQuiz: CourseQuizDto? = null,
    activeQuizPracticeWrongOnly: Boolean = false,
    isGeneratingQuiz: Boolean = false,
    isSubmittingQuiz: Boolean = false,
    onGenerateLectureQuiz: ((Long, Int) -> Unit)? = null,
    onOpenSavedQuiz: ((CourseQuizDto, Boolean) -> Unit)? = null,
    onDismissActiveQuiz: (() -> Unit)? = null,
    onSubmitQuizAttempt: ((Long, Map<Long, Int>) -> Unit)? = null,
    onDeleteQuiz: ((Long) -> Unit)? = null,
    isOfflineCache: Boolean = false,
    onUpdateInlineNote: (String, String) -> Unit = { _, _ -> },
    onDeleteInlineNote: (String) -> Unit = {},
    onExportMarkdown: (() -> Unit)? = null,
    savedLivingEntries: List<SavedLivingEntry> = emptyList(),
    livingVaultFilter: LivingVaultFilter = LivingVaultFilter.ALL,
    activeLivingLookup: LivingLookupResult? = null,
    isLookingUpLivingTerm: Boolean = false,
    onLivingVaultFilterChange: (LivingVaultFilter) -> Unit = {},
    onLookupLivingTerm: (selectedText: String, surroundingSentence: String, slideNumber: Int?, originLabel: String?) -> Unit = { _, _, _, _ -> },
    onSaveLivingLookup: (LivingLookupResult) -> Unit = {},
    onOpenSavedLivingEntry: (SavedLivingEntry) -> Unit = {},
    onToggleSavedLivingMastery: (Long) -> Unit = {},
    onDeleteSavedLivingEntry: (Long) -> Unit = {},
    onDismissLivingLookup: () -> Unit = {},
    isDarkTheme: Boolean = false,
    onToggleDarkTheme: () -> Unit = {},
    selectedLanguageMode: LectureLanguageMode = LectureLanguageMode.AUTO,
    onLanguageModeChange: (LectureLanguageMode) -> Unit = {},
    errorMessage: String? = null,
    onRetryLoad: () -> Unit = {},
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val audioPlayer = remember(context) { LectureAudioPlayer(context, coroutineScope) }
    val audioState by audioPlayer.state.collectAsState()
    val semantics = StudyAiExtras.colors

    DisposableEffect(audioPlayer) {
        onDispose { audioPlayer.release() }
    }

    val buildLectureAudioUrl: (Long) -> String = { lecId ->
        "${ApiClient.baseUrl.trimEnd('/')}/api/v1/lectures/$lecId/audio"
    }

    LaunchedEffect(targetAudioSec, currentLectureId) {
        if (targetAudioSec != null && targetAudioSec > 0f && currentLectureId > 0L) {
            audioPlayer.loadAndSeek(buildLectureAudioUrl(currentLectureId), targetAudioSec)
            onClearTargetAudio()
        }
    }

    var selectedTab by remember { mutableStateOf(StudyAiTab.NOTES) }
    var roadmapViewMode by remember { mutableStateOf(RoadmapViewMode.MINDMAP) }
    var showGenerateQuizDialog by remember { mutableStateOf(false) }
    var showCourseManagerSheet by remember { mutableStateOf(false) }
    var showLecturePickerSheet by remember { mutableStateOf(false) }
    var showServerConfigDialog by remember { mutableStateOf(false) }
    var showNotesSearchBar by remember { mutableStateOf(false) }
    var notesSearchQuery by remember { mutableStateOf("") }
    var showRoadmapSearchBar by remember { mutableStateOf(false) }
    var scrollToTopNonce by remember { mutableIntStateOf(0) }

    val activeCourse = courseList.find { it.id == selectedCourseId } ?: courseList.firstOrNull()
    val activeCourseName = activeCourse?.name ?: "Chưa có môn học"
    val cleanLectureTitle = remember(currentLectureTitle, activeCourseName) {
        currentLectureTitle
            .replace(Regex("^Bài\\s*#?\\d+\\s*[•:\\-–]\\s*", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { if (chapters.isEmpty()) "Chưa có bài học" else activeCourseName }
    }

    val filteredAnnotatedPages = remember(inlinePages, notesSearchQuery) {
        val query = notesSearchQuery.trim()
        if (query.isEmpty()) {
            inlinePages
        } else {
            inlinePages.filter { page ->
                page.slideTitle.contains(query, ignoreCase = true) ||
                    "Trang ${page.pageNumber}".contains(query, ignoreCase = true) ||
                    "Slide ${page.pageNumber}".contains(query, ignoreCase = true) ||
                    page.blocks.any { b ->
                        b.originalSlideText.contains(query, ignoreCase = true) ||
                            b.inlineNotes.any { n ->
                                n.explanationText.contains(query, ignoreCase = true) ||
                                    n.evidenceQuote.contains(query, ignoreCase = true)
                            } ||
                            b.highlights.any { h -> h.term.contains(query, ignoreCase = true) }
                    }
            }
        }
    }

    val totalMindmapConcepts = remember(mindmapState.branches) {
        mindmapState.branches.sumOf { it.leaves.size }
    }

    val quickLookupSuggestions = remember(savedLivingEntries, inlinePages) {
        val candidates = linkedSetOf<String>()
        savedLivingEntries.forEach { if (it.term.length in 2..36) candidates.add(it.term.trim()) }
        inlinePages.forEach { page ->
            page.blocks.forEach { block ->
                block.highlights.forEach { hl ->
                    if (hl.term.length in 2..36) candidates.add(hl.term.trim())
                }
            }
        }
        candidates.take(6).toList()
    }

    val handleNavigateToChapterSlide: (Int, Int, Float) -> Unit = { lecId, slideNo, sec ->
        selectedTab = StudyAiTab.NOTES
        onNavigateToChapterSlide(lecId, slideNo, sec)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                StudyAiTopHeader(
                    courseName = activeCourseName,
                    subtitleText = when (selectedTab) {
                        StudyAiTab.NOTES -> if (activeCourse?.code.isNullOrBlank()) {
                            "${chapters.size} bài học • ${courseQuizzes.size} đề ôn"
                        } else {
                            "${activeCourse?.code} • ${chapters.size} bài học"
                        }
                        StudyAiTab.CAPTURE -> "Tự học tài liệu & Vấn đáp Feynman"
                        StudyAiTab.ROADMAP -> "${mindmapState.branches.size} nhánh • $totalMindmapConcepts ý • ${courseQuizzes.size} đề ôn"
                        StudyAiTab.DICTIONARY -> "Từ điển sống • ${savedLivingEntries.size} mục đã lưu"
                    },
                    activeTab = selectedTab,
                    isDarkTheme = isDarkTheme,
                    showSearchBar = if (selectedTab == StudyAiTab.ROADMAP) showRoadmapSearchBar else showNotesSearchBar,
                    onToggleSearchBar = {
                        if (selectedTab == StudyAiTab.ROADMAP) {
                            showRoadmapSearchBar = !showRoadmapSearchBar
                            if (!showRoadmapSearchBar) onMindmapSearchQueryChange("")
                        } else {
                            showNotesSearchBar = !showNotesSearchBar
                            if (!showNotesSearchBar) notesSearchQuery = ""
                        }
                    },
                    onExportMarkdown = onExportMarkdown?.takeIf { currentLectureId > 0L },
                    onOpenCourseManager = { showCourseManagerSheet = true },
                    selectedLanguageMode = selectedLanguageMode,
                    onLanguageModeChange = onLanguageModeChange,
                    onToggleDarkTheme = onToggleDarkTheme,
                    onOpenServerSettings = { showServerConfigDialog = true },
                )

                // Hàng 2 (Tab Ghi chú): Thanh chọn nhanh bài học (1 chạm) + nút Tạo đề ôn tập + Tìm kiếm
                if (selectedTab == StudyAiTab.NOTES) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            AnimatedVisibility(visible = showNotesSearchBar) {
                                OutlinedTextField(
                                    value = notesSearchQuery,
                                    onValueChange = { notesSearchQuery = it },
                                    placeholder = {
                                        Text(
                                            text = "Tìm trang, từ khóa, ghi chú AI...",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Search,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    trailingIcon = {
                                        IconButton(
                                            onClick = {
                                                if (notesSearchQuery.isNotEmpty()) notesSearchQuery = ""
                                                else showNotesSearchBar = false
                                            },
                                            modifier = Modifier.size(40.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "Đóng tìm kiếm",
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding)
                                        .padding(top = 6.dp, bottom = 4.dp),
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                // 1-tap Lecture Switcher Pill
                                Surface(
                                    onClick = {
                                        if (chapters.isNotEmpty()) showLecturePickerSheet = true
                                        else selectedTab = StudyAiTab.CAPTURE
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 42.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Outlined.Article,
                                            contentDescription = null,
                                            tint = semantics.primaryText,
                                            modifier = Modifier.size(17.dp),
                                        )
                                        Text(
                                            text = cleanLectureTitle,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Icon(
                                            imageVector = Icons.Default.KeyboardArrowDown,
                                            contentDescription = "Chuyển bài học",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }

                                if (inlinePages.isNotEmpty() && onGenerateLectureQuiz != null) {
                                    Surface(
                                        onClick = { showGenerateQuizDialog = true },
                                        shape = RoundedCornerShape(12.dp),
                                        color = semantics.tealSoft,
                                        border = BorderStroke(1.dp, StudyAiPalette.Teal.copy(alpha = 0.5f)),
                                        modifier = Modifier.heightIn(min = 42.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Quiz,
                                                contentDescription = null,
                                                tint = semantics.tealText,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = if (isGeneratingQuiz) "Đang tạo..." else "Tạo đề ôn",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = semantics.tealText,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outline,
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                CompactAudioPlayerBar(
                    audioState = audioState,
                    onTogglePlayPause = { audioPlayer.togglePlayPause() },
                    onSeekToMs = { ms -> audioPlayer.seekToMs(ms) },
                    onCycleSpeed = { audioPlayer.cycleSpeed() },
                    onClose = { audioPlayer.close() },
                )
                EditorialBottomNavBar(
                    selectedTab = selectedTab,
                    onSelectTab = { tab ->
                        if (tab == selectedTab && tab == StudyAiTab.NOTES) scrollToTopNonce += 1
                        selectedTab = tab
                    },
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!errorMessage.isNullOrBlank()) {
                ErrorStatusBanner(
                    message = errorMessage,
                    onRetry = onRetryLoad,
                )
            }

            if (courseList.isEmpty() && !isOfflineCache) {
                Surface(
                    shape = RoundedCornerShape(StudyAiTokens.InnerRadius + 2.dp),
                    color = semantics.primarySoft,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding, vertical = 8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Chưa có môn học nào",
                                style = MaterialTheme.typography.titleSmall,
                                color = semantics.primaryText,
                            )
                            Text(
                                text = "Tạo môn học để lưu tài liệu, vở ghi chép và đề trắc nghiệm.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Button(
                            onClick = { showCourseManagerSheet = true },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White,
                            ),
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text("Tạo môn", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                Crossfade(
                    targetState = selectedTab,
                    animationSpec = tween(durationMillis = 180),
                    label = "studyai_tab_crossfade",
                ) { tab ->
                    when (tab) {
                        StudyAiTab.NOTES -> {
                            InlineSlideNoteDocumentScreen(
                                pages = filteredAnnotatedPages,
                                targetSlidePage = targetSlidePage,
                                onClearTargetSlidePage = onClearTargetSlidePage,
                                scrollToTopNonce = scrollToTopNonce,
                                isOfflineCache = isOfflineCache,
                                onToggleConfusedBlock = onToggleConfusedBlock,
                                onPlayTimestamp = { sec ->
                                    if (currentLectureId > 0L) {
                                        audioPlayer.loadAndSeek(buildLectureAudioUrl(currentLectureId), sec)
                                    }
                                },
                                onUpdateNote = onUpdateInlineNote,
                                onDeleteNote = onDeleteInlineNote,
                                onLookupSelectedText = { selectedText, surroundingSentence, slideNo ->
                                    val resolvedOrigin = if (slideNo != null) {
                                        "Trang $slideNo • $cleanLectureTitle"
                                    } else {
                                        cleanLectureTitle
                                    }
                                    onLookupLivingTerm(selectedText, surroundingSentence, slideNo, resolvedOrigin)
                                },
                                savedQuizzesCountForLecture = courseQuizzes.count { it.lectureId == currentLectureId },
                                isGeneratingQuiz = isGeneratingQuiz,
                                onGenerateQuizClick = if (onGenerateLectureQuiz != null && currentLectureId > 0L) {
                                    { showGenerateQuizDialog = true }
                                } else null,
                                onOpenQuizBankClick = {
                                    roadmapViewMode = RoadmapViewMode.QUIZZES
                                    selectedTab = StudyAiTab.ROADMAP
                                },
                                onGoToCaptureClick = { selectedTab = StudyAiTab.CAPTURE },
                            )
                        }

                        StudyAiTab.CAPTURE -> {
                            SlideVaultAndCaptureScreen(
                                courseName = activeCourseName,
                                slideVault = slideVault,
                                isProcessingQueue = isProcessingQueue,
                                uploadProgress = uploadProgress,
                                uploadStatusText = uploadStatusText,
                                onCreateStudyNotes = onCreateStudyNotes,
                                onOpenGeneratedNotes = { selectedTab = StudyAiTab.NOTES },
                                feynmanResult = feynmanResult,
                                isEvaluatingFeynman = isEvaluatingFeynman,
                                onEvaluateFeynmanVoice = onEvaluateFeynmanVoice,
                                onDismissFeynmanResult = onDismissFeynmanResult,
                            )
                        }

                        StudyAiTab.ROADMAP -> {
                            KnowledgeRoadmapScreen(
                                courseTitle = activeCourseName,
                                mindmapState = mindmapState.copy(
                                    courseId = selectedCourseId,
                                    courseName = mindmapState.courseName.ifBlank { activeCourseName },
                                ),
                                showSearchBar = showRoadmapSearchBar,
                                onCloseSearchBar = {
                                    showRoadmapSearchBar = false
                                    onMindmapSearchQueryChange("")
                                },
                                onSearchQueryChange = onMindmapSearchQueryChange,
                                onFilterChange = onMindmapFilterChange,
                                onZoomChange = onMindmapZoomChange,
                                onToggleLeafMastery = onToggleMindmapLeafMastery,
                                onMarkBranchSeen = onMarkMindmapBranchSeen,
                                onNavigateToLectureSlide = { lecId, slideNo, tsSec ->
                                    if (lecId > 0) {
                                        handleNavigateToChapterSlide(lecId, slideNo, tsSec)
                                    } else {
                                        selectedTab = StudyAiTab.CAPTURE
                                    }
                                },
                                courseQuizzes = courseQuizzes,
                                isGeneratingQuiz = isGeneratingQuiz,
                                onRequestGenerateQuiz = { showGenerateQuizDialog = true },
                                onOpenQuiz = { quiz, wrongOnly -> onOpenSavedQuiz?.invoke(quiz, wrongOnly) },
                                onDeleteQuiz = { qId -> onDeleteQuiz?.invoke(qId) },
                                selectedViewMode = roadmapViewMode,
                                onViewModeChange = { roadmapViewMode = it },
                            )
                        }

                        StudyAiTab.DICTIONARY -> {
                            LivingDictionaryScreen(
                                courseTitle = activeCourseName,
                                savedEntries = savedLivingEntries,
                                quickSuggestions = quickLookupSuggestions,
                                activeFilter = livingVaultFilter,
                                onFilterChange = onLivingVaultFilterChange,
                                onQuickLookup = { query ->
                                    onLookupLivingTerm(query, query, null, "Tra nhanh trong Từ điển sống")
                                },
                                onOpenEntry = onOpenSavedLivingEntry,
                                onToggleMastered = onToggleSavedLivingMastery,
                                onDeleteEntry = onDeleteSavedLivingEntry,
                                onJumpToSlide = { lecId, slideNo ->
                                    val resolvedLec = (lecId ?: currentLectureId).toInt().coerceAtLeast(1)
                                    val resolvedSlide = (slideNo ?: 1).coerceAtLeast(1)
                                    handleNavigateToChapterSlide(resolvedLec, resolvedSlide, 0f)
                                },
                            )
                        }
                    }
                }

                activeLivingLookup?.let { lookupResult ->
                    val isAlreadySaved = savedLivingEntries.any { saved ->
                        (lookupResult.id != null && saved.id == lookupResult.id) ||
                            saved.term.equals(lookupResult.term, ignoreCase = true)
                    }
                    LivingLookupBottomSheet(
                        result = lookupResult,
                        isAlreadySaved = isAlreadySaved,
                        isLoading = isLookingUpLivingTerm,
                        jumpButtonLabel = if (lookupResult.slideNumber != null) "Về đoạn đã bôi" else "Về Ghi chú",
                        onDismiss = onDismissLivingLookup,
                        onJumpToOrigin = { lecId, slideNo ->
                            onDismissLivingLookup()
                            val resolvedLec = (lecId ?: currentLectureId).toInt().coerceAtLeast(1)
                            val resolvedSlide = (slideNo ?: 1).coerceAtLeast(1)
                            handleNavigateToChapterSlide(resolvedLec, resolvedSlide, 0f)
                        },
                        onSaveToVault = onSaveLivingLookup,
                    )
                }

                if (showCourseManagerSheet) {
                    CourseManagerBottomSheet(
                        courses = courseList,
                        activeCourseId = selectedCourseId,
                        onDismiss = { showCourseManagerSheet = false },
                        onSelectCourse = { cId ->
                            onSelectCourse(cId)
                            showCourseManagerSheet = false
                        },
                        onAddCourse = onAddCourse,
                        onUpdateCourse = { id, name, code, lecturer ->
                            val existing = courseList.find { it.id == id }
                            onUpdateCourse(
                                (existing ?: CourseUiItem(id = id, name = name)).copy(
                                    name = name,
                                    code = code,
                                    lecturer = lecturer,
                                )
                            )
                        },
                        onDeleteCourse = { id ->
                            courseList.find { it.id == id }?.let(onDeleteCourse)
                        },
                        chaptersCount = chapters.size,
                        onOpenLecturePicker = {
                            showCourseManagerSheet = false
                            showLecturePickerSheet = true
                        },
                        onOpenQuizBank = {
                            roadmapViewMode = RoadmapViewMode.QUIZZES
                            selectedTab = StudyAiTab.ROADMAP
                        },
                        isDark = isDarkTheme,
                        onToggleDarkTheme = onToggleDarkTheme,
                        onOpenServerSettings = {
                            showCourseManagerSheet = false
                            showServerConfigDialog = true
                        },
                    )
                }

                if (showLecturePickerSheet) {
                    LecturePickerBottomSheet(
                        courseName = activeCourseName,
                        chapters = chapters,
                        currentLectureId = currentLectureId,
                        onSelectLecture = { ch ->
                            showLecturePickerSheet = false
                            onSelectLecture(ch.id)
                            selectedTab = StudyAiTab.NOTES
                        },
                        onDismiss = { showLecturePickerSheet = false },
                    )
                }

                if (showServerConfigDialog) {
                    ServerUrlConfigDialog(
                        initialUrl = ApiClient.baseUrl,
                        onDismiss = { showServerConfigDialog = false },
                        onSaveUrl = { newUrl ->
                            ApiClient.updateBaseUrl(context, newUrl)
                            showServerConfigDialog = false
                            onRetryLoad()
                        },
                    )
                }

                if (showGenerateQuizDialog) {
                    GenerateQuizOptionsDialog(
                        lectureTitle = cleanLectureTitle,
                        isGenerating = isGeneratingQuiz,
                        onDismiss = { showGenerateQuizDialog = false },
                        onConfirmGenerate = { qCount ->
                            showGenerateQuizDialog = false
                            onGenerateLectureQuiz?.invoke(currentLectureId, qCount)
                        },
                    )
                }

                activeQuiz?.let { quizToPlay ->
                    InteractiveQuizPlayerDialog(
                        quiz = quizToPlay,
                        practiceWrongOnly = activeQuizPracticeWrongOnly,
                        isSubmitting = isSubmittingQuiz,
                        onDismiss = { onDismissActiveQuiz?.invoke() },
                        onSubmitAttempt = { quizId, answers -> onSubmitQuizAttempt?.invoke(quizId, answers) },
                        onJumpToSlideInNotes = { lecId, slideNo ->
                            val resolvedLec = (lecId ?: currentLectureId).toInt().coerceAtLeast(1)
                            handleNavigateToChapterSlide(resolvedLec, slideNo.coerceAtLeast(1), 0f)
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LecturePickerBottomSheet(
    courseName: String,
    chapters: List<ChapterUiModel>,
    currentLectureId: Long,
    onSelectLecture: (ChapterUiModel) -> Unit,
    onDismiss: () -> Unit,
) {
    val semantics = StudyAiExtras.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Bài học • $courseName",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (chapters.isEmpty()) {
                Text(
                    text = "Chưa có bài học nào. Chuyển sang tab Tự học để nạp tài liệu đầu tiên.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.heightIn(max = 360.dp),
                ) {
                    items(chapters, key = { it.id }) { ch ->
                        val isSelected = ch.id == currentLectureId
                        Surface(
                            onClick = { onSelectLecture(ch) },
                            shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                            color = if (isSelected) semantics.primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = StudyAiTokens.MinTouchTarget)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = ch.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${ch.slideCount} trang nội dung",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (isSelected) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Đang mở",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerUrlConfigDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSaveUrl: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var draftUrl by remember { mutableStateOf(initialUrl) }
    var isTesting by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    var testPassed by remember { mutableStateOf<Boolean?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Dns,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = { Text("Cấu hình Máy chủ StudyAI", style = MaterialTheme.typography.titleLarge) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Nhập URL Ngrok hoặc IP LAN (VD: http://192.168.1.10:8000/) để kết nối mà không cần build lại ứng dụng.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = {
                        draftUrl = it
                        testStatus = null
                        testPassed = null
                    },
                    label = { Text("Server Base URL") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            draftUrl = ApiClient.DEFAULT_BASE_URL
                            testStatus = null
                            testPassed = null
                        },
                    ) {
                        Text("Mặc định", style = MaterialTheme.typography.labelMedium)
                    }
                    OutlinedButton(
                        enabled = !isTesting && draftUrl.isNotBlank(),
                        shape = RoundedCornerShape(10.dp),
                        onClick = {
                            isTesting = true
                            testStatus = "Đang kiểm tra..."
                            testPassed = null
                            scope.launch {
                                val result = ApiClient.testConnection(draftUrl)
                                isTesting = false
                                result.onSuccess { msg ->
                                    testPassed = true
                                    testStatus = msg
                                }.onFailure { err ->
                                    testPassed = false
                                    testStatus = "Lỗi: ${err.localizedMessage ?: err.javaClass.simpleName}"
                                }
                            }
                        },
                    ) {
                        Text(if (isTesting) "Đang thử..." else "Kiểm tra kết nối", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (!testStatus.isNullOrBlank()) {
                    val bg = when (testPassed) {
                        true -> MaterialTheme.colorScheme.secondaryContainer
                        false -> MaterialTheme.colorScheme.errorContainer
                        null -> MaterialTheme.colorScheme.surfaceVariant
                    }
                    val fg = when (testPassed) {
                        true -> MaterialTheme.colorScheme.onSecondaryContainer
                        false -> MaterialTheme.colorScheme.onErrorContainer
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(shape = RoundedCornerShape(10.dp), color = bg, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = testStatus!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = fg,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = draftUrl.isNotBlank(), onClick = { onSaveUrl(draftUrl) }) {
                Text("Lưu & Tải lại")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        },
    )
}

@Composable
private fun StudyAiTopHeader(
    courseName: String,
    subtitleText: String,
    activeTab: StudyAiTab,
    isDarkTheme: Boolean,
    showSearchBar: Boolean,
    onToggleSearchBar: () -> Unit,
    onExportMarkdown: (() -> Unit)?,
    onOpenCourseManager: () -> Unit,
    selectedLanguageMode: LectureLanguageMode,
    onLanguageModeChange: (LectureLanguageMode) -> Unit,
    onToggleDarkTheme: () -> Unit,
    onOpenServerSettings: () -> Unit,
) {
    var langMenuExpanded by remember { mutableStateOf(false) }
    val semantics = StudyAiExtras.colors

    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Brand Emblem + Course Selector (stable across tabs)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = StudyAiTokens.MinTouchTarget)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onOpenCourseManager() }
                        .padding(end = 8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(11.dp),
                        color = semantics.primarySoft,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = "StudyAI",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = courseName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Chọn hoặc quản lý môn học",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Contextual right action controls (40dp circular tonal buttons)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when (activeTab) {
                        StudyAiTab.NOTES -> {
                            HeaderIconButton(
                                icon = Icons.Default.Search,
                                contentDescription = "Tìm kiếm trong bài học",
                                active = showSearchBar,
                                onClick = onToggleSearchBar,
                            )
                            if (onExportMarkdown != null) {
                                HeaderIconButton(
                                    icon = Icons.Default.IosShare,
                                    contentDescription = "Xuất Markdown",
                                    active = false,
                                    onClick = onExportMarkdown,
                                )
                            }
                        }

                        StudyAiTab.CAPTURE -> {
                            Box {
                                Surface(
                                    onClick = { langMenuExpanded = true },
                                    shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                                    color = semantics.primarySoft,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                                    modifier = Modifier.height(StudyAiTokens.HeaderIconSize),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Translate,
                                            contentDescription = "Ngôn ngữ nhận dạng",
                                            tint = semantics.primaryText,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = selectedLanguageMode.shortLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = semantics.primaryText,
                                        )
                                    }
                                }
                                DropdownMenu(
                                    expanded = langMenuExpanded,
                                    onDismissRequest = { langMenuExpanded = false },
                                ) {
                                    LectureLanguageMode.values().forEach { mode ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = mode.fullLabel,
                                                    fontWeight = if (mode == selectedLanguageMode) FontWeight.SemiBold else FontWeight.Normal,
                                                )
                                            },
                                            trailingIcon = if (mode == selectedLanguageMode) {
                                                { Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)) }
                                            } else null,
                                            onClick = {
                                                langMenuExpanded = false
                                                onLanguageModeChange(mode)
                                            },
                                        )
                                    }
                                }
                            }
                            HeaderIconButton(
                                icon = Icons.Default.Dns,
                                contentDescription = "Cấu hình máy chủ",
                                active = false,
                                onClick = onOpenServerSettings,
                            )
                        }

                        StudyAiTab.ROADMAP -> {
                            HeaderIconButton(
                                icon = Icons.Default.Search,
                                contentDescription = "Tìm kiếm khái niệm hoặc đề ôn",
                                active = showSearchBar,
                                onClick = onToggleSearchBar,
                            )
                        }

                        StudyAiTab.DICTIONARY -> {
                            HeaderIconButton(
                                icon = Icons.Default.Dns,
                                contentDescription = "Cấu hình máy chủ",
                                active = false,
                                onClick = onOpenServerSettings,
                            )
                        }
                    }

                    HeaderIconButton(
                        icon = if (isDarkTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = if (isDarkTheme) "Chuyển giao diện Sáng" else "Chuyển giao diện Tối",
                        active = false,
                        onClick = onToggleDarkTheme,
                    )
                }
            }

            if (activeTab != StudyAiTab.NOTES) {
                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
private fun HeaderIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val semantics = StudyAiExtras.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) semantics.primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        ),
        modifier = Modifier.size(StudyAiTokens.HeaderIconSize),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (active) semantics.primaryText else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EditorialBottomNavBar(
    selectedTab: StudyAiTab,
    onSelectTab: (StudyAiTab) -> Unit,
) {
    val semantics = StudyAiExtras.colors
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StudyAiTab.values().forEach { tab ->
                    val isSelected = selectedTab == tab
                    val capsuleColor by animateColorAsState(
                        targetValue = if (isSelected) semantics.primarySoft else Color.Transparent,
                        animationSpec = tween(160),
                        label = "nav_capsule",
                    )
                    val contentColor by animateColorAsState(
                        targetValue = if (isSelected) semantics.primaryText else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(160),
                        label = "nav_content",
                    )

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(56.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(StudyAiTokens.PillRadius))
                                .background(capsuleColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.title,
                                tint = contentColor,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ErrorStatusBanner(
    message: String,
    onRetry: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudyAiPalette.Rose.copy(alpha = 0.4f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding, vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onRetry) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Thử lại", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

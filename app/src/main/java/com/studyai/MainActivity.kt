package com.studyai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.studyai.data.api.ApiClient
import com.studyai.ui.LectureLanguageMode
import com.studyai.ui.MainStudyAiScreen
import com.studyai.ui.theme.StudyAiTheme
import com.studyai.viewmodel.StudyAiViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: StudyAiViewModel by viewModels {
        object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                @Suppress("UNCHECKED_CAST")
                return StudyAiViewModel(ApiClient.apiService, applicationContext) as T
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        ApiClient.init(applicationContext)
        // Luôn tự động chọn đúng môn học thực tế đầu tiên từ Backend (không hardcode id = 1)
        viewModel.loadAllData(courseId = null, lectureId = null)

        setContent {
            val systemDark = isSystemInDarkTheme()
            var darkThemeOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
            val isDarkTheme = darkThemeOverride ?: systemDark
            var selectedLanguageMode by rememberSaveable { mutableStateOf(LectureLanguageMode.AUTO) }

            StudyAiTheme(darkTheme = isDarkTheme) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    val courses by viewModel.courses.collectAsState()
                    val selectedCourseId by viewModel.selectedCourseId.collectAsState()
                    val slideVault by viewModel.slideVault.collectAsState()
                    val chapters by viewModel.chapters.collectAsState()
                    val currentLectureId by viewModel.currentLectureId.collectAsState()
                    val currentLectureTitle by viewModel.currentLectureTitle.collectAsState()
                    val inlinePages by viewModel.inlinePages.collectAsState()
                    val targetAudioSec by viewModel.targetAudioSec.collectAsState()
                    val targetSlidePage by viewModel.targetSlidePage.collectAsState()
                    val mindmapState by viewModel.mindmapState.collectAsState()
                    val savedLivingEntries by viewModel.savedLivingEntries.collectAsState()
                    val livingVaultFilter by viewModel.livingVaultFilter.collectAsState()
                    val activeLivingLookup by viewModel.activeLivingLookup.collectAsState()
                    val isLookingUpLivingTerm by viewModel.isLookingUpLivingTerm.collectAsState()
                    val isLoading by viewModel.isLoading.collectAsState()
                    val errorMessage by viewModel.errorMessage.collectAsState()
                    val isProcessingQueue by viewModel.isProcessingQueue.collectAsState()
                    val uploadProgress by viewModel.uploadProgress.collectAsState()
                    val uploadStatusText by viewModel.uploadStatusText.collectAsState()
                    val feynmanResult by viewModel.feynmanResult.collectAsState()
                    val isEvaluatingFeynman by viewModel.isEvaluatingFeynman.collectAsState()
                    val isReplyingFeynmanOral by viewModel.isReplyingFeynmanOral.collectAsState()
                    val examReadiness by viewModel.examReadiness.collectAsState()
                    val courseQuizzes by viewModel.courseQuizzes.collectAsState()
                    val activeQuiz by viewModel.activeQuiz.collectAsState()
                    val activeQuizPracticeWrongOnly by viewModel.activeQuizPracticeWrongOnly.collectAsState()
                    val activeQuizExamMode by viewModel.activeQuizExamMode.collectAsState()
                    val isGeneratingQuiz by viewModel.isGeneratingQuiz.collectAsState()
                    val isSubmittingQuiz by viewModel.isSubmittingQuiz.collectAsState()
                    val isOfflineMode by viewModel.isOfflineMode.collectAsState()

                    if (isLoading && courses.isEmpty() && inlinePages.isEmpty() && savedLivingEntries.isEmpty()) {
                        StudyAiLoadingScreen()
                    } else {
                        MainStudyAiScreen(
                            currentLectureId = currentLectureId,
                            currentLectureTitle = currentLectureTitle,
                            chapters = chapters,
                            onSelectLecture = { id -> viewModel.switchLecture(id) },
                            targetAudioSec = targetAudioSec,
                            onClearTargetAudio = { viewModel.clearTargetAudio() },
                            targetSlidePage = targetSlidePage,
                            onClearTargetSlidePage = { viewModel.clearTargetSlidePage() },
                            mindmapState = mindmapState,
                            onMindmapZoomChange = { viewModel.setMindmapZoom(it) },
                            onMindmapFilterChange = { viewModel.setMindmapFilter(it) },
                            onMindmapSearchQueryChange = { viewModel.setMindmapSearchQuery(it) },
                            onToggleMindmapLeafMastery = { viewModel.toggleMindmapLeafMastery(it) },
                            onMarkMindmapBranchSeen = { viewModel.markMindmapBranchSeen(it) },
                            onNavigateToChapterSlide = { lecId, slideNo, sec ->
                                viewModel.jumpToChapterSlide(lecId, slideNo, sec)
                            },
                            courseList = courses,
                            selectedCourseId = selectedCourseId,
                            onSelectCourse = { courseId -> viewModel.switchCourse(courseId) },
                            onAddCourse = { name, code, lecturer -> viewModel.addCourse(name, code, lecturer) },
                            onUpdateCourse = { c -> viewModel.updateCourse(c.id, c.name, c.code, c.lecturer) },
                            onDeleteCourse = { c -> viewModel.deleteCourse(c.id) },
                            slideVault = slideVault,
                            inlinePages = inlinePages,
                            onToggleConfusedBlock = { blockId -> viewModel.toggleConfusedBlock(blockId) },
                            isProcessingQueue = isProcessingQueue,
                            uploadProgress = uploadProgress,
                            uploadStatusText = uploadStatusText,
                            onCreateStudyNotes = { slideUri, audioUri, confusedTs ->
                                viewModel.uploadAndTrackLecture(
                                    context = this@MainActivity,
                                    slideUri = slideUri,
                                    audioUri = audioUri,
                                    title = null,
                                    languageMode = selectedLanguageMode,
                                    confusedTimestampsSec = confusedTs,
                                )
                            },
                            feynmanResult = feynmanResult,
                            isEvaluatingFeynman = isEvaluatingFeynman,
                            isReplyingFeynmanOral = isReplyingFeynmanOral,
                            onEvaluateFeynmanVoice = { audioUri, vaultId, slideUri, focusStart, focusEnd ->
                                viewModel.evaluateFeynmanVoice(
                                    context = this@MainActivity,
                                    audioUri = audioUri,
                                    vaultSlideId = vaultId,
                                    slideUri = slideUri,
                                    lectureId = if (vaultId == null && slideUri == null && currentLectureId > 0L) currentLectureId else null,
                                    languageMode = selectedLanguageMode,
                                    focusStartPage = focusStart,
                                    focusEndPage = focusEnd,
                                )
                            },
                            onReplyFeynmanOral = { sessionId, audioUri ->
                                viewModel.replyFeynmanOralQuestion(
                                    context = this@MainActivity,
                                    sessionId = sessionId,
                                    audioUri = audioUri,
                                    languageMode = selectedLanguageMode,
                                )
                            },
                            onDismissFeynmanResult = { viewModel.clearFeynmanResult() },
                            examReadiness = examReadiness,
                            courseQuizzes = courseQuizzes,
                            activeQuiz = activeQuiz,
                            activeQuizPracticeWrongOnly = activeQuizPracticeWrongOnly,
                            activeQuizExamMode = activeQuizExamMode,
                            isGeneratingQuiz = isGeneratingQuiz,
                            isSubmittingQuiz = isSubmittingQuiz,
                            onGenerateLectureQuiz = { lecId, count -> viewModel.generateQuizForLecture(lecId, count) },
                            onGenerateQuizWithOptions = { spec ->
                                viewModel.generateCourseOrLectureQuiz(
                                    questionCount = spec.questionCount,
                                    cognitiveLevel = spec.cognitiveLevel,
                                    scope = spec.scope,
                                    lectureIds = spec.lectureIds,
                                    prioritizeHeatmap = spec.prioritizeHeatmap,
                                    startExamMode = spec.startExamMode,
                                )
                            },
                            onOpenSavedQuiz = { quiz, wrongOnly, examMode -> viewModel.openSavedQuiz(quiz, wrongOnly, examMode) },
                            onDismissActiveQuiz = { viewModel.dismissActiveQuiz() },
                            onSubmitQuizAttempt = { quizId, answers, isPartial ->
                                viewModel.submitQuiz(quizId, answers, isPartialRetry = isPartial)
                            },
                            onDeleteQuiz = { quizId -> viewModel.deleteQuiz(quizId) },
                            isOfflineCache = isOfflineMode,
                            onUpdateInlineNote = { noteId, newText -> viewModel.updateInlineNote(noteId, newText) },
                            onDeleteInlineNote = { noteId -> viewModel.deleteInlineNote(noteId) },
                            onExportMarkdown = {
                                viewModel.exportAndShareMarkdown(this@MainActivity, currentLectureId)
                            },
                            savedLivingEntries = savedLivingEntries,
                            livingVaultFilter = livingVaultFilter,
                            activeLivingLookup = activeLivingLookup,
                            isLookingUpLivingTerm = isLookingUpLivingTerm,
                            onLivingVaultFilterChange = { viewModel.setLivingVaultFilter(it) },
                            onLookupLivingTerm = { selectedText, surroundingSentence, slideNo, originLabel ->
                                viewModel.lookupLivingTerm(
                                    selectedText = selectedText,
                                    surroundingSentence = surroundingSentence,
                                    courseId = selectedCourseId,
                                    lectureId = currentLectureId.takeIf { it > 0L },
                                    slideNumber = slideNo,
                                    originLabel = originLabel,
                                )
                            },
                            onSaveLivingLookup = { result -> viewModel.saveLivingLookupToVault(result) },
                            onOpenSavedLivingEntry = { entry -> viewModel.openSavedLivingEntry(entry) },
                            onToggleSavedLivingMastery = { entryId -> viewModel.toggleSavedLivingMastery(entryId) },
                            onDeleteSavedLivingEntry = { entryId -> viewModel.deleteSavedLivingEntry(entryId) },
                            onDismissLivingLookup = { viewModel.dismissLivingLookup() },
                            isDarkTheme = isDarkTheme,
                            onToggleDarkTheme = { darkThemeOverride = !isDarkTheme },
                            selectedLanguageMode = selectedLanguageMode,
                            onLanguageModeChange = { mode ->
                                selectedLanguageMode = mode
                                viewModel.setLanguageMode(mode)
                            },
                            errorMessage = errorMessage,
                            onRetryLoad = {
                                viewModel.loadAllData(
                                    courseId = selectedCourseId.takeIf { it > 0L },
                                    lectureId = currentLectureId.takeIf { it > 0L },
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyAiLoadingScreen() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(68.dp),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                contentDescription = "StudyAI",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.padding(18.dp),
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Text(
            text = "StudyAI",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "Đang đồng bộ môn học, vở ghi chép và kho đề ôn tập...",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )

        Spacer(modifier = Modifier.height(24.dp))

        LinearProgressIndicator(
            modifier = Modifier
                .width(196.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(4.dp)),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
        )
    }
}

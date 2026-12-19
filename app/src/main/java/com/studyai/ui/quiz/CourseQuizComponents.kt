package com.studyai.ui.quiz

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.studyai.data.model.CourseQuizDto
import com.studyai.data.model.QuizQuestionDto
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette

enum class QuizBankFilter(val label: String) {
    ALL("Tất cả"),
    NEED_REVIEW("Cần ôn lại"),
    PASSED("Đã đạt ≥80%"),
}

@Composable
fun GenerateQuizOptionsDialog(
    lectureTitle: String,
    isGenerating: Boolean,
    onDismiss: () -> Unit,
    onConfirmGenerate: (questionCount: Int) -> Unit,
) {
    var selectedCount by remember { mutableIntStateOf(5) }
    val semantics = StudyAiExtras.colors
    val primarySoft = semantics.primarySoft
    val primaryText = semantics.primaryText

    AlertDialog(
        onDismissRequest = { if (!isGenerating) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = StudyAiPalette.PrimaryCobalt,
            )
        },
        title = {
            Text(
                text = "Tạo đề trắc nghiệm ôn tập",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "AI sẽ tạo câu hỏi 4 đáp án từ \"$lectureTitle\", ưu tiên các mục Chưa hiểu và thuật ngữ Từ điển sống, sau đó lưu vào thư mục môn học.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val presets = listOf(
                    5 to "5 câu • Ôn nhanh (2 phút)",
                    10 to "10 câu • Chuẩn kiểm tra (5 phút)",
                    15 to "15 câu • Tổng ôn chuyên sâu (8 phút)",
                )
                presets.forEach { (count, label) ->
                    val selected = selectedCount == count
                    Surface(
                        onClick = { if (!isGenerating) selectedCount = count },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) StudyAiPalette.PrimaryCobalt else MaterialTheme.colorScheme.outline.copy(alpha = 0.6f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) primaryText else MaterialTheme.colorScheme.onSurface,
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = StudyAiPalette.PrimaryCobalt,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }

                if (isGenerating) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = StudyAiPalette.PrimaryCobalt,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "AI đang biên soạn bộ đề...",
                            style = MaterialTheme.typography.bodySmall,
                            color = primaryText,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isGenerating,
                onClick = { onConfirmGenerate(selectedCount) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = StudyAiPalette.PrimaryCobalt,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (isGenerating) "Đang tạo..." else "Tạo & Lưu vào môn")
            }
        },
        dismissButton = {
            TextButton(enabled = !isGenerating, onClick = onDismiss) {
                Text("Hủy")
            }
        },
    )
}

@Composable
fun CourseQuizBankSection(
    courseName: String,
    quizzes: List<CourseQuizDto>,
    isGeneratingQuiz: Boolean,
    searchQuery: String = "",
    onRequestGenerateQuiz: () -> Unit,
    onOpenQuiz: (CourseQuizDto, wrongOnly: Boolean) -> Unit,
    onDeleteQuiz: (Long) -> Unit,
) {
    val isDark = StudyAiExtras.isDark
    val primarySoft = if (isDark) StudyAiPalette.PrimarySoftDark else StudyAiPalette.PrimarySoftLight
    val primaryText = if (isDark) StudyAiPalette.PrimaryTextDark else StudyAiPalette.PrimaryTextLight
    val tealSoft = if (isDark) StudyAiPalette.TealSoftDark else StudyAiPalette.TealSoftLight
    val tealText = if (isDark) StudyAiPalette.TealTextDark else StudyAiPalette.TealTextLight
    val amberSoft = if (isDark) StudyAiPalette.AmberSoftDark else StudyAiPalette.AmberSoftLight
    val amberText = if (isDark) StudyAiPalette.AmberTextDark else StudyAiPalette.AmberTextLight
    val roseSoft = if (isDark) StudyAiPalette.RoseSoftDark else StudyAiPalette.RoseSoftLight
    val roseText = if (isDark) StudyAiPalette.RoseTextDark else StudyAiPalette.RoseTextLight

    var selectedFilter by remember { mutableStateOf(QuizBankFilter.ALL) }
    var confirmDeleteQuiz by remember { mutableStateOf<CourseQuizDto?>(null) }

    val passedCount = remember(quizzes) { quizzes.count { (it.bestScorePercent ?: -1) >= 80 } }
    val avgBest = remember(quizzes) {
        val scored = quizzes.mapNotNull { it.bestScorePercent }
        if (scored.isEmpty()) null else scored.average().toInt()
    }

    val filteredQuizzes = remember(quizzes, selectedFilter, searchQuery) {
        val q = searchQuery.trim()
        quizzes.filter { quiz ->
            val matchFilter = when (selectedFilter) {
                QuizBankFilter.ALL -> true
                QuizBankFilter.PASSED -> (quiz.bestScorePercent ?: -1) >= 80
                QuizBankFilter.NEED_REVIEW -> quiz.attemptCount == 0 || (quiz.bestScorePercent ?: 0) < 80
            }
            val matchText = q.isBlank() ||
                quiz.title.contains(q, ignoreCase = true) ||
                (quiz.lectureTitle?.contains(q, ignoreCase = true) == true) ||
                quiz.sourceLabel.contains(q, ignoreCase = true)
            matchFilter && matchText
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Thẻ tổng quan thư mục môn học
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(primarySoft),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = StudyAiPalette.PrimaryCobalt,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column {
                            Text(
                                text = "Thư mục Đề ôn • $courseName",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Lưu trữ bộ đề trắc nghiệm để ôn thi lại bất cứ lúc nào",
                                fontSize = 11.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    QuizStatPill(
                        label = "Bộ đề",
                        value = "${quizzes.size}",
                        bg = primarySoft,
                        fg = primaryText,
                        modifier = Modifier.weight(1f),
                    )
                    QuizStatPill(
                        label = "Đã đạt ≥80%",
                        value = "$passedCount",
                        bg = tealSoft,
                        fg = tealText,
                        modifier = Modifier.weight(1f),
                    )
                    QuizStatPill(
                        label = "TB cao nhất",
                        value = if (avgBest != null) "$avgBest%" else "--",
                        bg = amberSoft,
                        fg = amberText,
                        modifier = Modifier.weight(1f),
                    )
                }

                Button(
                    onClick = onRequestGenerateQuiz,
                    enabled = !isGeneratingQuiz,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudyAiPalette.PrimaryCobalt,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                ) {
                    if (isGeneratingQuiz) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Đang tạo đề từ bài học...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    } else {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tạo đề mới từ bài đang học", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        // Bộ lọc chip
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(QuizBankFilter.values().toList(), key = { it.name }) { filter ->
                val isSelected = selectedFilter == filter
                Surface(
                    onClick = { selectedFilter = filter },
                    shape = RoundedCornerShape(999.dp),
                    color = if (isSelected) StudyAiPalette.Teal else MaterialTheme.colorScheme.surface,
                    border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                ) {
                    Text(
                        text = filter.label,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }

        if (filteredQuizzes.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Quiz,
                        contentDescription = null,
                        tint = StudyAiPalette.Teal,
                        modifier = Modifier.size(32.dp),
                    )
                    Text(
                        text = if (quizzes.isEmpty()) {
                            "Thư mục môn học chưa có đề trắc nghiệm nào"
                        } else {
                            "Không tìm thấy bộ đề phù hợp bộ lọc"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "Học xong một bài, bấm \"Tạo đề ôn tập\" để AI biên soạn trắc nghiệm 4 đáp án và lưu ngay vào đây để ôn thi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            filteredQuizzes.forEach { quiz ->
                val wrongCount = quiz.questions.count { it.isLastCorrect == false }
                val bestScore = quiz.bestScorePercent
                val (badgeBg, badgeFg, badgeText) = when {
                    bestScore == null -> Triple(primarySoft, primaryText, "Chưa làm")
                    bestScore >= 80 -> Triple(tealSoft, tealText, "Cao nhất: $bestScore%")
                    bestScore >= 50 -> Triple(amberSoft, amberText, "Cao nhất: $bestScore%")
                    else -> Triple(roseSoft, roseText, "Cao nhất: $bestScore%")
                }

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if ((bestScore ?: 0) >= 80) StudyAiPalette.Teal.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outline,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = badgeBg,
                                    ) {
                                        Text(
                                            text = badgeText,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = badgeFg,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    Text(
                                        text = "${quiz.questionCount} câu • ${quiz.attemptCount} lần làm",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = quiz.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = quiz.lectureTitle ?: quiz.sourceLabel,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            IconButton(
                                onClick = { confirmDeleteQuiz = quiz },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Xóa bộ đề",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { onOpenQuiz(quiz, false) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StudyAiPalette.PrimaryCobalt,
                                    contentColor = Color.White,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = if (quiz.attemptCount > 0) Icons.Default.Refresh else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (quiz.attemptCount > 0) "Làm lại đề" else "Bắt đầu làm bài",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }

                            if (wrongCount > 0) {
                                OutlinedButton(
                                    onClick = { onOpenQuiz(quiz, true) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, StudyAiPalette.Amber),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = amberSoft,
                                        contentColor = amberText,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = "Ôn $wrongCount câu sai",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    confirmDeleteQuiz?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteQuiz = null },
            title = { Text("Xóa bộ đề ôn tập?") },
            text = { Text("Bộ đề \"${target.title}\" sẽ bị xóa khỏi thư mục môn học này.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteQuiz(target.id)
                        confirmDeleteQuiz = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StudyAiPalette.Rose),
                ) {
                    Text("Xóa")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteQuiz = null }) {
                    Text("Hủy")
                }
            },
        )
    }
}

@Composable
private fun QuizStatPill(
    label: String,
    value: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                fontFamily = FontFamily.Monospace,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold,
                color = fg,
            )
            Text(
                text = label,
                fontSize = 10.5.sp,
                color = fg.copy(alpha = 0.85f),
                maxLines = 1,
            )
        }
    }
}

@Composable
fun InteractiveQuizPlayerDialog(
    quiz: CourseQuizDto,
    practiceWrongOnly: Boolean = false,
    isSubmitting: Boolean = false,
    onDismiss: () -> Unit,
    onSubmitAttempt: (quizId: Long, answers: Map<Long, Int>) -> Unit,
    onJumpToSlideInNotes: (lectureId: Long?, slideNumber: Int) -> Unit,
) {
    val isDark = StudyAiExtras.isDark
    val primarySoft = if (isDark) StudyAiPalette.PrimarySoftDark else StudyAiPalette.PrimarySoftLight
    val primaryText = if (isDark) StudyAiPalette.PrimaryTextDark else StudyAiPalette.PrimaryTextLight
    val tealSoft = if (isDark) StudyAiPalette.TealSoftDark else StudyAiPalette.TealSoftLight
    val tealText = if (isDark) StudyAiPalette.TealTextDark else StudyAiPalette.TealTextLight
    val amberSoft = if (isDark) StudyAiPalette.AmberSoftDark else StudyAiPalette.AmberSoftLight
    val amberText = if (isDark) StudyAiPalette.AmberTextDark else StudyAiPalette.AmberTextLight
    val roseSoft = if (isDark) StudyAiPalette.RoseSoftDark else StudyAiPalette.RoseSoftLight
    val roseText = if (isDark) StudyAiPalette.RoseTextDark else StudyAiPalette.RoseTextLight

    var activeWrongOnly by remember(quiz.id, practiceWrongOnly) { mutableStateOf(practiceWrongOnly) }
    val questions = remember(quiz.id, activeWrongOnly) {
        if (activeWrongOnly) {
            quiz.questions.filter { it.isLastCorrect == false }.ifEmpty { quiz.questions }
        } else {
            quiz.questions
        }
    }

    var currentIndex by remember(quiz.id, activeWrongOnly) { mutableIntStateOf(0) }
    var showSummary by remember(quiz.id, activeWrongOnly) { mutableStateOf(false) }
    val selectedAnswers = remember(quiz.id, activeWrongOnly) { mutableStateMapOf<Long, Int>() }
    val revealedQuestions = remember(quiz.id, activeWrongOnly) { mutableStateMapOf<Long, Boolean>() }

    val safeIndex = currentIndex.coerceIn(0, (questions.size - 1).coerceAtLeast(0))
    val currentQuestion: QuizQuestionDto? = questions.getOrNull(safeIndex)

    val correctInSession = remember(selectedAnswers.toMap(), questions) {
        questions.count { q -> selectedAnswers[q.id] == q.correctIndex }
    }
    val sessionPercent = if (questions.isNotEmpty()) ((correctInSession * 100f) / questions.size).toInt() else 0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Header
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            IconButton(onClick = onDismiss) {
                                Icon(Icons.Default.Close, contentDescription = "Đóng")
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = quiz.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (showSummary) {
                                        "Kết quả bài làm"
                                    } else if (activeWrongOnly) {
                                        "Ôn lại câu sai • Câu ${safeIndex + 1}/${questions.size}"
                                    } else {
                                        "Câu ${safeIndex + 1}/${questions.size} • Đã chọn ${selectedAnswers.size}/${questions.size}"
                                    },
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.size(48.dp))
                        }

                        if (!showSummary && questions.isNotEmpty()) {
                            LinearProgressIndicator(
                                progress = { ((safeIndex + 1).toFloat() / questions.size.toFloat()).coerceIn(0f, 1f) },
                                color = StudyAiPalette.PrimaryCobalt,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp),
                            )
                        } else {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                        }
                    }
                }

                if (questions.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Bộ đề chưa có câu hỏi nào.")
                    }
                } else if (!showSummary && currentQuestion != null) {
                    val chosenIdx = selectedAnswers[currentQuestion.id]
                    val isRevealed = revealedQuestions[currentQuestion.id] == true
                    val (tagBg, tagFg, tagLabel) = when (currentQuestion.difficultyTag) {
                        "application" -> Triple(tealSoft, tealText, "Vận dụng / Giải bài")
                        "exam_trap" -> Triple(amberSoft, amberText, "Bẫy hay ra thi")
                        else -> Triple(primarySoft, primaryText, "Kiến thức cốt lõi")
                    }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "q_meta") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(shape = RoundedCornerShape(999.dp), color = tagBg) {
                                    Text(
                                        text = tagLabel,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = tagFg,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                                currentQuestion.slideNumber?.let { pNo ->
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                    ) {
                                        Text(
                                            text = "Trang $pNo",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "q_card") {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = currentQuestion.questionText,
                                    fontSize = 16.sp,
                                    lineHeight = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(18.dp),
                                )
                            }
                        }

                        val optionLetters = listOf("A", "B", "C", "D")
                        items(currentQuestion.options.indices.toList(), key = { "opt_${currentQuestion.id}_$it" }) { idx ->
                            val optionText = currentQuestion.options[idx]
                            val isSelected = chosenIdx == idx
                            val isCorrectOpt = idx == currentQuestion.correctIndex

                            val cardBg = when {
                                isRevealed && isCorrectOpt -> tealSoft
                                isRevealed && isSelected && !isCorrectOpt -> roseSoft
                                isSelected -> primarySoft
                                else -> MaterialTheme.colorScheme.surface
                            }
                            val cardBorder = when {
                                isRevealed && isCorrectOpt -> StudyAiPalette.Teal
                                isRevealed && isSelected && !isCorrectOpt -> StudyAiPalette.Rose
                                isSelected -> StudyAiPalette.PrimaryCobalt
                                else -> MaterialTheme.colorScheme.outline
                            }
                            val circleBg = when {
                                isRevealed && isCorrectOpt -> StudyAiPalette.Teal
                                isRevealed && isSelected && !isCorrectOpt -> StudyAiPalette.Rose
                                isSelected -> StudyAiPalette.PrimaryCobalt
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                            val circleFg = if (isSelected || (isRevealed && isCorrectOpt)) {
                                Color.White
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }

                            Surface(
                                onClick = {
                                    if (!isRevealed) {
                                        selectedAnswers[currentQuestion.id] = idx
                                    }
                                },
                                shape = RoundedCornerShape(16.dp),
                                color = cardBg,
                                border = BorderStroke(if (isSelected || (isRevealed && isCorrectOpt)) 1.5.dp else 1.dp, cardBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(circleBg),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = optionLetters.getOrElse(idx) { "${idx + 1}" },
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = circleFg,
                                        )
                                    }
                                    Text(
                                        text = optionText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isRevealed && isCorrectOpt) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Đáp án đúng",
                                            tint = StudyAiPalette.Teal,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    } else if (isRevealed && isSelected && !isCorrectOpt) {
                                        Icon(
                                            imageVector = Icons.Default.Cancel,
                                            contentDescription = "Chưa chính xác",
                                            tint = StudyAiPalette.Rose,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }

                        item(key = "q_instant_explain") {
                            AnimatedVisibility(visible = isRevealed) {
                                val isUserRight = chosenIdx == currentQuestion.correctIndex
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isUserRight) tealSoft else amberSoft,
                                    border = BorderStroke(1.dp, if (isUserRight) StudyAiPalette.Teal else StudyAiPalette.Amber),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(
                                                imageVector = Icons.Default.Lightbulb,
                                                contentDescription = null,
                                                tint = if (isUserRight) tealText else amberText,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = if (isUserRight) "Chính xác!" else "Chưa chính xác — Đáp án đúng là ${optionLetters.getOrElse(currentQuestion.correctIndex) { "A" }}",
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isUserRight) tealText else amberText,
                                            )
                                        }
                                        Text(
                                            text = currentQuestion.explanation.ifBlank { "Xem lại trang tài liệu liên quan để củng cố ý này." },
                                            fontSize = 12.5.sp,
                                            lineHeight = 19.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Bottom bar điều hướng
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        Column {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedButton(
                                    onClick = { if (safeIndex > 0) currentIndex = safeIndex - 1 },
                                    enabled = safeIndex > 0,
                                    shape = RoundedCornerShape(14.dp),
                                ) {
                                    Text("Trước")
                                }

                                if (chosenIdx != null && !isRevealed) {
                                    OutlinedButton(
                                        onClick = { revealedQuestions[currentQuestion.id] = true },
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, StudyAiPalette.Teal),
                                        colors = ButtonDefaults.outlinedButtonColors(contentColor = tealText),
                                    ) {
                                        Text("Kiểm tra", fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                Button(
                                    onClick = {
                                        if (safeIndex < questions.lastIndex) {
                                            currentIndex = safeIndex + 1
                                        } else {
                                            val payload = if (activeWrongOnly) {
                                                buildMap {
                                                    quiz.questions.forEach { q ->
                                                        val prev = q.lastSelectedIndex
                                                        if (prev != null) put(q.id, prev)
                                                    }
                                                    putAll(selectedAnswers)
                                                }
                                            } else {
                                                selectedAnswers.toMap()
                                            }
                                            onSubmitAttempt(quiz.id, payload)
                                            showSummary = true
                                        }
                                    },
                                    enabled = !isSubmitting && (safeIndex < questions.lastIndex || selectedAnswers.isNotEmpty()),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (safeIndex == questions.lastIndex) StudyAiPalette.Teal else StudyAiPalette.PrimaryCobalt,
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = if (safeIndex < questions.lastIndex) {
                                            "Câu tiếp"
                                        } else if (isSubmitting) {
                                            "Đang chấm..."
                                        } else {
                                            "Nộp bài & Chấm điểm"
                                        },
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Màn tổng kết điểm & giải thích từng câu
                    val passed = sessionPercent >= 80
                    val wrongQuestions = questions.filter { selectedAnswers[it.id] != it.correctIndex }
                    val optionLetters = listOf("A", "B", "C", "D")

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "summary_hero") {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = if (passed) tealSoft else amberSoft,
                                border = BorderStroke(1.5.dp, if (passed) StudyAiPalette.Teal else StudyAiPalette.Amber),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = if (passed) Icons.Default.CheckCircle else Icons.Default.School,
                                        contentDescription = null,
                                        tint = if (passed) tealText else amberText,
                                        modifier = Modifier.size(40.dp),
                                    )
                                    Text(
                                        text = "$correctInSession/${questions.size} câu • $sessionPercent%",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (passed) tealText else amberText,
                                    )
                                    Text(
                                        text = if (passed) {
                                            "Xuất sắc! Hệ thống đã lưu điểm và cập nhật tiến độ Đã vững trên Mindmap."
                                        } else {
                                            "Bộ đề đã được lưu trong thư mục môn học. Hãy xem giải thích và ôn lại các câu sai!"
                                        },
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center,
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        if (wrongQuestions.isNotEmpty()) {
                                            OutlinedButton(
                                                onClick = {
                                                    activeWrongOnly = true
                                                    selectedAnswers.clear()
                                                    revealedQuestions.clear()
                                                    currentIndex = 0
                                                    showSummary = false
                                                },
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.weight(1f),
                                            ) {
                                                Text("Ôn ${wrongQuestions.size} câu sai", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                activeWrongOnly = false
                                                selectedAnswers.clear()
                                                revealedQuestions.clear()
                                                currentIndex = 0
                                                showSummary = false
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = StudyAiPalette.PrimaryCobalt,
                                                contentColor = Color.White,
                                            ),
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Text("Làm lại cả đề", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }

                        items(questions.indices.toList(), key = { "review_${questions[it].id}" }) { idx ->
                            val q = questions[idx]
                            val userSel = selectedAnswers[q.id]
                            val isRight = userSel == q.correctIndex

                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isRight) StudyAiPalette.Teal.copy(alpha = 0.55f) else StudyAiPalette.Rose.copy(alpha = 0.55f),
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = if (isRight) tealSoft else roseSoft,
                                        ) {
                                            Text(
                                                text = if (isRight) "Câu ${idx + 1} • Đúng" else "Câu ${idx + 1} • Sai",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isRight) tealText else roseText,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            )
                                        }
                                        q.slideNumber?.let { pNo ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .clickable {
                                                        onDismiss()
                                                        onJumpToSlideInNotes(quiz.lectureId, pNo)
                                                    }
                                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                            ) {
                                                Text(
                                                    text = "Xem Trang $pNo",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = primaryText,
                                                )
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                                    contentDescription = null,
                                                    tint = primaryText,
                                                    modifier = Modifier.size(14.dp),
                                                )
                                            }
                                        }
                                    }

                                    Text(
                                        text = q.questionText,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )

                                    if (!isRight && userSel != null && userSel in q.options.indices) {
                                        Text(
                                            text = "Bạn chọn: ${optionLetters.getOrElse(userSel) { "" }}. ${q.options[userSel]}",
                                            fontSize = 12.sp,
                                            color = roseText,
                                        )
                                    }
                                    Text(
                                        text = "Đáp án đúng: ${optionLetters.getOrElse(q.correctIndex) { "" }}. ${q.options.getOrElse(q.correctIndex) { "" }}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = tealText,
                                    )
                                    if (q.explanation.isNotBlank()) {
                                        Text(
                                            text = q.explanation,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        item {
                            Button(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StudyAiPalette.PrimaryCobalt,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp),
                            ) {
                                Text("Hoàn tất & Về màn hình chính", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }
}

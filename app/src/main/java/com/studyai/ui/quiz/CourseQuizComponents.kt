package com.studyai.ui.quiz

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import kotlinx.coroutines.delay

enum class QuizBankFilter(val label: String) {
    ALL("Tất cả"),
    NEED_REVIEW("Cần ôn lại"),
    PASSED("Đã đạt ≥80%"),
}

enum class QuizCognitiveLevel(
    val apiValue: String,
    val title: String,
    val shortLabel: String,
    val subtitle: String,
) {
    EXAM_STANDARD(
        apiValue = "exam_standard",
        title = "Chuẩn đề thi (Mặc định)",
        shortLabel = "Chuẩn đề thi",
        subtitle = "40% Thông hiểu → 40% Vận dụng → 20% Vận dụng cao (Dễ → Khó)",
    ),
    COMPREHENSION(
        apiValue = "comprehension",
        title = "Thông hiểu",
        shortLabel = "Thông hiểu",
        subtitle = "Khái niệm, định nghĩa, phân biệt thuật ngữ cốt lõi",
    ),
    APPLICATION(
        apiValue = "application",
        title = "Vận dụng",
        shortLabel = "Vận dụng",
        subtitle = "Tình huống áp dụng, đọc code/truy vấn/công thức chọn kết quả",
    ),
    HIGH_APPLICATION(
        apiValue = "high_application",
        title = "Vận dụng cao",
        shortLabel = "Vận dụng cao",
        subtitle = "Câu bẫy tư duy, phân tích lỗi, đánh đổi kỹ thuật, tổng hợp nhiều trang",
    );

    companion object {
        fun fromApi(raw: String?): QuizCognitiveLevel {
            return entries.firstOrNull { it.apiValue == raw } ?: EXAM_STANDARD
        }
    }
}

enum class QuizGenerationScope(val apiValue: String, val label: String) {
    SINGLE("single", "Bài đang học"),
    COURSE("course", "Tổng hợp cả môn"),
    SELECTED("selected", "Chọn nhiều bài"),
}

data class GenerateQuizOptionsSpec(
    val questionCount: Int,
    val cognitiveLevel: String,
    val scope: String,
    val lectureIds: List<Long>,
    val prioritizeHeatmap: Boolean,
    val startExamMode: Boolean,
)

private fun recommendedMinutesForCount(questionCount: Int): Int = when {
    questionCount <= 10 -> 10
    questionCount <= 15 -> 15
    questionCount <= 30 -> 35
    else -> 50
}

private fun formatCountdownMmSs(totalSec: Int): String {
    val safe = totalSec.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return "%02d:%02d".format(mins, secs)
}

private fun normalizeDifficultyTag(raw: String?): String = when (raw?.lowercase()) {
    "core", "comprehension" -> "comprehension"
    "application" -> "application"
    "exam_trap", "high_application" -> "high_application"
    else -> "comprehension"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenerateQuizOptionsDialog(
    courseName: String = "",
    currentLectureId: Long = 0L,
    lectureTitle: String,
    availableLectures: List<Pair<Long, String>> = emptyList(),
    hotspotSlidesCount: Int = 0,
    defaultScope: QuizGenerationScope = QuizGenerationScope.SINGLE,
    isGenerating: Boolean,
    onDismiss: () -> Unit,
    onConfirmGenerate: (GenerateQuizOptionsSpec) -> Unit,
) {
    val hasMultipleLectures = availableLectures.size >= 2
    val initialScope = when {
        currentLectureId <= 0L && availableLectures.isNotEmpty() -> QuizGenerationScope.COURSE
        defaultScope == QuizGenerationScope.SELECTED && !hasMultipleLectures -> QuizGenerationScope.SINGLE
        else -> defaultScope
    }

    var selectedScope by remember(initialScope) { mutableStateOf(initialScope) }
    var selectedCount by remember { mutableIntStateOf(if (initialScope == QuizGenerationScope.COURSE) 30 else 10) }
    var selectedCognitive by remember { mutableStateOf(QuizCognitiveLevel.EXAM_STANDARD) }
    var prioritizeHeatmap by remember { mutableStateOf(true) }
    var startExamMode by remember { mutableStateOf(selectedCount >= 30) }
    val selectedLectureIds = remember(availableLectures, currentLectureId) {
        mutableStateListOf<Long>().apply {
            if (currentLectureId > 0L && availableLectures.any { it.first == currentLectureId }) {
                add(currentLectureId)
            } else if (availableLectures.isNotEmpty()) {
                add(availableLectures.first().first)
            }
        }
    }

    val semantics = StudyAiExtras.colors
    val primarySoft = semantics.primarySoft
    val primaryText = semantics.primaryText
    val amberSoft = semantics.amberSoft
    val amberText = semantics.amberText
    val roseSoft = semantics.roseSoft
    val roseText = semantics.roseText
    val tealSoft = semantics.tealSoft
    val tealText = semantics.tealText

    val countPresets = remember {
        listOf(
            Triple(10, "10 câu", "Ôn nhanh • 10p"),
            Triple(15, "15 câu", "Kiểm tra 15p"),
            Triple(30, "30 câu", "Giữa kỳ • 35p"),
            Triple(45, "45 câu", "Cuối kỳ • 50p"),
        )
    }

    val canConfirm = !isGenerating && when (selectedScope) {
        QuizGenerationScope.SINGLE -> currentLectureId > 0L || availableLectures.isNotEmpty()
        QuizGenerationScope.COURSE -> availableLectures.isNotEmpty() || currentLectureId > 0L
        QuizGenerationScope.SELECTED -> selectedLectureIds.isNotEmpty()
    }

    AlertDialog(
        onDismissRequest = { if (!isGenerating) onDismiss() },
        icon = {
            Icon(
                imageVector = Icons.Default.Quiz,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        },
        title = {
            Text(
                text = "Tạo đề thi & ôn tập",
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 500.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = if (courseName.isNotBlank()) {
                        "Bộ đề 4 đáp án sẽ tự chia lô ≤15 câu/lần để chống lặp & lưu vào thư mục môn \"$courseName\"."
                    } else {
                        "AI sẽ chia lô ≤15 câu/lần để chống trùng lặp và lưu bộ đề vào thư mục môn học."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                // 1. Phạm vi ra đề
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Phạm vi kiến thức",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val scopes = buildList {
                        if (currentLectureId > 0L) add(QuizGenerationScope.SINGLE)
                        add(QuizGenerationScope.COURSE)
                        if (hasMultipleLectures) add(QuizGenerationScope.SELECTED)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        scopes.forEach { scope ->
                            val isSelected = selectedScope == scope
                            val label = when (scope) {
                                QuizGenerationScope.COURSE -> if (availableLectures.isNotEmpty()) {
                                    "Tổng hợp cả môn (${availableLectures.size} bài)"
                                } else {
                                    scope.label
                                }
                                else -> scope.label
                            }
                            Surface(
                                onClick = { if (!isGenerating) selectedScope = scope },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 1.dp,
                                    color = if (isSelected) StudyAiPalette.PrimaryCobalt else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
                                ),
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) primaryText else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }

                    if (selectedScope == QuizGenerationScope.SINGLE) {
                        Text(
                            text = "Bài đang chọn: \"$lectureTitle\"",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else if (selectedScope == QuizGenerationScope.SELECTED && hasMultipleLectures) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                                availableLectures.forEach { (id, title) ->
                                    val checked = selectedLectureIds.contains(id)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(enabled = !isGenerating) {
                                                if (checked) selectedLectureIds.remove(id) else selectedLectureIds.add(id)
                                            }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            enabled = !isGenerating,
                                            onCheckedChange = { want ->
                                                if (want && !selectedLectureIds.contains(id)) selectedLectureIds.add(id)
                                                else if (!want) selectedLectureIds.remove(id)
                                            },
                                            modifier = Modifier.size(32.dp),
                                        )
                                        Text(
                                            text = title,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (selectedCount >= 30 && selectedScope == QuizGenerationScope.SINGLE && hasMultipleLectures) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = amberSoft,
                            border = BorderStroke(1.dp, StudyAiPalette.Amber.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Gợi ý: Đề $selectedCount câu khá dài — nên chuyển sang \"Tổng hợp cả môn\" để câu hỏi phong phú, không bị lặp ý.",
                                fontSize = 11.sp,
                                color = amberText,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            )
                        }
                    }
                }

                // 2. Ưu tiên vùng đỏ Heatmap
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (prioritizeHeatmap && hotspotSlidesCount > 0) roseSoft.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(
                        1.dp,
                        if (prioritizeHeatmap && hotspotSlidesCount > 0) StudyAiPalette.Rose.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isGenerating) { prioritizeHeatmap = !prioritizeHeatmap }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.LocalFireDepartment,
                            contentDescription = null,
                            tint = if (hotspotSlidesCount > 0) roseText else amberText,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hotspotSlidesCount > 0) {
                                    "Ưu tiên vùng đỏ Heatmap ($hotspotSlidesCount trang nóng)"
                                } else {
                                    "Ưu tiên mục Chưa hiểu & câu từng sai"
                                },
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Tự động tăng trọng số ở slide yếu từ Vở ghi, Quiz & Feynman",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = prioritizeHeatmap,
                            enabled = !isGenerating,
                            onCheckedChange = { prioritizeHeatmap = it },
                            colors = SwitchDefaults.colors(checkedTrackColor = StudyAiPalette.Rose),
                        )
                    }
                }

                // 3. Số lượng câu (2x2 grid)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Số lượng câu hỏi",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    countPresets.chunked(2).forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowItems.forEach { (count, title, subtitle) ->
                                val selected = selectedCount == count
                                Surface(
                                    onClick = {
                                        if (!isGenerating) {
                                            selectedCount = count
                                            startExamMode = count >= 30
                                        }
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (selected) primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                    border = BorderStroke(
                                        width = if (selected) 1.5.dp else 1.dp,
                                        color = if (selected) StudyAiPalette.PrimaryCobalt else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = title,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (selected) primaryText else MaterialTheme.colorScheme.onSurface,
                                            )
                                            if (selected) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = StudyAiPalette.PrimaryCobalt,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = subtitle,
                                            fontSize = 10.5.sp,
                                            color = if (selected) primaryText.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Mức độ nhận thức (4 lựa chọn)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Mức độ nhận thức",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    QuizCognitiveLevel.entries.forEach { level ->
                        val selected = selectedCognitive == level
                        val (accentBg, accentFg, accentBorder) = when (level) {
                            QuizCognitiveLevel.EXAM_STANDARD -> Triple(primarySoft, primaryText, StudyAiPalette.PrimaryCobalt)
                            QuizCognitiveLevel.COMPREHENSION -> Triple(tealSoft, tealText, StudyAiPalette.Teal)
                            QuizCognitiveLevel.APPLICATION -> Triple(primarySoft, primaryText, StudyAiPalette.PrimaryCobalt)
                            QuizCognitiveLevel.HIGH_APPLICATION -> Triple(amberSoft, amberText, StudyAiPalette.Amber)
                        }
                        Surface(
                            onClick = { if (!isGenerating) selectedCognitive = level },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) accentBg else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(
                                width = if (selected) 1.5.dp else 1.dp,
                                color = if (selected) accentBorder else MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = level.title,
                                        fontSize = 12.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                                        color = if (selected) accentFg else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = level.subtitle,
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        tint = accentBorder,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // 5. Chế độ thi thử bấm giờ
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isGenerating) { startExamMode = !startExamMode }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            tint = StudyAiPalette.PrimaryCobalt,
                            modifier = Modifier.size(18.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Thi thử bấm giờ (${recommendedMinutesForCount(selectedCount)} phút)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Ẩn đáp án & giải thích cho tới khi bấm Nộp bài",
                                fontSize = 10.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = startExamMode,
                            enabled = !isGenerating,
                            onCheckedChange = { startExamMode = it },
                        )
                    }
                }

                if (isGenerating) {
                    val batchCount = (selectedCount + 14) / 15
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
                            text = if (batchCount > 1) {
                                "AI đang biên soạn $selectedCount câu ($batchCount lô chống lặp)..."
                            } else {
                                "AI đang biên soạn bộ đề $selectedCount câu..."
                            },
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
                enabled = canConfirm,
                onClick = {
                    val resolvedIds = when (selectedScope) {
                        QuizGenerationScope.SINGLE -> if (currentLectureId > 0L) listOf(currentLectureId) else emptyList()
                        QuizGenerationScope.SELECTED -> selectedLectureIds.toList()
                        QuizGenerationScope.COURSE -> availableLectures.map { it.first }
                    }
                    onConfirmGenerate(
                        GenerateQuizOptionsSpec(
                            questionCount = selectedCount,
                            cognitiveLevel = selectedCognitive.apiValue,
                            scope = selectedScope.apiValue,
                            lectureIds = resolvedIds,
                            prioritizeHeatmap = prioritizeHeatmap,
                            startExamMode = startExamMode,
                        ),
                    )
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = StudyAiPalette.PrimaryCobalt,
                    contentColor = Color.White,
                ),
            ) {
                Text(if (isGenerating) "Đang tạo..." else "Tạo $selectedCount câu")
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
    onOpenQuiz: (CourseQuizDto, wrongOnly: Boolean, examMode: Boolean) -> Unit,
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
                                text = "Hỗ trợ đề 10–45 câu tổng hợp cả môn & thi thử bấm giờ",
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
                        Text("Đang biên soạn bộ đề...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    } else {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tạo đề mới (10–45 câu)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        // Bộ lọc chip
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(QuizBankFilter.entries, key = { it.name }) { filter ->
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
                        text = "Bấm \"Tạo đề mới\" để AI biên soạn đề 10/15/30/45 câu bám sát vùng đỏ Bản đồ nhiệt và lưu ngay vào đây để thi thử.",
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
                val cogLevel = QuizCognitiveLevel.fromApi(quiz.cognitiveLevel)
                val minutes = quiz.timeLimitMinutes ?: recommendedMinutesForCount(quiz.questionCount)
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
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                    ) {
                                        Text(
                                            text = cogLevel.shortLabel,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                Text(
                                    text = "${quiz.questionCount} câu • ${minutes}p • ${quiz.attemptCount} lần làm",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = quiz.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = quiz.sourceLabel.ifBlank { quiz.lectureTitle ?: "Môn học" },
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
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Button(
                                onClick = { onOpenQuiz(quiz, false, false) },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = StudyAiPalette.PrimaryCobalt,
                                    contentColor = Color.White,
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(
                                    imageVector = if (quiz.attemptCount > 0) Icons.Default.Refresh else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = if (quiz.attemptCount > 0) "Luyện lại" else "Luyện tập",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }

                            OutlinedButton(
                                onClick = { onOpenQuiz(quiz, false, true) },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, StudyAiPalette.PrimaryCobalt.copy(alpha = 0.65f)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = primarySoft.copy(alpha = 0.5f),
                                    contentColor = primaryText,
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Timer,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Thi thử",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }

                            if (wrongCount > 0) {
                                OutlinedButton(
                                    onClick = { onOpenQuiz(quiz, true, false) },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, StudyAiPalette.Amber),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = amberSoft,
                                        contentColor = amberText,
                                    ),
                                    contentPadding = PaddingValues(horizontal = 9.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = "Sai ($wrongCount)",
                                        fontSize = 11.5.sp,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InteractiveQuizPlayerDialog(
    quiz: CourseQuizDto,
    practiceWrongOnly: Boolean = false,
    initialExamMode: Boolean = !practiceWrongOnly && quiz.questionCount >= 30,
    isSubmitting: Boolean = false,
    onDismiss: () -> Unit,
    onSubmitAttempt: (quizId: Long, answers: Map<Long, Int>, isPartialRetry: Boolean) -> Unit,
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
    var isExamMode by remember(quiz.id, practiceWrongOnly, initialExamMode) {
        mutableStateOf(!practiceWrongOnly && initialExamMode)
    }
    val questions = remember(quiz.id, activeWrongOnly) {
        if (activeWrongOnly) {
            quiz.questions.filter { it.isLastCorrect == false }.ifEmpty { quiz.questions }
        } else {
            quiz.questions
        }
    }

    val totalExamSeconds = remember(quiz.id, questions.size, quiz.timeLimitMinutes) {
        val mins = quiz.timeLimitMinutes ?: recommendedMinutesForCount(questions.size)
        (mins * 60).coerceAtLeast(60)
    }

    var currentIndex by remember(quiz.id, activeWrongOnly) { mutableIntStateOf(0) }
    var showSummary by remember(quiz.id, activeWrongOnly) { mutableStateOf(false) }
    var showNavigator by remember(quiz.id, activeWrongOnly) { mutableStateOf(false) }
    var filterNavOnlyPending by remember(quiz.id, activeWrongOnly) { mutableStateOf(false) }
    var showSubmitConfirmDialog by remember { mutableStateOf(false) }
    var autoSubmittedByTimeout by remember(quiz.id, activeWrongOnly) { mutableStateOf(false) }
    var remainingSec by remember(quiz.id, activeWrongOnly, totalExamSeconds) { mutableIntStateOf(totalExamSeconds) }
    var elapsedSec by remember(quiz.id, activeWrongOnly) { mutableIntStateOf(0) }

    val selectedAnswers = remember(quiz.id, activeWrongOnly) { mutableStateMapOf<Long, Int>() }
    val revealedQuestions = remember(quiz.id, activeWrongOnly) { mutableStateMapOf<Long, Boolean>() }
    val flaggedQuestions = remember(quiz.id, activeWrongOnly) { mutableStateMapOf<Long, Boolean>() }

    val safeIndex = currentIndex.coerceIn(0, (questions.size - 1).coerceAtLeast(0))
    val currentQuestion: QuizQuestionDto? = questions.getOrNull(safeIndex)
    val flaggedCount = flaggedQuestions.count { it.value }
    val unansweredCount = (questions.size - selectedAnswers.size).coerceAtLeast(0)

    val buildFullOrRetryPayload: () -> Pair<Map<Long, Int>, Boolean> = {
        if (activeWrongOnly) {
            val map = selectedAnswers.toMap()
            map to (map.size < quiz.questions.size)
        } else {
            val map = questions.associate { q -> q.id to (selectedAnswers[q.id] ?: -1) }
            map to false
        }
    }

    val performSubmit: (Boolean) -> Unit = { timedOut ->
        autoSubmittedByTimeout = timedOut
        val (payload, isPartial) = buildFullOrRetryPayload()
        onSubmitAttempt(quiz.id, payload, isPartial)
        showSubmitConfirmDialog = false
        showNavigator = false
        showSummary = true
    }

    // Đồng hồ đếm ngược cho chế độ Thi thử
    LaunchedEffect(quiz.id, activeWrongOnly, isExamMode, showSummary) {
        if (!isExamMode || showSummary || questions.isEmpty()) return@LaunchedEffect
        while (remainingSec > 0 && !showSummary) {
            delay(1000L)
            remainingSec -= 1
            elapsedSec += 1
        }
        if (remainingSec <= 0 && !showSummary) {
            performSubmit(true)
        }
    }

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
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when {
                                        showSummary -> "Kết quả bài làm"
                                        activeWrongOnly -> "Ôn câu sai • ${selectedAnswers.size}/${questions.size} đã chọn"
                                        isExamMode -> "Thi thử • Đã làm ${selectedAnswers.size}/${questions.size}"
                                        else -> "Luyện tập • Đã làm ${selectedAnswers.size}/${questions.size}"
                                    },
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            if (!showSummary && isExamMode) {
                                val (tBg, tFg) = when {
                                    remainingSec < 60 -> roseSoft to roseText
                                    remainingSec < 300 -> amberSoft to amberText
                                    else -> primarySoft to primaryText
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = tBg,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Timer,
                                            contentDescription = null,
                                            tint = tFg,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = formatCountdownMmSs(remainingSec),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = tFg,
                                        )
                                    }
                                }
                            } else if (!showSummary && !activeWrongOnly && revealedQuestions.isEmpty()) {
                                TextButton(
                                    onClick = { isExamMode = !isExamMode },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                ) {
                                    Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(3.dp))
                                    Text("Thi thử", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Spacer(Modifier.size(40.dp))
                            }
                        }

                        // Sub-bar điều hướng lưới câu & nút Nộp bài sớm cho đề dài
                        if (!showSummary && questions.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    onClick = { showNavigator = !showNavigator },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (showNavigator) primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (showNavigator) StudyAiPalette.PrimaryCobalt else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                    ),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.GridView,
                                            contentDescription = null,
                                            tint = if (showNavigator) primaryText else MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Text(
                                            text = "Bảng câu ${safeIndex + 1}/${questions.size}",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (showNavigator) primaryText else MaterialTheme.colorScheme.onSurface,
                                        )
                                        if (flaggedCount > 0) {
                                            Surface(shape = RoundedCornerShape(999.dp), color = amberSoft) {
                                                Text(
                                                    text = "⚑ $flaggedCount",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = amberText,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                }

                                if (isExamMode || questions.size >= 15) {
                                    Surface(
                                        onClick = {
                                            if (unansweredCount > 0 || flaggedCount > 0) {
                                                showSubmitConfirmDialog = true
                                            } else {
                                                performSubmit(false)
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        color = StudyAiPalette.Teal,
                                    ) {
                                        Text(
                                            text = "Nộp bài",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                        )
                                    }
                                }
                            }

                            LinearProgressIndicator(
                                progress = {
                                    val ratio = if (isExamMode) {
                                        selectedAnswers.size.toFloat() / questions.size.toFloat()
                                    } else {
                                        (safeIndex + 1).toFloat() / questions.size.toFloat()
                                    }
                                    ratio.coerceIn(0f, 1f)
                                },
                                color = if (isExamMode) StudyAiPalette.Teal else StudyAiPalette.PrimaryCobalt,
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

                // Bảng điều hướng câu hỏi (1 -> N)
                AnimatedVisibility(visible = !showSummary && showNavigator && questions.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 280.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Đã làm: ${selectedAnswers.size} • Chưa: $unansweredCount • ⚑ $flaggedCount",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Surface(
                                    onClick = { filterNavOnlyPending = !filterNavOnlyPending },
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (filterNavOnlyPending) amberSoft else MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Text(
                                        text = if (filterNavOnlyPending) "Hiện tất cả" else "Chưa/Phân vân",
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (filterNavOnlyPending) amberText else MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                questions.forEachIndexed { idx, q ->
                                    val isAnswered = selectedAnswers.containsKey(q.id)
                                    val isFlagged = flaggedQuestions[q.id] == true
                                    val isCurrent = idx == safeIndex
                                    if (filterNavOnlyPending && isAnswered && !isFlagged) return@forEachIndexed

                                    val tileBg = when {
                                        isFlagged -> amberSoft
                                        isAnswered -> primarySoft
                                        else -> MaterialTheme.colorScheme.background
                                    }
                                    val tileFg = when {
                                        isFlagged -> amberText
                                        isAnswered -> primaryText
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    val tileBorder = when {
                                        isCurrent -> StudyAiPalette.PrimaryCobalt
                                        isFlagged -> StudyAiPalette.Amber
                                        isAnswered -> StudyAiPalette.PrimaryCobalt.copy(alpha = 0.45f)
                                        else -> MaterialTheme.colorScheme.outline
                                    }

                                    Surface(
                                        onClick = {
                                            currentIndex = idx
                                            showNavigator = false
                                        },
                                        shape = RoundedCornerShape(9.dp),
                                        color = tileBg,
                                        border = BorderStroke(if (isCurrent) 2.dp else 1.dp, tileBorder),
                                        modifier = Modifier.size(40.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = if (isFlagged) "${idx + 1}⚑" else "${idx + 1}",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = if (isFlagged) 10.sp else 12.sp,
                                                fontWeight = if (isCurrent || isAnswered || isFlagged) FontWeight.Bold else FontWeight.Medium,
                                                color = tileFg,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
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
                    val isRevealed = !isExamMode && revealedQuestions[currentQuestion.id] == true
                    val isFlagged = flaggedQuestions[currentQuestion.id] == true
                    val normTag = normalizeDifficultyTag(currentQuestion.difficultyTag)
                    val (tagBg, tagFg, tagLabel) = when (normTag) {
                        "application" -> Triple(tealSoft, tealText, "Vận dụng")
                        "high_application" -> Triple(amberSoft, amberText, "Vận dụng cao")
                        else -> Triple(primarySoft, primaryText, "Thông hiểu")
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Surface(shape = RoundedCornerShape(999.dp), color = tagBg) {
                                        Text(
                                            text = tagLabel,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = tagFg,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                    currentQuestion.slideNumber?.let { pNo ->
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = MaterialTheme.colorScheme.surfaceVariant,
                                        ) {
                                            Text(
                                                text = "Tr.$pNo",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
                                }

                                Surface(
                                    onClick = { flaggedQuestions[currentQuestion.id] = !isFlagged },
                                    shape = RoundedCornerShape(999.dp),
                                    color = if (isFlagged) amberSoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                    border = if (isFlagged) BorderStroke(1.dp, StudyAiPalette.Amber) else null,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isFlagged) Icons.Default.Flag else Icons.Outlined.Flag,
                                            contentDescription = "Đánh dấu phân vân",
                                            tint = if (isFlagged) amberText else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = if (isFlagged) "Đã đánh dấu" else "Phân vân",
                                            fontSize = 11.sp,
                                            fontWeight = if (isFlagged) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isFlagged) amberText else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }

                        if (quiz.lectureId == null && !currentQuestion.lectureTitle.isNullOrBlank()) {
                            item(key = "q_lec_src") {
                                Text(
                                    text = "Nguồn: ${currentQuestion.lectureTitle}",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
                                    text = "Câu ${safeIndex + 1}. ${currentQuestion.questionText}",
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

                        if (!isExamMode) {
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

                                if (!isExamMode && chosenIdx != null && !isRevealed) {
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
                                        } else if (isExamMode && (unansweredCount > 0 || flaggedCount > 0)) {
                                            showSubmitConfirmDialog = true
                                        } else {
                                            performSubmit(false)
                                        }
                                    },
                                    enabled = !isSubmitting && (safeIndex < questions.lastIndex || isExamMode || selectedAnswers.isNotEmpty()),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (safeIndex == questions.lastIndex) StudyAiPalette.Teal else StudyAiPalette.PrimaryCobalt,
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = when {
                                            safeIndex < questions.lastIndex -> "Câu tiếp"
                                            isSubmitting -> "Đang chấm..."
                                            else -> "Nộp bài & Chấm điểm"
                                        },
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Màn tổng kết điểm, phân tích theo mức độ nhận thức & giải thích từng câu
                    val passed = sessionPercent >= 80
                    val wrongQuestions = questions.filter { selectedAnswers[it.id] != it.correctIndex }
                    val optionLetters = listOf("A", "B", "C", "D")
                    val tierStats = remember(questions, selectedAnswers.toMap()) {
                        listOf("comprehension" to "Thông hiểu", "application" to "Vận dụng", "high_application" to "Vận dụng cao")
                            .mapNotNull { (key, label) ->
                                val subset = questions.filter { normalizeDifficultyTag(it.difficultyTag) == key }
                                if (subset.isEmpty()) null
                                else Triple(label, subset.count { selectedAnswers[it.id] == it.correctIndex }, subset.size)
                            }
                    }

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
                                    if (autoSubmittedByTimeout) {
                                        Surface(shape = RoundedCornerShape(999.dp), color = roseSoft) {
                                            Text(
                                                text = "Hết giờ — Hệ thống đã tự động nộp bài",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = roseText,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                            )
                                        }
                                    }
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
                                    if (elapsedSec > 0) {
                                        Text(
                                            text = "Thời gian làm bài: ${formatCountdownMmSs(elapsedSec)}",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Text(
                                        text = if (passed) {
                                            "Xuất sắc! Hệ thống đã lưu điểm và cập nhật tiến độ Đã vững trên Mindmap & Bản đồ nhiệt."
                                        } else {
                                            "Bộ đề đã lưu trong thư mục môn học. Các câu sai đã được cập nhật vào Bản đồ nhiệt để bạn ôn lại."
                                        },
                                        fontSize = 12.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        textAlign = TextAlign.Center,
                                    )

                                    if (tierStats.isNotEmpty()) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 4.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            tierStats.forEach { (label, okCount, totalCount) ->
                                                Surface(
                                                    shape = RoundedCornerShape(10.dp),
                                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                                    modifier = Modifier.weight(1f),
                                                ) {
                                                    Column(
                                                        modifier = Modifier.padding(vertical = 6.dp, horizontal = 4.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                    ) {
                                                        Text(
                                                            text = "$okCount/$totalCount",
                                                            fontFamily = FontFamily.Monospace,
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.ExtraBold,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                        )
                                                        Text(
                                                            text = label,
                                                            fontSize = 10.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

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
                                                    isExamMode = false
                                                    selectedAnswers.clear()
                                                    revealedQuestions.clear()
                                                    flaggedQuestions.clear()
                                                    currentIndex = 0
                                                    elapsedSec = 0
                                                    remainingSec = totalExamSeconds
                                                    autoSubmittedByTimeout = false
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
                                                flaggedQuestions.clear()
                                                currentIndex = 0
                                                elapsedSec = 0
                                                remainingSec = totalExamSeconds
                                                autoSubmittedByTimeout = false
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
                            val userSel = selectedAnswers[q.id]?.takeIf { it >= 0 }
                            val isRight = userSel == q.correctIndex
                            val targetLecId = q.lectureId ?: quiz.lectureId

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
                                                text = when {
                                                    isRight -> "Câu ${idx + 1} • Đúng"
                                                    userSel == null -> "Câu ${idx + 1} • Chưa trả lời"
                                                    else -> "Câu ${idx + 1} • Sai"
                                                },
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
                                                        onJumpToSlideInNotes(targetLecId, pNo)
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

                                    if (quiz.lectureId == null && !q.lectureTitle.isNullOrBlank()) {
                                        Text(
                                            text = q.lectureTitle,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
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

    if (showSubmitConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showSubmitConfirmDialog = false },
            title = { Text("Xác nhận nộp bài?") },
            text = {
                Text(
                    buildString {
                        append("Bạn đã chọn ${selectedAnswers.size}/${questions.size} câu.")
                        if (unansweredCount > 0) append(" Còn $unansweredCount câu chưa trả lời (sẽ tính sai).")
                        if (flaggedCount > 0) append(" Có $flaggedCount câu đang đánh dấu phân vân.")
                    },
                )
            },
            confirmButton = {
                Button(
                    onClick = { performSubmit(false) },
                    colors = ButtonDefaults.buttonColors(containerColor = StudyAiPalette.Teal),
                ) {
                    Text("Nộp bài ngay")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSubmitConfirmDialog = false }) {
                    Text("Làm tiếp")
                }
            },
        )
    }
}

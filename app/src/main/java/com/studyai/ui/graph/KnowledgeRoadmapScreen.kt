package com.studyai.ui.graph

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Verified
import com.studyai.data.model.CourseExamReadinessResponseDto
import com.studyai.data.model.CourseQuizDto
import com.studyai.data.model.ExamPriorityItemDto
import com.studyai.data.model.LectureHeatmapDto
import com.studyai.ui.quiz.CourseQuizBankSection
import com.studyai.ui.roadmap.CourseMindmapCard
import com.studyai.ui.roadmap.CourseMindmapUiState
import com.studyai.ui.roadmap.MasteryFilter
import com.studyai.ui.roadmap.MindmapBranch
import com.studyai.ui.roadmap.MindmapLeafNode
import com.studyai.ui.roadmap.branchAccentColor
import com.studyai.ui.roadmap.branchSoftColor
import com.studyai.ui.roadmap.branchTextColor
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette

enum class RoadmapViewMode {
    MINDMAP,
    LAYERED,
    QUIZZES,
    HEATMAP,
}

/**
 * Màn hình 3: Lộ Trình, Mindmap Kiến Thức, Đề Ôn Tập & Bản Đồ Nhiệt Lỗ Hổng Theo Môn Học.
 */
@Composable
fun KnowledgeRoadmapScreen(
    courseTitle: String = "Môn học",
    mindmapState: CourseMindmapUiState = CourseMindmapUiState(courseId = 1L, courseName = courseTitle),
    examReadiness: CourseExamReadinessResponseDto? = null,
    showSearchBar: Boolean = false,
    onCloseSearchBar: () -> Unit = {},
    onSearchQueryChange: (String) -> Unit = {},
    onFilterChange: (MasteryFilter) -> Unit = {},
    onZoomChange: (Float) -> Unit = {},
    onToggleLeafMastery: (String) -> Unit = {},
    onMarkBranchSeen: (String) -> Unit = {},
    onNavigateToLectureSlide: (lectureId: Int, slideNo: Int, timestampSec: Float) -> Unit = { _, _, _ -> },
    courseQuizzes: List<CourseQuizDto> = emptyList(),
    isGeneratingQuiz: Boolean = false,
    onRequestGenerateQuiz: () -> Unit = {},
    onRequestGenerateHeatmapQuiz: (() -> Unit)? = null,
    onOpenQuiz: (CourseQuizDto, wrongOnly: Boolean, examMode: Boolean) -> Unit = { _, _, _ -> },
    onDeleteQuiz: (Long) -> Unit = {},
    selectedViewMode: RoadmapViewMode? = null,
    onViewModeChange: ((RoadmapViewMode) -> Unit)? = null,
) {
    val isDark = StudyAiExtras.isDark
    val primaryText = if (isDark) StudyAiPalette.PrimaryTextDark else StudyAiPalette.PrimaryTextLight
    val surfaceSubtle = MaterialTheme.colorScheme.surfaceVariant

    var internalViewMode by remember { mutableStateOf(RoadmapViewMode.MINDMAP) }
    val viewMode = selectedViewMode ?: internalViewMode
    val setViewMode: (RoadmapViewMode) -> Unit = { next ->
        internalViewMode = next
        onViewModeChange?.invoke(next)
    }
    var selectedLeafRef by remember { mutableStateOf<Pair<String, String>?>(null) }

    val filteredBranches = remember(
        mindmapState.branches,
        mindmapState.selectedFilter,
        mindmapState.searchQuery,
    ) {
        val query = mindmapState.searchQuery.trim()
        mindmapState.branches.mapNotNull { branch ->
            val branchMatches = query.isNotBlank() && branch.title.contains(query, ignoreCase = true)
            val matchedLeaves = branch.leaves.filter { leaf ->
                val masteryMatches = when (mindmapState.selectedFilter) {
                    MasteryFilter.ALL -> true
                    MasteryFilter.MASTERED -> leaf.isMastered
                    MasteryFilter.REVIEW -> !leaf.isMastered
                }
                val textMatches = query.isBlank() ||
                    branchMatches ||
                    leaf.title.contains(query, ignoreCase = true) ||
                    leaf.summary.contains(query, ignoreCase = true) ||
                    leaf.slideRef.contains(query, ignoreCase = true)
                masteryMatches && textMatches
            }
            if (matchedLeaves.isEmpty()) null else branch.copy(leaves = matchedLeaves)
        }
    }

    val openLeafDetail: (MindmapBranch, MindmapLeafNode) -> Unit = { branch, leaf ->
        if (branch.isNewlyAdded) {
            onMarkBranchSeen(branch.id)
        }
        selectedLeafRef = branch.id to leaf.id
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        AnimatedVisibility(visible = showSearchBar) {
            OutlinedTextField(
                value = mindmapState.searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = {
                    Text(
                        text = "Tìm nhánh bài giảng hoặc khái niệm...",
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
                            if (mindmapState.searchQuery.isNotEmpty()) {
                                onSearchQueryChange("")
                            } else {
                                onCloseSearchBar()
                            }
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Đóng tìm kiếm",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
        }

        // Hàng 2: Segmented Control 4 chế độ (Mindmap | Phân tầng | Đề ôn | Lỗ hổng)
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = surfaceSubtle,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                RoadmapModeSegmentButton(
                    text = "Mindmap",
                    selected = viewMode == RoadmapViewMode.MINDMAP,
                    primaryTextColor = primaryText,
                    onClick = { setViewMode(RoadmapViewMode.MINDMAP) },
                    modifier = Modifier.weight(1f),
                )
                RoadmapModeSegmentButton(
                    text = "Phân tầng",
                    selected = viewMode == RoadmapViewMode.LAYERED,
                    primaryTextColor = primaryText,
                    onClick = { setViewMode(RoadmapViewMode.LAYERED) },
                    modifier = Modifier.weight(1f),
                )
                RoadmapModeSegmentButton(
                    text = if (courseQuizzes.isNotEmpty()) "Đề (${courseQuizzes.size})" else "Đề ôn",
                    selected = viewMode == RoadmapViewMode.QUIZZES,
                    primaryTextColor = primaryText,
                    onClick = { setViewMode(RoadmapViewMode.QUIZZES) },
                    modifier = Modifier.weight(1f),
                )
                val hotCount = examReadiness?.priorityItems?.size ?: 0
                RoadmapModeSegmentButton(
                    text = if (hotCount > 0) "Nhiệt ($hotCount)" else "Lỗ hổng",
                    selected = viewMode == RoadmapViewMode.HEATMAP,
                    primaryTextColor = primaryText,
                    onClick = { setViewMode(RoadmapViewMode.HEATMAP) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Hàng 3: 3 chip lọc gọn (chỉ hiển thị cho Mindmap & Phân tầng)
        if (viewMode == RoadmapViewMode.MINDMAP || viewMode == RoadmapViewMode.LAYERED) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
            ) {
                val filters = listOf(
                    MasteryFilter.ALL to "Tất cả",
                    MasteryFilter.MASTERED to "Đã vững",
                    MasteryFilter.REVIEW to "Cần ôn",
                )
                items(filters, key = { it.first.name }) { (filter, label) ->
                    val isSelected = mindmapState.selectedFilter == filter
                    Surface(
                        onClick = { onFilterChange(filter) },
                        shape = RoundedCornerShape(8.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                        border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        // Nội dung chính theo chế độ đã chọn
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (viewMode == RoadmapViewMode.HEATMAP) {
                item(key = "exam_readiness_heatmap_section") {
                    ExamReadinessHeatmapSection(
                        courseName = mindmapState.courseName.ifBlank { courseTitle },
                        readiness = examReadiness,
                        courseQuizzes = courseQuizzes,
                        onNavigateToLectureSlide = onNavigateToLectureSlide,
                        onOpenQuizWrongOnly = { quiz -> onOpenQuiz(quiz, true, false) },
                        onGenerateHeatmapQuiz = onRequestGenerateHeatmapQuiz ?: onRequestGenerateQuiz,
                    )
                }
            } else if (viewMode == RoadmapViewMode.QUIZZES) {
                item(key = "course_quiz_bank_section") {
                    CourseQuizBankSection(
                        courseName = mindmapState.courseName.ifBlank { courseTitle },
                        quizzes = courseQuizzes,
                        isGeneratingQuiz = isGeneratingQuiz,
                        searchQuery = mindmapState.searchQuery,
                        onRequestGenerateQuiz = onRequestGenerateQuiz,
                        onOpenQuiz = onOpenQuiz,
                        onDeleteQuiz = onDeleteQuiz,
                    )
                }
            } else if (filteredBranches.isEmpty()) {
                item(key = "mindmap_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 56.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.AccountTree,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            text = if (mindmapState.branches.isEmpty()) {
                                "Chưa có sơ đồ kiến thức"
                            } else {
                                "Không tìm thấy khái niệm"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = if (mindmapState.branches.isEmpty()) {
                                "Tải tài liệu ở mục Tự học để tạo sơ đồ và đề ôn cho môn này."
                            } else {
                                "Chọn \"Tất cả\" hoặc xóa từ khóa tìm kiếm."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else if (viewMode == RoadmapViewMode.MINDMAP) {
                val hotCount = examReadiness?.priorityItems?.size ?: 0
                if (hotCount > 0) {
                    item(key = "mindmap_heatmap_banner") {
                        val semantics = StudyAiExtras.colors
                        Surface(
                            onClick = { setViewMode(RoadmapViewMode.HEATMAP) },
                            shape = RoundedCornerShape(12.dp),
                            color = semantics.roseSoft,
                            border = BorderStroke(1.dp, StudyAiPalette.Rose.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.LocalFireDepartment,
                                        contentDescription = null,
                                        tint = semantics.roseText,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = "$hotCount mục cần đọc lại trước khi thi",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = semantics.roseText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = "Xem bản đồ nhiệt →",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = semantics.roseText,
                                )
                            }
                        }
                    }
                }
                item(key = "mindmap_canvas_card") {
                    CourseMindmapCard(
                        courseName = mindmapState.courseName.ifBlank { courseTitle },
                        branches = filteredBranches,
                        zoomScale = mindmapState.zoomScale,
                        onZoomChange = onZoomChange,
                        onLeafClick = openLeafDetail,
                    )
                }
            } else {
                items(filteredBranches, key = { it.id }) { branch ->
                    LayeredBranchCard(
                        branch = branch,
                        isDark = isDark,
                        onLeafClick = { leaf -> openLeafDetail(branch, leaf) },
                    )
                }
            }

            item(key = "roadmap_bottom_spacer") {
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    selectedLeafRef?.let { (branchId, leafId) ->
        val liveBranch = mindmapState.branches.find { it.id == branchId }
        val liveLeaf = liveBranch?.leaves?.find { it.id == leafId }
        if (liveBranch != null && liveLeaf != null) {
            MindmapNodeDetailSheet(
                branch = liveBranch,
                leaf = liveLeaf,
                isDark = isDark,
                onDismiss = { selectedLeafRef = null },
                onToggleMastery = { onToggleLeafMastery(liveLeaf.id) },
                onJumpToSlide = {
                    selectedLeafRef = null
                    onNavigateToLectureSlide(
                        liveLeaf.lectureId.toInt(),
                        liveLeaf.slideNumber,
                        liveLeaf.timestampSec.toFloat(),
                    )
                },
            )
        }
    }
}

@Composable
private fun LayeredBranchCard(
    branch: MindmapBranch,
    isDark: Boolean,
    onLeafClick: (MindmapLeafNode) -> Unit,
) {
    val accent = branchAccentColor(branch.tone)
    val badgeText = branchTextColor(branch.tone, isDark)
    val softBg = branchSoftColor(branch.tone, isDark)
    val masteredCount = branch.leaves.count { it.isMastered }
    val totalCount = branch.leaves.size.coerceAtLeast(1)

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = softBg,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                    ) {
                        Text(
                            text = branch.title,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    if (branch.isNewlyAdded) {
                        Text(
                            text = "MỚI",
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accent)
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$masteredCount/$totalCount vững",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LinearProgressIndicator(
                progress = { (masteredCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f) },
                color = accent,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp)),
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                branch.leaves.forEach { leaf ->
                    Surface(
                        onClick = { onLeafClick(leaf) },
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (leaf.isMastered) accent.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (leaf.isMastered) softBg else MaterialTheme.colorScheme.surface),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (leaf.isMastered) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Đã vững",
                                        tint = badgeText,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Text(
                                        text = "S${leaf.slideNumber}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = badgeText,
                                    )
                                }
                            }

                            Spacer(Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = leaf.title,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = buildString {
                                        append(leaf.slideRef)
                                        if (leaf.summary.isNotBlank() && leaf.summary != leaf.title) {
                                            append(" • ")
                                            append(leaf.summary)
                                        }
                                    },
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = "Chi tiết",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MindmapNodeDetailSheet(
    branch: MindmapBranch,
    leaf: MindmapLeafNode,
    isDark: Boolean,
    onDismiss: () -> Unit,
    onToggleMastery: () -> Unit,
    onJumpToSlide: () -> Unit,
) {
    val accent = branchAccentColor(branch.tone)
    val badgeFg = branchTextColor(branch.tone, isDark)
    val badgeBg = branchSoftColor(branch.tone, isDark)
    val tealSoft = if (isDark) StudyAiPalette.TealSoftDark else StudyAiPalette.TealSoftLight
    val tealText = if (isDark) StudyAiPalette.TealTextDark else StudyAiPalette.TealTextLight

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeBg,
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                ) {
                    Text(
                        text = branch.title,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                if (leaf.isMastered) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tealSoft,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = tealText,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "Đã vững",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = tealText,
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = leaf.title,
                    fontSize = 17.sp,
                    lineHeight = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val locationMeta = buildString {
                    if (leaf.lectureId > 0L) {
                        append("Bài ${leaf.lectureId} • ")
                    }
                    append(leaf.slideRef)
                    if (leaf.timestampSec > 0) {
                        val m = leaf.timestampSec / 60
                        val s = leaf.timestampSec % 60
                        append(" • %02d:%02d".format(m, s))
                    }
                }
                Text(
                    text = locationMeta,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = leaf.summary.ifBlank { "Khái niệm nằm trong ${leaf.slideRef} thuộc nhánh ${branch.title}." },
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(14.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onToggleMastery,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(
                        1.dp,
                        if (leaf.isMastered) StudyAiPalette.Teal else MaterialTheme.colorScheme.outline,
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (leaf.isMastered) tealSoft else Color.Transparent,
                        contentColor = if (leaf.isMastered) tealText else MaterialTheme.colorScheme.onSurface,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    if (leaf.isMastered) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                    }
                    Text(
                        text = if (leaf.isMastered) "Đã vững" else "Đánh dấu đã vững",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }

                Button(
                    onClick = onJumpToSlide,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StudyAiPalette.PrimaryCobalt,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Nhảy tới Slide",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExamReadinessHeatmapSection(
    courseName: String,
    readiness: CourseExamReadinessResponseDto?,
    courseQuizzes: List<CourseQuizDto>,
    onNavigateToLectureSlide: (lectureId: Int, slideNo: Int, timestampSec: Float) -> Unit,
    onOpenQuizWrongOnly: (CourseQuizDto) -> Unit,
    onGenerateHeatmapQuiz: () -> Unit = {},
) {
    val semantics = StudyAiExtras.colors
    var showAllPriorities by remember { mutableStateOf(false) }

    val score = (readiness?.readinessScore ?: 100).coerceIn(0, 100)
    val counts = readiness?.counts
    val totalSignals = (counts?.confusedCount ?: 0) + (counts?.wrongQuizCount ?: 0) + (counts?.feynmanGapCount ?: 0)
    val priorityItems = readiness?.priorityItems.orEmpty()
    val visibleItems = if (showAllPriorities) priorityItems else priorityItems.take(5)
    val lectureHeatmaps = readiness?.lectureHeatmaps.orEmpty()

    val (scoreBg, scoreFg, scoreAccent) = when {
        totalSignals == 0 || score >= 80 -> Triple(semantics.tealSoft, semantics.tealText, StudyAiPalette.Teal)
        score >= 55 -> Triple(semantics.amberSoft, semantics.amberText, StudyAiPalette.Amber)
        else -> Triple(semantics.roseSoft, semantics.roseText, StudyAiPalette.Rose)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 1. Thẻ tổng quan độ sẵn sàng thi
        Surface(
            shape = RoundedCornerShape(16.dp),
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
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Sẵn sàng trước kỳ thi",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = readiness?.readinessLabel?.ifBlank { courseName } ?: courseName,
                            style = MaterialTheme.typography.bodySmall,
                            color = scoreFg,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scoreBg,
                        border = BorderStroke(1.dp, scoreAccent.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "$score%",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = scoreFg,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }

                LinearProgressIndicator(
                    progress = { score / 100f },
                    color = scoreAccent,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(999.dp)),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HeatStatPill(
                        label = "Chưa hiểu",
                        value = "${counts?.confusedCount ?: 0}",
                        bg = semantics.amberSoft,
                        fg = semantics.amberText,
                        modifier = Modifier.weight(1f),
                    )
                    HeatStatPill(
                        label = "Quiz sai",
                        value = "${counts?.wrongQuizCount ?: 0}",
                        bg = semantics.roseSoft,
                        fg = semantics.roseText,
                        modifier = Modifier.weight(1f),
                    )
                    HeatStatPill(
                        label = "Sót Feynman",
                        value = "${counts?.feynmanGapCount ?: 0}",
                        bg = semantics.primarySoft,
                        fg = semantics.primaryText,
                        modifier = Modifier.weight(1f),
                    )
                }

                if ((counts?.hotspotSlidesCount ?: 0) > 0) {
                    Button(
                        onClick = onGenerateHeatmapQuiz,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StudyAiPalette.PrimaryCobalt,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 42.dp),
                    ) {
                        Icon(Icons.Default.Quiz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Tạo đề tổng hợp lấp lỗ hổng",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        if (priorityItems.isEmpty() && lectureHeatmaps.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Verified,
                        contentDescription = null,
                        tint = semantics.tealText,
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        text = "Chưa phát hiện lỗ hổng nào",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = "Khi bạn gắn cờ Chưa hiểu trên vở ghi, làm sai câu Quiz hoặc tự giảng Feynman còn sót ý, bản đồ nhiệt sẽ tự gom về đây.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            // 2. Bản đồ nhiệt theo từng bài giảng (ô màu Tr.N bấm 1 chạm nhảy thẳng)
            if (lectureHeatmaps.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Bản đồ nhiệt theo trang bài giảng",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Chạm vào bất kỳ trang nào để mở đúng ghi chú & mốc giảng",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        lectureHeatmaps.forEach { lecMap ->
                            LectureHeatmapBlock(
                                lectureHeatmap = lecMap,
                                onNavigateToLectureSlide = onNavigateToLectureSlide,
                            )
                        }
                    }
                }
            }

            // 3. Top 5 mục "Cần đọc lại trước khi thi"
            if (priorityItems.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Top ${minOf(5, priorityItems.size)} mục cần đọc lại trước khi thi",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (priorityItems.size > 5) {
                            androidx.compose.material3.TextButton(
                                onClick = { showAllPriorities = !showAllPriorities },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = if (showAllPriorities) "Thu gọn" else "Xem tất cả (${priorityItems.size})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantics.primaryText,
                                )
                            }
                        }
                    }

                    visibleItems.forEach { item ->
                        ExamPriorityCard(
                            item = item,
                            linkedQuiz = item.quizId?.let { qId -> courseQuizzes.find { it.id == qId } },
                            onJumpClick = {
                                val lecId = (item.lectureId ?: 0L).toInt()
                                if (lecId > 0) {
                                    onNavigateToLectureSlide(lecId, item.slideNumber.coerceAtLeast(1), item.timestampSec)
                                }
                            },
                            onPracticeWrongQuiz = { quiz -> onOpenQuizWrongOnly(quiz) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeatStatPill(
    label: String,
    value: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bg,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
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
                fontWeight = FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LectureHeatmapBlock(
    lectureHeatmap: LectureHeatmapDto,
    onNavigateToLectureSlide: (lectureId: Int, slideNo: Int, timestampSec: Float) -> Unit,
) {
    val semantics = StudyAiExtras.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = lectureHeatmap.lectureTitle,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (lectureHeatmap.criticalCount > 0) {
                Text(
                    text = "${lectureHeatmap.criticalCount} nóng",
                    style = MaterialTheme.typography.labelSmall,
                    color = semantics.roseText,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            lectureHeatmap.hotSlides.forEach { cell ->
                val (bg, fg, border) = when (cell.level) {
                    "critical" -> Triple(semantics.roseSoft, semantics.roseText, StudyAiPalette.Rose)
                    "warning" -> Triple(semantics.amberSoft, semantics.amberText, StudyAiPalette.Amber)
                    else -> Triple(semantics.tealSoft, semantics.tealText, StudyAiPalette.Teal)
                }
                Surface(
                    onClick = {
                        onNavigateToLectureSlide(
                            lectureHeatmap.lectureId.toInt(),
                            cell.slideNumber.coerceAtLeast(1),
                            cell.timestampSec,
                        )
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = bg,
                    border = BorderStroke(1.dp, border.copy(alpha = 0.6f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "Tr.${cell.slideNumber}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = fg,
                        )
                        if (cell.signalCount > 1) {
                            Text(
                                text = "×${cell.signalCount}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = fg.copy(alpha = 0.85f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExamPriorityCard(
    item: ExamPriorityItemDto,
    linkedQuiz: CourseQuizDto?,
    onJumpClick: () -> Unit,
    onPracticeWrongQuiz: (CourseQuizDto) -> Unit,
) {
    val semantics = StudyAiExtras.colors
    val (bg, fg, border) = when (item.severity) {
        "critical" -> Triple(semantics.roseSoft, semantics.roseText, StudyAiPalette.Rose)
        "warning" -> Triple(semantics.amberSoft, semantics.amberText, StudyAiPalette.Amber)
        else -> Triple(semantics.tealSoft, semantics.tealText, StudyAiPalette.Teal)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, border.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
                    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                        Text(
                            text = "#${item.rank}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = fg,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Surface(shape = RoundedCornerShape(6.dp), color = bg) {
                        Text(
                            text = item.badgeLabel,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Text(
                    text = "${item.heatScore}°",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = fg,
                )
            }

            Text(
                text = item.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (item.detail.isNotBlank()) {
                Text(
                    text = item.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onJumpClick,
                    enabled = (item.lectureId ?: 0L) > 0L,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 42.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    val jumpLabel = buildString {
                        append("Mở Trang ${item.slideNumber}")
                        if (item.timestampLabel.isNotBlank()) append(" • ${item.timestampLabel}")
                    }
                    Text(
                        text = jumpLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (linkedQuiz != null) {
                    OutlinedButton(
                        onClick = { onPracticeWrongQuiz(linkedQuiz) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.heightIn(min = 42.dp),
                    ) {
                        Icon(Icons.Default.Quiz, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Luyện lại", fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun RoadmapModeSegmentButton(
    text: String,
    selected: Boolean,
    primaryTextColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(7.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        modifier = modifier.height(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 2.dp)) {
            Text(
                text = text,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

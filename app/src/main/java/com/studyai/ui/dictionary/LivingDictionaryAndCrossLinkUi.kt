package com.studyai.ui.dictionary

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoStories
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette
import com.studyai.ui.theme.StudyAiTokens

/**
 * Màn hình 4: Từ điển sống theo ngữ cảnh & Kho thuật ngữ đã lưu.
 */
@Composable
fun LivingDictionaryScreen(
    courseTitle: String = "Môn học",
    savedEntries: List<SavedLivingEntry>,
    quickSuggestions: List<String> = emptyList(),
    activeFilter: LivingVaultFilter = LivingVaultFilter.ALL,
    onFilterChange: (LivingVaultFilter) -> Unit = {},
    onQuickLookup: (String) -> Unit = {},
    onOpenEntry: (SavedLivingEntry) -> Unit = {},
    onToggleMastered: (Long) -> Unit = {},
    onDeleteEntry: (Long) -> Unit = {},
    onJumpToSlide: (lectureId: Long?, slideNumber: Int?) -> Unit = { _, _ -> },
) {
    val semantics = StudyAiExtras.colors
    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceSubtle = MaterialTheme.colorScheme.surfaceVariant
    val borderColor = MaterialTheme.colorScheme.outline

    var queryDraft by remember { mutableStateOf("") }

    val newCount = remember(savedEntries) { savedEntries.count { it.isNew } }
    val reviewCount = remember(savedEntries) { savedEntries.count { !it.isMastered } }
    val masteredCount = remember(savedEntries) { savedEntries.count { it.isMastered } }

    val filteredEntries = remember(savedEntries, activeFilter, queryDraft) {
        val q = queryDraft.trim()
        savedEntries.filter { entry ->
            val matchFilter = when (activeFilter) {
                LivingVaultFilter.ALL -> true
                LivingVaultFilter.NEW -> entry.isNew
                LivingVaultFilter.REVIEW -> !entry.isMastered
                LivingVaultFilter.MASTERED -> entry.isMastered
            }
            val matchQuery = q.isEmpty() ||
                entry.term.contains(q, ignoreCase = true) ||
                entry.contextQuote.contains(q, ignoreCase = true) ||
                entry.summary.contains(q, ignoreCase = true)
            matchFilter && matchQuery
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            horizontal = StudyAiTokens.ScreenHorizontalPadding,
            vertical = 12.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(StudyAiTokens.SectionGap),
    ) {
        item(key = "living_quick_lookup_card") {
            Surface(
                shape = RoundedCornerShape(StudyAiTokens.CardRadius),
                color = surfaceColor,
                border = BorderStroke(1.dp, borderColor),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(StudyAiTokens.CardPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(17.dp),
                        )
                        Text(
                            text = "Tra cứu ngữ cảnh bài giảng",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = queryDraft,
                            onValueChange = { queryDraft = it },
                            placeholder = {
                                Text(
                                    text = "Nhập thuật ngữ, lệnh, công thức...",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            },
                            trailingIcon = if (queryDraft.isNotEmpty()) {
                                {
                                    IconButton(onClick = { queryDraft = "" }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.Default.Close, "Xóa từ khóa", modifier = Modifier.size(16.dp))
                                    }
                                }
                            } else null,
                            shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = surfaceSubtle.copy(alpha = 0.45f),
                                unfocusedContainerColor = surfaceSubtle.copy(alpha = 0.45f),
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = borderColor,
                            ),
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )

                        Button(
                            onClick = {
                                val term = queryDraft.trim()
                                if (term.isNotEmpty()) onQuickLookup(term)
                            },
                            enabled = queryDraft.trim().isNotEmpty(),
                            shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 15.dp),
                            modifier = Modifier.heightIn(min = 50.dp),
                        ) {
                            Text("Tra ngay", style = MaterialTheme.typography.labelLarge)
                        }
                    }

                    if (quickSuggestions.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(quickSuggestions, key = { it }) { term ->
                                Surface(
                                    onClick = { onQuickLookup(term) },
                                    shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                                    color = semantics.primarySoft,
                                ) {
                                    Text(
                                        text = term,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = semantics.primaryText,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                        Text(
                            text = "Mẹo: Bôi đen bất kỳ cụm từ nào ở tab Ghi chú hoặc PDF ngoài app rồi chọn Từ điển sống.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item(key = "living_vault_header") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Kho thuật ngữ đã lưu", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        text = "$masteredCount/${savedEntries.size} đã vững",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = semantics.tealText,
                    )
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val filterItems = listOf(
                        LivingVaultFilter.ALL to "Tất cả (${savedEntries.size})",
                        LivingVaultFilter.NEW to "Mới lưu ($newCount)",
                        LivingVaultFilter.REVIEW to "Cần ôn ($reviewCount)",
                        LivingVaultFilter.MASTERED to "Đã vững ($masteredCount)",
                    )
                    items(filterItems, key = { it.first.name }) { (filter, label) ->
                        val isSelected = activeFilter == filter
                        Surface(
                            onClick = { onFilterChange(filter) },
                            shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                            color = if (isSelected) MaterialTheme.colorScheme.primary else surfaceColor,
                            border = if (isSelected) null else BorderStroke(1.dp, borderColor),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        if (filteredEntries.isEmpty()) {
            item(key = "living_vault_empty") {
                Surface(
                    shape = RoundedCornerShape(StudyAiTokens.CardRadius),
                    color = surfaceColor,
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.AutoStories, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                        Text(
                            text = if (savedEntries.isEmpty()) "Kho Từ điển môn $courseTitle đang trống" else "Không có mục nào khớp bộ lọc",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = if (savedEntries.isEmpty()) {
                                "Bôi đen từ khóa khó trong tab Ghi chú hoặc nhập vào ô tra cứu phía trên để lưu lại ôn thi."
                            } else {
                                "Chọn \"Tất cả\" hoặc xóa từ khóa tìm kiếm để xem toàn bộ mục đã lưu."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            items(filteredEntries, key = { "${it.id}_${it.term}" }) { entry ->
                Surface(
                    onClick = { onOpenEntry(entry) },
                    shape = RoundedCornerShape(StudyAiTokens.CardRadius),
                    color = surfaceColor,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (entry.isMastered) StudyAiPalette.Teal.copy(alpha = 0.5f) else borderColor,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(StudyAiTokens.CardPadding),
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
                                Surface(shape = RoundedCornerShape(8.dp), color = semantics.primarySoft) {
                                    Text(
                                        text = entry.originLabel,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        color = semantics.primaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                                if (entry.isNew) {
                                    Surface(shape = RoundedCornerShape(StudyAiTokens.PillRadius), color = semantics.amberSoft) {
                                        Text(
                                            text = "Mới lưu",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = semantics.amberText,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    onClick = { onToggleMastered(entry.id) },
                                    shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                                    color = if (entry.isMastered) semantics.tealSoft else surfaceSubtle,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (entry.isMastered) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (entry.isMastered) semantics.tealText else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = if (entry.isMastered) "Đã vững" else "Cần ôn",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (entry.isMastered) semantics.tealText else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = { onDeleteEntry(entry.id) },
                                    modifier = Modifier.size(40.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Xóa thuật ngữ",
                                        tint = StudyAiPalette.Rose.copy(alpha = 0.85f),
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                        }

                        Text(
                            text = entry.term,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )

                        if (entry.contextQuote.isNotBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(IntrinsicSize.Min)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(surfaceSubtle),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight()
                                        .background(MaterialTheme.colorScheme.primary),
                                )
                                Text(
                                    text = "\"${entry.contextQuote}\"",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontStyle = FontStyle.Italic,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                )
                            }
                        }

                        Text(
                            text = entry.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = semantics.inkSecondary,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Mở giải thích & ${entry.trustedSources.size} nguồn",
                                style = MaterialTheme.typography.labelMedium,
                                color = semantics.primaryText,
                            )

                            if (entry.slideNumber != null && entry.slideNumber > 0) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onJumpToSlide(entry.lectureId, entry.slideNumber) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        text = "Trang gốc",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = semantics.tealText,
                                    )
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                        contentDescription = null,
                                        tint = semantics.tealText,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item(key = "living_bottom_spacer") {
            Spacer(Modifier.height(14.dp))
        }
    }
}

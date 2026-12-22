package com.studyai.ui.notes

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.TipsAndUpdates
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.outlined.OutlinedFlag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.studyai.data.api.ApiClient
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.studyai.audio.AudioPlayerUiState
import com.studyai.ui.dictionary.LivingDictionaryTextToolbar
import com.studyai.ui.theme.StudyAiCodeTextStyle
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette
import com.studyai.ui.theme.StudyAiTimestampTextStyle
import com.studyai.ui.theme.StudyAiTokens

data class ChapterUiModel(
    val id: Long,
    val title: String,
    val slideCount: Int,
)

enum class HighlightSourceType {
    PREVIOUS_LECTURE,
    ACADEMIC_INTERNET,
}

data class InlineConceptHighlight(
    val term: String,
    val sourceType: HighlightSourceType,
    val sourceLabel: String,
    val explanation: String,
)

data class InlineLecturerNote(
    val id: String,
    val explanationText: String,
    val timestampSec: Float,
    val timestampLabel: String,
    val category: String = "core_explanation",
    val evidenceQuote: String = "",
    val isEdited: Boolean = false,
)

data class SlideDocumentBlockUi(
    val blockId: String,
    val kind: String = "bullet",
    val originalSlideText: String,
    val imageUrl: String? = null,
    val isCurrentlySpoken: Boolean = false,
    val isMarkedConfused: Boolean = false,
    val inlineNotes: List<InlineLecturerNote> = emptyList(),
    val highlights: List<InlineConceptHighlight> = emptyList(),
)

data class AnnotatedSlidePageUi(
    val pageNumber: Int,
    val slideTitle: String,
    val timeRangeLabel: String = "",
    val blocks: List<SlideDocumentBlockUi>,
)

private val PUA_SYMBOL_REPLACEMENTS = mapOf(
    '\uf0a5' to "∞",
    '\uf0a3' to "≤",
    '\uf0b3' to "≥",
    '\uf0b9' to "≠",
    '\uf0b1' to "±",
    '\uf0ae' to "→",
    '\uf0ac' to "←",
    '\uf0de' to "⇒",
    '\uf0db' to "⇔",
    '\uf0b4' to "×",
    '\uf0b8' to "÷",
    '\uf0d7' to "·",
    '\uf0ce' to "∈",
    '\uf0cf' to "∉",
)

private val URL_REGEX = Regex("""(?:https?://\S+|www\.\S+)""", RegexOption.IGNORE_CASE)
private val TSQL_CODE_REGEX = Regex(
    """^(?:ví\s+dụ\s*:\s*)?(?:DECLARE\s+@|SET\s+@\w+|SELECT\s+(?:@|TOP\s+\d+|\*|\w+\s+FROM\b|\w+\s*,)|INSERT\s+INTO\b|UPDATE\s+\w+\s+SET\b|DELETE\s+FROM\b|CREATE\s+(?:TABLE|PROC|PROCEDURE|FUNCTION|VIEW|TRIGGER|INDEX|DATABASE)\b|ALTER\s+TABLE\b|DROP\s+TABLE\b|BEGIN(?:\s+TRAN|\s+TRANSACTION|\s+TRY|\s+CATCH)?\s*;?$|END(?:\s+TRY|\s+CATCH)?\s*;?$|PRINT\s+(?:@|N'|'|\w+\())""",
    RegexOption.IGNORE_CASE,
)
private val PROG_CODE_REGEX = Regex(
    """^(?:#include\b|using\s+namespace\b|def\s+\w+\s*\(|class\s+\w+\s*[:\{\(]|import\s+[a-zA-Z_][\w.]*$|from\s+[a-zA-Z_][\w.]*\s+import\b|(?:if|while|for|switch)\s*\(|else\s*(?:\{|if\s*\(|return\b|:)|return\s+[^;]+;|[a-zA-Z_]\w*\s*\([^)]*\)\s*;|\}\s*\w*\s*;?$)""",
    RegexOption.IGNORE_CASE,
)
private val CODE_OP_REGEX = Regex("""(?:==|!=|<=|>=|\+=|-=|\+\+|--|->|&&|\|\|)""")
private val MATH_SYM_REGEX = Regex("""[∑∫√±≤≥≠≈∞∂∇∈∉⊂⊆×÷]""")
private val MATH_FUNC_REGEX = Regex("""\b(?:lim|log|ln|sin|cos|tan|argmax|argmin|max|min|sup|inf)\s*(?:_|\(|\^)|\b[fghpP]\([A-Za-z0-9,|\s]+\)\s*=""")
private val MATH_STRUCT_REGEX = Regex("""(?:[+\-*/^²³Δπλθσαβ]|_[0-9a-zA-Z]|\([xi0-9,+\-]+\)|\b[a-zA-ZΔ]\s*=)""")
private val NUMBERED_PREFIX_REGEX = Regex("""^(?:\d{1,2}[.)]|[a-zA-Z][.)]|[IVX]{1,4}\.)\s+""")
private val MD_TABLE_SEP_REGEX = Regex("""^\|\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?$""")
private val UNESCAPED_PIPE_SPLIT_REGEX = Regex("""(?<!\\)\|""")

private object StudyAiSlideImageLoader {
    @Volatile
    private var instance: ImageLoader? = null

    fun get(context: android.content.Context): ImageLoader {
        return instance ?: synchronized(this) {
            instance ?: ImageLoader.Builder(context.applicationContext)
                .okHttpClient(ApiClient.imageOkHttpClient)
                .crossfade(true)
                .build()
                .also { instance = it }
        }
    }
}

private fun isMarkdownTableText(text: String): Boolean {
    val trimmed = text.trim()
    if (!trimmed.contains('\n') || !trimmed.startsWith('|')) return false
    val rows = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (rows.size < 2) return false
    return rows.all { it.startsWith('|') } && MD_TABLE_SEP_REGEX.matches(rows[1])
}

private fun parseMarkdownTable(raw: String): List<List<String>> {
    val pipeLines = raw.lines().map { it.trim() }.filter { it.startsWith('|') }
    if (pipeLines.size < 2) return emptyList()
    val dataLines = if (MD_TABLE_SEP_REGEX.matches(pipeLines[1])) {
        listOf(pipeLines[0]) + pipeLines.drop(2)
    } else {
        pipeLines
    }
    val parsed = dataLines.map { rowLine ->
        var body = rowLine.trim()
        if (body.startsWith('|')) body = body.substring(1)
        if (body.endsWith('|') && !body.endsWith("\\|")) body = body.substring(0, body.length - 1)
        UNESCAPED_PIPE_SPLIT_REGEX.split(body).map { cell ->
            cell.replace("\\|", "|")
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .trim()
        }
    }
    val colCount = parsed.maxOfOrNull { it.size } ?: 0
    if (colCount < 2 || parsed.size < 2) return emptyList()
    return parsed.map { row ->
        if (row.size >= colCount) row else row + List(colCount - row.size) { "" }
    }
}

private fun sanitizeSlideDisplayText(raw: String): String {
    if (raw.isEmpty()) return raw
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        val mapped = PUA_SYMBOL_REPLACEMENTS[ch]
        if (mapped != null) {
            sb.append(mapped)
        } else if (ch in '\uE000'..'\uF8FF') {
            continue
        } else {
            sb.append(ch)
        }
    }
    return sb.toString().replace(Regex("[ \\t]+"), " ").trim()
}

private fun detectSpecialBlockKind(text: String): String? {
    val s = text.trim()
    if (s.isEmpty() || s.startsWith("[Hình minh họa]")) return null
    val hasUrl = URL_REGEX.containsMatchIn(s)
    if (!hasUrl || s.contains('\n')) {
        val words = s.split(Regex("\\s+")).count { it.isNotEmpty() }
        val isCode = TSQL_CODE_REGEX.containsMatchIn(s) ||
            PROG_CODE_REGEX.containsMatchIn(s) ||
            ((s.endsWith(";") || s.endsWith("{") || s.endsWith("}")) && CODE_OP_REGEX.containsMatchIn(s) && words < 12)
        if (isCode) return "code"
    }
    if (!hasUrl) {
        val hasMathSym = MATH_SYM_REGEX.containsMatchIn(s)
        val weirdCount = s.count { it in "<>;:@^_`~#$*)" }
        val words = s.split(Regex("\\s+")).count { it.isNotEmpty() }
        val looksGarbled = weirdCount >= 4 && words <= 5 && !hasMathSym
        if (!looksGarbled) {
            val isFormula = hasMathSym ||
                MATH_FUNC_REGEX.containsMatchIn(s) ||
                (s.contains('=') && words <= 14 && MATH_STRUCT_REGEX.containsMatchIn(s))
            if (isFormula) return "formula"
        }
    }
    return null
}

private fun coalesceWrappedBlocksForDisplay(blocks: List<SlideDocumentBlockUi>): List<SlideDocumentBlockUi> {
    if (blocks.isEmpty()) return emptyList()
    val sanitized = blocks.map { it.copy(originalSlideText = sanitizeSlideDisplayText(it.originalSlideText)) }
        .filter { it.originalSlideText.isNotEmpty() || !it.imageUrl.isNullOrBlank() }
    if (sanitized.size <= 1) return sanitized

    val merged = mutableListOf<SlideDocumentBlockUi>()
    for (curr in sanitized) {
        if (merged.isEmpty()) {
            merged.add(curr)
            continue
        }
        val prev = merged.last()
        val prevText = prev.originalSlideText.trimEnd()
        val currText = curr.originalSlideText.trimStart()

        val canMerge = prev.kind == "bullet" &&
            curr.kind == "bullet" &&
            prev.imageUrl.isNullOrBlank() &&
            curr.imageUrl.isNullOrBlank() &&
            !isMarkdownTableText(prevText) &&
            !isMarkdownTableText(currText) &&
            prev.isMarkedConfused == curr.isMarkedConfused &&
            prevText.length > 1 &&
            currText.length > 1 &&
            !prevText.startsWith("[Hình minh họa]") &&
            !currText.startsWith("[Hình minh họa]") &&
            !NUMBERED_PREFIX_REGEX.containsMatchIn(currText) &&
            detectSpecialBlockKind(prevText) == null &&
            detectSpecialBlockKind(currText) == null &&
            (
                prevText.endsWith(",") ||
                    (
                        !prevText.endsWith(".") &&
                            !prevText.endsWith("?") &&
                            !prevText.endsWith("!") &&
                            !prevText.endsWith(";") &&
                            !prevText.endsWith(":") &&
                            currText.firstOrNull()?.isLowerCase() == true
                        )
                )

        if (canMerge) {
            merged[merged.lastIndex] = prev.copy(
                originalSlideText = "$prevText $currText",
                isCurrentlySpoken = prev.isCurrentlySpoken || curr.isCurrentlySpoken,
                inlineNotes = prev.inlineNotes + curr.inlineNotes,
                highlights = (prev.highlights + curr.highlights).distinctBy { it.term.lowercase() },
            )
        } else {
            merged.add(curr)
        }
    }
    return merged
}

private fun cleanSlideTitle(slideTitle: String, pageNumber: Int): String {
    val cleaned = slideTitle
        .replace(Regex("^(Slide|Trang)\\s+$pageNumber\\s*[:\\-–]\\s*", RegexOption.IGNORE_CASE), "")
        .trim()
    return cleaned.ifBlank { "Trang $pageNumber" }
}

private fun splitNoteHeadlineAndContent(raw: String): Pair<String, String> {
    val trimmed = raw.trim()
    val colonIdx = trimmed.indexOf(':')
    if (colonIdx in 2..75) {
        val candidate = trimmed.substring(0, colonIdx).trim()
        val rest = trimmed.substring(colonIdx + 1).trim()
        val afterColonIsSpace = trimmed.getOrNull(colonIdx + 1)?.isWhitespace() == true
        if (rest.isNotEmpty() && afterColonIsSpace && !candidate.contains('\n') && !candidate.startsWith("http", ignoreCase = true)) {
            return candidate to rest
        }
    }
    return "" to trimmed
}

@Composable
fun InlineSlideNoteDocumentScreen(
    pages: List<AnnotatedSlidePageUi>,
    targetSlidePage: Int? = null,
    onClearTargetSlidePage: () -> Unit = {},
    scrollToTopNonce: Int = 0,
    isOfflineCache: Boolean = false,
    onToggleConfusedBlock: (blockId: String) -> Unit = {},
    onPlayTimestamp: (Float) -> Unit = {},
    onUpdateNote: (noteId: String, newText: String) -> Unit = { _, _ -> },
    onDeleteNote: (noteId: String) -> Unit = {},
    onLookupSelectedText: (selectedText: String, surroundingSentence: String, slideNumber: Int?) -> Unit = { _, _, _ -> },
    savedQuizzesCountForLecture: Int = 0,
    isGeneratingQuiz: Boolean = false,
    onGenerateQuizClick: (() -> Unit)? = null,
    onOpenQuizBankClick: (() -> Unit)? = null,
    onGoToCaptureClick: (() -> Unit)? = null,
) {
    val semantics = StudyAiExtras.colors
    val hostView = LocalView.current
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current

    var activePopupConcept by remember { mutableStateOf<InlineConceptHighlight?>(null) }
    var activePopupConceptSlide by remember { mutableStateOf<Int?>(null) }
    var editingNote by remember { mutableStateOf<InlineLecturerNote?>(null) }
    var editDraftText by remember { mutableStateOf("") }
    var zoomedImagePayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showConfusedOnly by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val confusedCount = remember(pages) {
        pages.sumOf { p -> p.blocks.count { it.isMarkedConfused } }
    }
    val totalNotes = remember(pages) {
        pages.sumOf { p -> p.blocks.sumOf { it.inlineNotes.size } }
    }
    val displayedPages = remember(pages, showConfusedOnly) {
        if (!showConfusedOnly || confusedCount == 0) pages
        else pages.filter { p -> p.blocks.any { it.isMarkedConfused } }
    }

    LaunchedEffect(confusedCount) {
        if (confusedCount == 0 && showConfusedOnly) showConfusedOnly = false
    }

    val headerOffset = (if (isOfflineCache) 1 else 0) + 1

    val livingToolbar = remember(hostView, displayedPages, headerOffset) {
        LivingDictionaryTextToolbar(view = hostView) {
            @Suppress("DEPRECATION")
            val selected = clipboardManager.getText()?.text?.trim().orEmpty()
            if (selected.isNotEmpty()) {
                val visibleIndices = listState.layoutInfo.visibleItemsInfo
                    .map { it.index - headerOffset }
                    .filter { it in displayedPages.indices }
                val ordered = visibleIndices.map { displayedPages[it] } +
                    displayedPages.filterIndexed { idx, _ -> idx !in visibleIndices }

                var matchedSlideNo: Int? = null
                var matchedSentence = selected
                for (p in ordered) {
                    val blockHit = p.blocks.firstOrNull { b ->
                        b.originalSlideText.contains(selected, ignoreCase = true) ||
                            b.inlineNotes.any { n ->
                                n.explanationText.contains(selected, ignoreCase = true) ||
                                    n.evidenceQuote.contains(selected, ignoreCase = true)
                            }
                    }
                    if (blockHit != null) {
                        matchedSlideNo = p.pageNumber
                        matchedSentence = when {
                            blockHit.originalSlideText.contains(selected, ignoreCase = true) -> blockHit.originalSlideText
                            else -> blockHit.inlineNotes.firstOrNull { it.explanationText.contains(selected, ignoreCase = true) }?.explanationText
                                ?: blockHit.inlineNotes.firstOrNull { it.evidenceQuote.contains(selected, ignoreCase = true) }?.evidenceQuote
                                ?: selected
                        }
                        break
                    }
                }
                if (matchedSlideNo == null && visibleIndices.isNotEmpty()) {
                    matchedSlideNo = displayedPages[visibleIndices.first()].pageNumber
                }
                onLookupSelectedText(selected, matchedSentence, matchedSlideNo)
            }
        }
    }

    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) listState.animateScrollToItem(0)
    }

    LaunchedEffect(targetSlidePage, displayedPages.size, headerOffset) {
        if (targetSlidePage != null && displayedPages.isNotEmpty()) {
            val idx = displayedPages.indexOfFirst { it.pageNumber == targetSlidePage }
            if (idx >= 0) listState.animateScrollToItem(index = idx + headerOffset)
            onClearTargetSlidePage()
        }
    }

    CompositionLocalProvider(LocalTextToolbar provides livingToolbar) {
        SelectionContainer {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
                contentPadding = PaddingValues(
                    horizontal = StudyAiTokens.ScreenHorizontalPadding,
                    vertical = 12.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(StudyAiTokens.SectionGap),
            ) {
                if (isOfflineCache) {
                    item(key = "offline_banner") {
                        DisableSelection { OfflineCacheBanner() }
                    }
                }

                // Thanh lọc nhanh + tổng số ghi chú AI
                if (pages.isNotEmpty()) {
                    item(key = "notes_filter_bar") {
                        DisableSelection {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilterPill(
                                        text = "Tất cả (${pages.size})",
                                        selected = !showConfusedOnly,
                                        selectedBg = MaterialTheme.colorScheme.primary,
                                        selectedFg = Color.White,
                                        onClick = { showConfusedOnly = false },
                                    )
                                    if (confusedCount > 0) {
                                        FilterPill(
                                            text = "Chưa hiểu ($confusedCount)",
                                            selected = showConfusedOnly,
                                            selectedBg = StudyAiPalette.Rose,
                                            selectedFg = Color.White,
                                            onClick = { showConfusedOnly = !showConfusedOnly },
                                        )
                                    }
                                }
                                Text(
                                    text = "$totalNotes ghi chú AI",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (displayedPages.isEmpty()) {
                    item(key = "empty_notes_card") {
                        DisableSelection {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 56.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                    modifier = Modifier.size(32.dp),
                                )
                                Text(
                                    text = "Chưa có ghi chú",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                                Text(
                                    text = "Mở mục Tự học để tải tài liệu Word, PDF hoặc slide bài giảng.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                if (onGoToCaptureClick != null) {
                                    Spacer(Modifier.height(6.dp))
                                    Button(
                                        onClick = onGoToCaptureClick,
                                        shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = Color.White,
                                        ),
                                        modifier = Modifier.heightIn(min = 44.dp),
                                    ) {
                                        Text("Thêm tài liệu", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                }

                items(displayedPages, key = { it.pageNumber }) { page ->
                    AnnotatedSlidePageCard(
                        page = page,
                        onClickConcept = { hl ->
                            activePopupConcept = hl
                            activePopupConceptSlide = page.pageNumber
                        },
                        onToggleConfusedBlock = onToggleConfusedBlock,
                        onPlayTimestamp = onPlayTimestamp,
                        onStartEditNote = { note ->
                            editingNote = note
                            editDraftText = note.explanationText
                        },
                        onDeleteNote = onDeleteNote,
                        onOpenZoom = { url, caption -> zoomedImagePayload = url to caption },
                    )
                }

                if (displayedPages.isNotEmpty() && onGenerateQuizClick != null) {
                    item(key = "lecture_quiz_footer_card") {
                        DisableSelection {
                            Surface(
                                shape = RoundedCornerShape(StudyAiTokens.CardRadius),
                                color = semantics.tealSoft,
                                border = BorderStroke(1.dp, StudyAiPalette.Teal.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 12.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(StudyAiTokens.CardPadding),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Quiz,
                                            contentDescription = null,
                                            tint = semantics.tealText,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Text(
                                            text = "Kiểm tra & Lưu đề ôn tập",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = semantics.tealText,
                                        )
                                    }
                                    Text(
                                        text = "Tạo bộ trắc nghiệm 4 đáp án ưu tiên các đoạn Chưa hiểu và thuật ngữ Từ điển sống, lưu vào thư mục môn học để ôn thi.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Button(
                                            onClick = onGenerateQuizClick,
                                            enabled = !isGeneratingQuiz,
                                            shape = RoundedCornerShape(12.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = StudyAiPalette.Teal,
                                                contentColor = Color.White,
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 46.dp),
                                        ) {
                                            Text(
                                                text = if (isGeneratingQuiz) "Đang tạo đề..." else "Tạo đề ôn tập",
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                        }
                                        if (savedQuizzesCountForLecture > 0 && onOpenQuizBankClick != null) {
                                            TextButton(
                                                onClick = onOpenQuizBankClick,
                                                modifier = Modifier.heightIn(min = 46.dp),
                                            ) {
                                                Text(
                                                    text = "Đề đã lưu ($savedQuizzesCountForLecture)",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = semantics.tealText,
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
        }
    }

    zoomedImagePayload?.let { (imgUrl, imgCaption) ->
        ZoomableImageDialog(
            imageUrl = imgUrl,
            caption = imgCaption,
            onDismiss = { zoomedImagePayload = null },
        )
    }

    editingNote?.let { note ->
        AlertDialog(
            onDismissRequest = { editingNote = null },
            title = {
                Text(
                    text = if (note.timestampSec > 0f) "Chỉnh sửa ghi chú (${note.timestampLabel})" else "Chỉnh sửa ghi chú",
                    style = MaterialTheme.typography.titleLarge,
                )
            },
            text = {
                OutlinedTextField(
                    value = editDraftText,
                    onValueChange = { editDraftText = it },
                    label = { Text("Nội dung ghi chú") },
                    minLines = 3,
                    maxLines = 8,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleaned = editDraftText.trim()
                        if (cleaned.isNotEmpty()) onUpdateNote(note.id, cleaned)
                        editingNote = null
                    },
                ) {
                    Text("Lưu thay đổi")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingNote = null }) { Text("Hủy") }
            },
        )
    }

    activePopupConcept?.let { concept ->
        val isAcademic = concept.sourceType == HighlightSourceType.ACADEMIC_INTERNET
        AlertDialog(
            onDismissRequest = { activePopupConcept = null },
            icon = {
                Icon(
                    imageVector = if (isAcademic) Icons.Default.Public else Icons.Default.School,
                    contentDescription = null,
                    tint = if (isAcademic) StudyAiPalette.Amber else StudyAiPalette.Teal,
                )
            },
            title = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(concept.term, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isAcademic) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Text(
                            text = concept.sourceLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isAcademic) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            },
            text = {
                Text(concept.explanation, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            },
            confirmButton = {
                Button(
                    onClick = {
                        val term = concept.term
                        val explanation = concept.explanation
                        val slideNo = activePopupConceptSlide
                        activePopupConcept = null
                        onLookupSelectedText(term, explanation, slideNo)
                    },
                ) {
                    Text("Mở Từ điển sống")
                }
            },
            dismissButton = {
                TextButton(onClick = { activePopupConcept = null }) { Text("Đã hiểu") }
            },
        )
    }
}

@Composable
private fun FilterPill(
    text: String,
    selected: Boolean,
    selectedBg: Color,
    selectedFg: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(StudyAiTokens.PillRadius),
        color = if (selected) selectedBg else MaterialTheme.colorScheme.surface,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.heightIn(min = 34.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) selectedFg else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun OfflineCacheBanner() {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        border = BorderStroke(1.dp, StudyAiPalette.Amber.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.CloudOff, null, tint = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(16.dp))
            Text(
                text = "Đang đọc bản lưu ngoại tuyến (không có kết nối mạng)",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
fun CompactAudioPlayerBar(
    audioState: AudioPlayerUiState,
    onTogglePlayPause: () -> Unit,
    onSeekToMs: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!audioState.isVisible) return

    val durationMs = audioState.durationMs.coerceAtLeast(1L)
    val currentMs = audioState.currentPositionMs.coerceIn(0L, durationMs)
    val sliderFraction = if (audioState.durationMs > 0L) (currentMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            if (!audioState.errorMessage.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = audioState.errorMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = StudyAiPalette.Rose,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Close, "Đóng trình phát", modifier = Modifier.size(18.dp))
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = onTogglePlayPause,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (audioState.isPlaying) "Tạm dừng" else "Phát",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Slider(
                            value = sliderFraction,
                            onValueChange = { frac ->
                                if (audioState.durationMs > 0L) onSeekToMs((frac * audioState.durationMs).toLong())
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(formatMsLabel(audioState.currentPositionMs), style = StudyAiTimestampTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(if (audioState.durationMs > 0L) formatMsLabel(audioState.durationMs) else "--:--", style = StudyAiTimestampTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Surface(
                        onClick = onCycleSpeed,
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        val speedLabel = if (audioState.playbackSpeed % 1f == 0f) "${audioState.playbackSpeed.toInt()}.0x" else "${audioState.playbackSpeed}x"
                        Text(
                            text = speedLabel,
                            style = StudyAiTimestampTextStyle,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }

                    IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                        Icon(Icons.Default.Close, "Đóng thanh phát", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}


private fun formatMsLabel(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
}

@Composable
private fun AnnotatedSlidePageCard(
    page: AnnotatedSlidePageUi,
    onClickConcept: (InlineConceptHighlight) -> Unit,
    onToggleConfusedBlock: (String) -> Unit,
    onPlayTimestamp: (Float) -> Unit,
    onStartEditNote: (InlineLecturerNote) -> Unit,
    onDeleteNote: (String) -> Unit,
    onOpenZoom: (String, String) -> Unit = { _, _ -> },
) {
    val semantics = StudyAiExtras.colors
    val displayTitle = remember(page.slideTitle, page.pageNumber) {
        cleanSlideTitle(page.slideTitle, page.pageNumber)
    }

    val visibleBlocks = remember(page.blocks, displayTitle, page.pageNumber) {
        val filtered = page.blocks.filterIndexed { idx, block ->
            !(idx == 0 &&
                page.blocks.size > 1 &&
                block.kind.equals("heading", ignoreCase = true) &&
                cleanSlideTitle(sanitizeSlideDisplayText(block.originalSlideText), page.pageNumber).equals(displayTitle, ignoreCase = true) &&
                block.inlineNotes.isEmpty() &&
                block.highlights.isEmpty() &&
                !block.isMarkedConfused)
        }
        coalesceWrappedBlocksForDisplay(filtered)
    }

    Surface(
        shape = RoundedCornerShape(StudyAiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(StudyAiTokens.CardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = semantics.primarySoft,
                ) {
                    Text(
                        text = "TRANG %02d".format(page.pageNumber),
                        style = StudyAiTimestampTextStyle,
                        color = semantics.primaryText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }

                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                if (page.timeRangeLabel.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = page.timeRangeLabel,
                            style = StudyAiTimestampTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)

            visibleBlocks.forEach { block ->
                SlideBlockRow(
                    block = block,
                    onClickConcept = onClickConcept,
                    onToggleConfused = { onToggleConfusedBlock(block.blockId) },
                    onPlayTimestamp = onPlayTimestamp,
                    onStartEditNote = onStartEditNote,
                    onDeleteNote = onDeleteNote,
                    onOpenZoom = onOpenZoom,
                )
            }
        }
    }
}


@Composable
private fun SlideBlockRow(
    block: SlideDocumentBlockUi,
    onClickConcept: (InlineConceptHighlight) -> Unit,
    onToggleConfused: () -> Unit,
    onPlayTimestamp: (Float) -> Unit,
    onStartEditNote: (InlineLecturerNote) -> Unit,
    onDeleteNote: (String) -> Unit,
    onOpenZoom: (String, String) -> Unit = { _, _ -> },
) {
    val semantics = StudyAiExtras.colors
    val resolvedImageUrl = remember(block.imageUrl) { ApiClient.resolveMediaUrl(block.imageUrl) }
    val tableRows = remember(block.kind, block.originalSlideText) {
        if (block.kind == "table" || isMarkdownTableText(block.originalSlideText)) {
            parseMarkdownTable(block.originalSlideText)
        } else {
            emptyList()
        }
    }
    val specialKind = remember(block.originalSlideText, resolvedImageUrl, tableRows) {
        if (!resolvedImageUrl.isNullOrBlank() || tableRows.size >= 2) null
        else detectSpecialBlockKind(block.originalSlideText)
    }
    val isSpecialBox = specialKind != null
    val isCaptionLine = block.originalSlideText.startsWith("[Hình minh họa]")

    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
            color = if (block.isMarkedConfused) semantics.roseSoft else Color.Transparent,
            border = if (block.isMarkedConfused) BorderStroke(1.dp, StudyAiPalette.Rose.copy(alpha = 0.4f)) else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = if (block.isMarkedConfused) 10.dp else 0.dp,
                    vertical = if (block.isMarkedConfused) 10.dp else 2.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (block.isMarkedConfused) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Default.Flag, null, tint = StudyAiPalette.Rose, modifier = Modifier.size(14.dp))
                        Text(
                            text = "Đã ghim: Cần xem lại đoạn này",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = semantics.roseText,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (!resolvedImageUrl.isNullOrBlank()) {
                        SlideImageCard(
                            imageUrl = resolvedImageUrl,
                            caption = block.originalSlideText,
                            onZoomClick = { onOpenZoom(resolvedImageUrl, block.originalSlideText) },
                            modifier = Modifier.weight(1f),
                        )
                    } else if (tableRows.size >= 2) {
                        SlideTableCard(
                            rows = tableRows,
                            modifier = Modifier.weight(1f),
                        )
                    } else if (isSpecialBox) {
                        val isFormulaBox = specialKind == "formula"
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isFormulaBox) semantics.primarySoft.copy(alpha = 0.45f) else StudyAiPalette.CodeBg,
                            border = BorderStroke(
                                1.dp,
                                if (isFormulaBox) StudyAiPalette.PrimaryCobalt.copy(alpha = 0.4f) else StudyAiPalette.CodeBorder,
                            ),
                            modifier = Modifier.weight(1f),
                        ) {
                            Column {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Code,
                                        contentDescription = null,
                                        tint = if (isFormulaBox) semantics.primaryText else StudyAiPalette.InkMutedDark,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = if (isFormulaBox) "CÔNG THỨC" else "ĐOẠN MÃ / CÚ PHÁP",
                                        style = StudyAiTimestampTextStyle,
                                        color = if (isFormulaBox) semantics.primaryText else StudyAiPalette.InkMutedDark,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                ) {
                                    Text(
                                        text = block.originalSlideText,
                                        style = StudyAiCodeTextStyle,
                                        color = if (isFormulaBox) MaterialTheme.colorScheme.onSurface else StudyAiPalette.CodeInk,
                                    )
                                }
                            }
                        }
                    } else if (isCaptionLine) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = semantics.tealSoft.copy(alpha = 0.55f),
                            border = BorderStroke(1.dp, StudyAiPalette.Teal.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = block.originalSlideText,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = semantics.tealText,
                                    fontStyle = FontStyle.Italic,
                                ),
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                            )
                        }
                    } else {
                        val annotatedText = remember(block.originalSlideText, block.kind, block.highlights, semantics) {
                            buildAnnotatedString {
                                val base = if (block.kind == "bullet") "•  ${block.originalSlideText}" else block.originalSlideText
                                append(base)
                                block.highlights.forEachIndexed { idx, hl ->
                                    val start = base.indexOf(hl.term, ignoreCase = true)
                                    if (start >= 0) {
                                        val end = start + hl.term.length
                                        val bg = if (hl.sourceType == HighlightSourceType.ACADEMIC_INTERNET) semantics.amberSoft else semantics.tealSoft
                                        val fg = if (hl.sourceType == HighlightSourceType.ACADEMIC_INTERNET) semantics.amberText else semantics.tealText
                                        addLink(
                                            clickable = LinkAnnotation.Clickable(
                                                tag = "CONCEPT_$idx",
                                                styles = TextLinkStyles(
                                                    style = SpanStyle(
                                                        background = bg,
                                                        color = fg,
                                                        fontWeight = FontWeight.SemiBold,
                                                        textDecoration = TextDecoration.Underline,
                                                    )
                                                ),
                                                linkInteractionListener = { onClickConcept(hl) },
                                            ),
                                            start = start,
                                            end = end,
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = annotatedText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = when {
                                    block.isMarkedConfused -> semantics.roseText
                                    block.kind == "heading" -> MaterialTheme.colorScheme.onSurface
                                    else -> semantics.inkSecondary
                                },
                                fontWeight = if (block.kind == "heading") FontWeight.SemiBold else FontWeight.Normal,
                                fontStyle = if (block.kind == "formula") FontStyle.Italic else FontStyle.Normal,
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(top = 6.dp),
                        )
                    }

                    IconButton(
                        onClick = onToggleConfused,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            imageVector = if (block.isMarkedConfused) Icons.Default.Flag else Icons.Outlined.OutlinedFlag,
                            contentDescription = if (block.isMarkedConfused) "Bỏ ghim chưa hiểu" else "Đánh dấu chưa hiểu đoạn này",
                            tint = if (block.isMarkedConfused) StudyAiPalette.Rose else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        block.inlineNotes.forEach { note ->
            val (headline, content) = remember(note.id, note.explanationText) {
                splitNoteHeadlineAndContent(note.explanationText)
            }
            LecturerNoteCallout(
                category = note.category,
                headline = headline,
                content = content,
                timestampSec = note.timestampSec,
                timestampLabel = note.timestampLabel,
                evidenceQuote = note.evidenceQuote,
                isEdited = note.isEdited,
                onPlayClick = { onPlayTimestamp(note.timestampSec) },
                onEditClick = { onStartEditNote(note) },
                onDeleteClick = { onDeleteNote(note.id) },
            )
        }
    }
}

private data class NoteStyleMeta(
    val accent: Color,
    val softBg: Color,
    val labelFg: Color,
    val title: String,
    val icon: ImageVector,
)

@Composable
fun LecturerNoteCallout(
    category: String,
    headline: String,
    content: String,
    timestampSec: Float,
    timestampLabel: String,
    isEdited: Boolean,
    onPlayClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
    evidenceQuote: String = "",
) {
    val semantics = StudyAiExtras.colors
    val meta = when (category) {
        "worked_example" -> NoteStyleMeta(
            accent = StudyAiPalette.Teal,
            softBg = semantics.tealSoft,
            labelFg = semantics.tealText,
            title = "Ví dụ thực hành",
            icon = Icons.Default.Code,
        )
        "exam_tip" -> NoteStyleMeta(
            accent = StudyAiPalette.Amber,
            softBg = semantics.amberSoft,
            labelFg = semantics.amberText,
            title = "Lưu ý & Mẹo thi",
            icon = Icons.Default.TipsAndUpdates,
        )
        else -> NoteStyleMeta(
            accent = MaterialTheme.colorScheme.primary,
            softBg = semantics.primarySoft,
            labelFg = semantics.primaryText,
            title = "Giải thích cốt lõi",
            icon = Icons.Default.Lightbulb,
        )
    }

    var menuExpanded by remember { mutableStateOf(false) }
    var quoteExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(RoundedCornerShape(topEnd = 14.dp, bottomEnd = 14.dp, topStart = 4.dp, bottomStart = 4.dp))
            .background(meta.softBg)
            .height(IntrinsicSize.Min),
    ) {
        Box(
            modifier = Modifier
                .width(3.5.dp)
                .fillMaxHeight()
                .background(meta.accent),
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(meta.icon, null, tint = meta.labelFg, modifier = Modifier.size(14.dp))
                    Text(
                        text = if (isEdited) "${meta.title} • Đã sửa" else meta.title,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = meta.labelFg,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Chỉ hiển thị nút phát audio khi ghi chú thật sự có mốc giây > 0
                    if (timestampSec > 0f) {
                        Surface(
                            onClick = onPlayClick,
                            shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.PlayArrow, "Nghe lại", tint = semantics.primaryText, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(2.dp))
                                Text(timestampLabel, style = StudyAiTimestampTextStyle, color = semantics.primaryText)
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                        ) {
                            Text(
                                text = "Tự học AI",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = meta.labelFg,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }

                    Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Default.MoreVert, "Tùy chọn ghi chú", tint = meta.labelFg, modifier = Modifier.size(17.dp))
                        }
                        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Chỉnh sửa") },
                                onClick = {
                                    menuExpanded = false
                                    onEditClick()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Xóa ghi chú", color = StudyAiPalette.Rose) },
                                onClick = {
                                    menuExpanded = false
                                    onDeleteClick()
                                },
                            )
                        }
                    }
                }
            }

            if (headline.isNotBlank()) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 4.dp, end = 6.dp),
                )
            }
            Text(
                text = content,
                style = MaterialTheme.typography.bodySmall,
                color = semantics.inkSecondary,
                modifier = Modifier.padding(top = 3.dp, end = 6.dp),
            )

            val cleanedQuote = evidenceQuote.trim()
            if (cleanedQuote.isNotEmpty() && cleanedQuote != content && cleanedQuote != "$headline: $content" && timestampSec > 0f) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp, end = 6.dp)) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { quoteExpanded = !quoteExpanded }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = if (quoteExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (quoteExpanded) "Ẩn trích dẫn lời giảng" else "Xem trích dẫn lời giảng",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    AnimatedVisibility(visible = quoteExpanded) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                        ) {
                            Text(
                                text = "\"$cleanedQuote\"",
                                style = MaterialTheme.typography.bodySmall,
                                fontStyle = FontStyle.Italic,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SlideImageCard(
    imageUrl: String,
    caption: String,
    onZoomClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { StudyAiSlideImageLoader.get(context) }
    val semantics = StudyAiExtras.colors

    DisableSelection {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 320.dp)
                        .clickable { onZoomClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    SubcomposeAsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(imageUrl)
                            .crossfade(true)
                            .build(),
                        imageLoader = imageLoader,
                        contentDescription = caption.ifBlank { "Hình minh họa từ slide" },
                        contentScale = ContentScale.FillWidth,
                        loading = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        },
                        error = {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(110.dp)
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BrokenImage,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = "Không tải được hình minh họa",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 320.dp),
                    )

                    Surface(
                        shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                        color = Color(0xB80F172A),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.ZoomIn,
                                contentDescription = "Phóng to",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = "Phóng to",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = Color.White,
                            )
                        }
                    }
                }

                if (caption.isNotBlank()) {
                    Surface(
                        color = semantics.tealSoft.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = semantics.tealText,
                                fontStyle = FontStyle.Italic,
                            ),
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomableImageDialog(
    imageUrl: String,
    caption: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val imageLoader = remember(context) { StudyAiSlideImageLoader.get(context) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF20B1120))
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (scale > 1.2f) {
                                scale = 1f
                                offset = Offset.Zero
                            } else {
                                scale = 2.25f
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val nextScale = (scale * zoom).coerceIn(1f, 4.5f)
                        scale = nextScale
                        offset = if (nextScale > 1.01f) {
                            Offset(
                                x = offset.x + pan.x,
                                y = offset.y + pan.y,
                            )
                        } else {
                            Offset.Zero
                        }
                    }
                },
        ) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(imageUrl)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = caption.ifBlank { "Hình minh họa phóng to" },
                contentScale = ContentScale.Fit,
                loading = {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y,
                    ),
            )

            Surface(
                onClick = onDismiss,
                shape = CircleShape,
                color = Color(0x991E293B),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(42.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Đóng",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            if (caption.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xCC0F172A),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(16.dp),
                ) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SlideTableCard(
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
) {
    val semantics = StudyAiExtras.colors
    val header = rows.first()
    val bodyRows = rows.drop(1)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.fillMaxWidth(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val colCount = header.size.coerceAtLeast(1)
            val dividerTotal = (colCount - 1).coerceAtLeast(0).dp
            val availableWidth = (maxWidth - dividerTotal).coerceAtLeast(200.dp)
            val colWidths = remember(rows, availableWidth) {
                if (colCount <= 2) {
                    val equalW = (availableWidth / colCount).coerceAtLeast(120.dp)
                    List(colCount) { equalW }
                } else {
                    List(colCount) { cIdx ->
                        val maxChars = rows.maxOfOrNull { r -> r.getOrNull(cIdx)?.length ?: 0 } ?: 8
                        (maxChars * 7.2f + 24f).coerceIn(96f, 210f).dp
                    }
                }
            }
            val totalTableWidth = colWidths.fold(0.dp) { acc, w -> acc + w } + dividerTotal
            val needsHorizontalScroll = totalTableWidth > maxWidth + 2.dp

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(semantics.primarySoft.copy(alpha = 0.6f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.TableChart,
                            contentDescription = null,
                            tint = semantics.primaryText,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "BẢNG DỮ LIỆU • ${bodyRows.size} hàng × ${header.size} cột",
                            style = StudyAiTimestampTextStyle,
                            color = semantics.primaryText,
                        )
                    }
                    if (needsHorizontalScroll) {
                        Text(
                            text = "Vuốt ngang →",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = semantics.primaryText.copy(alpha = 0.8f),
                        )
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline)

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .background(semantics.primarySoft.copy(alpha = 0.35f))
                                .height(IntrinsicSize.Min),
                        ) {
                            header.forEachIndexed { cIdx, cellText ->
                                Box(
                                    modifier = Modifier
                                        .width(colWidths[cIdx])
                                        .fillMaxHeight()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    Text(
                                        text = cellText,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = semantics.primaryText,
                                    )
                                }
                                if (cIdx < header.lastIndex) {
                                    VerticalDivider(
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                                    )
                                }
                            }
                        }

                        bodyRows.forEachIndexed { rIdx, rowCells ->
                            HorizontalDivider(thickness = 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.65f))
                            val rowBg = if (rIdx % 2 == 1) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
                            } else {
                                Color.Transparent
                            }
                            Row(
                                modifier = Modifier
                                    .background(rowBg)
                                    .height(IntrinsicSize.Min),
                            ) {
                                rowCells.forEachIndexed { cIdx, cellText ->
                                    Box(
                                        modifier = Modifier
                                            .width(colWidths[cIdx])
                                            .fillMaxHeight()
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            text = cellText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    if (cIdx < rowCells.lastIndex) {
                                        VerticalDivider(
                                            thickness = 1.dp,
                                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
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
}

package com.studyai.ui.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.studyai.audio.AudioLectureRecorder
import com.studyai.data.model.FeynmanEvalResponseDto
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette
import com.studyai.ui.theme.StudyAiTokens
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.abs
import kotlin.math.sin

data class VaultSlideFileUi(
    val id: String,
    val fileName: String,
    val pageCount: Int,
    val uri: Uri? = null,
)

private enum class StudyStudioMode {
    CREATE_NOTES,
    FEYNMAN_CHECK,
}

private val SUPPORTED_DOCUMENT_MIME_TYPES = arrayOf(
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/msword",
    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
    "application/vnd.ms-powerpoint",
    "text/plain",
    "text/markdown",
)

private fun resolveDisplayFileName(context: Context, uri: Uri?): String? {
    if (uri == null) return null
    if (uri.scheme.equals("file", ignoreCase = true)) {
        val localName = uri.path?.let { File(it).name }
        if (!localName.isNullOrBlank()) return localName
    }
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx != -1) {
                    val name = cursor.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')
}

private fun fileExtensionBadge(fileName: String?): String {
    return when (fileName?.substringAfterLast('.', "")?.lowercase()) {
        "docx", "doc" -> "WORD"
        "pptx", "ppt" -> "SLIDE"
        "pdf" -> "PDF"
        "txt", "md" -> "TEXT"
        else -> "FILE"
    }
}

/**
 * Màn hình 2: Studio Tự học & Vấn đáp Feynman (UI/UX Pro Max — 2 chế độ tinh gọn, rõ ràng).
 */
@Composable
fun SlideVaultAndCaptureScreen(
    courseName: String = "",
    currentLectureId: Long = 0L,
    currentLectureTitle: String = "",
    slideVault: List<VaultSlideFileUi>,
    isProcessingQueue: Boolean = false,
    uploadProgress: Int = 0,
    uploadStatusText: String = "",
    onCreateStudyNotes: (slideUri: Uri, audioUri: Uri?, confusedTimestampsSec: List<Float>) -> Unit,
    onOpenGeneratedNotes: () -> Unit = {},
    feynmanResult: FeynmanEvalResponseDto? = null,
    isEvaluatingFeynman: Boolean = false,
    isReplyingFeynmanOral: Boolean = false,
    onEvaluateFeynmanVoice: ((audioUri: Uri, vaultSlideId: Long?, slideUri: Uri?, focusStartPage: Int?, focusEndPage: Int?) -> Unit)? = null,
    onReplyFeynmanOral: ((sessionId: Long, audioUri: Uri) -> Unit)? = null,
    onDismissFeynmanResult: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val semantics = StudyAiExtras.colors

    var mode by remember { mutableStateOf(StudyStudioMode.CREATE_NOTES) }
    var selectedVaultSlideId by remember { mutableStateOf(slideVault.firstOrNull()?.id) }
    LaunchedEffect(slideVault) {
        if (selectedVaultSlideId == null || slideVault.none { it.id == selectedVaultSlideId }) {
            selectedVaultSlideId = slideVault.firstOrNull()?.id
        }
    }

    // Chế độ 1: Tạo vở ghi chép (Tự học không audio hoặc kèm ghi âm + ghim mốc Chưa hiểu)
    var docUri by remember { mutableStateOf<Uri?>(null) }
    var audioUri by remember { mutableStateOf<Uri?>(null) }
    var audioFile by remember { mutableStateOf<File?>(null) }
    var pinnedConfusedTs by remember { mutableStateOf<List<Float>>(emptyList()) }
    var isMicRecording by remember { mutableStateOf(false) }
    var micElapsedSec by remember { mutableIntStateOf(0) }
    var micAmplitude by remember { mutableFloatStateOf(0.06f) }
    val lectureRecorder = remember { AudioLectureRecorder(context) }

    // Chế độ 2: Tự giảng & Vấn đáp Feynman
    var feynmanLocalSlideUri by remember { mutableStateOf<Uri?>(null) }
    var feynmanAudioUri by remember { mutableStateOf<Uri?>(null) }
    var feynmanAudioFile by remember { mutableStateOf<File?>(null) }
    var isFeynmanRecording by remember { mutableStateOf(false) }
    var feynmanElapsedSec by remember { mutableIntStateOf(0) }
    var feynmanAmplitude by remember { mutableFloatStateOf(0.06f) }
    val feynmanRecorder = remember { AudioLectureRecorder(context) }

    DisposableEffect(lectureRecorder, feynmanRecorder) {
        onDispose {
            lectureRecorder.stop()
            feynmanRecorder.stop()
        }
    }

    val lectureMicPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching {
                lectureRecorder.start("lecture_mic")
                isMicRecording = true
                micElapsedSec = 0
                micAmplitude = 0.06f
                pinnedConfusedTs = emptyList()
            }
        }
    }

    val feynmanMicPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching {
                feynmanRecorder.start("feynman_voice")
                isFeynmanRecording = true
                feynmanElapsedSec = 0
                feynmanAmplitude = 0.06f
            }
        }
    }

    LaunchedEffect(isMicRecording) {
        if (isMicRecording) {
            var tick = 0
            while (isMicRecording) {
                delay(125L)
                micAmplitude = lectureRecorder.getNormalizedAmplitude()
                tick++
                if (tick % 8 == 0) micElapsedSec++
            }
        } else micAmplitude = 0.06f
    }

    LaunchedEffect(isFeynmanRecording) {
        if (isFeynmanRecording) {
            var tick = 0
            while (isFeynmanRecording) {
                delay(125L)
                feynmanAmplitude = feynmanRecorder.getNormalizedAmplitude()
                tick++
                if (tick % 8 == 0) feynmanElapsedSec++
            }
        } else feynmanAmplitude = 0.06f
    }

    val docPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) docUri = uri
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            audioUri = uri
            audioFile = null
            pinnedConfusedTs = emptyList()
        }
    }
    val feynmanSlidePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            feynmanLocalSlideUri = uri
            selectedVaultSlideId = null
        }
    }
    val feynmanAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            feynmanAudioUri = uri
            feynmanAudioFile = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        // Segmented Control 2 chế độ tinh gọn
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                StudioSegmentButton(
                    text = "Tạo ghi chú",
                    selected = mode == StudyStudioMode.CREATE_NOTES,
                    onClick = { mode = StudyStudioMode.CREATE_NOTES },
                    modifier = Modifier.weight(1f),
                )
                StudioSegmentButton(
                    text = "Luyện nói Feynman",
                    selected = mode == StudyStudioMode.FEYNMAN_CHECK,
                    onClick = { mode = StudyStudioMode.FEYNMAN_CHECK },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(StudyAiTokens.SectionGap),
        ) {
            if (mode == StudyStudioMode.CREATE_NOTES) {
                val docName = resolveDisplayFileName(context, docUri)
                val audioName = resolveDisplayFileName(context, audioUri) ?: audioFile?.name
                val readyToSubmit = docUri != null && !isProcessingQueue && !isMicRecording

                // Thẻ 1: Tài liệu học tập (bắt buộc)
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
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Tạo ghi chú bài học",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = if (courseName.isNotBlank()) {
                                    "Lưu vào $courseName. Ghi âm là tùy chọn."
                                } else {
                                    "Tải tài liệu học tập, có thể kèm file ghi âm nếu muốn."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        // Tài liệu (bắt buộc)
                        FileSlotCard(
                            badgeText = if (docName != null) fileExtensionBadge(docName) else "DOCS",
                            icon = Icons.Default.UploadFile,
                            iconBg = semantics.primarySoft,
                            iconTint = semantics.primaryText,
                            title = "Tài liệu",
                            fileName = docName ?: "Word, PDF, PPTX hoặc TXT",
                            hasFile = docName != null,
                            actionLabel = if (docName != null) "Đổi" else "Chọn",
                            actionColor = semantics.primaryText,
                            onClick = { docPicker.launch(SUPPORTED_DOCUMENT_MIME_TYPES) },
                        )

                        // Audio (tùy chọn)
                        FileSlotCard(
                            badgeText = if (audioName != null) "AUDIO" else "TÙY CHỌN",
                            icon = Icons.Default.AudioFile,
                            iconBg = MaterialTheme.colorScheme.surfaceVariant,
                            iconTint = MaterialTheme.colorScheme.onSurfaceVariant,
                            title = "Ghi âm buổi học",
                            fileName = audioName ?: "Để trống nếu chỉ học từ tài liệu",
                            hasFile = audioName != null,
                            actionLabel = if (audioName != null) "Đổi" else "Chọn",
                            actionColor = semantics.primaryText,
                            onClick = {
                                if (!isMicRecording) audioPicker.launch(arrayOf("audio/*", "video/mp4"))
                            },
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (!isMicRecording) {
                                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            runCatching {
                                                lectureRecorder.start("lecture_mic")
                                                isMicRecording = true
                                                micElapsedSec = 0
                                                pinnedConfusedTs = emptyList()
                                            }
                                        } else {
                                            lectureMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    } else {
                                        val rec = lectureRecorder.stop()
                                        isMicRecording = false
                                        if (rec != null) {
                                            audioFile = rec
                                            audioUri = Uri.fromFile(rec)
                                        }
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, if (isMicRecording) StudyAiPalette.Rose else MaterialTheme.colorScheme.outline),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = if (isMicRecording) semantics.roseSoft else Color.Transparent,
                                    contentColor = if (isMicRecording) semantics.roseText else MaterialTheme.colorScheme.onSurface,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 44.dp),
                            ) {
                                Icon(
                                    imageVector = if (isMicRecording) Icons.Default.Stop else Icons.Default.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isMicRecording) "Dừng thu (%02d:%02d)".format(micElapsedSec / 60, micElapsedSec % 60) else "Thu âm trực tiếp",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }

                            if (audioUri != null && !isMicRecording) {
                                TextButton(
                                    onClick = {
                                        audioUri = null
                                        audioFile = null
                                        pinnedConfusedTs = emptyList()
                                    },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Text("Bỏ audio", color = semantics.roseText, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }

                        // Hộp sóng âm & ghim mốc Chưa hiểu khi đang thu âm
                        AnimatedVisibility(visible = isMicRecording) {
                            Surface(
                                shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                                color = semantics.roseSoft,
                                border = BorderStroke(1.dp, StudyAiPalette.Rose.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Đang ghi âm buổi học...",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = semantics.roseText,
                                        )
                                        Text(
                                            text = "%02d:%02d".format(micElapsedSec / 60, micElapsedSec % 60),
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                            ),
                                            color = StudyAiPalette.Rose,
                                        )
                                    }
                                    Live16BarWaveform(isRecording = isMicRecording, amplitude = micAmplitude)
                                    OutlinedButton(
                                        onClick = {
                                            val ts = micElapsedSec.toFloat()
                                            if (pinnedConfusedTs.none { abs(it - ts) < 2f }) {
                                                pinnedConfusedTs = pinnedConfusedTs + ts
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, StudyAiPalette.Rose),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = MaterialTheme.colorScheme.surface,
                                            contentColor = semantics.roseText,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 44.dp),
                                    ) {
                                        Icon(Icons.Default.Flag, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Ghim mốc Chưa hiểu (${"%02d:%02d".format(micElapsedSec / 60, micElapsedSec % 60)})",
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                }
                            }
                        }

                        if (pinnedConfusedTs.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "Mốc Chưa hiểu đã ghim (AI sẽ giải thích kỹ):",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantics.roseText,
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(pinnedConfusedTs, key = { it.toString() }) { ts ->
                                        val sec = ts.toInt()
                                        Surface(
                                            onClick = { pinnedConfusedTs = pinnedConfusedTs.filterNot { it == ts } },
                                            shape = RoundedCornerShape(StudyAiTokens.PillRadius),
                                            color = semantics.roseSoft,
                                            border = BorderStroke(1.dp, StudyAiPalette.Rose.copy(alpha = 0.4f)),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            ) {
                                                Text(
                                                    text = "%02d:%02d".format(sec / 60, sec % 60),
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.Bold,
                                                    ),
                                                    color = semantics.roseText,
                                                )
                                                Icon(Icons.Default.Close, "Gỡ mốc", tint = semantics.roseText, modifier = Modifier.size(13.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                docUri?.let { s -> onCreateStudyNotes(s, audioUri, pinnedConfusedTs) }
                            },
                            enabled = readyToSubmit,
                            shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(StudyAiTokens.PrimaryButtonHeight),
                        ) {
                            if (isProcessingQueue) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Đang xử lý...", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text(
                                    text = if (audioUri == null) "Tạo ghi chú" else "Xử lý tài liệu & ghi âm",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }

                if (isProcessingQueue || uploadProgress >= 100) {
                    QueueProgressCard(
                        isProcessingQueue = isProcessingQueue,
                        uploadProgress = uploadProgress,
                        uploadStatusText = uploadStatusText,
                        onOpenGeneratedNotes = onOpenGeneratedNotes,
                    )
                }
            } else {
                // Chế độ 2: Feynman Voice Check (Tự giảng lại & Vấn đáp bằng giọng nói)
                val activeVaultId = selectedVaultSlideId?.toLongOrNull()
                val hasCurrentLectureFallback = feynmanLocalSlideUri == null && activeVaultId == null && currentLectureId > 0L
                val hasDocument = feynmanLocalSlideUri != null || activeVaultId != null || hasCurrentLectureFallback
                val resolvedDocLabel = resolveDisplayFileName(context, feynmanLocalSlideUri)
                    ?: slideVault.find { it.id == selectedVaultSlideId }?.fileName
                    ?: currentLectureTitle.takeIf { hasCurrentLectureFallback && it.isNotBlank() }
                    ?: "Chọn tài liệu hoặc bài hiện tại"
                val resolvedAudioLabel = resolveDisplayFileName(context, feynmanAudioUri) ?: feynmanAudioFile?.name
                val canEvaluate = hasDocument && feynmanAudioUri != null && !isFeynmanRecording && !isEvaluatingFeynman

                Surface(
                    shape = RoundedCornerShape(StudyAiTokens.CardRadius),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(StudyAiTokens.CardPadding),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "1. Tài liệu đối chiếu",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            TextButton(
                                onClick = { feynmanSlidePicker.launch(SUPPORTED_DOCUMENT_MIME_TYPES) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text("+ Chọn từ máy", style = MaterialTheme.typography.labelMedium, color = semantics.primaryText)
                            }
                        }

                        if (feynmanLocalSlideUri != null) {
                            FileSlotCard(
                                badgeText = fileExtensionBadge(resolvedDocLabel),
                                icon = Icons.Default.Description,
                                iconBg = semantics.primarySoft,
                                iconTint = semantics.primaryText,
                                title = "Tệp đối chiếu từ máy",
                                fileName = resolvedDocLabel,
                                hasFile = true,
                                actionLabel = "Đổi tệp",
                                actionColor = semantics.primaryText,
                                onClick = { feynmanSlidePicker.launch(SUPPORTED_DOCUMENT_MIME_TYPES) },
                            )
                        } else if (slideVault.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(slideVault, key = { "fv_${it.id}" }) { file ->
                                    val selected = file.id == selectedVaultSlideId
                                    Surface(
                                        onClick = { selectedVaultSlideId = file.id },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (selected) semantics.primarySoft else MaterialTheme.colorScheme.surfaceVariant,
                                        border = BorderStroke(
                                            width = if (selected) 1.5.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        ),
                                        modifier = Modifier.widthIn(min = 136.dp, max = 210.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Description,
                                                contentDescription = null,
                                                tint = if (selected) semantics.primaryText else MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Text(
                                                text = file.fileName,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (hasCurrentLectureFallback) {
                            FileSlotCard(
                                badgeText = "BÀI HIỆN TẠI",
                                icon = Icons.Default.Description,
                                iconBg = semantics.primarySoft,
                                iconTint = semantics.primaryText,
                                title = "Đối chiếu bài học đang mở",
                                fileName = currentLectureTitle.ifBlank { "Bài học #$currentLectureId" },
                                hasFile = true,
                                actionLabel = "Đổi tệp",
                                actionColor = semantics.primaryText,
                                onClick = { feynmanSlidePicker.launch(SUPPORTED_DOCUMENT_MIME_TYPES) },
                            )
                        } else {
                            FileSlotCard(
                                badgeText = "DOCS",
                                icon = Icons.Default.UploadFile,
                                iconBg = semantics.primarySoft,
                                iconTint = semantics.primaryText,
                                title = "Chưa có tài liệu trong kho",
                                fileName = "Chọn file Word (.docx), PDF hoặc đề toán",
                                hasFile = false,
                                actionLabel = "Chọn",
                                actionColor = semantics.primaryText,
                                onClick = { feynmanSlidePicker.launch(SUPPORTED_DOCUMENT_MIME_TYPES) },
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(StudyAiTokens.CardRadius),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (isFeynmanRecording) StudyAiPalette.Rose.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(StudyAiTokens.CardPadding),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("2. Tự giảng lại / giải bài", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            val (pBg, pFg, pTxt) = when {
                                isFeynmanRecording -> Triple(semantics.roseSoft, semantics.roseText, "Đang thu âm")
                                feynmanAudioUri != null -> Triple(semantics.tealSoft, semantics.tealText, "Sẵn sàng chấm")
                                else -> Triple(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant, "Tối đa 15 phút")
                            }
                            Surface(shape = RoundedCornerShape(StudyAiTokens.PillRadius), color = pBg) {
                                Text(pTxt, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = pFg, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                            }
                        }

                        Text(
                            text = "Trình bày lại theo cách bạn hiểu. AI sẽ chấm điểm, chỉ ra lỗ hổng và đặt 1 câu hỏi vấn đáp Socratic.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )

                        Text(
                            text = "%02d:%02d".format(feynmanElapsedSec / 60, feynmanElapsedSec % 60),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 36.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isFeynmanRecording) StudyAiPalette.Rose else MaterialTheme.colorScheme.onSurface,
                        )

                        Live16BarWaveform(isRecording = isFeynmanRecording, amplitude = feynmanAmplitude)

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    if (!isFeynmanRecording) {
                                        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            runCatching {
                                                feynmanRecorder.start("feynman_voice")
                                                isFeynmanRecording = true
                                                feynmanElapsedSec = 0
                                            }
                                        } else {
                                            feynmanMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    } else {
                                        val rec = feynmanRecorder.stop()
                                        isFeynmanRecording = false
                                        if (rec != null) {
                                            feynmanAudioFile = rec
                                            feynmanAudioUri = Uri.fromFile(rec)
                                        }
                                    }
                                },
                                enabled = !isEvaluatingFeynman,
                                shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (isFeynmanRecording) StudyAiPalette.Rose else MaterialTheme.colorScheme.primary,
                                    contentColor = Color.White,
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(StudyAiTokens.PrimaryButtonHeight),
                            ) {
                                Icon(if (isFeynmanRecording) Icons.Default.Stop else Icons.Default.Mic, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (isFeynmanRecording) "Dừng thu" else if (feynmanAudioUri != null) "Thu lại" else "Bắt đầu nói",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }

                            OutlinedButton(
                                onClick = { feynmanAudioPicker.launch(arrayOf("audio/*", "video/mp4")) },
                                enabled = !isFeynmanRecording && !isEvaluatingFeynman,
                                shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                                modifier = Modifier.height(StudyAiTokens.PrimaryButtonHeight),
                            ) {
                                Icon(Icons.Default.AudioFile, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(5.dp))
                                Text("Chọn file", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        if (resolvedAudioLabel != null && !isFeynmanRecording) {
                            Text(
                                text = "Bản thu: $resolvedAudioLabel",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantics.tealText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        // Tùy chọn phạm vi đối chiếu Feynman (Mặc định: Tự nhận diện phần nói, hỗ trợ nhảy cóc)
                        var feynmanUsePageRange by remember { mutableStateOf(false) }
                        var feynmanStartPageText by remember { mutableStateOf("") }
                        var feynmanEndPageText by remember { mutableStateOf("") }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Surface(
                                    onClick = { if (!isEvaluatingFeynman) feynmanUsePageRange = false },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (!feynmanUsePageRange) semantics.primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (!feynmanUsePageRange) StudyAiPalette.PrimaryCobalt else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = "Tự nhận diện phần nói",
                                        fontSize = 11.5.sp,
                                        fontWeight = if (!feynmanUsePageRange) FontWeight.Bold else FontWeight.Medium,
                                        color = if (!feynmanUsePageRange) semantics.primaryText else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                    )
                                }
                                Surface(
                                    onClick = { if (!isEvaluatingFeynman) feynmanUsePageRange = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (feynmanUsePageRange) semantics.primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        1.dp,
                                        if (feynmanUsePageRange) StudyAiPalette.PrimaryCobalt else MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
                                    ),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text(
                                        text = "Khoanh khoảng trang",
                                        fontSize = 11.5.sp,
                                        fontWeight = if (feynmanUsePageRange) FontWeight.Bold else FontWeight.Medium,
                                        color = if (feynmanUsePageRange) semantics.primaryText else MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                    )
                                }
                            }

                            if (!feynmanUsePageRange) {
                                Text(
                                    text = "Nói phần nào cũng được (kể cả nhảy cóc) — AI tự lọc đúng trang để chấm, không trừ điểm phần chưa nói.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedTextField(
                                        value = feynmanStartPageText,
                                        onValueChange = { feynmanStartPageText = it.filter(Char::isDigit).take(3) },
                                        label = { Text("Từ trang", fontSize = 11.sp) },
                                        placeholder = { Text("VD: 1", fontSize = 12.sp) },
                                        singleLine = true,
                                        enabled = !isEvaluatingFeynman,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedTextField(
                                        value = feynmanEndPageText,
                                        onValueChange = { feynmanEndPageText = it.filter(Char::isDigit).take(3) },
                                        label = { Text("Đến trang", fontSize = 11.sp) },
                                        placeholder = { Text("VD: 15", fontSize = 12.sp) },
                                        singleLine = true,
                                        enabled = !isEvaluatingFeynman,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                feynmanAudioUri?.let { audio ->
                                    val startP = if (feynmanUsePageRange) feynmanStartPageText.toIntOrNull() else null
                                    val endP = if (feynmanUsePageRange) feynmanEndPageText.toIntOrNull() else null
                                    onEvaluateFeynmanVoice?.invoke(
                                        audio,
                                        if (feynmanLocalSlideUri == null) activeVaultId else null,
                                        feynmanLocalSlideUri,
                                        startP,
                                        endP,
                                    )
                                }
                            },
                            enabled = canEvaluate,
                            shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudyAiPalette.Teal,
                                contentColor = Color.White,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(StudyAiTokens.PrimaryButtonHeight),
                        ) {
                            if (isEvaluatingFeynman) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text("Đang chấm bài...", style = MaterialTheme.typography.labelLarge)
                            } else {
                                Text("Chấm phần trình bày", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }

                feynmanResult?.let { result ->
                    FeynmanEvaluationCard(
                        result = result,
                        isReplyingOral = isReplyingFeynmanOral,
                        onReplyOral = onReplyFeynmanOral,
                        onDismiss = { onDismissFeynmanResult?.invoke() },
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StudioSegmentButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantics = StudyAiExtras.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(7.dp),
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        modifier = modifier.height(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FileSlotCard(
    badgeText: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    fileName: String,
    hasFile: Boolean,
    actionLabel: String,
    actionColor: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(
            width = 1.dp,
            color = if (hasFile) actionColor.copy(alpha = 0.4f) else MaterialTheme.colorScheme.outline,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(21.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Surface(shape = RoundedCornerShape(5.dp), color = iconBg) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = iconTint,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = fileName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (hasFile) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (hasFile) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = actionColor,
            )
        }
    }
}

@Composable
private fun Live16BarWaveform(
    isRecording: Boolean,
    amplitude: Float,
) {
    var waveTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(isRecording) {
        if (isRecording) {
            while (true) {
                delay(130L)
                waveTick += 1
            }
        }
    }

    val restColor = MaterialTheme.colorScheme.outline
    Row(
        modifier = Modifier.height(36.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(16) { idx ->
            val targetHeight = if (isRecording) {
                val centerWeight = 1f - (abs(idx - 7.5f) / 9.5f)
                val ripple = 0.55f + 0.45f * sin(waveTick * 0.55 + idx * 0.72).toFloat()
                (8f + 26f * amplitude * centerWeight * ripple).coerceIn(8f, 34f).dp
            } else {
                8.dp
            }
            val barHeight by animateDpAsState(
                targetValue = targetHeight,
                animationSpec = tween(durationMillis = 110),
                label = "wave_bar_$idx",
            )
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(barHeight)
                    .clip(CircleShape)
                    .background(if (isRecording) StudyAiPalette.Rose else restColor),
            )
        }
    }
}

@Composable
private fun QueueProgressCard(
    isProcessingQueue: Boolean,
    uploadProgress: Int,
    uploadStatusText: String,
    onOpenGeneratedNotes: () -> Unit,
) {
    val semantics = StudyAiExtras.colors
    val isCompleted = !isProcessingQueue && uploadProgress >= 100

    Surface(
        shape = RoundedCornerShape(StudyAiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (isCompleted) StudyAiPalette.Teal else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(StudyAiTokens.CardPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = uploadStatusText.ifBlank { if (isCompleted) "Hoàn tất vở ghi chép!" else "Đang xử lý bằng AI..." },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${uploadProgress.coerceIn(0, 100)}%",
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                    color = if (isCompleted) semantics.tealText else semantics.primaryText,
                )
            }

            LinearProgressIndicator(
                progress = { (uploadProgress / 100f).coerceIn(0f, 1f) },
                color = if (isCompleted) StudyAiPalette.Teal else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(StudyAiTokens.PillRadius)),
            )

            if (isCompleted) {
                Button(
                    onClick = onOpenGeneratedNotes,
                    shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                    colors = ButtonDefaults.buttonColors(containerColor = StudyAiPalette.Teal, contentColor = Color.White),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    Text("Mở vở ghi chép vừa tạo", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.AutoMirrored.Filled.ArrowForward, null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeynmanEvaluationCard(
    result: FeynmanEvalResponseDto,
    isReplyingOral: Boolean = false,
    onReplyOral: ((sessionId: Long, audioUri: Uri) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val semantics = StudyAiExtras.colors
    var showHint by remember(result.sessionId, result.turnCount) { mutableStateOf(false) }

    // Trạng thái thu âm trả lời vấn đáp vòng kế tiếp (Multi-Turn Oral Exam)
    val oralRecorder = remember { AudioLectureRecorder(context) }
    var isOralRecording by remember { mutableStateOf(false) }
    var oralElapsedSec by remember { mutableIntStateOf(0) }
    var oralAmplitude by remember { mutableFloatStateOf(0.06f) }
    var oralAudioUri by remember(result.sessionId, result.turnCount) { mutableStateOf<Uri?>(null) }
    var oralAudioFile by remember(result.sessionId, result.turnCount) { mutableStateOf<File?>(null) }

    DisposableEffect(oralRecorder) {
        onDispose { oralRecorder.stop() }
    }

    val oralMicPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            runCatching {
                oralRecorder.start("feynman_oral_reply")
                isOralRecording = true
                oralElapsedSec = 0
                oralAmplitude = 0.06f
            }
        }
    }

    val oralAudioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            oralAudioUri = uri
            oralAudioFile = null
        }
    }

    LaunchedEffect(isOralRecording) {
        if (isOralRecording) {
            var tick = 0
            while (isOralRecording) {
                delay(125L)
                oralAmplitude = oralRecorder.getNormalizedAmplitude()
                tick++
                if (tick % 8 == 0) oralElapsedSec++
            }
        } else oralAmplitude = 0.06f
    }

    val score = result.masteryScore.coerceIn(0, 100)
    val (scoreBg, scoreFg, scoreBorder) = when {
        score >= 80 -> Triple(semantics.tealSoft, semantics.tealText, StudyAiPalette.Teal)
        score >= 55 -> Triple(semantics.amberSoft, semantics.amberText, StudyAiPalette.Amber)
        else -> Triple(semantics.roseSoft, semantics.roseText, StudyAiPalette.Rose)
    }

    Surface(
        shape = RoundedCornerShape(StudyAiTokens.CardRadius),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, scoreBorder.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(StudyAiTokens.CardPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(CircleShape)
                            .background(scoreBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "$score",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = scoreFg,
                        )
                    }
                    Column {
                        Text(
                            text = result.verdictTitle.ifBlank { "Kết quả đánh giá Feynman" },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "$score/100 điểm • ${result.documentTitle.ifBlank { "Tài liệu" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = scoreFg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(onClick = onDismiss) { Text("Đóng") }
            }

            if (result.overallFeedback.isNotBlank()) {
                Text(result.overallFeedback, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }

            if (result.coveredSlides.isNotEmpty() && result.totalSlides > 0) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = semantics.primarySoft.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, StudyAiPalette.PrimaryCobalt.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Đã đối chiếu ${result.coveredSlides.size}/${result.totalSlides} trang (${result.coveragePercent}%)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = semantics.primaryText,
                            )
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = MaterialTheme.colorScheme.surface,
                            ) {
                                Text(
                                    text = if (result.scopeMode == "range") "Khoanh trang" else "Tự nhận diện",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = semantics.primaryText,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            result.coveredSlides.forEach { pNo ->
                                Surface(
                                    shape = RoundedCornerShape(7.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(1.dp, StudyAiPalette.PrimaryCobalt.copy(alpha = 0.4f)),
                                ) {
                                    Text(
                                        text = "Tr.$pNo",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = semantics.primaryText,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }

                        if (result.uncoveredHint.isNotBlank()) {
                            Text(
                                text = result.uncoveredHint,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            if (result.studentTranscript.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Lời bạn vừa trình bày (${result.durationSec.toInt()}s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "\"${result.studentTranscript}\"",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (result.correctPoints.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.CheckCircle, null, tint = semantics.tealText, modifier = Modifier.size(17.dp))
                        Text("Ý trình bày chính xác (${result.correctPoints.size})", style = MaterialTheme.typography.titleSmall, color = semantics.tealText)
                    }
                    result.correctPoints.forEach { pt ->
                        Surface(shape = RoundedCornerShape(12.dp), color = semantics.tealSoft, modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(pt.headline, style = MaterialTheme.typography.labelLarge, color = semantics.tealText)
                                Text(pt.explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                if (pt.studentQuote.isNotBlank()) {
                                    Text("Bạn nói: \"${pt.studentQuote}\"", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            if (result.gapsOrMisconceptions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.ErrorOutline, null, tint = semantics.amberText, modifier = Modifier.size(17.dp))
                        Text("Lỗ hổng & Điều kiện còn thiếu (${result.gapsOrMisconceptions.size})", style = MaterialTheme.typography.titleSmall, color = semantics.amberText)
                    }
                    result.gapsOrMisconceptions.forEach { gap ->
                        val isWrong = gap.issueType.equals("misconception", ignoreCase = true)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isWrong) semantics.roseSoft else semantics.amberSoft,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = (if (isWrong) "Hiểu nhầm: " else "Thiếu ý: ") + gap.headline,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isWrong) semantics.roseText else semantics.amberText,
                                )
                                Text(gap.correction, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }

            if (result.oralTurns.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Lịch sử vấn đáp mô phỏng (${result.oralTurns.size} vòng phản biện)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    result.oralTurns.forEach { turn ->
                        val tScore = turn.answerScore.coerceIn(0, 100)
                        val (tBg, tFg, tBorder) = when {
                            tScore >= 80 -> Triple(semantics.tealSoft, semantics.tealText, StudyAiPalette.Teal)
                            tScore >= 55 -> Triple(semantics.amberSoft, semantics.amberText, StudyAiPalette.Amber)
                            else -> Triple(semantics.roseSoft, semantics.roseText, StudyAiPalette.Rose)
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, tBorder.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "Vòng ${turn.turnNumber}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Surface(shape = RoundedCornerShape(6.dp), color = tBg) {
                                        Text(
                                            text = "$tScore/100 • ${turn.verdictBadge.ifBlank { "Đã chấm" }}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = tFg,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                                if (turn.questionAsked.isNotBlank()) {
                                    Text(
                                        text = "Hỏi: ${turn.questionAsked}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (turn.studentTranscript.isNotBlank()) {
                                    Text(
                                        text = "Bạn trả lời (${turn.durationSec.toInt()}s): \"${turn.studentTranscript}\"",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                if (turn.lecturerFeedback.isNotBlank()) {
                                    Text(
                                        text = "Nhận xét: ${turn.lecturerFeedback}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = tFg,
                                    )
                                }
                                if (turn.modelAnswerSummary.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = "Đáp án chuẩn: ${turn.modelAnswerSummary}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (result.socraticQuestion.isNotBlank()) {
                val nextRound = result.oralTurns.size + 2
                val activeSessionId = result.sessionId ?: 0L
                val canReplyNow = activeSessionId > 0L && onReplyOral != null
                val oralLabel = resolveDisplayFileName(context, oralAudioUri) ?: oralAudioFile?.name

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = semantics.primarySoft,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Psychology, null, tint = semantics.primaryText, modifier = Modifier.size(18.dp))
                            Text(
                                text = "Câu hỏi vấn đáp Socratic (Vòng $nextRound)",
                                style = MaterialTheme.typography.titleSmall,
                                color = semantics.primaryText,
                            )
                        }
                        Text(result.socraticQuestion, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)

                        if (canReplyNow) {
                            AnimatedVisibility(visible = isOralRecording) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = "%02d:%02d".format(oralElapsedSec / 60, oralElapsedSec % 60),
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = StudyAiPalette.Rose,
                                    )
                                    Live16BarWaveform(isRecording = isOralRecording, amplitude = oralAmplitude)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        if (!isOralRecording) {
                                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                            if (granted) {
                                                runCatching {
                                                    oralRecorder.start("feynman_oral_reply")
                                                    isOralRecording = true
                                                    oralElapsedSec = 0
                                                }
                                            } else {
                                                oralMicPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        } else {
                                            val rec = oralRecorder.stop()
                                            isOralRecording = false
                                            if (rec != null) {
                                                oralAudioFile = rec
                                                oralAudioUri = Uri.fromFile(rec)
                                            }
                                        }
                                    },
                                    enabled = !isReplyingOral,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isOralRecording) StudyAiPalette.Rose else MaterialTheme.colorScheme.primary,
                                    ),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = if (isOralRecording) semantics.roseSoft else MaterialTheme.colorScheme.surface,
                                        contentColor = if (isOralRecording) semantics.roseText else semantics.primaryText,
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 44.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isOralRecording) Icons.Default.Stop else Icons.Default.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = when {
                                            isOralRecording -> "Dừng (%02d:%02d)".format(oralElapsedSec / 60, oralElapsedSec % 60)
                                            oralAudioUri != null -> "Thu lại"
                                            else -> "Trả lời tiếp câu hỏi"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                    )
                                }

                                OutlinedButton(
                                    onClick = { oralAudioPicker.launch(arrayOf("audio/*", "video/mp4")) },
                                    enabled = !isOralRecording && !isReplyingOral,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = MaterialTheme.colorScheme.surface,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                    modifier = Modifier.heightIn(min = 44.dp),
                                ) {
                                    Text("File", style = MaterialTheme.typography.labelMedium)
                                }
                            }

                            if (oralLabel != null && !isOralRecording) {
                                Text(
                                    text = "Câu trả lời đã sẵn sàng: $oralLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = semantics.tealText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Button(
                                    onClick = {
                                        oralAudioUri?.let { uri -> onReplyOral?.invoke(activeSessionId, uri) }
                                    },
                                    enabled = !isReplyingOral,
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = Color.White,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 44.dp),
                                ) {
                                    if (isReplyingOral) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                                        Spacer(Modifier.width(8.dp))
                                        Text("Đang chấm vòng $nextRound...", style = MaterialTheme.typography.labelLarge)
                                    } else {
                                        Text("Nộp câu trả lời vòng $nextRound", style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }

                        if (result.socraticHintAnswer.isNotBlank()) {
                            TextButton(
                                onClick = { showHint = !showHint },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                            ) {
                                Text(
                                    text = if (showHint) "Ẩn gợi ý đáp án" else "Xem gợi ý đáp án chuẩn",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = semantics.primaryText,
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    imageVector = if (showHint) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = semantics.primaryText,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            AnimatedVisibility(visible = showHint) {
                                Text(result.socraticHintAnswer, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
}

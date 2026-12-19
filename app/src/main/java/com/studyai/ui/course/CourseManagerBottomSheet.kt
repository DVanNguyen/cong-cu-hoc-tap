package com.studyai.ui.course

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.studyai.ui.theme.StudyAiExtras
import com.studyai.ui.theme.StudyAiPalette
import com.studyai.ui.theme.StudyAiTokens

data class CourseUiItem(
    val id: Long,
    val name: String,
    val code: String = "",
    val lecturer: String = "",
    val slideCount: Int = 0,
    val quizCount: Int = 0,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CourseManagerBottomSheet(
    courses: List<CourseUiItem>,
    activeCourseId: Long?,
    onDismiss: () -> Unit,
    onSelectCourse: (Long) -> Unit,
    onAddCourse: (name: String, code: String, lecturer: String) -> Unit,
    onUpdateCourse: (id: Long, name: String, code: String, lecturer: String) -> Unit,
    onDeleteCourse: (Long) -> Unit,
    chaptersCount: Int = 0,
    onOpenLecturePicker: (() -> Unit)? = null,
    onOpenQuizBank: (() -> Unit)? = null,
    isDark: Boolean = StudyAiExtras.isDark,
    onToggleDarkTheme: (() -> Unit)? = null,
    onOpenServerSettings: (() -> Unit)? = null,
) {
    val semantics = StudyAiExtras.colors
    var showForm by remember { mutableStateOf(false) }
    var editingCourse by remember { mutableStateOf<CourseUiItem?>(null) }
    var confirmDeleteId by remember { mutableStateOf<Long?>(null) }

    var nameInput by remember { mutableStateOf("") }
    var codeInput by remember { mutableStateOf("") }
    var lecturerInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = StudyAiTokens.ScreenHorizontalPadding)
                .padding(bottom = 20.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quản lý môn học",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Chọn môn đang học hoặc thêm học phần mới",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = {
                        editingCourse = null
                        nameInput = ""
                        codeInput = ""
                        lecturerInput = ""
                        confirmDeleteId = null
                        showForm = true
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Thêm môn", style = MaterialTheme.typography.labelLarge)
                }
            }

            AnimatedVisibility(visible = showForm) {
                Surface(
                    shape = RoundedCornerShape(StudyAiTokens.InnerRadius + 2.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (editingCourse == null) "Thêm môn học mới" else "Cập nhật thông tin môn học",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            label = { Text("Tên môn học") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = codeInput,
                                onValueChange = { codeInput = it },
                                label = { Text("Mã môn") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = lecturerInput,
                                onValueChange = { lecturerInput = it },
                                label = { Text("Giảng viên") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(onClick = { showForm = false; editingCourse = null }) {
                                Text("Hủy")
                            }
                            Spacer(Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    val cleanName = nameInput.trim()
                                    if (cleanName.isNotEmpty()) {
                                        val cleanCode = codeInput.trim()
                                        val cleanLec = lecturerInput.trim()
                                        val editTarget = editingCourse
                                        if (editTarget != null) {
                                            onUpdateCourse(editTarget.id, cleanName, cleanCode, cleanLec)
                                        } else {
                                            onAddCourse(cleanName, cleanCode, cleanLec)
                                        }
                                        showForm = false
                                        editingCourse = null
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Lưu môn học")
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
            ) {
                items(courses, key = { it.id }) { course ->
                    val isActive = course.id == activeCourseId
                    val isConfirmDel = confirmDeleteId == course.id
                    Surface(
                        shape = RoundedCornerShape(StudyAiTokens.InnerRadius + 2.dp),
                        color = if (isActive) semantics.primarySoft else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(
                            width = if (isActive) 1.5.dp else 1.dp,
                            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            onSelectCourse(course.id)
                                            onDismiss()
                                        }
                                        .padding(vertical = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (course.code.isNotBlank()) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                                                border = if (isActive) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                            ) {
                                                Text(
                                                    text = course.code,
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.Bold,
                                                    ),
                                                    color = if (isActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                        Text(
                                            text = course.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    val metaParts = buildList {
                                        if (course.lecturer.isNotBlank()) add(course.lecturer)
                                        if (course.quizCount > 0) add("${course.quizCount} đề ôn")
                                        if (course.slideCount > 0) add("${course.slideCount} tài liệu")
                                    }
                                    Text(
                                        text = if (metaParts.isNotEmpty()) metaParts.joinToString(" • ") else "Chưa có tài liệu",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }

                                IconButton(
                                    onClick = {
                                        editingCourse = course
                                        nameInput = course.name
                                        codeInput = course.code
                                        lecturerInput = course.lecturer
                                        confirmDeleteId = null
                                        showForm = true
                                    },
                                    modifier = Modifier.size(StudyAiTokens.MinTouchTarget),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Chỉnh sửa môn học",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                IconButton(
                                    onClick = { confirmDeleteId = if (isConfirmDel) null else course.id },
                                    modifier = Modifier.size(StudyAiTokens.MinTouchTarget),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Xóa môn học",
                                        tint = StudyAiPalette.Rose,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            AnimatedVisibility(visible = isConfirmDel) {
                                Column {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 8.dp),
                                        color = MaterialTheme.colorScheme.outline,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "Xóa toàn bộ bài học & đề ôn của môn này?",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = semantics.roseText,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        TextButton(onClick = { confirmDeleteId = null }) {
                                            Text("Hủy")
                                        }
                                        Button(
                                            onClick = {
                                                onDeleteCourse(course.id)
                                                confirmDeleteId = null
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = StudyAiPalette.Rose,
                                                contentColor = Color.White,
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        ) {
                                            Text("Xóa", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (onOpenQuizBank != null || onOpenLecturePicker != null || onToggleDarkTheme != null || onOpenServerSettings != null) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.outline,
                )

                if (onOpenQuizBank != null) {
                    Surface(
                        onClick = {
                            onDismiss()
                            onOpenQuizBank()
                        },
                        shape = RoundedCornerShape(StudyAiTokens.InnerRadius),
                        color = semantics.tealSoft,
                        border = BorderStroke(1.dp, StudyAiPalette.Teal.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FolderOpen,
                                    contentDescription = null,
                                    tint = semantics.tealText,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "Thư mục Đề trắc nghiệm của môn",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = semantics.tealText,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = semantics.tealText,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onOpenLecturePicker != null) {
                        OutlinedButton(
                            onClick = onOpenLecturePicker,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 44.dp),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (chaptersCount > 0) "Bài học ($chaptersCount)" else "Bài học",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (onToggleDarkTheme != null) {
                        OutlinedButton(
                            onClick = onToggleDarkTheme,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Icon(
                                imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                                contentDescription = if (isDark) "Chuyển giao diện Sáng" else "Chuyển giao diện Tối",
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = if (isDark) "Sáng" else "Tối",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    if (onOpenServerSettings != null) {
                        OutlinedButton(
                            onClick = onOpenServerSettings,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Dns,
                                contentDescription = "Cấu hình máy chủ",
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "Server",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

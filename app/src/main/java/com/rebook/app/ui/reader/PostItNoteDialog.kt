package com.rebook.app.ui.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.reader.HandwritingRecognizer
import com.rebook.app.reader.InkStrokePoint
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.theme.RebookTokens
import kotlinx.coroutines.launch

/**
 * Post-it sticky note composer supporting BOTH keyboard typing and on-device
 * Korean/English handwriting recognition (ML Kit Digital Ink).
 */
@Composable
fun PostItNoteDialog(
    titleLabel: String,
    initialText: String = "",
    initialTone: HighlightTone = HighlightTone.AMBER,
    onSave: (text: String, tone: HighlightTone) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    val scope = rememberCoroutineScope()

    var noteText by remember { mutableStateOf(initialText) }
    var selectedTone by remember { mutableStateOf(initialTone) }
    var useHandwriting by remember { mutableStateOf(false) }
    var inkLanguage by remember { mutableStateOf("ko") }
    var recognizeStatus by remember { mutableStateOf<String?>(null) }
    var isRecognizing by remember { mutableStateOf(false) }

    val completedStrokes = remember { mutableStateListOf<List<InkStrokePoint>>() }
    var activeStroke by remember { mutableStateOf<List<InkStrokePoint>>(emptyList()) }

    val postItPaperColor = when (selectedTone) {
        HighlightTone.AMBER -> Color(0xFFFEF3C7)
        HighlightTone.MINT -> Color(0xFFD1FAE5)
        HighlightTone.SKY -> Color(0xFFDBEAFE)
        HighlightTone.ROSE -> Color(0xFFFFE4E6)
        HighlightTone.VIOLET -> Color(0xFFEDE9FE)
        HighlightTone.GRAY -> Color(0xFFF1F5F9)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("포스트잇 메모", style = MaterialTheme.typography.titleMedium, color = colors.foreground)
                    Text(titleLabel, style = MaterialTheme.typography.labelSmall, color = colors.foregroundSubtle)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onDelete != null) {
                        IconButton(onClick = {
                            onDelete()
                            onDismiss()
                        }) {
                            Icon(
                                Icons.Outlined.DeleteOutline,
                                contentDescription = "Delete",
                                tint = colors.statusError
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close", tint = colors.foregroundMuted)
                    }
                }
            }

            // Color picker + Mode switch (타자 / 손글씨)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HighlightTone.entries.forEach { tone ->
                        val selected = selectedTone == tone
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color(tone.hexLight).copy(alpha = 0.9f))
                                .border(
                                    width = if (selected) 2.dp else 1.dp,
                                    color = if (selected) colors.foreground else colors.borderSubtle,
                                    shape = CircleShape
                                )
                                .clickable { selectedTone = tone }
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RebookChip(
                        label = "타자",
                        selected = !useHandwriting,
                        leadingIcon = Icons.Outlined.Keyboard,
                        onClick = { useHandwriting = false }
                    )
                    RebookChip(
                        label = "손글씨",
                        selected = useHandwriting,
                        leadingIcon = Icons.Outlined.Draw,
                        onClick = { useHandwriting = true }
                    )
                }
            }

            // Sticky note text preview / editor
            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                placeholder = { Text("메모를 입력하거나 아래 손글씨 패드에 적어보세요…") },
                minLines = if (useHandwriting) 2 else 5,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(postItPaperColor.copy(alpha = if (colors.isDark) 0.14f else 0.7f))
            )

            // Handwriting Canvas + ML Kit Recognition
            if (useHandwriting) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = "한국어",
                                selected = inkLanguage == "ko",
                                onClick = { inkLanguage = "ko" }
                            )
                            RebookChip(
                                label = "English",
                                selected = inkLanguage == "en",
                                onClick = { inkLanguage = "en" }
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(
                                onClick = {
                                    if (completedStrokes.isNotEmpty()) {
                                        completedStrokes.removeAt(completedStrokes.lastIndex)
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.Undo, contentDescription = "Undo", tint = colors.foregroundMuted)
                            }
                            RebookChip(
                                label = "지우기",
                                onClick = {
                                    completedStrokes.clear()
                                    activeStroke = emptyList()
                                    recognizeStatus = null
                                }
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(175.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(postItPaperColor)
                            .border(1.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDragStart = { offset ->
                                        activeStroke = listOf(
                                            InkStrokePoint(offset.x, offset.y, System.currentTimeMillis())
                                        )
                                    },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        val pos = change.position
                                        activeStroke = activeStroke + InkStrokePoint(
                                            pos.x,
                                            pos.y,
                                            System.currentTimeMillis()
                                        )
                                    },
                                    onDragEnd = {
                                        if (activeStroke.isNotEmpty()) {
                                            completedStrokes.add(activeStroke)
                                            activeStroke = emptyList()
                                        }
                                    },
                                    onDragCancel = {
                                        activeStroke = emptyList()
                                    }
                                )
                            }
                    ) {
                        if (completedStrokes.isEmpty() && activeStroke.isEmpty()) {
                            Text(
                                text = "여기에 손가락 또는 펜으로 글씨를 쓰세요",
                                color = Color(0xFF71717A),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val drawStrokeList: (List<InkStrokePoint>) -> Unit = { pts ->
                                if (pts.size >= 2) {
                                    val path = Path().apply {
                                        moveTo(pts.first().x, pts.first().y)
                                        for (i in 1 until pts.size) {
                                            lineTo(pts[i].x, pts[i].y)
                                        }
                                    }
                                    drawPath(
                                        path = path,
                                        color = Color(0xFF18181B),
                                        style = Stroke(
                                            width = 6f,
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                }
                            }
                            completedStrokes.forEach { drawStrokeList(it) }
                            if (activeStroke.isNotEmpty()) drawStrokeList(activeStroke)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = recognizeStatus ?: "온디바이스 손글씨 인식 (ML Kit)",
                            color = colors.foregroundSubtle,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.weight(1f)
                        )
                        RebookChip(
                            label = if (isRecognizing) "인식 중…" else "글자 인식 →",
                            selected = true,
                            onClick = {
                                if (isRecognizing || completedStrokes.isEmpty()) return@RebookChip
                                scope.launch {
                                    isRecognizing = true
                                    recognizeStatus = "손글씨 모델 확인 및 인식 중…"
                                    HandwritingRecognizer.recognize(completedStrokes.toList(), inkLanguage)
                                        .onSuccess { recognized ->
                                            if (recognized.isNotBlank()) {
                                                noteText = if (noteText.isBlank()) recognized else "$noteText $recognized"
                                                completedStrokes.clear()
                                                recognizeStatus = "인식 완료: $recognized"
                                            } else {
                                                recognizeStatus = "인식된 글자가 없습니다. 다시 써주세요."
                                            }
                                        }
                                        .onFailure { err ->
                                            recognizeStatus = "인식 실패 (네트워크로 초기 모델 1회 다운로드 필요): ${err.message.orEmpty()}"
                                        }
                                    isRecognizing = false
                                }
                            }
                        )
                    }
                }
            }

            RebookDivider()

            // Save button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accentPrimary)
                    .clickable {
                        if (noteText.isNotBlank()) {
                            onSave(noteText.trim(), selectedTone)
                            onDismiss()
                        }
                    }
                    .padding(vertical = 11.dp),
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = "포스트잇 저장",
                    color = colors.onAccentPrimary,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

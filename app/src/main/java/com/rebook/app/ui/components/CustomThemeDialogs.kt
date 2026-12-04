package com.rebook.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.rebook.app.domain.model.CustomThemeCodec
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.reader.ColorPalettePickerDialog
import com.rebook.app.ui.theme.RebookTokens

fun exportCustomThemes(context: Context, presets: List<CustomThemePreset>, title: String) {
    if (presets.isEmpty()) {
        Toast.makeText(context, "내보낼 커스텀 테마가 없습니다", Toast.LENGTH_SHORT).show()
        return
    }
    val json = CustomThemeCodec.encodeList(presets)
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(title, json))
    Toast.makeText(context, "테마 JSON이 클립보드에 복사되었습니다", Toast.LENGTH_SHORT).show()
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, json)
    }
    context.startActivity(Intent.createChooser(shareIntent, title))
}

@Composable
fun CustomThemeCreatorDialog(
    isAppTheme: Boolean,
    initialBgHex: Long,
    initialTextHex: Long,
    initialAccentHex: Long = 0xFF2563EBL,
    onSave: (CustomThemePreset) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    var name by remember { mutableStateOf("") }
    var bgHex by remember { mutableLongStateOf(initialBgHex) }
    var textHex by remember { mutableLongStateOf(initialTextHex) }
    var accentHex by remember { mutableLongStateOf(initialAccentHex) }
    var pickingTarget by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        val shape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.surfaceElevated)
                .border(1.dp, colors.borderStrong, shape)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = if (isAppTheme) tr("커스텀 앱 테마 만들기", "Create Custom App Theme")
                else tr("커스텀 책 테마 만들기", "Create Custom Reader Theme"),
                style = MaterialTheme.typography.titleMedium,
                color = colors.foreground
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(24) },
                label = { Text(tr("테마 이름", "Theme Name")) },
                placeholder = { Text(tr("예: 따뜻한 밤", "e.g. Warm Night")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Live theme preview
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(bgHex))
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(10.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = name.ifBlank { tr("테마 미리보기 · Preview Aa", "Theme Preview · Aa") },
                    color = Color(textHex),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "다람쥐 헌 쳇바퀴에 타고파",
                    color = Color(textHex).copy(alpha = 0.85f),
                    style = MaterialTheme.typography.bodySmall
                )
                if (isAppTheme) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(accentHex))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = tr("강조 버튼", "Accent"),
                            color = if (CustomThemeCodec.isDarkColor(accentHex)) Color.White else Color.Black,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }

            // Color picker rows
            ThemeColorPickRow(
                label = tr("배경 색상", "Background"),
                hex = bgHex,
                onClick = { pickingTarget = "bg" }
            )
            ThemeColorPickRow(
                label = tr("글씨 색상", "Text Color"),
                hex = textHex,
                onClick = { pickingTarget = "text" }
            )
            if (isAppTheme) {
                ThemeColorPickRow(
                    label = tr("강조 색상", "Accent Color"),
                    hex = accentHex,
                    onClick = { pickingTarget = "accent" }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text(tr("취소", "Cancel")) }
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.accentPrimary)
                        .clickable {
                            val finalName = name.trim().ifBlank {
                                if (isAppTheme) "커스텀 앱 테마" else "커스텀 책 테마"
                            }
                            onSave(
                                CustomThemePreset(
                                    name = finalName,
                                    isAppTheme = isAppTheme,
                                    backgroundHex = bgHex,
                                    textHex = textHex,
                                    accentHex = accentHex,
                                    isDark = CustomThemeCodec.isDarkColor(bgHex)
                                )
                            )
                            onDismiss()
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(tr("저장 및 적용", "Save & Apply"), color = colors.onAccentPrimary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }

    when (pickingTarget) {
        "bg" -> ColorPalettePickerDialog(
            title = tr("배경 색상 선택", "Pick Background Color"),
            initialColorHex = bgHex,
            previewBackgroundHex = bgHex,
            previewTextHex = textHex,
            isEditingBackground = true,
            onSelectColor = { bgHex = it },
            onSelectCompanionColor = { textHex = it },
            onReset = { bgHex = initialBgHex },
            onDismiss = { pickingTarget = null }
        )
        "text" -> ColorPalettePickerDialog(
            title = tr("글씨 색상 선택", "Pick Text Color"),
            initialColorHex = textHex,
            previewBackgroundHex = bgHex,
            previewTextHex = textHex,
            isEditingBackground = false,
            onSelectColor = { textHex = it },
            onSelectCompanionColor = { bgHex = it },
            onReset = { textHex = initialTextHex },
            onDismiss = { pickingTarget = null }
        )
        "accent" -> ColorPalettePickerDialog(
            title = tr("강조 색상 선택", "Pick Accent Color"),
            initialColorHex = accentHex,
            previewBackgroundHex = bgHex,
            previewTextHex = accentHex,
            isEditingBackground = false,
            onSelectColor = { accentHex = it },
            onReset = { accentHex = initialAccentHex },
            onDismiss = { pickingTarget = null }
        )
    }
}

@Composable
private fun ThemeColorPickRow(
    label: String,
    hex: Long,
    onClick: () -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surface)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.foreground)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(Color(hex))
                    .border(1.dp, colors.borderStrong, CircleShape)
            )
            RebookChip(label = tr("팔레트", "Palette"), leadingIcon = Icons.Outlined.Palette, onClick = onClick)
        }
    }
}

@Composable
fun ThemeImportDialog(
    title: String,
    onImportJson: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var jsonText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = jsonText,
                onValueChange = { jsonText = it },
                label = { Text(tr("테마 JSON 붙여넣기", "Paste Theme JSON")) },
                minLines = 4,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onImportJson(jsonText)
                onDismiss()
            }) {
                Text(tr("가져오기", "Import"))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(tr("취소", "Cancel"))
            }
        }
    )
}

package com.rebook.app.ui.reader

import android.content.Context
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint as AndroidPaint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloseFullscreen
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.MenuBook
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

data class NoteStrokePoint(
    val x: Float,
    val y: Float,
    val pressure: Float = 0.5f
)

data class NoteStroke(
    val colorHex: Long,
    val baseWidth: Float,
    val pressureSensitive: Boolean,
    val points: List<NoteStrokePoint>
)

data class PdfNoteMemoPayload(
    val title: String = "",
    val bgColorHex: Long = 0xFFFFFDF7L,
    val infiniteCanvas: Boolean = false,
    val pressureSensitive: Boolean = true,
    val strokes: List<NoteStroke> = emptyList()
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("v", 1)
        root.put("title", title)
        root.put("bg", bgColorHex)
        root.put("inf", infiniteCanvas)
        root.put("prs", pressureSensitive)
        val arr = JSONArray()
        for (s in strokes) {
            val sObj = JSONObject()
            sObj.put("c", s.colorHex)
            sObj.put("w", (s.baseWidth * 10f).roundToInt() / 10.0)
            sObj.put("p", s.pressureSensitive)
            val pts = JSONArray()
            for (pt in s.points) {
                val pArr = JSONArray()
                pArr.put((pt.x * 10f).roundToInt() / 10.0)
                pArr.put((pt.y * 10f).roundToInt() / 10.0)
                pArr.put((pt.pressure * 100f).roundToInt() / 100.0)
                pts.put(pArr)
            }
            sObj.put("pts", pts)
            arr.put(sObj)
        }
        root.put("strokes", arr)
        return root.toString()
    }

    companion object {
        fun fromJson(raw: String, fallbackTitle: String = ""): PdfNoteMemoPayload {
            if (raw.isBlank()) return PdfNoteMemoPayload(title = fallbackTitle)
            return runCatching {
                val root = JSONObject(raw)
                val title = root.optString("title", fallbackTitle).ifBlank { fallbackTitle }
                val bg = root.optLong("bg", 0xFFFFFDF7L)
                val inf = root.optBoolean("inf", false)
                val prs = root.optBoolean("prs", true)
                val strokesArr = root.optJSONArray("strokes") ?: JSONArray()
                val strokes = ArrayList<NoteStroke>(strokesArr.length())
                for (i in 0 until strokesArr.length()) {
                    val sObj = strokesArr.optJSONObject(i) ?: continue
                    val colorHex = sObj.optLong("c", 0xFF18181BL)
                    val width = sObj.optDouble("w", 4.0).toFloat().coerceIn(1f, 36f)
                    val pSens = sObj.optBoolean("p", true)
                    val ptsArr = sObj.optJSONArray("pts") ?: continue
                    val pts = ArrayList<NoteStrokePoint>(ptsArr.length())
                    for (j in 0 until ptsArr.length()) {
                        val pArr = ptsArr.optJSONArray(j) ?: continue
                        if (pArr.length() >= 2) {
                            val x = pArr.optDouble(0, 0.0).toFloat()
                            val y = pArr.optDouble(1, 0.0).toFloat()
                            val p = if (pArr.length() >= 3) pArr.optDouble(2, 0.5).toFloat() else 0.5f
                            pts.add(NoteStrokePoint(x, y, p))
                        }
                    }
                    if (pts.isNotEmpty()) {
                        strokes.add(NoteStroke(colorHex, width, pSens, pts))
                    }
                }
                PdfNoteMemoPayload(
                    title = title,
                    bgColorHex = bg,
                    infiniteCanvas = inf,
                    pressureSensitive = prs,
                    strokes = strokes
                )
            }.getOrElse { PdfNoteMemoPayload(title = fallbackTitle) }
        }
    }
}

private enum class NoteCanvasTool {
    PEN,
    ERASER,
    PAN
}

private val NOTE_PEN_COLORS = listOf(
    0xFF18181BL, // Black
    0xFF475569L, // Slate
    0xFF1D4ED8L, // Blue
    0xFF0284C7L, // Sky
    0xFF059669L, // Green
    0xFFDC2626L, // Red
    0xFFD97706L, // Amber
    0xFF7C3AEDL, // Violet
    0xFFDB2777L, // Pink
    0xFFFFFFFFL  // White
)

private val NOTE_BG_COLORS = listOf(
    0xFFFFFFFFL to "화이트",
    0xFFFFFDF7L to "아이보리",
    0xFFFEF9E7L to "크림",
    0xFFF1F5F9L to "연회색",
    0xFFEFF6FFL to "연파랑",
    0xFFECFDF5L to "연민트",
    0xFF1E293BL to "다크",
    0xFF143326L to "칠판"
)

/**
 * PDF Memo Type Selector & Existing Memos Sheet:
 * Lets user choose between Post-it Memo and Note Memo (page-scoped or book-scoped),
 * and reopen any existing note/post-it memo directly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfMemoMenuSheet(
    currentPage: Int,
    pagePostIts: List<BookAnnotation>,
    pageNoteMemos: List<BookAnnotation>,
    bookNoteMemos: List<BookAnnotation>,
    onNewPostIt: () -> Unit,
    onNewNoteMemo: (bookScoped: Boolean) -> Unit,
    onOpenPostIt: (BookAnnotation) -> Unit,
    onOpenNoteMemo: (BookAnnotation) -> Unit,
    onDeleteAnnotation: (Long) -> Unit,
    onDismiss: () -> Unit,
    isChapterScopedUnit: Boolean = false
) {
    val colors = RebookTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val unitHeader = if (isChapterScopedUnit) "Ch ${currentPage + 1}" else "Page ${currentPage + 1}"
    val unitShort = if (isChapterScopedUnit) "Ch.${currentPage + 1}" else "p.${currentPage + 1}"
    val unitKo = if (isChapterScopedUnit) "챕터" else "페이지"
    val unitEn = if (isChapterScopedUnit) "Chapter" else "Page"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("메모", "Memos"),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.foreground
                )
                Text(
                    text = unitHeader,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.foregroundMuted
                )
            }

            // 1. 메모 종류 선택 (포스트잇 / 노트 메모)
            Text(
                text = tr("새 메모 만들기", "Create New Memo"),
                style = MaterialTheme.typography.labelLarge,
                color = colors.foregroundMuted
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RebookCard(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            onDismiss()
                            onNewPostIt()
                        }
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.StickyNote2,
                            contentDescription = null,
                            tint = Color(0xFFD97706),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = tr("포스트잇 메모", "Post-it Memo"),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.foreground
                        )
                        Text(
                            text = tr("간단한 텍스트 · 필기 인식 메모", "Quick text / ink note"),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.foregroundMuted
                        )
                    }
                }

                RebookCard(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            onDismiss()
                            onNewNoteMemo(false)
                        }
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Draw,
                            contentDescription = null,
                            tint = Color(0xFF2563EB),
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = tr("노트 메모", "Note Memo"),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.foreground
                        )
                        Text(
                            text = tr("디지타이저 필기 · 무한 캔버스", "Stylus canvas · Infinite"),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.foregroundMuted
                        )
                    }
                }
            }

            // 책 전체 종속 노트 메모 바로 만들기 버튼
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RebookChip(
                    label = tr("$unitKo 노트 메모 ($unitShort)", "$unitEn Note ($unitShort)"),
                    leadingIcon = Icons.Outlined.Description,
                    selected = true,
                    onClick = {
                        onDismiss()
                        onNewNoteMemo(false)
                    }
                )
                RebookChip(
                    label = tr("책 전체 노트 메모", "Book-wide Note"),
                    leadingIcon = Icons.Outlined.MenuBook,
                    onClick = {
                        onDismiss()
                        onNewNoteMemo(true)
                    }
                )
            }

            // 2. 현재 페이지/챕터 노트 메모 목록
            if (pageNoteMemos.isNotEmpty()) {
                Text(
                    text = tr("이 ${unitKo}의 노트 메모 (${pageNoteMemos.size})", "$unitEn Note Memos (${pageNoteMemos.size})"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.foregroundMuted
                )
                RebookCard {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pageNoteMemos.forEachIndexed { idx, memo ->
                            if (idx > 0) RebookDivider()
                            val memoShort = if (isChapterScopedUnit) "Ch.${memo.chapterIndex + 1}" else "p.${memo.chapterIndex + 1}"
                            MemoListRow(
                                icon = Icons.Outlined.Draw,
                                iconTint = Color(0xFF2563EB),
                                title = memo.excerpt.ifBlank { "$unitHeader 노트 메모" },
                                subtitle = tr("$unitKo 종속 · $memoShort", "$unitEn-scoped · $memoShort"),
                                onClick = {
                                    onDismiss()
                                    onOpenNoteMemo(memo)
                                },
                                onDelete = { onDeleteAnnotation(memo.id) }
                            )
                        }
                    }
                }
            }

            // 3. 책 전체 종속 노트 메모 목록
            if (bookNoteMemos.isNotEmpty()) {
                Text(
                    text = tr("책 전체 노트 메모 (${bookNoteMemos.size})", "Book-wide Note Memos (${bookNoteMemos.size})"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.foregroundMuted
                )
                RebookCard {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bookNoteMemos.forEachIndexed { idx, memo ->
                            if (idx > 0) RebookDivider()
                            MemoListRow(
                                icon = Icons.Outlined.MenuBook,
                                iconTint = Color(0xFF0F766E),
                                title = memo.excerpt.ifBlank { tr("책 노트 메모", "Book Note Memo") },
                                subtitle = tr("책 종속 (모든 페이지에서 열기 가능)", "Book-scoped (available on every page)"),
                                onClick = {
                                    onDismiss()
                                    onOpenNoteMemo(memo)
                                },
                                onDelete = { onDeleteAnnotation(memo.id) }
                            )
                        }
                    }
                }
            }

            // 4. 현재 페이지 포스트잇 목록
            if (pagePostIts.isNotEmpty()) {
                Text(
                    text = tr("이 페이지의 포스트잇 (${pagePostIts.size})", "Page Post-its (${pagePostIts.size})"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.foregroundMuted
                )
                RebookCard {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pagePostIts.forEachIndexed { idx, postIt ->
                            if (idx > 0) RebookDivider()
                            MemoListRow(
                                icon = Icons.Outlined.StickyNote2,
                                iconTint = Color(0xFFD97706),
                                title = postIt.note.ifBlank { postIt.excerpt },
                                subtitle = "Page ${postIt.chapterIndex + 1}",
                                onClick = {
                                    onDismiss()
                                    onOpenPostIt(postIt)
                                },
                                onDelete = { onDeleteAnnotation(postIt.id) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun MemoListRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = RebookTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.foreground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Outlined.DeleteOutline,
                contentDescription = tr("삭제", "Delete"),
                tint = colors.foregroundMuted,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Floating Non-Modal Digitizer Note Memo Popup Overlay:
 * - Floats over the PDF reader so the user can read/flip/zoom the book while taking notes!
 * - Portrait default: bottom half popup; Landscape default: right half popup
 * - Draggable header to reposition anywhere on screen + bottom resize bar for height adjustment
 * - Maximize / Restore button + Save button + Close button (auto-saves strokes on close)
 * - Supports Stylus pressure-sensitive variable stroke width (toggleable), eraser tip,
 *   Fixed/Infinite Canvas (toggleable), Page/Book scope toggle, Pen & BG colors, Undo/Redo.
 */
@Composable
fun PdfNoteMemoEditorDialog(
    bookTitle: String,
    currentPage: Int,
    existingAnnotation: BookAnnotation?,
    initialBookScoped: Boolean,
    onSave: (existingId: Long?, pageIndex: Int?, title: String, payloadJson: String) -> Unit,
    onDelete: ((Long) -> Unit)? = null,
    onDismiss: () -> Unit,
    isChapterScopedUnit: Boolean = false
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val appColors = RebookTokens.colors
    val unitTitlePrefix = if (isChapterScopedUnit) "Ch ${currentPage + 1}" else "Page ${currentPage + 1}"
    val defaultPageTitle = tr("$unitTitlePrefix 노트 메모", "$unitTitlePrefix Note")
    val defaultBookTitle = tr("책 노트 메모", "Book Note")
    val savedToastMsg = tr("노트 메모를 저장했습니다.", "Note memo saved.")

    val initialPayload = remember(existingAnnotation?.id) {
        if (existingAnnotation != null) {
            PdfNoteMemoPayload.fromJson(existingAnnotation.note, fallbackTitle = existingAnnotation.excerpt)
        } else {
            PdfNoteMemoPayload(
                title = if (initialBookScoped) defaultBookTitle else defaultPageTitle
            )
        }
    }

    var noteTitle by remember(existingAnnotation?.id) {
        mutableStateOf(initialPayload.title.ifBlank { if (initialBookScoped) defaultBookTitle else defaultPageTitle })
    }
    var isBookScoped by remember(existingAnnotation?.id) {
        mutableStateOf(
            if (existingAnnotation != null) existingAnnotation.chapterIndex < 0 else initialBookScoped
        )
    }
    val targetPageIndex = remember(existingAnnotation?.id) {
        if (existingAnnotation != null && existingAnnotation.chapterIndex >= 0) {
            existingAnnotation.chapterIndex
        } else {
            currentPage
        }
    }

    var isMaximized by remember { mutableStateOf(false) }
    var penColorHex by remember { mutableLongStateOf(0xFF18181BL) }
    var bgColorHex by remember(existingAnnotation?.id) { mutableLongStateOf(initialPayload.bgColorHex) }
    var baseWidth by remember { mutableFloatStateOf(4.5f) }
    var pressureSensitive by remember(existingAnnotation?.id) { mutableStateOf(initialPayload.pressureSensitive) }
    var infiniteCanvas by remember(existingAnnotation?.id) { mutableStateOf(initialPayload.infiniteCanvas) }
    var activeTool by remember { mutableStateOf(NoteCanvasTool.PEN) }
    var showStylePanel by remember { mutableStateOf(false) }
    var showTitleDialog by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val strokes = remember(existingAnnotation?.id) {
        mutableStateListOf<NoteStroke>().apply { addAll(initialPayload.strokes) }
    }
    val redoStack = remember(existingAnnotation?.id) {
        mutableStateListOf<NoteStroke>()
    }
    var activeStrokePoints by remember { mutableStateOf<List<NoteStrokePoint>>(emptyList()) }
    var eraserCursorScreen by remember { mutableStateOf<Offset?>(null) }

    // Infinite canvas viewport transform (world -> screen: screen = world * scale + offset)
    var canvasScale by remember { mutableFloatStateOf(1f) }
    var canvasOffset by remember { mutableStateOf(Offset.Zero) }

    // Floating popup position & size adjustment (px)
    var popupOffsetPx by remember { mutableStateOf<Offset?>(null) }
    var popupExtraWidthPx by remember { mutableFloatStateOf(0f) }
    var popupExtraHeightPx by remember { mutableFloatStateOf(0f) }

    val bgColor = Color(bgColorHex)
    val isBgDark = (0.299f * bgColor.red + 0.587f * bgColor.green + 0.114f * bgColor.blue) < 0.45f
    val gridColor = if (isBgDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.07f)

    fun saveNow() {
        val payload = PdfNoteMemoPayload(
            title = noteTitle.trim(),
            bgColorHex = bgColorHex,
            infiniteCanvas = infiniteCanvas,
            pressureSensitive = pressureSensitive,
            strokes = strokes.toList()
        )
        onSave(
            existingAnnotation?.id,
            if (isBookScoped) null else targetPageIndex,
            noteTitle.trim(),
            payload.toJson()
        )
    }

    fun closePopup() {
        if (existingAnnotation != null || strokes.isNotEmpty()) {
            saveNow()
        }
        onDismiss()
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val isLandscape = containerW > containerH

        val basePopupW = with(density) {
            if (isLandscape) (maxWidth * 0.48f).coerceIn(300.dp, 620.dp).toPx()
            else (maxWidth - 16.dp).coerceAtLeast(260.dp).toPx()
        }
        val minPopupW = with(density) { 260.dp.toPx() }
        val maxPopupW = (containerW - with(density) { 12.dp.toPx() }).coerceAtLeast(minPopupW)
        val popupW = (basePopupW + popupExtraWidthPx).coerceIn(minPopupW, maxPopupW)

        val basePopupH = with(density) {
            if (isLandscape) (maxHeight - 36.dp).coerceAtLeast(260.dp).toPx()
            else (maxHeight * 0.47f).coerceIn(260.dp, 540.dp).toPx()
        }
        val minPopupH = with(density) { 220.dp.toPx() }
        val maxPopupH = (containerH - with(density) { 40.dp.toPx() }).coerceAtLeast(minPopupH)
        val popupH = (basePopupH + popupExtraHeightPx).coerceIn(minPopupH, maxPopupH)

        val defaultOffset = remember(containerW, containerH, isLandscape) {
            if (isLandscape) {
                Offset((containerW - basePopupW - 12f).coerceAtLeast(0f), 18f)
            } else {
                Offset(((containerW - basePopupW) / 2f).coerceAtLeast(0f), (containerH - basePopupH - 18f).coerceAtLeast(0f))
            }
        }

        val latestContainerW by rememberUpdatedState(containerW)
        val latestContainerH by rememberUpdatedState(containerH)
        val latestPopupW by rememberUpdatedState(popupW)
        val latestPopupH by rememberUpdatedState(popupH)
        val latestDefaultOffset by rememberUpdatedState(defaultOffset)

        val popupShape = RoundedCornerShape(if (isMaximized) 0.dp else 16.dp)
        val containerModifier = if (isMaximized) {
            Modifier
                .fillMaxSize()
                .background(appColors.surface)
                .statusBarsPadding()
                .navigationBarsPadding()
        } else {
            Modifier
                // Read popupOffsetPx ONLY inside layout offset lambda -> zero recomposition during drag!
                .offset {
                    val off = popupOffsetPx ?: defaultOffset
                    IntOffset(
                        x = off.x.coerceIn(0f, (containerW - popupW).coerceAtLeast(0f)).roundToInt(),
                        y = off.y.coerceIn(0f, (containerH - popupH).coerceAtLeast(0f)).roundToInt()
                    )
                }
                .width(with(density) { popupW.toDp() })
                .height(with(density) { popupH.toDp() })
                .shadow(14.dp, popupShape)
                .clip(popupShape)
                .background(appColors.surface)
                .border(1.2.dp, appColors.borderStrong, popupShape)
        }

        Column(
            modifier = containerModifier
                // Consume stray background touches inside the popup so they don't leak to the PDF behind
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                    }
                }
        ) {
            // Top bar (Draggable in popup mode): Title (tap to rename, drag to move), Undo/Redo, Delete, Save, Maximize/Restore, Close
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(appColors.surface)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .pointerInput(isMaximized) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val downLocal = down.position
                                var totalDrag = 0f
                                var dragging = false
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull() ?: break
                                    if (!ch.pressed) {
                                        if (!dragging) {
                                            showTitleDialog = true
                                        }
                                        break
                                    }
                                    // Since the popup moves with offset, (ch.position - downLocal) is the exact
                                    // jitter-free frame delta without 1-frame oscillation!
                                    val delta = ch.position - downLocal
                                    val dist = hypot(delta.x, delta.y)
                                    totalDrag += dist
                                    if (!isMaximized && (dragging || totalDrag > viewConfiguration.touchSlop)) {
                                        dragging = true
                                        ch.consume()
                                        val base = popupOffsetPx ?: latestDefaultOffset
                                        popupOffsetPx = Offset(
                                            x = (base.x + delta.x).coerceIn(0f, (latestContainerW - latestPopupW).coerceAtLeast(0f)),
                                            y = (base.y + delta.y).coerceIn(0f, (latestContainerH - latestPopupH).coerceAtLeast(0f))
                                        )
                                    }
                                }
                            }
                        }
                        .padding(start = 6.dp, end = 4.dp)
                ) {
                    Text(
                        text = noteTitle.ifBlank { tr("노트 메모", "Note Memo") },
                        style = MaterialTheme.typography.titleSmall,
                        color = appColors.foreground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = (if (isBookScoped) {
                            tr("책 종속", "Book-scoped")
                        } else if (isChapterScopedUnit) {
                            tr("Ch.${targetPageIndex + 1} 종속", "Ch.${targetPageIndex + 1}")
                        } else {
                            tr("p.${targetPageIndex + 1} 종속", "p.${targetPageIndex + 1}")
                        }) + if (!isMaximized) tr(" · 드래그 이동", " · Drag") else " · $bookTitle",
                        style = MaterialTheme.typography.labelSmall,
                        color = appColors.foregroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        if (strokes.isNotEmpty()) {
                            val removed = strokes.removeAt(strokes.lastIndex)
                            redoStack.add(removed)
                        }
                    },
                    enabled = strokes.isNotEmpty(),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Outlined.Undo,
                        contentDescription = tr("실행 취소", "Undo"),
                        tint = if (strokes.isNotEmpty()) appColors.foreground else appColors.foregroundSubtle,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = {
                        if (redoStack.isNotEmpty()) {
                            val restored = redoStack.removeAt(redoStack.lastIndex)
                            strokes.add(restored)
                        }
                    },
                    enabled = redoStack.isNotEmpty(),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Outlined.Redo,
                        contentDescription = tr("다시 실행", "Redo"),
                        tint = if (redoStack.isNotEmpty()) appColors.foreground else appColors.foregroundSubtle,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (existingAnnotation != null && onDelete != null) {
                    IconButton(
                        onClick = {
                            onDelete(existingAnnotation.id)
                            onDismiss()
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = tr("삭제", "Delete"),
                            tint = Color(0xFFDC2626),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                IconButton(
                    onClick = {
                        saveNow()
                        Toast.makeText(context, savedToastMsg, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Outlined.Check,
                        contentDescription = tr("저장", "Save"),
                        tint = Color(0xFF0F766E),
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = { isMaximized = !isMaximized },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = if (isMaximized) Icons.Outlined.CloseFullscreen else Icons.Outlined.OpenInFull,
                        contentDescription = if (isMaximized) tr("팝업 크기로", "Restore popup") else tr("최대화", "Maximize"),
                        tint = appColors.foreground,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = { closePopup() },
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = tr("닫기", "Close"),
                        tint = appColors.foreground,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            RebookDivider()

            // Quick toolbar: Tools + Scope + Pressure toggle + Infinite Canvas toggle + Style panel toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(appColors.surface)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RebookChip(
                    label = tr("펜", "Pen"),
                    leadingIcon = Icons.Outlined.Draw,
                    selected = activeTool == NoteCanvasTool.PEN,
                    onClick = { activeTool = NoteCanvasTool.PEN }
                )
                RebookChip(
                    label = tr("지우개", "Eraser"),
                    leadingIcon = Icons.Outlined.CleaningServices,
                    selected = activeTool == NoteCanvasTool.ERASER,
                    onClick = { activeTool = NoteCanvasTool.ERASER }
                )
                if (infiniteCanvas) {
                    RebookChip(
                        label = tr("이동", "Pan"),
                        leadingIcon = Icons.Outlined.OpenWith,
                        selected = activeTool == NoteCanvasTool.PAN,
                        onClick = { activeTool = NoteCanvasTool.PAN }
                    )
                }
                RebookChip(
                    label = if (pressureSensitive) tr("필압 ON", "Pressure ON") else tr("필압 OFF", "Pressure OFF"),
                    selected = pressureSensitive,
                    onClick = { pressureSensitive = !pressureSensitive }
                )
                RebookChip(
                    label = if (infiniteCanvas) tr("무한 넓이 ON", "Infinite ON") else tr("고정 넓이", "Fixed"),
                    leadingIcon = Icons.Outlined.AllInclusive,
                    selected = infiniteCanvas,
                    onClick = {
                        infiniteCanvas = !infiniteCanvas
                        if (!infiniteCanvas) {
                            canvasScale = 1f
                            canvasOffset = Offset.Zero
                            if (activeTool == NoteCanvasTool.PAN) activeTool = NoteCanvasTool.PEN
                        }
                    }
                )
                RebookChip(
                    label = if (isBookScoped) tr("책 종속", "Book")
                    else if (isChapterScopedUnit) tr("Ch.${targetPageIndex + 1} 종속", "Ch.${targetPageIndex + 1}")
                    else tr("p.${targetPageIndex + 1} 종속", "p.${targetPageIndex + 1}"),
                    leadingIcon = if (isBookScoped) Icons.Outlined.MenuBook else Icons.Outlined.Description,
                    selected = isBookScoped,
                    onClick = { isBookScoped = !isBookScoped }
                )
                RebookChip(
                    label = tr("색상·굵기", "Style"),
                    leadingIcon = Icons.Outlined.Palette,
                    selected = showStylePanel,
                    onClick = { showStylePanel = !showStylePanel }
                )
                RebookChip(
                    label = tr("전체 지우기", "Clear"),
                    onClick = { if (strokes.isNotEmpty()) showClearConfirm = true }
                )
            }

            // Expandable Style Panel (Pen Color, Thickness, Background Color)
            if (showStylePanel) {
                RebookDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(appColors.surfaceElevated)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Pen colors
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("펜 색", "Pen"),
                            style = MaterialTheme.typography.labelMedium,
                            color = appColors.foregroundMuted,
                            modifier = Modifier.width(38.dp)
                        )
                        NOTE_PEN_COLORS.forEach { hex ->
                            val selected = penColorHex == hex
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        width = if (selected) 2.5.dp else 1.dp,
                                        color = if (selected) Color(0xFFD97706) else appColors.borderStrong,
                                        shape = CircleShape
                                    )
                                    .clickable {
                                        penColorHex = hex
                                        if (activeTool != NoteCanvasTool.PEN) activeTool = NoteCanvasTool.PEN
                                    }
                            )
                        }
                    }

                    // Stroke thickness slider + presets
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = tr("굵기", "Size"),
                            style = MaterialTheme.typography.labelMedium,
                            color = appColors.foregroundMuted,
                            modifier = Modifier.width(38.dp)
                        )
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(bgColor)
                                .border(1.dp, appColors.borderSubtle, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(baseWidth.coerceIn(2f, 20f).dp)
                                    .clip(CircleShape)
                                    .background(Color(penColorHex))
                            )
                        }
                        Slider(
                            value = baseWidth,
                            onValueChange = { baseWidth = it },
                            valueRange = 1f..24f,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "${baseWidth.roundToInt()}px",
                            style = MaterialTheme.typography.labelSmall,
                            color = appColors.foregroundMuted,
                            modifier = Modifier.width(34.dp)
                        )
                    }

                    // Background colors
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("배경", "BG"),
                            style = MaterialTheme.typography.labelMedium,
                            color = appColors.foregroundMuted,
                            modifier = Modifier.width(38.dp)
                        )
                        NOTE_BG_COLORS.forEach { (hex, label) ->
                            val selected = bgColorHex == hex
                            val chipBg = Color(hex)
                            val dark = (0.299f * chipBg.red + 0.587f * chipBg.green + 0.114f * chipBg.blue) < 0.45f
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(chipBg)
                                    .border(
                                        width = if (selected) 2.dp else 1.dp,
                                        color = if (selected) Color(0xFFD97706) else appColors.borderStrong,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        bgColorHex = hex
                                        // Auto-switch pen color if black on dark bg or white on light bg
                                        if (dark && penColorHex == 0xFF18181BL) {
                                            penColorHex = 0xFFFFFFFFL
                                        } else if (!dark && penColorHex == 0xFFFFFFFFL) {
                                            penColorHex = 0xFF18181BL
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (dark) Color.White else Color(0xFF18181B)
                                )
                            }
                        }
                    }
                }
            }

            RebookDivider()

            // Main Drawing Canvas (backed by native Android View input for direct S-Pen button / hover / unbuffered stylus handling)
            val latestTool by rememberUpdatedState(activeTool)
            val latestInfinite by rememberUpdatedState(infiniteCanvas)
            val latestPenColor by rememberUpdatedState(penColorHex)
            val latestBaseWidth by rememberUpdatedState(baseWidth)
            val latestPressureSens by rememberUpdatedState(pressureSensitive)
            val latestCanvasScale by rememberUpdatedState(canvasScale)
            val latestCanvasOffset by rememberUpdatedState(canvasOffset)

            fun pointToSegmentDist(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
                val dx = bx - ax
                val dy = by - ay
                val lenSq = dx * dx + dy * dy
                if (lenSq <= 0.0001f) return hypot(px - ax, py - ay)
                val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
                val projX = ax + t * dx
                val projY = ay + t * dy
                return hypot(px - projX, py - projY)
            }

            fun eraseAtScreen(screenPos: Offset) {
                val scale = latestCanvasScale
                val off = latestCanvasOffset
                val world = Offset(
                    (screenPos.x - off.x) / scale,
                    (screenPos.y - off.y) / scale
                )
                val hitRadius = (28f / scale).coerceAtLeast(18f)
                val idxToRemove = strokes.indexOfLast { st ->
                    val pts = st.points
                    val threshold = hitRadius + st.baseWidth
                    if (pts.size == 1) {
                        hypot(pts[0].x - world.x, pts[0].y - world.y) <= threshold
                    } else {
                        var hit = false
                        for (i in 1 until pts.size) {
                            if (pointToSegmentDist(world.x, world.y, pts[i - 1].x, pts[i - 1].y, pts[i].x, pts[i].y) <= threshold) {
                                hit = true
                                break
                            }
                        }
                        hit
                    }
                }
                if (idxToRemove >= 0) {
                    val removed = strokes.removeAt(idxToRemove)
                    redoStack.add(removed)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(bgColor)
                    .clipToBounds()
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Draw subtle moving grid in infinite canvas mode so panning/zooming feels grounded
                    if (infiniteCanvas) {
                        val spacingWorld = 48f
                        val spacingScreen = spacingWorld * canvasScale
                        if (spacingScreen >= 12f) {
                            val startX = ((canvasOffset.x % spacingScreen) + spacingScreen) % spacingScreen
                            val startY = ((canvasOffset.y % spacingScreen) + spacingScreen) % spacingScreen
                            var gx = startX
                            while (gx <= size.width) {
                                drawLine(gridColor, Offset(gx, 0f), Offset(gx, size.height), strokeWidth = 1f)
                                gx += spacingScreen
                            }
                            var gy = startY
                            while (gy <= size.height) {
                                drawLine(gridColor, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1f)
                                gy += spacingScreen
                            }
                        }
                    }

                    withTransform({
                        translate(left = canvasOffset.x, top = canvasOffset.y)
                        scale(scaleX = canvasScale, scaleY = canvasScale, pivot = Offset.Zero)
                    }) {
                        for (stroke in strokes) {
                            drawNoteStroke(stroke)
                        }
                        if (activeStrokePoints.isNotEmpty()) {
                            drawNoteStroke(
                                NoteStroke(
                                    colorHex = penColorHex,
                                    baseWidth = baseWidth,
                                    pressureSensitive = pressureSensitive,
                                    points = activeStrokePoints
                                )
                            )
                        }
                    }
                }

                val latestIsBgDark by rememberUpdatedState(isBgDark)

                // Native transparent View overlay to intercept S-Pen barrel button, hover, context-click,
                // palm rejection, unbuffered stylus MotionEvents, and 120Hz native eraser cursor rendering
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        object : View(ctx) {
                            private var isMultiTouch = false
                            private var lastMultiCentroid = Offset.Zero
                            private var lastMultiSpan = 0f
                            private var lastSinglePos = Offset.Zero
                            private var gestureTool = NoteCanvasTool.PEN
                            private var lastStylusButtonSeenMs = 0L

                            // Native cursor state drawn directly in onDraw() for zero-lag 120Hz tracking
                            private var cursorX = -1f
                            private var cursorY = -1f
                            private var cursorVisible = false
                            private val clearHoverCursorRunnable = Runnable {
                                if (cursorVisible && !isTouching) {
                                    cursorVisible = false
                                    invalidate()
                                }
                            }
                            private var isTouching = false

                            private val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                style = AndroidPaint.Style.FILL
                            }
                            private val strokePaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                style = AndroidPaint.Style.STROKE
                                strokeWidth = 3f
                            }

                            init {
                                setWillNotDraw(false)
                                isClickable = true
                                isFocusable = true
                                isFocusableInTouchMode = true
                                isLongClickable = false
                                isContextClickable = true
                                setOnContextClickListener { true }
                            }

                            private fun showCursor(x: Float, y: Float) {
                                removeCallbacks(clearHoverCursorRunnable)
                                cursorX = x
                                cursorY = y
                                cursorVisible = true
                                invalidate()
                            }

                            private fun hideCursor() {
                                removeCallbacks(clearHoverCursorRunnable)
                                if (cursorVisible) {
                                    cursorVisible = false
                                    invalidate()
                                }
                            }

                            override fun onDraw(canvas: AndroidCanvas) {
                                super.onDraw(canvas)
                                if (cursorVisible && cursorX >= 0f && cursorY >= 0f) {
                                    val dark = latestIsBgDark
                                    fillPaint.color = if (dark) 0x26FFFFFF else 0x24DC2626
                                    strokePaint.color = if (dark) 0xCCFFFFFF.toInt() else 0xCCDC2626.toInt()
                                    canvas.drawCircle(cursorX, cursorY, 26f, fillPaint)
                                    canvas.drawCircle(cursorX, cursorY, 26f, strokePaint)
                                }
                            }

                            private fun findStylusPointerIndex(ev: MotionEvent): Int {
                                for (i in 0 until ev.pointerCount) {
                                    val tt = ev.getToolType(i)
                                    if (tt == MotionEvent.TOOL_TYPE_STYLUS || tt == MotionEvent.TOOL_TYPE_ERASER) {
                                        return i
                                    }
                                }
                                return -1
                            }

                            private fun isStylusButtonPressed(ev: MotionEvent): Boolean {
                                val bs = ev.buttonState
                                val ab = ev.actionButton
                                return (bs and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0 ||
                                    (bs and MotionEvent.BUTTON_STYLUS_SECONDARY) != 0 ||
                                    (bs and MotionEvent.BUTTON_SECONDARY) != 0 ||
                                    (bs and MotionEvent.BUTTON_TERTIARY) != 0 ||
                                    ab == MotionEvent.BUTTON_STYLUS_PRIMARY ||
                                    ab == MotionEvent.BUTTON_STYLUS_SECONDARY
                            }

                            private fun isEraserEvent(ev: MotionEvent, ptrIdx: Int, allowHoverLatch: Boolean): Boolean {
                                val tool = if (ptrIdx in 0 until ev.pointerCount) ev.getToolType(ptrIdx) else MotionEvent.TOOL_TYPE_UNKNOWN
                                if (tool == MotionEvent.TOOL_TYPE_ERASER) return true
                                val now = SystemClock.uptimeMillis()
                                // True when this touch came from Samsung ACTION_PEN_DOWN(211) / ACTION_PEN_MOVE(213)
                                if (now - com.rebook.app.MainActivity.lastSamsungPenActionMs <= 80L) {
                                    return true
                                }
                                // True only when a stylus button bit is actively held on THIS event
                                if (isStylusButtonPressed(ev)) {
                                    return true
                                }
                                return false
                            }

                            // Samsung One UI S-Pen side-button touch events use dedicated action codes (211..214)
                            private val ACTION_PEN_DOWN = 211
                            private val ACTION_PEN_UP = 212
                            private val ACTION_PEN_MOVE = 213
                            private val ACTION_PEN_CANCEL = 214

                            private fun isSamsungPenAction(action: Int): Boolean =
                                action == ACTION_PEN_DOWN ||
                                    action == ACTION_PEN_UP ||
                                    action == ACTION_PEN_MOVE ||
                                    action == ACTION_PEN_CANCEL

                            private fun normalizeAction(event: MotionEvent): Int {
                                val raw = event.action
                                return when (raw) {
                                    ACTION_PEN_DOWN -> MotionEvent.ACTION_DOWN
                                    ACTION_PEN_UP -> MotionEvent.ACTION_UP
                                    ACTION_PEN_MOVE -> MotionEvent.ACTION_MOVE
                                    ACTION_PEN_CANCEL -> MotionEvent.ACTION_CANCEL
                                    else -> when (event.actionMasked) {
                                        ACTION_PEN_DOWN -> MotionEvent.ACTION_DOWN
                                        ACTION_PEN_UP -> MotionEvent.ACTION_UP
                                        ACTION_PEN_MOVE -> MotionEvent.ACTION_MOVE
                                        ACTION_PEN_CANCEL -> MotionEvent.ACTION_CANCEL
                                        else -> event.actionMasked
                                    }
                                }
                            }

                            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                                parent?.requestDisallowInterceptTouchEvent(true)
                                if (isSamsungPenAction(event.action) || isSamsungPenAction(event.actionMasked)) {
                                    return onTouchEvent(event)
                                }
                                return super.dispatchTouchEvent(event)
                            }

                            override fun onGenericMotionEvent(event: MotionEvent): Boolean {
                                if (isSamsungPenAction(event.action) || isSamsungPenAction(event.actionMasked)) {
                                    return onTouchEvent(event)
                                }
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_BUTTON_PRESS -> {
                                        if (isStylusButtonPressed(event)) {
                                            lastStylusButtonSeenMs = SystemClock.uptimeMillis()
                                            showCursor(event.x, event.y)
                                            return true
                                        }
                                    }
                                    MotionEvent.ACTION_BUTTON_RELEASE -> {
                                        return true
                                    }
                                    MotionEvent.ACTION_HOVER_ENTER,
                                    MotionEvent.ACTION_HOVER_MOVE -> {
                                        if (isStylusButtonPressed(event)) {
                                            lastStylusButtonSeenMs = SystemClock.uptimeMillis()
                                            showCursor(event.x, event.y)
                                            return true
                                        } else if (SystemClock.uptimeMillis() - lastStylusButtonSeenMs > 180L) {
                                            hideCursor()
                                        }
                                    }
                                    MotionEvent.ACTION_HOVER_EXIT -> {
                                        postDelayed(clearHoverCursorRunnable, 120L)
                                        return true
                                    }
                                }
                                return super.onGenericMotionEvent(event)
                            }

                            override fun onHoverEvent(event: MotionEvent): Boolean {
                                when (event.actionMasked) {
                                    MotionEvent.ACTION_HOVER_ENTER,
                                    MotionEvent.ACTION_HOVER_MOVE -> {
                                        if (isStylusButtonPressed(event)) {
                                            lastStylusButtonSeenMs = SystemClock.uptimeMillis()
                                            showCursor(event.x, event.y)
                                            return true
                                        } else if (SystemClock.uptimeMillis() - lastStylusButtonSeenMs > 180L) {
                                            hideCursor()
                                        }
                                    }
                                    MotionEvent.ACTION_HOVER_EXIT -> {
                                        if (isStylusButtonPressed(event)) {
                                            lastStylusButtonSeenMs = SystemClock.uptimeMillis()
                                        }
                                        postDelayed(clearHoverCursorRunnable, 120L)
                                        return true
                                    }
                                }
                                return super.onHoverEvent(event)
                            }

                            override fun onTouchEvent(event: MotionEvent): Boolean {
                                parent?.requestDisallowInterceptTouchEvent(true)
                                requestUnbufferedDispatch(event)

                                val stylusIdx = findStylusPointerIndex(event)
                                val hasStylus = stylusIdx >= 0
                                val primaryIdx = if (hasStylus) stylusIdx else 0
                                val samsungPenBtnTouch = isSamsungPenAction(event.action) || isSamsungPenAction(event.actionMasked)
                                val action = normalizeAction(event)

                                when (action) {
                                    MotionEvent.ACTION_DOWN -> {
                                        isTouching = true
                                        isMultiTouch = false
                                        val sx = event.getX(primaryIdx)
                                        val sy = event.getY(primaryIdx)
                                        lastSinglePos = Offset(sx, sy)
                                        val spenEraser = samsungPenBtnTouch || isEraserEvent(event, primaryIdx, allowHoverLatch = true)
                                        gestureTool = if (spenEraser) NoteCanvasTool.ERASER else latestTool

                                        when (gestureTool) {
                                            NoteCanvasTool.PEN -> {
                                                hideCursor()
                                                val scale = latestCanvasScale
                                                val off = latestCanvasOffset
                                                val worldX = (sx - off.x) / scale
                                                val worldY = (sy - off.y) / scale
                                                val p = event.getPressure(primaryIdx).takeIf { it > 0f } ?: 0.5f
                                                activeStrokePoints = listOf(NoteStrokePoint(worldX, worldY, p))
                                            }
                                            NoteCanvasTool.ERASER -> {
                                                showCursor(sx, sy)
                                                eraseAtScreen(lastSinglePos)
                                            }
                                            NoteCanvasTool.PAN -> {
                                                hideCursor()
                                            }
                                        }
                                        return true
                                    }

                                    MotionEvent.ACTION_POINTER_DOWN -> {
                                        // Palm rejection: if a stylus is active, ignore accidental palm/finger touches!
                                        if (!hasStylus && event.pointerCount >= 2) {
                                            isMultiTouch = true
                                            activeStrokePoints = emptyList()
                                            hideCursor()
                                            val x0 = event.getX(0)
                                            val y0 = event.getY(0)
                                            val x1 = event.getX(1)
                                            val y1 = event.getY(1)
                                            lastMultiCentroid = Offset((x0 + x1) * 0.5f, (y0 + y1) * 0.5f)
                                            lastMultiSpan = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                                        }
                                        return true
                                    }

                                    MotionEvent.ACTION_MOVE -> {
                                        // Multi-touch finger pan/zoom (only when no stylus is touching)
                                        if (!hasStylus && event.pointerCount >= 2) {
                                            val x0 = event.getX(0)
                                            val y0 = event.getY(0)
                                            val x1 = event.getX(1)
                                            val y1 = event.getY(1)
                                            val centroid = Offset((x0 + x1) * 0.5f, (y0 + y1) * 0.5f)
                                            val span = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
                                            if (!isMultiTouch) {
                                                isMultiTouch = true
                                                activeStrokePoints = emptyList()
                                                hideCursor()
                                                lastMultiCentroid = centroid
                                                lastMultiSpan = span
                                            } else if (latestInfinite) {
                                                val zoom = (span / lastMultiSpan.coerceAtLeast(1f)).coerceIn(0.8f, 1.25f)
                                                val pan = centroid - lastMultiCentroid
                                                val oldScale = latestCanvasScale
                                                val newScale = (oldScale * zoom).coerceIn(0.35f, 3.0f)
                                                val factor = newScale / oldScale
                                                val oldOff = latestCanvasOffset
                                                canvasScale = newScale
                                                canvasOffset = Offset(
                                                    x = centroid.x - (centroid.x - oldOff.x) * factor + pan.x,
                                                    y = centroid.y - (centroid.y - oldOff.y) * factor + pan.y
                                                )
                                                lastMultiCentroid = centroid
                                                lastMultiSpan = span
                                            }
                                            return true
                                        }

                                        if (isMultiTouch && !hasStylus) return true

                                        // Check live S-Pen barrel button press during stroke
                                        if ((samsungPenBtnTouch || isEraserEvent(event, primaryIdx, allowHoverLatch = false)) &&
                                            gestureTool != NoteCanvasTool.ERASER
                                        ) {
                                            gestureTool = NoteCanvasTool.ERASER
                                            activeStrokePoints = emptyList()
                                        }

                                        val sx = event.getX(primaryIdx)
                                        val sy = event.getY(primaryIdx)
                                        val pos = Offset(sx, sy)

                                        when (gestureTool) {
                                            NoteCanvasTool.PAN -> {
                                                if (latestInfinite) {
                                                    canvasOffset += (pos - lastSinglePos)
                                                }
                                                lastSinglePos = pos
                                            }
                                            NoteCanvasTool.ERASER -> {
                                                for (h in 0 until event.historySize) {
                                                    eraseAtScreen(
                                                        Offset(
                                                            event.getHistoricalX(primaryIdx, h),
                                                            event.getHistoricalY(primaryIdx, h)
                                                        )
                                                    )
                                                }
                                                showCursor(sx, sy)
                                                eraseAtScreen(pos)
                                                lastSinglePos = pos
                                            }
                                            NoteCanvasTool.PEN -> {
                                                val scale = latestCanvasScale
                                                val off = latestCanvasOffset
                                                var pts = activeStrokePoints
                                                fun appendPoint(px: Float, py: Float, rawPressure: Float) {
                                                    val wx = (px - off.x) / scale
                                                    val wy = (py - off.y) / scale
                                                    val prev = pts.lastOrNull()
                                                    if (prev == null || hypot(wx - prev.x, wy - prev.y) >= 1.2f) {
                                                        val rawP = rawPressure.takeIf { it > 0f } ?: 0.5f
                                                        val smoothP = if (prev != null) prev.pressure * 0.35f + rawP * 0.65f else rawP
                                                        pts = pts + NoteStrokePoint(wx, wy, smoothP)
                                                    }
                                                }
                                                for (h in 0 until event.historySize) {
                                                    appendPoint(
                                                        event.getHistoricalX(primaryIdx, h),
                                                        event.getHistoricalY(primaryIdx, h),
                                                        event.getHistoricalPressure(primaryIdx, h)
                                                    )
                                                }
                                                appendPoint(sx, sy, event.getPressure(primaryIdx))
                                                activeStrokePoints = pts
                                                lastSinglePos = pos
                                            }
                                        }
                                        return true
                                    }

                                    MotionEvent.ACTION_UP,
                                    MotionEvent.ACTION_CANCEL -> {
                                        if (!isMultiTouch && activeStrokePoints.isNotEmpty() && action == MotionEvent.ACTION_UP) {
                                            strokes.add(
                                                NoteStroke(
                                                    colorHex = latestPenColor,
                                                    baseWidth = latestBaseWidth,
                                                    pressureSensitive = latestPressureSens,
                                                    points = activeStrokePoints
                                                )
                                            )
                                            redoStack.clear()
                                        }
                                        activeStrokePoints = emptyList()
                                        hideCursor()
                                        isTouching = false
                                        isMultiTouch = false
                                        lastStylusButtonSeenMs = 0L
                                        com.rebook.app.MainActivity.lastSamsungPenActionMs = 0L
                                        return true
                                    }
                                }
                                return true
                            }
                        }
                    }
                )

                // Infinite canvas zoom & recenter indicator badge
                if (infiniteCanvas) {
                    val isMoved = abs(canvasOffset.x) > 8f || abs(canvasOffset.y) > 8f || abs(canvasScale - 1f) > 0.02f
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(12.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(appColors.surface.copy(alpha = 0.92f))
                            .border(1.dp, appColors.borderSubtle, RoundedCornerShape(999.dp))
                            .clickable {
                                canvasScale = 1f
                                canvasOffset = Offset.Zero
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MyLocation,
                            contentDescription = tr("원점 복귀", "Reset view"),
                            tint = if (isMoved) Color(0xFFD97706) else appColors.foregroundMuted,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "${(canvasScale * 100).roundToInt()}%" + if (isMoved) " · ${tr("원점", "Reset")}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = appColors.foreground
                        )
                    }
                }
            }

            // Bottom resize bar: quick size presets (소/중/대) + height drag handle + bottom-right corner W×H resize grip
            if (!isMaximized) {
                RebookDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(30.dp)
                        .background(appColors.surface)
                        .padding(start = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Quick 1-tap size presets
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val sizePresets = listOf(
                            Triple(tr("소", "S"), 0.58f, 0.34f),
                            Triple(tr("중", "M"), 0.85f, 0.48f),
                            Triple(tr("대", "L"), 0.98f, 0.72f)
                        )
                        sizePresets.forEach { (label, wFrac, hFrac) ->
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(appColors.surfaceMuted)
                                    .border(1.dp, appColors.borderSubtle, RoundedCornerShape(6.dp))
                                    .clickable {
                                        val targetW = (containerW * wFrac).coerceIn(minPopupW, maxPopupW)
                                        val targetH = (containerH * hFrac).coerceIn(minPopupH, maxPopupH)
                                        popupExtraWidthPx = targetW - basePopupW
                                        popupExtraHeightPx = targetH - basePopupH
                                    }
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = appColors.foregroundMuted
                                )
                            }
                        }
                    }

                    // Center height drag bar
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(30.dp)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val downY = down.position.y
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull() ?: break
                                        if (!ch.pressed) break
                                        val dy = ch.position.y - downY
                                        if (abs(dy) > 0.5f) {
                                            ch.consume()
                                            popupExtraHeightPx = (popupExtraHeightPx + dy)
                                                .coerceIn(minPopupH - basePopupH, maxPopupH - basePopupH)
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(appColors.borderStrong)
                        )
                    }

                    // Bottom-right corner diagonal resize grip (width + height simultaneously)
                    Box(
                        modifier = Modifier
                            .size(34.dp, 30.dp)
                            .pointerInput(Unit) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val downPos = down.position
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull() ?: break
                                        if (!ch.pressed) break
                                        val delta = ch.position - downPos
                                        if (abs(delta.x) > 0.5f || abs(delta.y) > 0.5f) {
                                            ch.consume()
                                            popupExtraWidthPx = (popupExtraWidthPx + delta.x)
                                                .coerceIn(minPopupW - basePopupW, maxPopupW - basePopupW)
                                            popupExtraHeightPx = (popupExtraHeightPx + delta.y)
                                                .coerceIn(minPopupH - basePopupH, maxPopupH - basePopupH)
                                        }
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(14.dp)) {
                            val c = appColors.foregroundMuted
                            drawLine(c, Offset(size.width * 0.2f, size.height), Offset(size.width, size.height * 0.2f), strokeWidth = 2.2f, cap = StrokeCap.Round)
                            drawLine(c, Offset(size.width * 0.55f, size.height), Offset(size.width, size.height * 0.55f), strokeWidth = 2.2f, cap = StrokeCap.Round)
                        }
                    }
                }
            }
        }
    }

    if (showTitleDialog) {
        var editTitle by remember { mutableStateOf(noteTitle) }
        AlertDialog(
            onDismissRequest = { showTitleDialog = false },
            title = { Text(tr("노트 제목 변경", "Rename Note")) },
            text = {
                OutlinedTextField(
                    value = editTitle,
                    onValueChange = { editTitle = it.take(60) },
                    singleLine = true,
                    label = { Text(tr("노트 제목", "Title")) },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    noteTitle = editTitle.trim().ifBlank { noteTitle }
                    showTitleDialog = false
                }) {
                    Text(tr("확인", "OK"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showTitleDialog = false }) {
                    Text(tr("취소", "Cancel"))
                }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(tr("전체 지우기", "Clear Canvas")) },
            text = { Text(tr("이 노트의 모든 필기를 지울까요?", "Erase all strokes on this note?")) },
            confirmButton = {
                TextButton(onClick = {
                    strokes.clear()
                    redoStack.clear()
                    showClearConfirm = false
                }) {
                    Text(tr("지우기", "Clear"), color = Color(0xFFDC2626))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(tr("취소", "Cancel"))
                }
            }
        )
    }
}

internal fun DrawScope.drawNoteStroke(stroke: NoteStroke) {
    val pts = stroke.points
    if (pts.isEmpty()) return
    val color = Color(stroke.colorHex)

    if (pts.size == 1) {
        val p = pts.first()
        val radius = if (stroke.pressureSensitive) {
            (stroke.baseWidth * (0.35f + p.pressure.coerceIn(0.05f, 1.4f) * 1.15f)) / 2f
        } else {
            stroke.baseWidth / 2f
        }
        drawCircle(color = color, radius = radius.coerceAtLeast(1f), center = Offset(p.x, p.y))
        return
    }

    if (!stroke.pressureSensitive) {
        val path = Path().apply {
            moveTo(pts[0].x, pts[0].y)
            for (i in 1 until pts.size) {
                lineTo(pts[i].x, pts[i].y)
            }
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = stroke.baseWidth,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )
    } else {
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            val avgP = ((a.pressure + b.pressure) * 0.5f).coerceIn(0.05f, 1.4f)
            val segWidth = (stroke.baseWidth * (0.30f + avgP * 1.15f)).coerceIn(0.8f, stroke.baseWidth * 2.0f)
            drawLine(
                color = color,
                start = Offset(a.x, a.y),
                end = Offset(b.x, b.y),
                strokeWidth = segWidth,
                cap = StrokeCap.Round
            )
        }
    }
}

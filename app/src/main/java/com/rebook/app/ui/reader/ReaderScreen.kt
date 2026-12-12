package com.rebook.app.ui.reader

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.LruCache
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.LinearScale
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rebook.app.data.parser.EpubImageAlign
import com.rebook.app.data.parser.EpubImageSpec
import com.rebook.app.data.parser.EpubParser
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.BookFormat
import com.rebook.app.domain.model.HighlightTone
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.domain.model.VerticalAlignMode
import com.rebook.app.reader.AliasedParagraphText
import com.rebook.app.reader.CustomFontManager
import com.rebook.app.reader.PagePaginator
import com.rebook.app.reader.VerticalTextPageCanvas
import com.rebook.app.reader.VerticalTextPaginator
import com.rebook.app.reader.TextFormatter
import com.rebook.app.ui.components.RebookBadge
import com.rebook.app.ui.components.RebookCard
import com.rebook.app.ui.components.RebookChip
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.components.RebookProgressBar
import com.rebook.app.ui.components.RebookSectionHeader
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.RebookTokens
import com.rebook.app.ui.theme.toSurfaceColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReaderScreen(
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val customReaderThemes by viewModel.customReaderThemes.collectAsStateWithLifecycle()
    val appColors = RebookTokens.colors
    val context = LocalContext.current
    val baseSurfaceColors = state.settings.readerTheme.toSurfaceColors()
    val surfaceColors = baseSurfaceColors.copy(
        background = state.settings.customBackgroundHex?.let { Color(it) } ?: baseSurfaceColors.background,
        ink = state.settings.customTextColorHex?.let { Color(it) } ?: baseSurfaceColors.ink
    )

    // Hide Android system status bar while reading (both PDF & EPUB) and restore on exit
    ReaderImmersiveStatusBarEffect()

    // Dedicated native PDF reader surface when opening PDF documents
    val loadedBook = state.book
    if (loadedBook != null && loadedBook.format == BookFormat.PDF) {
        PdfReaderContent(
            book = loadedBook,
            annotations = state.annotations,
            settings = state.settings,
            surfaceColors = surfaceColors,
            pageTurnDirection = state.effectivePageTurnDirection,
            onUpdateSettings = viewModel::updateSettings,
            onTogglePageTurnDirection = viewModel::toggleBookPageTurnDirection,
            onAddPdfUnderline = viewModel::addPdfUnderlineRegion,
            onAddPostIt = { pageIdx, text, tone ->
                viewModel.addPostItNote(pageIdx, 0, "Page ${pageIdx + 1}", text, tone)
            },
            onUpdateAnnotation = viewModel::updateAnnotation,
            onDeleteAnnotation = viewModel::deleteAnnotation,
            onPageChanged = viewModel::onPdfPageChanged,
            onBack = {
                viewModel.flushReadingSession()
                onBack()
            },
            registerVolumeKeyHandler = registerVolumeKeyHandler
        )
        return
    }

    var showHud by remember { mutableStateOf(true) }
    var showTypographySheet by remember { mutableStateOf(false) }
    var showTtsSheet by remember { mutableStateOf(false) }
    var showContentsSheet by remember { mutableStateOf(false) }
    var showSearchDialog by remember { mutableStateOf(false) }
    var showNewPostItDialog by remember { mutableStateOf(false) }
    var viewingPostIt by remember { mutableStateOf<BookAnnotation?>(null) }
    var editingBlockAnnotation by remember { mutableStateOf<BookAnnotation?>(null) }

    // Inline native cursor selection state (supports dragging handles across multiple paragraphs)
    var selectionParagraphIndex by remember { mutableIntStateOf(-1) }
    var selectionSliceKey by remember { mutableStateOf<String?>(null) }
    var selectionRawText by remember { mutableStateOf("") }
    var selectionTfv by remember { mutableStateOf(TextFieldValue("")) }
    var selectionTone by remember { mutableStateOf(HighlightTone.AMBER) }
    var selectionSegments by remember { mutableStateOf<List<SelectionParagraphSegment>>(emptyList()) }
    var selectionScrollRange by remember { mutableStateOf<IntRange?>(null) }

    fun clearInlineSelection() {
        selectionParagraphIndex = -1
        selectionSliceKey = null
        selectionRawText = ""
        selectionTfv = TextFieldValue("")
        selectionSegments = emptyList()
        selectionScrollRange = null
    }

    fun startMultiParagraphSelection(
        sliceKey: String,
        items: List<Pair<Int, String>>,
        targetItemIndex: Int,
        charOffsetInTarget: Int,
        scrollRange: IntRange? = null
    ) {
        if (items.isEmpty()) return
        val sb = StringBuilder()
        val segs = mutableListOf<SelectionParagraphSegment>()
        var globalOffset = 0
        items.forEachIndexed { idx, (paraIdx, text) ->
            if (idx > 0) sb.append("\n\n")
            val start = sb.length
            sb.append(text)
            val end = sb.length
            segs.add(SelectionParagraphSegment(paraIdx, start, end))
            if (idx == targetItemIndex) {
                globalOffset = (start + charOffsetInTarget).coerceIn(start, end)
            }
        }
        val combined = sb.toString()
        val range = findWordRange(combined, globalOffset)
        selectionSliceKey = sliceKey
        selectionParagraphIndex = items.getOrNull(targetItemIndex)?.first ?: items.first().first
        selectionRawText = combined
        selectionTfv = TextFieldValue(text = combined, selection = range)
        selectionSegments = segs
        selectionScrollRange = scrollRange
        showHud = false
    }

    fun saveSelectedAnnotation(asUnderline: Boolean) {
        val raw = selectionRawText
        if (raw.isEmpty()) return
        val selStart = selectionTfv.selection.min.coerceIn(0, raw.length)
        val selEnd = selectionTfv.selection.max.coerceIn(selStart, raw.length)
        val effectiveStart = if (selEnd > selStart) selStart else 0
        val effectiveEnd = if (selEnd > selStart) selEnd else raw.length

        if (selectionSegments.isEmpty()) {
            val sub = raw.substring(effectiveStart, effectiveEnd).trim()
            if (sub.isNotBlank()) {
                viewModel.addHighlightOrNote(
                    paragraphIndex = selectionParagraphIndex,
                    excerpt = sub,
                    tone = selectionTone,
                    note = "",
                    asUnderline = asUnderline
                )
            }
            return
        }

        // Save exact selected substring for every paragraph overlapped by the cross-paragraph selection
        val perParagraphParts = LinkedHashMap<Int, StringBuilder>()
        for (seg in selectionSegments) {
            val s = maxOf(effectiveStart, seg.startOffset)
            val e = minOf(effectiveEnd, seg.endOffset)
            if (e > s) {
                val part = raw.substring(s, e).trim()
                if (part.isNotBlank()) {
                    val buf = perParagraphParts.getOrPut(seg.paragraphIndex) { StringBuilder() }
                    if (buf.isNotEmpty()) buf.append(" ")
                    buf.append(part)
                }
            }
        }
        perParagraphParts.forEach { (paraIdx, buf) ->
            val excerpt = buf.toString().trim()
            if (excerpt.isNotBlank()) {
                viewModel.addHighlightOrNote(
                    paragraphIndex = paraIdx,
                    excerpt = excerpt,
                    tone = selectionTone,
                    note = "",
                    asUnderline = asUnderline
                )
            }
        }
    }

    fun findClickedAnnotation(text: String, charOffset: Int, paraAnns: List<BookAnnotation>): BookAnnotation? {
        for (ann in paraAnns) {
            val ex = ann.excerpt.trim()
            if (ex.isEmpty()) continue
            val start = text.indexOf(ex)
            val end = if (start >= 0) start + ex.length else text.length
            val actualStart = if (start >= 0) start else 0
            if (charOffset in actualStart..end) return ann
        }
        return null
    }

    val scope = rememberCoroutineScope()
    var customFonts by remember { mutableStateOf(CustomFontManager.listInstalledFonts(context)) }

    val fontFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            scope.launch {
                CustomFontManager.importFontFolder(context, treeUri)
                    .onSuccess { count ->
                        val updated = CustomFontManager.listInstalledFonts(context)
                        customFonts = updated
                        if (count > 0) {
                            Toast.makeText(context, "${count}개 폰트(TTF/OTF)를 불러왔습니다", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "폴더에 TTF/OTF 폰트 파일이 없습니다", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .onFailure { err ->
                        Toast.makeText(context, "폰트 불러오기 실패: ${err.message.orEmpty()}", Toast.LENGTH_SHORT).show()
                    }
            }
        }
    }

    val bgImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.setBackgroundImage(uri)
        }
    }

    val bgBitmap by produceState<ImageBitmap?>(initialValue = null, state.settings.backgroundImagePath) {
        val path = state.settings.backgroundImagePath
        value = if (!path.isNullOrBlank()) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(path)?.asImageBitmap() }.getOrNull()
            }
        } else null
    }

    val listState = rememberLazyListState()
    var currentPageInChapter by remember(state.currentChapterIndex) { mutableIntStateOf(0) }
    var totalPagesInChapter by remember(state.currentChapterIndex) { mutableIntStateOf(1) }
    var currentPageStep by remember { mutableIntStateOf(1) }
    var showGoToPageDialog by remember { mutableStateOf(false) }
    var tempBookmarks by remember(state.book?.id) { mutableStateOf<List<TempBookmarkItem>>(emptyList()) }
    var showTempMarksSheet by remember { mutableStateOf(false) }
    var pendingTempBookmarkPage by remember { mutableStateOf<Int?>(null) }
    var pendingTempBookmarkScrollPara by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var landOnLastPageNextChapter by remember { mutableStateOf(false) }
    var readingLineMarkMode by remember { mutableStateOf(false) }
    var pendingReadingLineJump by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val readingLineAnn = remember(state.annotations) {
        state.annotations.firstOrNull { it.type == AnnotationType.READING_LINE }
    }

    // Keep screen on & brightness control
    DisposableEffect(state.settings.keepScreenOn, state.settings.brightness) {
        val window = (context as? Activity)?.window
        val originalBrightness = window?.attributes?.screenBrightness ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        if (window != null) {
            if (state.settings.keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            if (state.settings.brightness >= 0f) {
                val attrs = window.attributes
                attrs.screenBrightness = state.settings.brightness.coerceIn(0.05f, 1f)
                window.attributes = attrs
            }
        }
        onDispose {
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                val attrs = window.attributes
                attrs.screenBrightness = originalBrightness
                window.attributes = attrs
            }
            viewModel.flushReadingSession()
        }
    }

    // Volume key page turning
    DisposableEffect(
        state.settings.volumeKeyNavigation,
        state.settings.readingMode,
        state.currentChapterIndex,
        currentPageInChapter,
        totalPagesInChapter,
        currentPageStep
    ) {
        if (state.settings.volumeKeyNavigation) {
            registerVolumeKeyHandler { isVolumeDown ->
                if (state.settings.readingMode == ReadingMode.PAGED) {
                    val step = currentPageStep.coerceAtLeast(1)
                    if (isVolumeDown) {
                        val spreadStart = (currentPageInChapter / step) * step
                        if (spreadStart + step < totalPagesInChapter) {
                            currentPageInChapter = spreadStart + step
                        } else {
                            landOnLastPageNextChapter = false
                            viewModel.nextChapter()
                        }
                    } else {
                        val spreadStart = (currentPageInChapter / step) * step
                        if (spreadStart > 0) {
                            currentPageInChapter = (spreadStart - step).coerceAtLeast(0)
                        } else {
                            landOnLastPageNextChapter = true
                            viewModel.previousChapter()
                        }
                    }
                    true
                } else {
                    if (isVolumeDown) viewModel.nextChapter() else viewModel.previousChapter()
                }
            }
        } else {
            registerVolumeKeyHandler(null)
        }
        onDispose { registerVolumeKeyHandler(null) }
    }

    // Track scroll position in Scroll Mode
    val firstVisibleParagraph by remember {
        derivedStateOf { (listState.firstVisibleItemIndex - 1).coerceAtLeast(0) }
    }
    LaunchedEffect(firstVisibleParagraph, state.settings.readingMode) {
        if (state.settings.readingMode == ReadingMode.SCROLL && !state.isLoading) {
            viewModel.onParagraphVisible(firstVisibleParagraph)
        }
    }

    // Auto-scroll teleprompter loop
    LaunchedEffect(state.isAutoScrolling, state.settings.autoScrollSpeed) {
        while (state.isAutoScrolling) {
            val deltaPx = 1.6f * state.settings.autoScrollSpeed
            val consumed = listState.scrollBy(deltaPx)
            if (consumed == 0f) {
                if (!viewModel.nextChapter()) {
                    viewModel.stopAutoScroll()
                }
            }
            delay(16L)
        }
    }

    // Scroll to active TTS paragraph in Scroll Mode
    LaunchedEffect(state.currentChapterIndex, state.ttsState.currentParagraphIndex) {
        if (state.settings.readingMode == ReadingMode.SCROLL) {
            val target = if (state.ttsState.isSpeaking && state.ttsState.currentParagraphIndex >= 0) {
                state.ttsState.currentParagraphIndex + 1
            } else {
                state.currentParagraphIndex + 1
            }
            listState.animateScrollToItem(target.coerceAtLeast(0))
        }
    }

    val embeddedBookFontPath by produceState<String?>(
        initialValue = null,
        state.book?.id,
        state.book?.sourceUri,
        state.book?.format
    ) {
        val currentBook = state.book
        value = if (currentBook != null && currentBook.format == BookFormat.EPUB) {
            CustomFontManager.extractBookEmbeddedFont(context, currentBook.id, currentBook.sourceUri)
        } else null
    }
    val effectiveCustomFontPath = if (state.settings.customFontPath == null && state.settings.fontFamily == ReaderFontFamily.BOOK_ORIGINAL) {
        embeddedBookFontPath
    } else {
        state.settings.customFontPath
    }
    val fontFamily = remember(
        state.settings.fontFamily,
        effectiveCustomFontPath,
        state.settings.textBold,
        state.settings.textItalic
    ) {
        CustomFontManager.resolveComposeFontFamily(
            builtIn = state.settings.fontFamily,
            customFontPath = effectiveCustomFontPath,
            bold = state.settings.textBold,
            italic = state.settings.textItalic
        )
    }
    val textAlign = when (state.settings.textAlignMode) {
        TextAlignMode.LEFT -> TextAlign.Start
        TextAlignMode.JUSTIFY -> TextAlign.Justify
    }
    val isRtl = state.effectivePageTurnDirection == PageTurnDirection.RTL
    val effectiveLetterSpacingSp = (state.settings.letterSpacingSp + if (state.settings.tightSpacing) -0.20f else 0f).sp
    val effectiveLineHeightSp = (state.settings.fontSizeSp * state.settings.lineHeightMultiplier * if (state.settings.tightSpacing) 0.90f else 1f).sp
    val effectiveParagraphSpacingDp = state.settings.paragraphSpacingDp * if (state.settings.tightSpacing) 0.72f else 1f
    val effectiveFontWeight = if (state.settings.textBold) FontWeight.ExtraBold else FontWeight.Normal
    val effectiveFontStyle = if (state.settings.textItalic) FontStyle.Italic else FontStyle.Normal
    val effectiveTextDecoration = if (state.settings.textUnderline) TextDecoration.Underline else TextDecoration.None
    val effectiveShadow = if (state.settings.textShadow) {
        Shadow(
            color = surfaceColors.ink.copy(alpha = if (surfaceColors.isDark) 0.45f else 0.26f),
            offset = Offset(1.5f, 1.5f),
            blurRadius = if (state.settings.textAntiAlias) 3f else 1f
        )
    } else null
    val effectiveLineBreak = if (state.settings.breakByCharacter) {
        LineBreak(
            strategy = LineBreak.Strategy.Simple,
            strictness = LineBreak.Strictness.Loose,
            wordBreak = LineBreak.WordBreak.Default
        )
    } else {
        LineBreak.Paragraph
    }
    val letterSpacingSp = effectiveLetterSpacingSp
    val layoutDir = LocalLayoutDirection.current
    val cutoutPadding = WindowInsets.displayCutout.asPaddingValues()
    val navPadding = WindowInsets.navigationBars.asPaddingValues()
    val rawLeftInset = maxOf(
        cutoutPadding.calculateLeftPadding(layoutDir),
        navPadding.calculateLeftPadding(layoutDir)
    )
    val rawRightInset = maxOf(
        cutoutPadding.calculateRightPadding(layoutDir),
        navPadding.calculateRightPadding(layoutDir)
    )
    val symmetricHorizontalMargins = kotlin.math.abs(state.settings.marginLeftDp - state.settings.marginRightDp) < 0.5f
    val safeLeftInset = if (symmetricHorizontalMargins) maxOf(rawLeftInset, rawRightInset) else rawLeftInset
    val safeRightInset = if (symmetricHorizontalMargins) maxOf(rawLeftInset, rawRightInset) else rawRightInset

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(surfaceColors.background)
    ) {
        bgBitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Subtle legibility scrim over custom background image
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(surfaceColors.background.copy(alpha = 0.55f))
            )
        }
        if (state.errorMessage != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = state.errorMessage!!,
                    color = surfaceColors.ink,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ChapterNavButton(
                        label = "뒤로",
                        ink = surfaceColors.ink,
                        border = surfaceColors.chromeBorder,
                        onClick = onBack
                    )
                    ChapterNavButton(
                        label = "다시 시도",
                        ink = surfaceColors.ink,
                        border = surfaceColors.chromeBorder,
                        onClick = viewModel::retryHydration
                    )
                }
            }
        } else if (state.isLoading || state.currentChapter == null) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(color = surfaceColors.ink)
                Text(
                    text = "책 본문을 불러오는 중…",
                    color = surfaceColors.mutedInk,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        } else {
            val chapter = state.currentChapter!!
            val paragraphs = chapter.paragraphs
            val chapterAnnotations = remember(state.annotations, state.currentChapterIndex) {
                state.annotations.filter { it.chapterIndex == state.currentChapterIndex }
            }
            val chapterPostIts = remember(chapterAnnotations) {
                chapterAnnotations.filter { it.type == AnnotationType.POST_IT }
            }

            if (state.settings.epubOriginalCssMode && state.book?.format == BookFormat.EPUB) {
                EpubOriginalCssReader(
                    book = state.book!!,
                    currentChapterIndex = state.currentChapterIndex,
                    settings = state.settings,
                    surfaceColors = surfaceColors,
                    effectivePageTurnDirection = state.effectivePageTurnDirection,
                    landOnLastPage = landOnLastPageNextChapter,
                    onConsumedLandOnLastPage = { landOnLastPageNextChapter = false },
                    onPageStateChanged = { curPage, totalPages ->
                        currentPageStep = 1
                        currentPageInChapter = curPage
                        totalPagesInChapter = totalPages
                    },
                    onNextChapter = {
                        clearInlineSelection()
                        landOnLastPageNextChapter = false
                        viewModel.nextChapter()
                    },
                    onPrevChapter = {
                        clearInlineSelection()
                        landOnLastPageNextChapter = true
                        viewModel.previousChapter()
                    },
                    onToggleHud = { showHud = !showHud },
                    chapterAnnotations = chapterAnnotations,
                    hasActiveSelection = selectionSliceKey != null,
                    onTextSelected = { selectedText ->
                        val cleaned = selectedText.trim()
                        if (cleaned.isNotEmpty()) {
                            val matchedParaIdx = paragraphs.indexOfFirst { it.contains(cleaned) }.coerceAtLeast(0)
                            selectionSliceKey = "original_css_selection"
                            selectionParagraphIndex = matchedParaIdx
                            selectionRawText = cleaned
                            selectionTfv = TextFieldValue(
                                text = cleaned,
                                selection = TextRange(0, cleaned.length)
                            )
                            selectionSegments = emptyList()
                            selectionScrollRange = null
                            showHud = false
                        }
                    },
                    onAnnotationClicked = { annId ->
                        chapterAnnotations.find { it.id == annId }?.let { hit ->
                            editingBlockAnnotation = hit
                        }
                    },
                    onClearSelection = { clearInlineSelection() },
                    modifier = Modifier.fillMaxSize()
                )
            } else if (state.settings.verticalTextMode) {
                // Traditional East Asian Vertical Writing (세로쓰기 / Tategaki: top-to-bottom, right-to-left)
                val density = LocalDensity.current
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val rawLeftDp = state.settings.marginLeftDp.dp + safeLeftInset
                    val rawRightDp = state.settings.marginRightDp.dp + safeRightInset
                    val maxTotalHPad = (maxWidth - 80.dp).coerceAtLeast(0.dp)
                    val totalHPad = rawLeftDp + rawRightDp
                    val hScale = if (totalHPad > maxTotalHPad && totalHPad.value > 0f) {
                        maxTotalHPad.value / totalHPad.value
                    } else 1f
                    val effLeftDp = rawLeftDp * hScale
                    val effRightDp = rawRightDp * hScale
                    val effTopDp = (state.settings.marginTopDp + 16f).dp
                    val effBottomDp = (state.settings.marginBottomDp + 24f).dp

                    val screenWidthPx = with(density) { maxWidth.toPx() }
                    val availW = with(density) { (maxWidth - effLeftDp - effRightDp).toPx() }.coerceAtLeast(80f)
                    val availH = with(density) { (maxHeight - effTopDp - effBottomDp).toPx() }.coerceAtLeast(120f)
                    val fontSizePx = with(density) { state.settings.fontSizeSp.sp.toPx() }
                    val letterSpacingPx = with(density) { state.settings.letterSpacingSp.sp.toPx() }
                    val paraGapPx = with(density) { state.settings.paragraphSpacingDp.dp.toPx() }

                    val verticalPages = remember(
                        chapter.index,
                        paragraphs,
                        availW,
                        availH,
                        fontSizePx,
                        letterSpacingPx,
                        state.settings.lineHeightMultiplier,
                        paraGapPx,
                        state.settings.tightSpacing
                    ) {
                        VerticalTextPaginator.paginate(
                            chapterTitle = chapter.title,
                            paragraphs = paragraphs,
                            viewportWidthPx = availW,
                            viewportHeightPx = availH,
                            fontSizePx = fontSizePx,
                            letterSpacingPx = letterSpacingPx,
                            lineHeightMultiplier = state.settings.lineHeightMultiplier,
                            paragraphSpacingPx = paraGapPx,
                            tightSpacing = state.settings.tightSpacing
                        )
                    }

                    LaunchedEffect(verticalPages.size, chapter.index, pendingTempBookmarkPage) {
                        currentPageStep = 1
                        totalPagesInChapter = verticalPages.size.coerceAtLeast(1)
                        val pending = pendingTempBookmarkPage
                        if (pending != null) {
                            currentPageInChapter = pending.coerceIn(0, (verticalPages.size - 1).coerceAtLeast(0))
                            pendingTempBookmarkPage = null
                        } else if (landOnLastPageNextChapter) {
                            currentPageInChapter = (verticalPages.size - 1).coerceAtLeast(0)
                            landOnLastPageNextChapter = false
                        } else if (currentPageInChapter >= verticalPages.size) {
                            currentPageInChapter = (verticalPages.size - 1).coerceAtLeast(0)
                        }
                    }

                    val safeVIdx = currentPageInChapter.coerceIn(0, (verticalPages.size - 1).coerceAtLeast(0))
                    val activeVPage = verticalPages[safeVIdx]

                    LaunchedEffect(safeVIdx, chapter.index) {
                        viewModel.onParagraphVisible(activeVPage.originalParagraphIndex)
                    }

                    var lastVTapAt by remember { mutableLongStateOf(0L) }
                    fun goNextVerticalPage() {
                        if (safeVIdx + 1 < verticalPages.size) {
                            currentPageInChapter = safeVIdx + 1
                        } else {
                            landOnLastPageNextChapter = false
                            viewModel.nextChapter()
                        }
                    }
                    fun goPrevVerticalPage() {
                        if (safeVIdx > 0) {
                            currentPageInChapter = safeVIdx - 1
                        } else if (state.currentChapterIndex > 0) {
                            landOnLastPageNextChapter = true
                            viewModel.previousChapter()
                        }
                    }

                    val vSwipeThresholdPx = with(density) { 56.dp.toPx() }
                    var vSwipeOffsetX by remember { mutableFloatStateOf(0f) }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(safeVIdx, verticalPages.size, vSwipeThresholdPx) {
                                var accumX = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { accumX = 0f },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        accumX += dragAmount
                                        vSwipeOffsetX = (accumX * 0.35f).coerceIn(-vSwipeThresholdPx * 1.2f, vSwipeThresholdPx * 1.2f)
                                    },
                                    onDragEnd = {
                                        if (kotlin.math.abs(accumX) >= vSwipeThresholdPx) {
                                            // Traditional vertical reading flows right-to-left: pull left edge inward (accumX > 0) = next page
                                            if (accumX > 0f) goNextVerticalPage() else goPrevVerticalPage()
                                        }
                                        accumX = 0f
                                        vSwipeOffsetX = 0f
                                    },
                                    onDragCancel = {
                                        accumX = 0f
                                        vSwipeOffsetX = 0f
                                    }
                                )
                            }
                            .pointerInput(safeVIdx, verticalPages.size, screenWidthPx) {
                                detectTapGestures(
                                    onTap = { offset ->
                                        val now = SystemClock.elapsedRealtime()
                                        if (now - lastVTapAt < 45L) return@detectTapGestures
                                        lastVTapAt = now
                                        val ratio = if (screenWidthPx > 0f) offset.x / screenWidthPx else 0.5f
                                        // Traditional vertical book flows right-to-left: left tap = next, right tap = prev
                                        when {
                                            ratio < 0.28f -> goNextVerticalPage()
                                            ratio > 0.72f -> goPrevVerticalPage()
                                            else -> showHud = !showHud
                                        }
                                    }
                                )
                            }
                            .graphicsLayer { translationX = vSwipeOffsetX }
                            .padding(
                                start = effLeftDp,
                                end = effRightDp,
                                top = effTopDp,
                                bottom = effBottomDp
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (activeVPage.imageSpecs.isNotEmpty()) {
                            EpubImageBlock(
                                specs = activeVPage.imageSpecs,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            VerticalTextPageCanvas(
                                page = activeVPage,
                                settings = state.settings,
                                inkColor = surfaceColors.ink,
                                isDarkSurface = surfaceColors.isDark,
                                fontSizePx = fontSizePx,
                                letterSpacingPx = letterSpacingPx,
                                modifier = Modifier.fillMaxSize(),
                                effectiveCustomFontPath = effectiveCustomFontPath
                            )
                        }
                    }
                }
            } else if (state.settings.readingMode == ReadingMode.SCROLL) {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val rawLeftDp = state.settings.marginLeftDp.dp + safeLeftInset
                    val rawRightDp = state.settings.marginRightDp.dp + safeRightInset
                    val maxTotalHPad = (maxWidth - 80.dp).coerceAtLeast(0.dp)
                    val totalHPad = rawLeftDp + rawRightDp
                    val hScale = if (totalHPad > maxTotalHPad && totalHPad.value > 0f) {
                        maxTotalHPad.value / totalHPad.value
                    } else 1f
                    val effScrollLeftDp = rawLeftDp * hScale
                    val effScrollRightDp = rawRightDp * hScale
                    val hasNextChapter = state.currentChapterIndex + 1 < state.chapters.size
                    val hasPrevChapter = state.currentChapterIndex > 0
                    val edgeTriggerPx = with(LocalDensity.current) { 56.dp.toPx() }
                    var pullUpNextPx by remember(chapter.index) { mutableFloatStateOf(0f) }
                    var pullDownPrevPx by remember(chapter.index) { mutableFloatStateOf(0f) }

                    // Reset scroll position when navigating to another chapter or jumping to a mark in Scroll Mode
                    LaunchedEffect(chapter.index, pendingReadingLineJump, pendingTempBookmarkScrollPara) {
                        val lineJump = pendingReadingLineJump
                        val tempJump = pendingTempBookmarkScrollPara
                        when {
                            lineJump != null && lineJump.first == chapter.index -> {
                                listState.scrollToItem(lineJump.second.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)))
                                pendingReadingLineJump = null
                            }
                            tempJump != null && tempJump.first == chapter.index -> {
                                listState.scrollToItem(tempJump.second.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)))
                                pendingTempBookmarkScrollPara = null
                            }
                            else -> {
                                listState.scrollToItem(state.currentParagraphIndex.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0)))
                            }
                        }
                    }

                // Observe raw touch drag at PointerEventPass.Initial so Android's Stretch OverscrollEffect
                // never swallows edge pulls at the bottom/top of the LazyColumn.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(chapter.index, hasNextChapter, hasPrevChapter, edgeTriggerPx) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var lastY = down.position.y
                                var lastFirstItem = listState.firstVisibleItemIndex
                                var lastFirstOffset = listState.firstVisibleItemScrollOffset
                                var upAccum = 0f
                                var downAccum = 0f
                                do {
                                    val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                                    if (change != null && change.pressed) {
                                        val curY = change.position.y
                                        val dy = curY - lastY
                                        lastY = curY

                                        val curItem = listState.firstVisibleItemIndex
                                        val curOff = listState.firstVisibleItemScrollOffset
                                        val actuallyScrolled = (curItem != lastFirstItem || curOff != lastFirstOffset)
                                        lastFirstItem = curItem
                                        lastFirstOffset = curOff

                                        if (actuallyScrolled) {
                                            upAccum = 0f
                                            downAccum = 0f
                                        } else {
                                            if (dy < 0f && !listState.canScrollForward && hasNextChapter) {
                                                upAccum = (upAccum + (-dy)).coerceAtMost(edgeTriggerPx * 2f)
                                                downAccum = 0f
                                            } else if (dy > 0f && upAccum > 0f) {
                                                upAccum = (upAccum - dy).coerceAtLeast(0f)
                                            } else if (dy > 0f && !listState.canScrollBackward && hasPrevChapter) {
                                                downAccum = (downAccum + dy).coerceAtMost(edgeTriggerPx * 2f)
                                                upAccum = 0f
                                            } else if (dy < 0f && downAccum > 0f) {
                                                downAccum = (downAccum + dy).coerceAtLeast(0f)
                                            }
                                        }
                                        pullUpNextPx = upAccum
                                        pullDownPrevPx = downAccum
                                    }
                                } while (event.changes.any { it.pressed })

                                if (upAccum >= edgeTriggerPx && hasNextChapter) {
                                    viewModel.nextChapter()
                                } else if (downAccum >= edgeTriggerPx && hasPrevChapter) {
                                    viewModel.previousChapter()
                                }
                                pullUpNextPx = 0f
                                pullDownPrevPx = 0f
                            }
                        }
                ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { showHud = !showHud },
                    contentPadding = PaddingValues(
                        start = effScrollLeftDp,
                        end = effScrollRightDp,
                        top = (state.settings.marginTopDp + 24f).dp,
                        bottom = (state.settings.marginBottomDp + 36f).dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(effectiveParagraphSpacingDp.dp)
                ) {
                    val firstScrollPara = paragraphs.firstOrNull()?.trim().orEmpty()
                    val isScrollImageFirst = firstScrollPara.startsWith(EpubParser.IMAGE_TOKEN_PREFIX) && firstScrollPara.endsWith(EpubParser.IMAGE_TOKEN_SUFFIX)
                    val scrollBodyHasTitle = chapter.title.isNotBlank() && firstScrollPara.startsWith(chapter.title, ignoreCase = true)
                    if (!isScrollImageFirst && !scrollBodyHasTitle && !chapter.title.startsWith("섹션 ")) {
                        item(key = "chapter_header") {
                            Column(modifier = Modifier.padding(bottom = 16.dp)) {
                                Text(
                                    text = chapter.title,
                                    color = surfaceColors.ink,
                                    fontFamily = fontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = (state.settings.fontSizeSp + 5f).sp,
                                    lineHeight = ((state.settings.fontSizeSp + 5f) * 1.3f).sp
                                )
                            }
                        }
                    }

                    itemsIndexed(paragraphs, key = { idx, _ -> "${chapter.index}_$idx" }) { idx, paragraph ->
                        val imageSpecs = EpubParser.parseImageToken(paragraph)
                        if (imageSpecs.isNotEmpty()) {
                            EpubImageBlock(
                                specs = imageSpecs,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                            )
                            return@itemsIndexed
                        }

                        val paraAnns = chapterAnnotations.filter {
                            it.paragraphIndex == idx &&
                                it.type != AnnotationType.BOOKMARK &&
                                it.type != AnnotationType.POST_IT &&
                                it.type != AnnotationType.READING_LINE
                        }
                        val paraReadingLineOffset = readingLineAnn
                            ?.takeIf { it.chapterIndex == chapter.index && it.paragraphIndex == idx }
                            ?.note?.toIntOrNull()
                        val noteAnn = paraAnns.firstOrNull { it.note.isNotBlank() }
                        val isTtsActive = state.ttsState.isSpeaking && state.ttsState.currentParagraphIndex == idx
                        val focusAlpha = if (state.settings.focusMode) {
                            if (idx == state.currentParagraphIndex || isTtsActive) 1f else 0.34f
                        } else 1f

                        val bgColor = if (isTtsActive) surfaceColors.chromeSurface else Color.Transparent
                        val activeScrollRange = selectionScrollRange
                        val isScrollWindowActive = selectionSliceKey?.startsWith("scroll_window_${chapter.index}_") == true &&
                            activeScrollRange != null
                        if (isScrollWindowActive && idx in (activeScrollRange!!.first + 1)..activeScrollRange.last) {
                            Spacer(modifier = Modifier.height(0.dp))
                            return@itemsIndexed
                        }
                        val isSelectingThis = isScrollWindowActive && idx == activeScrollRange!!.first

                        val formatted = remember(paragraph, state.settings.bionicReading, state.settings.breakByCharacter, state.activeHighlightQuery, paraAnns, surfaceColors.isDark) {
                            TextFormatter.formatParagraph(
                                text = paragraph,
                                bionicReading = state.settings.bionicReading,
                                highlightQuery = state.activeHighlightQuery,
                                annotations = paraAnns,
                                isDarkSurface = surfaceColors.isDark,
                                breakByCharacter = state.settings.breakByCharacter
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(focusAlpha)
                                .clip(RoundedCornerShape(6.dp))
                                .background(bgColor)
                                .padding(
                                    horizontal = if (bgColor != Color.Transparent) 8.dp else 0.dp,
                                    vertical = if (bgColor != Color.Transparent) 6.dp else 0.dp
                                )
                        ) {
                            if (isSelectingThis) {
                                BasicTextField(
                                    value = selectionTfv,
                                    onValueChange = { nv ->
                                        selectionTfv = nv.copy(text = selectionRawText)
                                    },
                                    readOnly = true,
                                    textStyle = TextStyle(
                                        color = surfaceColors.ink,
                                        fontFamily = fontFamily,
                                        fontSize = state.settings.fontSizeSp.sp,
                                        letterSpacing = letterSpacingSp,
                                        lineHeight = (state.settings.fontSizeSp * state.settings.lineHeightMultiplier).sp,
                                        textAlign = textAlign
                                    ),
                                    cursorBrush = SolidColor(surfaceColors.ink),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            } else if (!state.settings.textAntiAlias) {
                                AliasedParagraphText(
                                    text = paragraph,
                                    settings = state.settings,
                                    inkColor = surfaceColors.ink,
                                    isDarkSurface = surfaceColors.isDark,
                                    effectiveCustomFontPath = effectiveCustomFontPath,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pointerInput(paragraph) {
                                            detectTapGestures(
                                                onTap = {
                                                    if (selectionSliceKey != null) clearInlineSelection()
                                                    else showHud = !showHud
                                                }
                                            )
                                        }
                                )
                            } else {
                                var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
                                Text(
                                    text = formatted,
                                    color = surfaceColors.ink,
                                    style = TextStyle(
                                        fontFamily = fontFamily,
                                        fontSize = state.settings.fontSizeSp.sp,
                                        fontWeight = effectiveFontWeight,
                                        fontStyle = effectiveFontStyle,
                                        fontSynthesis = FontSynthesis.All,
                                        textDecoration = effectiveTextDecoration,
                                        shadow = effectiveShadow,
                                        letterSpacing = letterSpacingSp,
                                        lineHeight = effectiveLineHeightSp,
                                        textAlign = textAlign,
                                        lineBreak = effectiveLineBreak
                                    ),
                                    onTextLayout = { layoutResult = it },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .drawColoredUnderlines(
                                            text = paragraph,
                                            annotations = paraAnns,
                                            layoutResult = layoutResult,
                                            isDarkSurface = surfaceColors.isDark
                                        )
                                        .drawReadingLineMarker(
                                            rawText = paragraph,
                                            fullParagraph = paragraph,
                                            sliceStartOffset = 0,
                                            readingLineCharOffset = paraReadingLineOffset,
                                            mode = state.settings.readingLineMode,
                                            layoutResult = layoutResult,
                                            isDarkSurface = surfaceColors.isDark
                                        )
                                        .pointerInput(paragraph, formatted, paraAnns, readingLineMarkMode, paraReadingLineOffset, state.settings.readingLineMode) {
                                            detectTapGestures(
                                                onTap = { pos ->
                                                    if (readingLineMarkMode) {
                                                        val rawLayoutOffset = layoutResult?.getOffsetForPosition(pos) ?: 0
                                                        val offset = formattedOffsetToRawOffset(formatted.text, rawLayoutOffset)
                                                            .coerceIn(0, paragraph.length)
                                                        val isSameTarget = if (paraReadingLineOffset != null) {
                                                            if (state.settings.readingLineMode == 1) {
                                                                true
                                                            } else {
                                                                val existingRange = findSentenceRange(paragraph, paraReadingLineOffset)
                                                                offset in existingRange
                                                            }
                                                        } else false
                                                        if (isSameTarget) {
                                                            viewModel.clearReadingLine()
                                                            Toast.makeText(context, "줄 표식을 해제했습니다", Toast.LENGTH_SHORT).show()
                                                        } else {
                                                            val sentRange = findSentenceRange(paragraph, offset)
                                                            val snippet = if (state.settings.readingLineMode == 0 && !sentRange.isEmpty()) {
                                                                paragraph.substring(sentRange.first, (sentRange.last + 1).coerceAtMost(paragraph.length)).take(40)
                                                            } else {
                                                                paragraph.take(40)
                                                            }
                                                            viewModel.setReadingLine(chapter.index, idx, offset, snippet)
                                                            Toast.makeText(context, "여기까지 읽음 표시를 저장했습니다", Toast.LENGTH_SHORT).show()
                                                        }
                                                        readingLineMarkMode = false
                                                        return@detectTapGestures
                                                    }
                                                    if (selectionSliceKey != null) {
                                                        clearInlineSelection()
                                                        return@detectTapGestures
                                                    }
                                                    val offset = layoutResult?.getOffsetForPosition(pos) ?: -1
                                                    val hit = if (offset >= 0) findClickedAnnotation(paragraph, offset, paraAnns) else null
                                                    if (hit != null) {
                                                        editingBlockAnnotation = hit
                                                    } else {
                                                        showHud = !showHud
                                                    }
                                                },
                                                onLongPress = { pos ->
                                                    val offset = layoutResult?.getOffsetForPosition(pos) ?: 0
                                                    // Build contiguous multi-paragraph selection window around long-pressed paragraph
                                                    var startP = idx
                                                    while (startP > 0 && idx - startP < 3 && EpubParser.parseImageToken(paragraphs[startP - 1]).isEmpty()) {
                                                        startP--
                                                    }
                                                    var endP = idx
                                                    while (endP < paragraphs.lastIndex && endP - idx < 5 && EpubParser.parseImageToken(paragraphs[endP + 1]).isEmpty()) {
                                                        endP++
                                                    }
                                                    val windowItems = (startP..endP).map { p -> p to paragraphs[p] }
                                                    startMultiParagraphSelection(
                                                        sliceKey = "scroll_window_${chapter.index}_${startP}_$endP",
                                                        items = windowItems,
                                                        targetItemIndex = idx - startP,
                                                        charOffsetInTarget = offset,
                                                        scrollRange = startP..endP
                                                    )
                                                }
                                            )
                                        }
                                )
                            }
                            if (noteAnn != null) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "Note: ${noteAnn.note}",
                                    color = surfaceColors.mutedInk,
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.clickable { editingBlockAnnotation = noteAnn }
                                )
                            }
                        }
                    }

                    // Clean end-of-chapter bottom spacer (next chapter triggered by pulling up at the bottom)
                    item(key = "chapter_footer") {
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }

                // Live pull-up / pull-down chapter transition pill indicator
                if (pullUpNextPx > 12f && hasNextChapter) {
                    val ready = pullUpNextPx >= edgeTriggerPx
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (ready) Color(0xFFD97706) else surfaceColors.chromeSurface.copy(alpha = 0.95f))
                            .border(1.dp, if (ready) Color(0xFFD97706) else surfaceColors.chromeBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (ready) tr("놓으면 다음 장으로 이동 ↑", "Release for Next Chapter ↑")
                            else tr("위로 더 당겨서 다음 장 ↑", "Keep pulling for Next Chapter ↑"),
                            color = if (ready) Color.White else surfaceColors.ink,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                } else if (pullDownPrevPx > 12f && hasPrevChapter) {
                    val ready = pullDownPrevPx >= edgeTriggerPx
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 36.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (ready) Color(0xFFD97706) else surfaceColors.chromeSurface.copy(alpha = 0.95f))
                            .border(1.dp, if (ready) Color(0xFFD97706) else surfaceColors.chromeBorder, RoundedCornerShape(999.dp))
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (ready) tr("놓으면 이전 장으로 이동 ↓", "Release for Previous Chapter ↓")
                            else tr("아래로 더 당겨서 이전 장 ↓", "Keep pulling for Previous Chapter ↓"),
                            color = if (ready) Color.White else surfaceColors.ink,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
                }
                }
            } else {
                // Paged Mode: TRUE pixel-accurate screen-height pagination (fills each full screen naturally)
                val textMeasurer = rememberTextMeasurer()
                val density = LocalDensity.current

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val screenWidthPx = with(density) { maxWidth.toPx() }
                    val rawLeftPadDp = state.settings.marginLeftDp.dp + safeLeftInset
                    val rawRightPadDp = state.settings.marginRightDp.dp + safeRightInset
                    val maxTotalHPad = (maxWidth - 80.dp).coerceAtLeast(0.dp)
                    val totalHPad = rawLeftPadDp + rawRightPadDp
                    val hScale = if (totalHPad > maxTotalHPad && totalHPad.value > 0f) {
                        maxTotalHPad.value / totalHPad.value
                    } else 1f
                    val leftPadDp = rawLeftPadDp * hScale
                    val rightPadDp = rawRightPadDp * hScale
                    val topPadDp = (state.settings.marginTopDp + 16f).dp
                    val bottomPadDp = (state.settings.marginBottomDp + 24f).dp

                    val availWidthPx = with(density) { (maxWidth - leftPadDp - rightPadDp).toPx().toInt() }.coerceAtLeast(100)
                    val availHeightPx = with(density) { (maxHeight - topPadDp - bottomPadDp).toPx().toInt() }.coerceAtLeast(160)
                    val paraGapPx = with(density) { effectiveParagraphSpacingDp.dp.toPx().toInt() }
                    val titleGapPx = with(density) { 18.dp.toPx().toInt() }

                    // Horizontal multi-column (spread) count: 0 = Auto (2 in landscape, 1 in portrait), 1..3 = fixed
                    val effectiveColumns = remember(state.settings.epubColumnsPerScreen, maxWidth, maxHeight) {
                        if (state.settings.epubColumnsPerScreen == 0) {
                            if (maxWidth > maxHeight) 2 else 1
                        } else {
                            state.settings.epubColumnsPerScreen.coerceIn(1, 3)
                        }
                    }
                    LaunchedEffect(effectiveColumns) {
                        currentPageStep = effectiveColumns
                    }
                    val columnGapDp = if (effectiveColumns > 1) 24.dp else 0.dp
                    val columnGapPx = with(density) { columnGapDp.toPx().toInt() }
                    val columnWidthPx = ((availWidthPx - columnGapPx * (effectiveColumns - 1)) / effectiveColumns)
                        .coerceAtLeast(80)
                    val columnWidthDp = with(density) { columnWidthPx.toDp() }
                    val centerEachColumn = effectiveColumns > 1 && state.settings.epubCenterEachColumn

                    val bodyStyle = remember(
                        fontFamily,
                        state.settings.fontSizeSp,
                        letterSpacingSp,
                        effectiveLineHeightSp,
                        textAlign,
                        effectiveFontWeight,
                        effectiveFontStyle,
                        effectiveTextDecoration,
                        effectiveShadow,
                        effectiveLineBreak
                    ) {
                        TextStyle(
                            fontFamily = fontFamily,
                            fontSize = state.settings.fontSizeSp.sp,
                            fontWeight = effectiveFontWeight,
                            fontStyle = effectiveFontStyle,
                            fontSynthesis = FontSynthesis.All,
                            textDecoration = effectiveTextDecoration,
                            shadow = effectiveShadow,
                            letterSpacing = letterSpacingSp,
                            lineHeight = effectiveLineHeightSp,
                            textAlign = textAlign,
                            lineBreak = effectiveLineBreak
                        )
                    }
                    val titleStyle = remember(fontFamily, state.settings.fontSizeSp) {
                        TextStyle(
                            fontFamily = fontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = (state.settings.fontSizeSp + 4f).sp,
                            lineHeight = ((state.settings.fontSizeSp + 4f) * 1.3f).sp
                        )
                    }

                    val measuredPages = remember(
                        chapter.index,
                        paragraphs,
                        columnWidthPx,
                        availHeightPx,
                        bodyStyle,
                        titleStyle,
                        paraGapPx,
                        state.settings.splitLongParagraphsInPaged,
                        state.settings.breakByCharacter
                    ) {
                        PagePaginator.paginate(
                            chapterTitle = chapter.title,
                            paragraphs = paragraphs,
                            textMeasurer = textMeasurer,
                            bodyStyle = bodyStyle,
                            titleStyle = titleStyle,
                            viewportWidthPx = columnWidthPx,
                            viewportHeightPx = availHeightPx,
                            paragraphSpacingPx = paraGapPx,
                            titleBottomSpacingPx = titleGapPx,
                            splitParagraphAcrossPages = state.settings.splitLongParagraphsInPaged,
                            density = density.density,
                            breakByCharacter = state.settings.breakByCharacter
                        )
                    }

                    LaunchedEffect(measuredPages.size, chapter.index, effectiveColumns, pendingTempBookmarkPage, pendingReadingLineJump) {
                        totalPagesInChapter = measuredPages.size.coerceAtLeast(1)
                        val pending = pendingTempBookmarkPage
                        val lineJump = pendingReadingLineJump
                        if (pending != null) {
                            currentPageInChapter = pending.coerceIn(0, (measuredPages.size - 1).coerceAtLeast(0))
                            pendingTempBookmarkPage = null
                        } else if (lineJump != null && lineJump.first == chapter.index) {
                            val targetPara = lineJump.second
                            val targetOff = readingLineAnn?.note?.toIntOrNull() ?: 0
                            val matchedIdx = measuredPages.indexOfFirst { page ->
                                page.slices.any { s ->
                                    s.originalParagraphIndex == targetPara &&
                                        targetOff in s.startCharOffset..(s.startCharOffset + s.text.length)
                                }
                            }.takeIf { it >= 0 }
                                ?: measuredPages.indexOfFirst { page ->
                                    page.slices.any { it.originalParagraphIndex == targetPara }
                                }.coerceAtLeast(0)
                            currentPageInChapter = matchedIdx.coerceIn(0, (measuredPages.size - 1).coerceAtLeast(0))
                            pendingReadingLineJump = null
                        } else if (landOnLastPageNextChapter) {
                            val lastIdx = (measuredPages.size - 1).coerceAtLeast(0)
                            currentPageInChapter = if (chapter.index == 0 && effectiveColumns > 1 && lastIdx > 0) {
                                1 + ((lastIdx - 1) / effectiveColumns) * effectiveColumns
                            } else {
                                (lastIdx / effectiveColumns) * effectiveColumns
                            }
                            landOnLastPageNextChapter = false
                        } else if (currentPageInChapter >= measuredPages.size) {
                            val lastIdx = (measuredPages.size - 1).coerceAtLeast(0)
                            currentPageInChapter = (lastIdx / effectiveColumns) * effectiveColumns
                        }
                    }

                    val safePageIdx = currentPageInChapter.coerceIn(0, (measuredPages.size - 1).coerceAtLeast(0))
                    // First page of the book (cover) always displays alone as 1 page even in multi-column spread mode
                    val isCoverSinglePage = effectiveColumns > 1 && chapter.index == 0 && safePageIdx == 0
                    val spreadStart = when {
                        isCoverSinglePage -> 0
                        effectiveColumns > 1 && chapter.index == 0 && safePageIdx > 0 ->
                            1 + ((safePageIdx - 1) / effectiveColumns) * effectiveColumns
                        else -> (safePageIdx / effectiveColumns) * effectiveColumns
                    }
                    val activeColumnCount = if (isCoverSinglePage) 1 else effectiveColumns
                    val slotPages = (0 until activeColumnCount).map { offset ->
                        measuredPages.getOrNull(spreadStart + offset)
                    }
                    val displaySlots = if (isRtl && activeColumnCount > 1) slotPages.reversed() else slotPages
                    val primaryPage = measuredPages[spreadStart]

                    LaunchedEffect(spreadStart, chapter.index) {
                        primaryPage.slices.firstOrNull()?.let { firstSlice ->
                            viewModel.onParagraphVisible(firstSlice.originalParagraphIndex)
                        }
                    }

                    var lastZoneTapAt by remember { mutableLongStateOf(0L) }

                    fun goPrevPage() {
                        if (effectiveColumns > 1 && chapter.index == 0 && spreadStart == 1) {
                            currentPageInChapter = 0
                        } else if (spreadStart > 0) {
                            currentPageInChapter = (spreadStart - effectiveColumns).coerceAtLeast(0)
                        } else if (state.currentChapterIndex > 0) {
                            landOnLastPageNextChapter = true
                            viewModel.previousChapter()
                        }
                    }

                    fun goNextPage() {
                        val step = if (isCoverSinglePage) 1 else effectiveColumns
                        if (spreadStart + step < measuredPages.size) {
                            currentPageInChapter = spreadStart + step
                        } else {
                            landOnLastPageNextChapter = false
                            viewModel.nextChapter()
                        }
                    }

                    fun handleZoneTap(tapRootX: Float) {
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastZoneTapAt < 45L) return
                        lastZoneTapAt = now

                        val ratio = if (screenWidthPx > 0f) tapRootX / screenWidthPx else 0.5f
                        when {
                            ratio < 0.28f -> if (isRtl) goNextPage() else goPrevPage()
                            ratio > 0.72f -> if (isRtl) goPrevPage() else goNextPage()
                            else -> showHud = !showHud
                        }
                    }

                    val pagedSwipeThresholdPx = with(density) { 56.dp.toPx() }
                    var pagedSwipeOffsetX by remember { mutableFloatStateOf(0f) }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(spreadStart, effectiveColumns, measuredPages.size, isRtl, pagedSwipeThresholdPx) {
                                var accumX = 0f
                                detectHorizontalDragGestures(
                                    onDragStart = { accumX = 0f },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        accumX += dragAmount
                                        pagedSwipeOffsetX = (accumX * 0.35f).coerceIn(-pagedSwipeThresholdPx * 1.2f, pagedSwipeThresholdPx * 1.2f)
                                    },
                                    onDragEnd = {
                                        if (kotlin.math.abs(accumX) >= pagedSwipeThresholdPx) {
                                            // Pull right edge inward (accumX < 0) = next page (LTR); pull left edge inward (accumX > 0) = prev page (LTR)
                                            if (accumX < 0f) {
                                                if (isRtl) goPrevPage() else goNextPage()
                                            } else {
                                                if (isRtl) goNextPage() else goPrevPage()
                                            }
                                        }
                                        accumX = 0f
                                        pagedSwipeOffsetX = 0f
                                    },
                                    onDragCancel = {
                                        accumX = 0f
                                        pagedSwipeOffsetX = 0f
                                    }
                                )
                            }
                            .pointerInput(spreadStart, effectiveColumns, measuredPages.size, screenWidthPx, isRtl) {
                                detectTapGestures(
                                    onTap = { offset -> handleZoneTap(offset.x) }
                                )
                            }
                            .graphicsLayer { translationX = pagedSwipeOffsetX }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = leftPadDp,
                                    end = rightPadDp,
                                    top = topPadDp,
                                    bottom = bottomPadDp
                                )
                        ) {
                            displaySlots.forEachIndexed { slotIdx, slotPage ->
                                if (slotIdx > 0) {
                                    Box(
                                        modifier = Modifier
                                            .width(columnGapDp)
                                            .fillMaxHeight(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(1.dp)
                                                .fillMaxHeight()
                                                .background(surfaceColors.chromeBorder.copy(alpha = 0.45f))
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                Column(
                                    modifier = (if (centerEachColumn) Modifier.width(columnWidthDp) else Modifier.fillMaxWidth())
                                        .fillMaxHeight(),
                                    verticalArrangement = Arrangement.spacedBy(effectiveParagraphSpacingDp.dp)
                                ) {
                                    if (slotPage == null) return@Column
                                    if (slotPage.showChapterTitle) {
                                        Text(
                                            text = chapter.title,
                                            color = surfaceColors.ink,
                                            style = titleStyle,
                                            modifier = Modifier.padding(bottom = 4.dp)
                                        )
                                    }
                                    val pagedPageKey = "paged_page_${chapter.index}_${slotPage.pageIndex}"
                                    val isSelectingThisPage = selectionSliceKey == pagedPageKey
                                    if (isSelectingThisPage) {
                                        BasicTextField(
                                            value = selectionTfv,
                                            onValueChange = { nv ->
                                                selectionTfv = nv.copy(text = selectionRawText)
                                            },
                                            readOnly = true,
                                            textStyle = bodyStyle.copy(color = surfaceColors.ink),
                                            cursorBrush = SolidColor(surfaceColors.ink),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else {
                                        slotPage.slices.forEachIndexed { sliceIdx, slice ->
                                            if (slice.imageSpecs.isNotEmpty()) {
                                                EpubImageBlock(
                                                    specs = slice.imageSpecs,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .weight(1f, fill = false)
                                                        .padding(vertical = 4.dp)
                                                )
                                                return@forEachIndexed
                                            }

                                            val paraAnns = chapterAnnotations.filter {
                                                it.paragraphIndex == slice.originalParagraphIndex &&
                                                    it.type != AnnotationType.BOOKMARK &&
                                                    it.type != AnnotationType.POST_IT &&
                                                    it.type != AnnotationType.READING_LINE
                                            }
                                            val fullParagraphForSlice = paragraphs.getOrNull(slice.originalParagraphIndex) ?: slice.text
                                            val paraReadingLineAbsOffset = readingLineAnn
                                                ?.takeIf {
                                                    it.chapterIndex == chapter.index &&
                                                        it.paragraphIndex == slice.originalParagraphIndex
                                                }
                                                ?.note?.toIntOrNull()

                                            val formatted = remember(
                                                slice.text,
                                                state.settings.bionicReading,
                                                state.settings.breakByCharacter,
                                                state.activeHighlightQuery,
                                                paraAnns,
                                                surfaceColors.isDark
                                            ) {
                                                TextFormatter.formatParagraph(
                                                    text = slice.text,
                                                    bionicReading = state.settings.bionicReading,
                                                    highlightQuery = state.activeHighlightQuery,
                                                    annotations = paraAnns,
                                                    isDarkSurface = surfaceColors.isDark,
                                                    breakByCharacter = state.settings.breakByCharacter
                                                )
                                            }

                                            var itemRootX by remember { mutableStateOf(0f) }
                                            if (!state.settings.textAntiAlias) {
                                                AliasedParagraphText(
                                                    text = slice.text,
                                                    settings = state.settings,
                                                    inkColor = surfaceColors.ink,
                                                    isDarkSurface = surfaceColors.isDark,
                                                    effectiveCustomFontPath = effectiveCustomFontPath,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .onGloballyPositioned { coords -> itemRootX = coords.positionInRoot().x }
                                                        .pointerInput(slice, slotPage, spreadStart, effectiveColumns, measuredPages.size, screenWidthPx, isRtl) {
                                                            detectTapGestures(
                                                                onTap = { localOffset ->
                                                                    if (selectionSliceKey != null) {
                                                                        clearInlineSelection()
                                                                    } else {
                                                                        handleZoneTap(itemRootX + localOffset.x)
                                                                    }
                                                                }
                                                            )
                                                        }
                                                )
                                            } else {
                                            var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
                                            Text(
                                                text = formatted,
                                                color = surfaceColors.ink,
                                                style = bodyStyle,
                                                onTextLayout = { layoutResult = it },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .drawColoredUnderlines(
                                                        text = slice.text,
                                                        annotations = paraAnns,
                                                        layoutResult = layoutResult,
                                                        isDarkSurface = surfaceColors.isDark
                                                    )
                                                    .drawReadingLineMarker(
                                                        rawText = slice.text,
                                                        fullParagraph = fullParagraphForSlice,
                                                        sliceStartOffset = slice.startCharOffset,
                                                        readingLineCharOffset = paraReadingLineAbsOffset,
                                                        mode = state.settings.readingLineMode,
                                                        layoutResult = layoutResult,
                                                        isDarkSurface = surfaceColors.isDark
                                                    )
                                                    .onGloballyPositioned { coords -> itemRootX = coords.positionInRoot().x }
                                                    .pointerInput(
                                                        slice,
                                                        formatted,
                                                        slotPage,
                                                        paraAnns,
                                                        spreadStart,
                                                        effectiveColumns,
                                                        measuredPages.size,
                                                        screenWidthPx,
                                                        isRtl,
                                                        readingLineMarkMode,
                                                        paraReadingLineAbsOffset,
                                                        state.settings.readingLineMode
                                                    ) {
                                                        detectTapGestures(
                                                            onTap = { localOffset ->
                                                                if (readingLineMarkMode) {
                                                                    val rawLayoutOff = layoutResult?.getOffsetForPosition(localOffset) ?: 0
                                                                    val localChar = formattedOffsetToRawOffset(formatted.text, rawLayoutOff)
                                                                        .coerceIn(0, slice.text.length)
                                                                    val absOffset = (slice.startCharOffset + localChar)
                                                                        .coerceIn(0, fullParagraphForSlice.length)
                                                                    val isSameTarget = if (paraReadingLineAbsOffset != null) {
                                                                        if (state.settings.readingLineMode == 1) {
                                                                            true
                                                                        } else {
                                                                            val existingRange = findSentenceRange(fullParagraphForSlice, paraReadingLineAbsOffset)
                                                                            absOffset in existingRange
                                                                        }
                                                                    } else false
                                                                    if (isSameTarget) {
                                                                        viewModel.clearReadingLine()
                                                                        Toast.makeText(context, "줄 표식을 해제했습니다", Toast.LENGTH_SHORT).show()
                                                                    } else {
                                                                        val sentRange = findSentenceRange(fullParagraphForSlice, absOffset)
                                                                        val snippet = if (state.settings.readingLineMode == 0 && !sentRange.isEmpty()) {
                                                                            fullParagraphForSlice.substring(
                                                                                sentRange.first,
                                                                                (sentRange.last + 1).coerceAtMost(fullParagraphForSlice.length)
                                                                            ).take(40)
                                                                        } else {
                                                                            fullParagraphForSlice.take(40)
                                                                        }
                                                                        viewModel.setReadingLine(
                                                                            chapterIndex = chapter.index,
                                                                            paragraphIndex = slice.originalParagraphIndex,
                                                                            charOffset = absOffset,
                                                                            excerpt = snippet
                                                                        )
                                                                        Toast.makeText(context, "여기까지 읽음 표시를 저장했습니다", Toast.LENGTH_SHORT).show()
                                                                    }
                                                                    readingLineMarkMode = false
                                                                    return@detectTapGestures
                                                                }
                                                                if (selectionSliceKey != null) {
                                                                    clearInlineSelection()
                                                                    return@detectTapGestures
                                                                }
                                                                val charIdx = layoutResult?.getOffsetForPosition(localOffset) ?: -1
                                                                val hit = if (charIdx >= 0) findClickedAnnotation(slice.text, charIdx, paraAnns) else null
                                                                if (hit != null) {
                                                                    editingBlockAnnotation = hit
                                                                } else {
                                                                    handleZoneTap(itemRootX + localOffset.x)
                                                                }
                                                            },
                                                            onLongPress = { localOffset ->
                                                                val charIdx = layoutResult?.getOffsetForPosition(localOffset) ?: 0
                                                                val textSlicesWithIdx = slotPage.slices
                                                                    .mapIndexedNotNull { sIdx, s ->
                                                                        if (s.imageSpecs.isEmpty()) sIdx to s else null
                                                                    }
                                                                val targetPos = textSlicesWithIdx.indexOfFirst { it.first == sliceIdx }
                                                                    .coerceAtLeast(0)
                                                                startMultiParagraphSelection(
                                                                    sliceKey = pagedPageKey,
                                                                    items = textSlicesWithIdx.map { it.second.originalParagraphIndex to it.second.text },
                                                                    targetItemIndex = targetPos,
                                                                    charOffsetInTarget = charIdx
                                                                )
                                                            }
                                                        )
                                                    }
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

            // Floating Post-it sticky note chips for current chapter
            if (chapterPostIts.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = if (showHud) 68.dp else 14.dp, end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    chapterPostIts.forEach { postIt ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(postIt.tone.hexLight).copy(alpha = 0.92f))
                                .border(1.dp, Color.Black.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
                                .clickable { viewingPostIt = postIt }
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.StickyNote2,
                                contentDescription = "Post-it",
                                tint = Color(0xFF18181B),
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = postIt.note.take(18),
                                color = Color(0xFF18181B),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Minimal always-on top status bar (Date/Time on left, Signal/Battery on right) & bottom telemetry
            if (!showHud) {
                ReaderMiniStatusBar(
                    textColor = surfaceColors.mutedInk,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = chapter.title,
                        color = surfaceColors.mutedInk,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = if (state.settings.verticalTextMode || state.settings.readingMode == ReadingMode.PAGED) {
                            val step = currentPageStep.coerceAtLeast(1)
                            val startNum = ((currentPageInChapter / step) * step) + 1
                            val endNum = (startNum + step - 1).coerceAtMost(totalPagesInChapter)
                            val pageLabel = if (step > 1 && endNum > startNum) "$startNum-$endNum" else "$startNum"
                            "$pageLabel/$totalPagesInChapter · ${(state.overallProgress * 100).toInt()}%"
                        } else {
                            "${(state.overallProgress * 100).toInt()}% · ${state.book?.estimatedMinutesLeft ?: 0}m left"
                        },
                        color = surfaceColors.mutedInk,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            // Floating Inline Cursor Selection Toolbar (밑줄 / 형광펜 / 색상 / 포스트잇 / 복사)
            if (selectionSliceKey != null && selectionRawText.isNotEmpty()) {
                val selStart = selectionTfv.selection.min.coerceIn(0, selectionRawText.length)
                val selEnd = selectionTfv.selection.max.coerceIn(selStart, selectionRawText.length)
                val selectedSubstring = if (selEnd > selStart) {
                    selectionRawText.substring(selStart, selEnd).trim()
                } else {
                    selectionRawText.trim()
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(surfaceColors.chromeSurface)
                        .border(1.dp, surfaceColors.chromeBorder, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "커서를 드래그해 블럭 선택 (${selectedSubstring.length}자)",
                            color = surfaceColors.mutedInk,
                            style = MaterialTheme.typography.labelSmall
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HighlightTone.entries.forEach { tone ->
                                val isSel = selectionTone == tone
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(Color(tone.underlineLight))
                                        .border(
                                            if (isSel) 2.dp else 1.dp,
                                            if (isSel) surfaceColors.ink else surfaceColors.chromeBorder,
                                            CircleShape
                                        )
                                        .clickable { selectionTone = tone }
                                )
                            }
                            IconButton(
                                onClick = { clearInlineSelection() },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(Icons.Outlined.Close, contentDescription = "Cancel", tint = surfaceColors.ink, modifier = Modifier.size(16.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        RebookChip(
                            label = "밑줄",
                            selected = true,
                            onClick = {
                                saveSelectedAnnotation(asUnderline = true)
                                clearInlineSelection()
                            }
                        )
                        RebookChip(
                            label = "형광펜",
                            onClick = {
                                saveSelectedAnnotation(asUnderline = false)
                                clearInlineSelection()
                            }
                        )
                        RebookChip(
                            label = "포스트잇",
                            onClick = {
                                clearInlineSelection()
                                showNewPostItDialog = true
                            }
                        )
                        RebookChip(
                            label = "복사",
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("Rebook excerpt", selectedSubstring))
                                Toast.makeText(context, "복사했습니다", Toast.LENGTH_SHORT).show()
                                clearInlineSelection()
                            }
                        )
                    }
                }
            }

            // Floating active pill for TTS or Auto-Scroll
            if (state.ttsState.isSpeaking || state.isAutoScrolling) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = if (showHud) 128.dp else 38.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(surfaceColors.chromeSurface)
                        .border(1.dp, surfaceColors.chromeBorder, RoundedCornerShape(999.dp))
                        .clickable {
                            if (state.ttsState.isSpeaking) showTtsSheet = true else viewModel.stopAutoScroll()
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Pause,
                        contentDescription = null,
                        tint = surfaceColors.ink,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = buildString {
                            if (state.ttsState.isSpeaking) {
                                append("TTS ${String.format("%.1fx", state.settings.ttsRate)}")
                                state.ttsState.sleepTimerMinutesRemaining?.let { append(" · ${it}m") }
                            } else {
                                append("Auto-Scroll ${String.format("%.1fx", state.settings.autoScrollSpeed)} · Tap to stop")
                            }
                        },
                        color = surfaceColors.ink,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            // Active Reading Line Marker placement banner
            if (readingLineMarkMode) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(surfaceColors.chromeSurface.copy(alpha = 0.96f))
                        .border(1.dp, Color(0xFFD97706), RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LinearScale,
                        contentDescription = null,
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = tr("표시할 줄을 탭하세요", "Tap any line to mark"),
                        color = surfaceColors.ink,
                        style = MaterialTheme.typography.labelMedium
                    )
                    if (readingLineAnn != null) {
                        Text(
                            text = tr("삭제", "Clear"),
                            color = Color(0xFFDC2626),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.clickable {
                                viewModel.clearReadingLine()
                                readingLineMarkMode = false
                                Toast.makeText(context, "줄 표식을 삭제했습니다", Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Cancel",
                        tint = surfaceColors.mutedInk,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable { readingLineMarkMode = false }
                    )
                }
            }

            // Top Rebook HUD (follows App Theme)
            AnimatedVisibility(
                visible = showHud,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(appColors.surface.copy(alpha = 0.96f))
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = {
                            viewModel.flushReadingSession()
                            onBack()
                        }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                tint = appColors.foreground
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = state.book?.title.orEmpty(),
                                color = appColors.foreground,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Ch ${state.currentChapterIndex + 1}/${state.chapters.size} · ${(state.overallProgress * 100).toInt()}%",
                                color = appColors.foregroundMuted,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        RebookBadge(
                            text = if (isRtl) tr("← 좌넘김", "← RTL") else tr("우넘김 →", "LTR →"),
                            textColor = appColors.foreground,
                            backgroundColor = appColors.surfaceMuted,
                            borderColor = appColors.borderSubtle,
                            modifier = Modifier
                                .padding(end = 2.dp)
                                .clickable(onClick = viewModel::toggleBookPageTurnDirection)
                        )
                        IconButton(onClick = { showNewPostItDialog = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.StickyNote2, contentDescription = "Post-it", tint = appColors.foreground, modifier = Modifier.size(20.dp))
                        }
                        IconButton(onClick = { showSearchDialog = true }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search", tint = appColors.foreground, modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = { showTempMarksSheet = true },
                            modifier = Modifier.size(36.dp)
                        ) {
                            val hasAnyTempMark = readingLineAnn != null || tempBookmarks.isNotEmpty() || readingLineMarkMode
                            Icon(
                                imageVector = Icons.Outlined.PushPin,
                                contentDescription = tr("줄 표식 · 임시 북마크", "Line mark & temp bookmarks"),
                                tint = if (hasAnyTempMark) Color(0xFFD97706) else appColors.foreground,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(onClick = viewModel::toggleBookmarkAtCurrent, modifier = Modifier.size(36.dp)) {
                            Icon(
                                imageVector = if (state.isCurrentParagraphBookmarked) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                                contentDescription = "Bookmark",
                                tint = appColors.foreground,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    RebookDivider()
                }
            }

            // Bottom Rebook HUD (follows App Theme)
            AnimatedVisibility(
                visible = showHud,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val hudSurfaceColors = remember(appColors) {
                    com.rebook.app.ui.theme.ReaderSurfaceColors(
                        background = appColors.canvas,
                        ink = appColors.foreground,
                        mutedInk = appColors.foregroundMuted,
                        chromeSurface = appColors.surface,
                        chromeBorder = appColors.borderSubtle,
                        isDark = appColors.isDark
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(appColors.surface.copy(alpha = 0.96f))
                        .navigationBarsPadding()
                ) {
                    RebookDivider()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        if (state.chapters.size > 1) {
                            HierarchicalChapterScrubber(
                                chapters = state.chapters,
                                currentChapterIndex = state.currentChapterIndex,
                                surfaceColors = hudSurfaceColors,
                                onSelectChapter = { idx -> viewModel.jumpTo(idx, 0) }
                            )
                        } else {
                            RebookProgressBar(
                                progress = state.overallProgress,
                                fillColor = appColors.accentPrimary,
                                trackColor = appColors.borderSubtle
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            HudActionButton(
                                icon = Icons.AutoMirrored.Outlined.FormatListBulleted,
                                label = tr("목차", "Contents"),
                                tint = appColors.foreground,
                                onClick = { showContentsSheet = true }
                            )
                            HudActionButton(
                                icon = Icons.Outlined.TextFields,
                                label = tr("화면 설정", "Display"),
                                tint = appColors.foreground,
                                onClick = { showTypographySheet = true }
                            )
                            HudActionButton(
                                icon = Icons.Outlined.Tag,
                                label = tr("페이지 이동", "Go to"),
                                tint = appColors.foreground,
                                onClick = { showGoToPageDialog = true }
                            )
                            HudActionButton(
                                icon = Icons.Outlined.RecordVoiceOver,
                                label = if (state.ttsState.isSpeaking) tr("TTS 켜짐", "TTS On") else tr("음성 읽기", "Listen"),
                                tint = appColors.foreground,
                                onClick = { showTtsSheet = true }
                            )
                            if (state.activeHighlightQuery.isNotBlank()) {
                                RebookBadge(
                                    text = "Clear \"${state.activeHighlightQuery}\"",
                                    modifier = Modifier.clickable(onClick = viewModel::clearActiveHighlight)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Warmth / Blue-light filter overlay (non-intercepting)
        if (state.settings.warmthAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFFF9800).copy(alpha = state.settings.warmthAlpha))
            )
        }
    }

    if (showTempMarksSheet) {
        val isScrollNow = state.settings.readingMode == ReadingMode.SCROLL
        val currentScrollPara = listState.firstVisibleItemIndex.coerceAtLeast(0)
        val currentChTitle = state.currentChapter?.title?.ifBlank { "Ch ${state.currentChapterIndex + 1}" }
            ?: "Ch ${state.currentChapterIndex + 1}"
        val lineDeletedMsg = tr("줄 표식을 삭제했습니다", "Removed reading line mark")
        val tempAddedMsg = tr("임시 북마크를 추가했습니다", "Added temporary bookmark")
        val tempDupMsg = tr("이미 추가된 위치입니다", "Already bookmarked here")

        TempMarksSheet(
            readingLine = readingLineAnn,
            readingLineMode = state.settings.readingLineMode,
            tempBookmarks = tempBookmarks,
            onSelectReadingLineMode = { mode ->
                viewModel.updateSettings { it.copy(readingLineMode = mode) }
            },
            onStartPickReadingLine = {
                showTempMarksSheet = false
                showHud = false
                readingLineMarkMode = true
            },
            onJumpReadingLine = { line ->
                showTempMarksSheet = false
                showHud = false
                pendingReadingLineJump = line.chapterIndex to line.paragraphIndex
                viewModel.jumpTo(line.chapterIndex, line.paragraphIndex)
            },
            onClearReadingLine = {
                viewModel.clearReadingLine()
                Toast.makeText(context, lineDeletedMsg, Toast.LENGTH_SHORT).show()
            },
            onAddCurrentTempBookmark = {
                val posIdx = if (isScrollNow) currentScrollPara else currentPageInChapter
                val exists = tempBookmarks.any {
                    it.chapterIndex == state.currentChapterIndex &&
                        it.pageOrParagraphIndex == posIdx &&
                        it.isScrollMode == isScrollNow
                }
                if (exists) {
                    Toast.makeText(context, tempDupMsg, Toast.LENGTH_SHORT).show()
                } else {
                    val label = if (isScrollNow) {
                        "${state.currentChapterIndex + 1}장 · ${currentChTitle} (문단 ${posIdx + 1})"
                    } else {
                        "${state.currentChapterIndex + 1}장 · ${posIdx + 1}쪽 (${currentChTitle})"
                    }
                    tempBookmarks = tempBookmarks + TempBookmarkItem(
                        id = System.currentTimeMillis(),
                        chapterIndex = state.currentChapterIndex,
                        pageOrParagraphIndex = posIdx,
                        isScrollMode = isScrollNow,
                        label = label
                    )
                    Toast.makeText(context, tempAddedMsg, Toast.LENGTH_SHORT).show()
                }
            },
            onJumpTempBookmark = { item ->
                showTempMarksSheet = false
                showHud = false
                if (item.isScrollMode) {
                    pendingTempBookmarkScrollPara = item.chapterIndex to item.pageOrParagraphIndex
                    viewModel.jumpTo(item.chapterIndex, item.pageOrParagraphIndex)
                } else {
                    if (item.chapterIndex == state.currentChapterIndex) {
                        currentPageInChapter = item.pageOrParagraphIndex.coerceIn(0, (totalPagesInChapter - 1).coerceAtLeast(0))
                    } else {
                        pendingTempBookmarkPage = item.pageOrParagraphIndex
                        viewModel.jumpTo(item.chapterIndex, 0)
                    }
                }
            },
            onDeleteTempBookmark = { id ->
                tempBookmarks = tempBookmarks.filterNot { it.id == id }
            },
            onClearAllTempBookmarks = {
                tempBookmarks = emptyList()
            },
            onDismiss = { showTempMarksSheet = false }
        )
    }

    if (showGoToPageDialog) {
        val maxPage = if (state.settings.readingMode == ReadingMode.PAGED) {
            totalPagesInChapter.coerceAtLeast(1)
        } else {
            state.chapters.size.coerceAtLeast(1)
        }
        val initialNum = if (state.settings.readingMode == ReadingMode.PAGED) {
            currentPageInChapter + 1
        } else {
            state.currentChapterIndex + 1
        }
        var pageInput by remember { mutableStateOf(initialNum.toString()) }
        AlertDialog(
            onDismissRequest = { showGoToPageDialog = false },
            title = {
                Text(
                    if (state.settings.readingMode == ReadingMode.PAGED) tr("페이지 이동", "Go to Page")
                    else tr("챕터 이동", "Go to Chapter")
                )
            },
            text = {
                OutlinedTextField(
                    value = pageInput,
                    onValueChange = { pageInput = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("1 ~ $maxPage") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pageInput.toIntOrNull()?.let { num ->
                        val zeroIdx = (num - 1).coerceIn(0, maxPage - 1)
                        if (state.settings.readingMode == ReadingMode.PAGED) {
                            currentPageInChapter = zeroIdx
                        } else {
                            viewModel.jumpTo(zeroIdx, 0)
                        }
                    }
                    showGoToPageDialog = false
                }) {
                    Text(tr("이동", "Go"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showGoToPageDialog = false }) {
                    Text(tr("취소", "Cancel"))
                }
            }
        )
    }

    if (showTypographySheet) {
        TypographySettingsSheet(
            settings = state.settings,
            customFonts = customFonts,
            embeddedBookFontPath = embeddedBookFontPath,
            customReaderThemes = customReaderThemes,
            isAutoScrolling = state.isAutoScrolling,
            onUpdateSettings = viewModel::updateSettings,
            onSaveCustomReaderTheme = viewModel::saveCustomReaderTheme,
            onDeleteCustomReaderTheme = viewModel::deleteCustomReaderTheme,
            onImportCustomReaderThemes = viewModel::importCustomReaderThemes,
            onImportFontFolder = { fontFolderPicker.launch(null) },
            onPickBackgroundImage = { bgImagePicker.launch(arrayOf("image/*")) },
            onClearBackgroundImage = viewModel::clearBackgroundImage,
            onToggleAutoScroll = viewModel::toggleAutoScroll,
            onDismiss = { showTypographySheet = false }
        )
    }

    if (showTtsSheet) {
        TtsControlSheet(
            ttsState = state.ttsState,
            settings = state.settings,
            onToggleTts = viewModel::toggleTts,
            onSkipParagraph = viewModel::ttsSkipParagraph,
            onUpdateSettings = viewModel::updateSettings,
            onSetSleepTimer = viewModel::setSleepTimer,
            onDismiss = { showTtsSheet = false }
        )
    }

    if (showContentsSheet) {
        ContentsAndAnnotationsSheet(
            chapters = state.chapters,
            currentChapterIndex = state.currentChapterIndex,
            annotations = state.annotations,
            onSelectChapter = { idx -> viewModel.jumpTo(idx, 0) },
            onJumpToAnnotation = { ann -> viewModel.jumpTo(ann.chapterIndex, ann.paragraphIndex) },
            onDeleteAnnotation = viewModel::deleteAnnotation,
            onReparseBook = {
                epubImageCache.evictAll()
                viewModel.retryHydration(forceReparse = true)
            },
            onDismiss = { showContentsSheet = false }
        )
    }

    if (showSearchDialog) {
        InBookSearchDialog(
            query = state.searchQuery,
            hits = state.searchHits,
            onQueryChange = viewModel::searchInBook,
            onSelectHit = { hit ->
                viewModel.jumpTo(hit.chapterIndex, hit.paragraphIndex, highlightQuery = state.searchQuery)
            },
            onDismiss = { showSearchDialog = false }
        )
    }

    editingBlockAnnotation?.let { block ->
        AnnotationEditSheet(
            annotation = block,
            isPdfBlock = false,
            onUpdate = viewModel::updateAnnotation,
            onDelete = viewModel::deleteAnnotation,
            onDismiss = { editingBlockAnnotation = null }
        )
    }

    if (showNewPostItDialog) {
        val ch = state.currentChapter
        PostItNoteDialog(
            titleLabel = "${state.book?.title.orEmpty()} · ${ch?.title ?: "Ch ${state.currentChapterIndex + 1}"}",
            onSave = { text, tone ->
                viewModel.addPostItNote(
                    chapterOrPageIndex = state.currentChapterIndex,
                    paragraphIndex = state.currentParagraphIndex,
                    locationTitle = ch?.title ?: "Ch ${state.currentChapterIndex + 1}",
                    noteText = text,
                    tone = tone
                )
            },
            onDismiss = { showNewPostItDialog = false }
        )
    }

    viewingPostIt?.let { postIt ->
        PostItNoteDialog(
            titleLabel = "${state.book?.title.orEmpty()} · ${postIt.chapterTitle}",
            initialText = postIt.note,
            initialTone = postIt.tone,
            onSave = { newText, newTone ->
                viewModel.deleteAnnotation(postIt.id)
                viewModel.addPostItNote(
                    chapterOrPageIndex = postIt.chapterIndex,
                    paragraphIndex = postIt.paragraphIndex,
                    locationTitle = postIt.chapterTitle,
                    noteText = newText,
                    tone = newTone
                )
            },
            onDelete = { viewModel.deleteAnnotation(postIt.id) },
            onDismiss = { viewingPostIt = null }
        )
    }
}

@Composable
private fun HierarchicalChapterScrubber(
    chapters: List<com.rebook.app.domain.model.Chapter>,
    currentChapterIndex: Int,
    surfaceColors: com.rebook.app.ui.theme.ReaderSurfaceColors,
    onSelectChapter: (Int) -> Unit
) {
    val maxIdx = (chapters.size - 1).coerceAtLeast(1)
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Visual hierarchical chapter dots: size & color distinguish top-level chapters vs sub-chapters
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
                .padding(horizontal = 10.dp)
        ) {
            val cy = size.height / 2f
            val progressX = (currentChapterIndex.toFloat() / maxIdx.toFloat()).coerceIn(0f, 1f) * size.width

            // Base track
            drawLine(
                color = surfaceColors.chromeBorder,
                start = Offset(0f, cy),
                end = Offset(size.width, cy),
                strokeWidth = 2.dp.toPx()
            )
            // Filled progress track
            drawLine(
                color = surfaceColors.ink,
                start = Offset(0f, cy),
                end = Offset(progressX, cy),
                strokeWidth = 2.5.dp.toPx()
            )

            // Draw chapter & sub-chapter marker dots
            chapters.forEachIndexed { idx, ch ->
                if (ch.title.isBlank() && idx != currentChapterIndex) return@forEachIndexed
                val x = (idx.toFloat() / maxIdx.toFloat()) * size.width
                val depth = ch.depth.coerceIn(0, 2)
                val radius = when (depth) {
                    0 -> 4.2.dp.toPx()
                    1 -> 2.8.dp.toPx()
                    else -> 1.9.dp.toPx()
                }
                val dotColor = when {
                    idx == currentChapterIndex -> surfaceColors.ink
                    depth == 0 -> surfaceColors.ink.copy(alpha = if (idx <= currentChapterIndex) 0.95f else 0.45f)
                    depth == 1 -> Color(0xFFD97706).copy(alpha = if (idx <= currentChapterIndex) 0.95f else 0.55f)
                    else -> Color(0xFF64748B).copy(alpha = if (idx <= currentChapterIndex) 0.85f else 0.45f)
                }
                drawCircle(
                    color = dotColor,
                    radius = radius,
                    center = Offset(x, cy)
                )
                if (idx == currentChapterIndex) {
                    drawCircle(
                        color = surfaceColors.ink.copy(alpha = 0.28f),
                        radius = radius + 3.dp.toPx(),
                        center = Offset(x, cy)
                    )
                }
            }
        }

        Slider(
            value = currentChapterIndex.toFloat(),
            onValueChange = { onSelectChapter(it.toInt().coerceIn(0, maxIdx)) },
            valueRange = 0f..maxIdx.toFloat(),
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
        )
    }
}

private val epubImageCache = object : LruCache<String, ImageBitmap>(20 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap): Int =
        ((value.width * value.height * 4) / 1024).coerceAtLeast(1)
}

@Composable
private fun EpubImageBlock(
    specs: List<EpubImageSpec>,
    modifier: Modifier = Modifier
) {
    if (specs.size >= 2) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            EpubInlineImage(spec = specs[0], inRow = true)
            EpubInlineImage(spec = specs[1], inRow = true)
        }
    } else if (specs.size == 1) {
        val spec = specs[0]
        val contentAlign = when (spec.align) {
            EpubImageAlign.LEFT -> Alignment.CenterStart
            EpubImageAlign.RIGHT -> Alignment.CenterEnd
            EpubImageAlign.CENTER -> Alignment.Center
        }
        Box(
            modifier = modifier,
            contentAlignment = contentAlign
        ) {
            EpubInlineImage(spec = spec, inRow = false)
        }
    }
}

@Composable
private fun EpubInlineImage(
    spec: EpubImageSpec,
    inRow: Boolean = false,
    modifier: Modifier = Modifier
) {
    val filePath = spec.path
    var bitmap by remember(filePath) { mutableStateOf<ImageBitmap?>(epubImageCache.get(filePath)) }

    LaunchedEffect(filePath) {
        val cached = epubImageCache.get(filePath)
        if (cached != null) {
            bitmap = cached
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(filePath, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= 1440) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(filePath, opts)?.asImageBitmap()?.also {
                    epubImageCache.put(filePath, it)
                }
            }.getOrNull()
        }
    }

    val bmp = bitmap
    if (bmp != null) {
        // Respect CSS reference pixel sizing (1 CSS px ≈ 1 dp) capped at available width
        val sizeModifier = if (inRow) {
            val targetW = (spec.widthPx ?: bmp.width).dp.coerceAtMost(160.dp)
            Modifier.width(targetW)
        } else {
            when {
                spec.isCover -> Modifier.fillMaxWidth()
                spec.widthPercent != null -> Modifier.fillMaxWidth(spec.widthPercent / 100f)
                spec.widthPx != null -> Modifier.widthIn(max = spec.widthPx.dp).fillMaxWidth()
                else -> Modifier.widthIn(max = bmp.width.dp).fillMaxWidth()
            }
        }
        Image(
            bitmap = bmp,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier
                .then(sizeModifier)
                .clip(RoundedCornerShape(4.dp))
        )
    }
}

private data class SelectionParagraphSegment(
    val paragraphIndex: Int,
    val startOffset: Int,
    val endOffset: Int
)

private fun formattedOffsetToRawOffset(formattedText: String, formattedOffset: Int): Int {
    val safeEnd = formattedOffset.coerceIn(0, formattedText.length)
    var count = 0
    for (i in 0 until safeEnd) {
        if (formattedText[i] != '\u200B') count++
    }
    return count
}

private fun rawOffsetToFormattedOffset(formattedText: String, rawOffset: Int): Int {
    if (rawOffset <= 0) return 0
    var seen = 0
    for (i in formattedText.indices) {
        if (formattedText[i] != '\u200B') {
            if (seen == rawOffset) return i
            seen++
        }
    }
    return formattedText.length
}

private fun isSentenceTerminator(ch: Char): Boolean =
    ch == '.' || ch == '!' || ch == '?' || ch == '。' || ch == '！' || ch == '？' || ch == '\n'

private fun isClosingQuoteOrParen(ch: Char): Boolean =
    ch == '"' || ch == '\'' || ch == '”' || ch == '’' || ch == '」' || ch == '』' || ch == ')' || ch == ']'

/**
 * Finds the full sentence [start..end] (inclusive) inside [text] containing [offset].
 */
private fun findSentenceRange(text: String, offset: Int): IntRange {
    if (text.isEmpty()) return IntRange.EMPTY
    val safe = offset.coerceIn(0, text.lastIndex)

    // Walk backward to the character right after the previous sentence terminator
    var start = safe
    while (start > 0) {
        val prev = text[start - 1]
        if (isSentenceTerminator(prev)) {
            break
        }
        start--
    }
    while (start < safe && (text[start].isWhitespace() || isClosingQuoteOrParen(text[start]))) {
        start++
    }

    // Walk forward to include the sentence terminator and any trailing closing quotes/brackets
    var end = safe
    while (end < text.lastIndex && !isSentenceTerminator(text[end])) {
        end++
    }
    while (end < text.lastIndex && isClosingQuoteOrParen(text[end + 1])) {
        end++
    }

    return if (start <= end) start..end else safe..safe
}

private fun Modifier.drawReadingLineMarker(
    rawText: String,
    fullParagraph: String,
    sliceStartOffset: Int,
    readingLineCharOffset: Int?,
    mode: Int, // 0 = Sentence-level, 1 = Paragraph-level
    layoutResult: TextLayoutResult?,
    isDarkSurface: Boolean
): Modifier = this.drawBehind {
    val absOffset = readingLineCharOffset ?: return@drawBehind
    val layout = layoutResult ?: return@drawBehind
    if (rawText.isEmpty() || layout.lineCount <= 0) return@drawBehind

    val formattedText = layout.layoutInput.text.text
    val sliceEndOffset = sliceStartOffset + rawText.length
    val markerColor = if (isDarkSurface) Color(0xFFFBBF24) else Color(0xFFD97706)
    val strokePx = 2.dp.toPx()
    val cornerPx = 3.dp.toPx()

    if (mode == 1) {
        // Paragraph-level mark: subtle full-paragraph tint + inner left accent bar + crisp bottom rule
        val topY = layout.getLineTop(0).coerceAtLeast(0f)
        val lastLine = layout.lineCount - 1
        val bottomY = (layout.getLineBottom(lastLine) + 1.5.dp.toPx()).coerceAtMost(size.height)
        val boxH = (bottomY - topY).coerceAtLeast(4f)

        drawRoundRect(
            color = markerColor.copy(alpha = if (isDarkSurface) 0.14f else 0.10f),
            topLeft = Offset(0f, topY),
            size = Size(size.width, boxH),
            cornerRadius = CornerRadius(cornerPx, cornerPx)
        )
        // Left vertical accent bar drawn inside the text box so it is never clipped
        val barW = 3.dp.toPx()
        drawRoundRect(
            color = markerColor,
            topLeft = Offset(0f, topY),
            size = Size(barW, boxH),
            cornerRadius = CornerRadius(barW * 0.5f, barW * 0.5f)
        )
        // Draw bottom boundary line on the last slice of the paragraph
        if (sliceEndOffset >= fullParagraph.length) {
            drawLine(
                color = markerColor.copy(alpha = 0.90f),
                start = Offset(0f, bottomY),
                end = Offset(size.width, bottomY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f), 0f)
            )
        }
        return@drawBehind
    }

    // Sentence-level mark (mode == 0): highlight full sentence across wrapped lines + bottom rule on final line
    val sentRange = findSentenceRange(fullParagraph, absOffset)
    if (sentRange.isEmpty()) return@drawBehind

    val overlapStartRaw = maxOf(sentRange.first, sliceStartOffset)
    val overlapEndRawExclusive = minOf(sentRange.last + 1, sliceEndOffset)
    if (overlapStartRaw >= overlapEndRawExclusive) return@drawBehind

    val localStartRaw = (overlapStartRaw - sliceStartOffset).coerceIn(0, rawText.length)
    val localEndRaw = (overlapEndRawExclusive - sliceStartOffset).coerceIn(localStartRaw, rawText.length)

    val fmtStart = rawOffsetToFormattedOffset(formattedText, localStartRaw)
        .coerceIn(0, (formattedText.length - 1).coerceAtLeast(0))
    val fmtEnd = rawOffsetToFormattedOffset(formattedText, localEndRaw)
        .coerceIn(fmtStart + 1, formattedText.length)

    val startLine = layout.getLineForOffset(fmtStart).coerceIn(0, layout.lineCount - 1)
    val endLine = layout.getLineForOffset((fmtEnd - 1).coerceAtLeast(fmtStart)).coerceIn(startLine, layout.lineCount - 1)

    val bandColor = markerColor.copy(alpha = if (isDarkSurface) 0.22f else 0.16f)
    for (line in startLine..endLine) {
        val segStart = if (line == startLine) fmtStart else layout.getLineStart(line)
        val segEnd = if (line == endLine) fmtEnd else layout.getLineEnd(line, visibleEnd = true)
        if (segStart >= segEnd) continue
        val x1 = layout.getHorizontalPosition(segStart, usePrimaryDirection = true)
        val x2 = layout.getHorizontalPosition(segEnd, usePrimaryDirection = true)
        val left = minOf(x1, x2).coerceIn(0f, size.width)
        val right = maxOf(x1, x2).coerceIn(left, size.width)
        if (right - left < 2f) continue
        val lTop = layout.getLineTop(line).coerceAtLeast(0f)
        val lBot = layout.getLineBottom(line).coerceAtMost(size.height)
        drawRoundRect(
            color = bandColor,
            topLeft = Offset(left, lTop),
            size = Size(right - left, (lBot - lTop).coerceAtLeast(4f)),
            cornerRadius = CornerRadius(cornerPx, cornerPx)
        )
    }

    // Draw crisp reading-stop boundary line & inner marker pin at the end line of the sentence
    val isSentenceEndInThisSlice = sentRange.last < sliceEndOffset
    if (isSentenceEndInThisSlice) {
        val y = (layout.getLineBottom(endLine) + 1.5.dp.toPx()).coerceIn(2f, size.height)
        drawLine(
            color = markerColor.copy(alpha = 0.92f),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = strokePx,
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 6f), 0f)
        )
        // Small inner indicator triangle at left edge (x >= 0 so never clipped)
        val triW = 5.dp.toPx()
        val triH = 6.dp.toPx()
        val lineMidY = ((layout.getLineTop(endLine) + layout.getLineBottom(endLine)) * 0.5f).coerceIn(triH, size.height)
        val flagPath = Path().apply {
            moveTo(0f, lineMidY - triH * 0.5f)
            lineTo(triW, lineMidY)
            lineTo(0f, lineMidY + triH * 0.5f)
            close()
        }
        drawPath(path = flagPath, color = markerColor)
    }
}

private fun Modifier.drawColoredUnderlines(
    text: String,
    annotations: List<BookAnnotation>,
    layoutResult: TextLayoutResult?,
    isDarkSurface: Boolean
): Modifier = this.drawBehind {
    val layout = layoutResult ?: return@drawBehind
    val strokePx = 2.2.dp.toPx()
    val yOffsetPx = 1.5.dp.toPx()
    for (ann in annotations) {
        if (ann.type != AnnotationType.UNDERLINE) continue
        val excerpt = ann.excerpt.trim()
        if (excerpt.isEmpty()) continue
        val startIdx = text.indexOf(excerpt, ignoreCase = false)
        val (s, e) = if (startIdx >= 0) {
            startIdx to (startIdx + excerpt.length).coerceAtMost(text.length)
        } else {
            0 to text.length
        }
        if (s >= e || s >= text.length) continue
        val safeEnd = e.coerceAtMost(text.length)
        val startLine = layout.getLineForOffset(s)
        val endLine = layout.getLineForOffset((safeEnd - 1).coerceAtLeast(s))
        val lineColor = Color(if (isDarkSurface) ann.tone.underlineDark else ann.tone.underlineLight)

        for (line in startLine..endLine) {
            val segStart = if (line == startLine) s else layout.getLineStart(line)
            val segEnd = if (line == endLine) safeEnd else layout.getLineEnd(line, visibleEnd = true)
            if (segStart >= segEnd) continue
            val x1 = layout.getHorizontalPosition(segStart, usePrimaryDirection = true)
            val x2 = layout.getHorizontalPosition(segEnd, usePrimaryDirection = true)
            val left = minOf(x1, x2)
            val right = maxOf(x1, x2)
            if (right - left < 1f) continue
            val y = (layout.getLineBottom(line) - yOffsetPx).coerceIn(0f, size.height)
            drawLine(
                color = lineColor,
                start = Offset(left, y),
                end = Offset(right, y),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }
    }
}

private fun findWordRange(text: String, offset: Int): TextRange {
    if (text.isEmpty()) return TextRange.Zero
    val safe = offset.coerceIn(0, text.lastIndex)
    var start = safe
    var end = safe
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    while (end < text.length && !text[end].isWhitespace()) end++
    if (end <= start) end = (start + 1).coerceAtMost(text.length)
    return TextRange(start, end)
}

@Composable
private fun HudActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = tint, modifier = Modifier.size(18.dp))
        Text(text = label, color = tint, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ChapterNavButton(
    label: String,
    ink: Color,
    border: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(text = label, color = ink, style = MaterialTheme.typography.labelLarge)
    }
}

private data class TempBookmarkItem(
    val id: Long,
    val chapterIndex: Int,
    val pageOrParagraphIndex: Int,
    val isScrollMode: Boolean,
    val label: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TempMarksSheet(
    readingLine: BookAnnotation?,
    readingLineMode: Int,
    tempBookmarks: List<TempBookmarkItem>,
    onSelectReadingLineMode: (Int) -> Unit,
    onStartPickReadingLine: () -> Unit,
    onJumpReadingLine: (BookAnnotation) -> Unit,
    onClearReadingLine: () -> Unit,
    onAddCurrentTempBookmark: () -> Unit,
    onJumpTempBookmark: (TempBookmarkItem) -> Unit,
    onDeleteTempBookmark: (Long) -> Unit,
    onClearAllTempBookmarks: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = RebookTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surface,
        contentColor = colors.foreground
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("줄 표식 · 임시 북마크", "Reading Line & Temp Bookmarks"),
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.foreground
                )
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = tr("닫기", "Close"),
                        tint = colors.foregroundMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 1. 줄 표식 (Reading Line Marker)
            RebookSectionHeader(title = tr("줄 표식 (여기까지 읽음)", "Reading Line Marker"))
            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (readingLine != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onJumpReadingLine(readingLine) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LinearScale,
                                contentDescription = null,
                                tint = Color(0xFFD97706),
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${readingLine.chapterIndex + 1}장 · ${readingLine.chapterTitle}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.foreground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (readingLine.excerpt.isNotBlank()) {
                                    Text(
                                        text = "\"${readingLine.excerpt}\"",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.foregroundMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            RebookChip(
                                label = tr("이동", "Go"),
                                selected = true,
                                onClick = { onJumpReadingLine(readingLine) }
                            )
                        }
                        RebookDivider()
                    } else {
                        Text(
                            text = tr("지정된 줄 표식이 없습니다. 원하는 줄을 탭해 어디까지 읽었는지 표시할 수 있습니다.", "No reading line marked yet. Tap any line to mark where you stopped."),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.foregroundMuted
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tr("표시 범위", "Mark Scope"),
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.foregroundMuted
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            RebookChip(
                                label = tr("문장 단위", "Sentence"),
                                selected = readingLineMode == 0,
                                onClick = { onSelectReadingLineMode(0) }
                            )
                            RebookChip(
                                label = tr("문단 단위", "Paragraph"),
                                selected = readingLineMode == 1,
                                onClick = { onSelectReadingLineMode(1) }
                            )
                        }
                    }

                    RebookDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RebookChip(
                            label = if (readingLine != null) tr("다른 위치에 다시 찍기", "Move Line Mark") else tr("줄 표식 찍기", "Mark a Line"),
                            leadingIcon = Icons.Outlined.LinearScale,
                            selected = true,
                            onClick = onStartPickReadingLine
                        )
                        if (readingLine != null) {
                            RebookChip(
                                label = tr("표식 삭제", "Remove"),
                                leadingIcon = Icons.Outlined.DeleteOutline,
                                onClick = onClearReadingLine
                            )
                        }
                    }
                }
            }

            // 2. 임시 북마크 (다중 추가 지원)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr("임시 북마크 (${tempBookmarks.size})", "Temporary Bookmarks (${tempBookmarks.size})"),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.foregroundMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RebookChip(
                        label = tr("현재 위치 추가", "Add Here"),
                        leadingIcon = Icons.Outlined.Add,
                        selected = true,
                        onClick = onAddCurrentTempBookmark
                    )
                    if (tempBookmarks.isNotEmpty()) {
                        RebookChip(
                            label = tr("전체 삭제", "Clear All"),
                            onClick = onClearAllTempBookmarks
                        )
                    }
                }
            }

            RebookCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (tempBookmarks.isEmpty()) {
                        Text(
                            text = tr("추가된 임시 북마크가 없습니다. 여러 위치를 추가해두고 빠르게 오갈 수 있습니다.", "No temporary bookmarks yet. Add multiple spots to jump back and forth quickly."),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.foregroundMuted
                        )
                    } else {
                        tempBookmarks.forEachIndexed { idx, item ->
                            if (idx > 0) RebookDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onJumpTempBookmark(item) }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.PushPin,
                                    contentDescription = null,
                                    tint = Color(0xFFD97706),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.foreground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDeleteTempBookmark(item.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = tr("삭제", "Remove"),
                                        tint = colors.foregroundMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

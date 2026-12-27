package com.rebook.app.ui.reader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rebook.app.domain.model.AnnotationType
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.BookAnnotation
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.reader.EpubOnDemandZipServer
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.ReaderSurfaceColors
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val REBOOK_VIRTUAL_HOST = "rebook.local"
private const val REBOOK_VIRTUAL_ORIGIN = "https://$REBOOK_VIRTUAL_HOST"

data class SavedOriginalCssPosition(
    val chapterIndex: Int,
    val pageIndex: Int,
    val totalPages: Int,
    val scrollFraction: Float,
    val updatedAt: Long
)

/**
 * Lightweight per-book persistent store for exact Original CSS in-chapter reading position
 * (page index + total pages + scroll ratio), preventing chapter-first-page resets on re-open.
 */
object OriginalCssPositionStore {
    private const val PREF_NAME = "rebook_original_css_pos"

    fun save(
        context: Context,
        bookId: Long,
        chapterIndex: Int,
        pageIndex: Int,
        totalPages: Int,
        scrollFraction: Float
    ) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val obj = JSONObject().apply {
            put("ch", chapterIndex)
            put("pg", pageIndex.coerceAtLeast(0))
            put("tot", totalPages.coerceAtLeast(1))
            put("sf", scrollFraction.coerceIn(0f, 1f).toDouble())
            put("ts", System.currentTimeMillis())
        }
        prefs.edit().putString("book_$bookId", obj.toString()).apply()
    }

    fun load(context: Context, bookId: Long): SavedOriginalCssPosition? {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("book_$bookId", null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            SavedOriginalCssPosition(
                chapterIndex = obj.optInt("ch", -1),
                pageIndex = obj.optInt("pg", 0).coerceAtLeast(0),
                totalPages = obj.optInt("tot", 1).coerceAtLeast(1),
                scrollFraction = obj.optDouble("sf", 0.0).toFloat().coerceIn(0f, 1f),
                updatedAt = obj.optLong("ts", 0L)
            )
        }.getOrNull()?.takeIf { it.chapterIndex >= 0 }
    }

    fun clear(context: Context, bookId: Long) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove("book_$bookId").apply()
    }
}

private val RE_INLINE_STYLE_TAG = Regex(
    """(?is)(<style\b[^>]*>)(.*?)(</style>)"""
)

/**
 * Custom WebView that suppresses Android's native text-selection ActionMode popup
 * (copy/share/web-search bar) so Rebook's own reader toolbar (highlight/underline/post-it/copy)
 * handles selections cleanly without fighting system popups.
 */
private class RebookOriginalWebView(context: Context) : WebView(context) {
    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? = null
    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? = null
}

private fun mimeTypeForPath(path: String): Pair<String, String?> {
    return when (path.substringAfterLast('.', "").lowercase(Locale.US)) {
        // Serve XHTML as text/html so malformed publisher XML never triggers Chromium XML error pages
        "xhtml", "html", "htm" -> "text/html" to "UTF-8"
        "css" -> "text/css" to "UTF-8"
        "js" -> "application/javascript" to "UTF-8"
        "svg" -> "image/svg+xml" to "UTF-8"
        "xml", "ncx", "opf" -> "application/xml" to "UTF-8"
        "png" -> "image/png" to null
        "jpg", "jpeg" -> "image/jpeg" to null
        "gif" -> "image/gif" to null
        "webp" -> "image/webp" to null
        "bmp" -> "image/bmp" to null
        "woff" -> "font/woff" to null
        "woff2" -> "font/woff2" to null
        "ttf" -> "font/ttf" to null
        "otf" -> "font/otf" to null
        "eot" -> "application/vnd.ms-fontobject" to null
        else -> "application/octet-stream" to null
    }
}

private fun patchHtmlViewportAndInlineCss(htmlBytes: ByteArray): ByteArray {
    var html = String(htmlBytes, Charsets.UTF_8)
    // Sanitize inline <style> blocks using the same publisher CSS sanitizer
    html = RE_INLINE_STYLE_TAG.replace(html) { m ->
        m.groupValues[1] + EpubOnDemandZipServer.sanitizePublisherCss(m.groupValues[2]) + m.groupValues[3]
    }
    val viewportTag = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no\"/>"
    val replaced = Regex("<meta[^>]+name\\s*=\\s*[\"']viewport[\"'][^>]*>", RegexOption.IGNORE_CASE)
        .replace(html, viewportTag)
    val finalHtml = if (replaced != html) {
        replaced
    } else {
        val headMatch = Regex("<head[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (headMatch != null) {
            val idx = headMatch.range.last + 1
            html.substring(0, idx) + "\n" + viewportTag + html.substring(idx)
        } else {
            "$viewportTag\n$html"
        }
    }
    return finalHtml.toByteArray(Charsets.UTF_8)
}

private fun buildVirtualZipUrl(zipRelPath: String): String {
    val encodedPath = zipRelPath
        .replace('\\', '/')
        .trimStart('/')
        .split('/')
        .filter { it.isNotEmpty() }
        .joinToString("/") { Uri.encode(it) }
    return "$REBOOK_VIRTUAL_ORIGIN/$encodedPath"
}

private fun argbLongToCssRgba(argb: Long): String {
    val a = ((argb ushr 24) and 0xFF) / 255.0
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", r, g, b, a)
}

/**
 * High-speed EPUB 2/3 Original CSS Reader integrating all 5 architectural optimizations:
 * 1) Normalized 1 CSS px == 1 Android dp viewport (`useWideViewPort = true`, no `setInitialScale(100)`)
 *    and calibrated font scaling matching native Compose reader proportions
 * 2) Zero-unpack on-demand ZIP streaming ([EpubOnDemandZipServer]) directly from EPUB archive
 * 3) 16MB in-memory LRU cache for sanitized CSS/web fonts + WebView `LOAD_DEFAULT` + adjacent chapter prefetch
 * 4) Foliate/Readium-style multi-column paginator with `document.fonts.ready`, image `onload`,
 *    `ResizeObserver`, and accurate bounding-rect page counting
 * 5) Selective publisher CSS sanitization preserving design while guaranteeing clean pagination & font scale
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun EpubOriginalCssReader(
    book: Book,
    currentChapterIndex: Int,
    initialPageIndex: Int = 0,
    initialTotalPages: Int = 0,
    initialChapterRatio: Float = 0f,
    restoreEpoch: Int = 0,
    settings: ReaderSettings,
    surfaceColors: ReaderSurfaceColors,
    effectivePageTurnDirection: PageTurnDirection,
    landOnLastPage: Boolean,
    onConsumedLandOnLastPage: () -> Unit,
    onPageStateChanged: (currentPage: Int, totalPages: Int, scrollFraction: Float, persistPosition: Boolean) -> Unit,
    onNextChapter: () -> Unit,
    onPrevChapter: () -> Unit,
    onToggleHud: () -> Unit,
    chapterAnnotations: List<BookAnnotation> = emptyList(),
    hasActiveSelection: Boolean = false,
    onTextSelected: (selectedText: String) -> Unit = {},
    onAnnotationClicked: (annotationId: Long) -> Unit = {},
    onClearSelection: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val zipServer by produceState<EpubOnDemandZipServer?>(initialValue = null, book.id, book.sourceUri) {
        value = EpubOnDemandZipServer.open(context, book.id, book.sourceUri)
    }

    DisposableEffect(zipServer) {
        val active = zipServer
        onDispose { active?.close() }
    }

    val server = zipServer
    if (server == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(color = surfaceColors.ink)
                Text(
                    text = tr("원본 CSS 리소스 준비 중…", "Opening EPUB CSS resources…"),
                    color = surfaceColors.mutedInk,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        return
    }

    val safeChapterIdx = currentChapterIndex.coerceIn(0, (server.chapterPaths.size - 1).coerceAtLeast(0))
    val chapterPath = server.chapterPaths[safeChapterIdx]
    val chapterUrl = remember(book.id, chapterPath) { buildVirtualZipUrl(chapterPath) }

    // Background prefetch of next 2 + previous 1 chapters (HTML + CSS + web fonts + images) into 24MB RAM LRU cache
    LaunchedEffect(server, safeChapterIdx) {
        for (offset in listOf(1, 2, -1)) {
            val targetIdx = safeChapterIdx + offset
            if (targetIdx in server.chapterPaths.indices) {
                server.prefetchChapter(server.chapterPaths[targetIdx])
            }
        }
    }

    val isPaged = settings.readingMode == ReadingMode.PAGED
    val isVertical = settings.verticalTextMode
    val isRtl = isVertical || effectivePageTurnDirection == PageTurnDirection.RTL

    // IMPORTANT: Keep these states with `remember` (no chapterPath key!) so AndroidView's
    // factory closures (`onPageFinished`, `RebookBridge`, `setOnTouchListener`) ALWAYS mutate
    // and read the exact same MutableState instances across chapter turns!
    var currentPageInChapter by remember { mutableIntStateOf(initialPageIndex.coerceAtLeast(0)) }
    var totalPagesInChapter by remember { mutableIntStateOf(initialTotalPages.coerceAtLeast(1)) }
    var pageLoaded by remember { mutableStateOf(false) }
    var lastAppliedSignature by remember { mutableStateOf("") }
    var lastLoadedChapterUrl by remember { mutableStateOf("") }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    val latestServer by rememberUpdatedState(server)
    val latestIsPaged by rememberUpdatedState(isPaged)
    val latestIsVertical by rememberUpdatedState(isVertical)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestLandOnLastPage by rememberUpdatedState(landOnLastPage)
    val latestOnConsumedLandOnLastPage by rememberUpdatedState(onConsumedLandOnLastPage)
    val latestOnPageStateChanged by rememberUpdatedState(onPageStateChanged)
    val latestInitialPageIndex by rememberUpdatedState(initialPageIndex)
    val latestInitialTotalPages by rememberUpdatedState(initialTotalPages)
    val latestInitialChapterRatio by rememberUpdatedState(initialChapterRatio)
    val latestOnNextChapter by rememberUpdatedState(onNextChapter)
    val latestOnPrevChapter by rememberUpdatedState(onPrevChapter)
    val latestOnToggleHud by rememberUpdatedState(onToggleHud)
    val latestHasActiveSelection by rememberUpdatedState(hasActiveSelection)
    val latestOnTextSelected by rememberUpdatedState(onTextSelected)
    val latestOnAnnotationClicked by rememberUpdatedState(onAnnotationClicked)
    val latestOnClearSelection by rememberUpdatedState(onClearSelection)
    val latestAnnotations by rememberUpdatedState(chapterAnnotations)
    val latestIsDark by rememberUpdatedState(surfaceColors.isDark)

    fun buildAnnotationsJson(anns: List<BookAnnotation>, isDark: Boolean): String {
        val arr = JSONArray()
        for (ann in anns) {
            if (ann.type == AnnotationType.BOOKMARK ||
                ann.type == AnnotationType.POST_IT ||
                ann.type == AnnotationType.READING_LINE ||
                ann.type == AnnotationType.NOTE_MEMO
            ) continue
            val ex = ann.excerpt.trim()
            if (ex.isEmpty()) continue
            val obj = JSONObject()
            obj.put("id", ann.id)
            obj.put("excerpt", ex)
            obj.put("isUnderline", ann.type == AnnotationType.UNDERLINE || ann.type == AnnotationType.PDF_UNDERLINE)
            obj.put("bg", argbLongToCssRgba(if (isDark) ann.tone.hexDark else ann.tone.hexLight))
            obj.put("ul", argbLongToCssRgba(if (isDark) ann.tone.underlineDark else ann.tone.underlineLight))
            arr.put(obj)
        }
        return arr.toString()
    }

    fun applyAnnotationsToWebView(wv: WebView) {
        val jsonStr = buildAnnotationsJson(latestAnnotations, latestIsDark)
        val escaped = JSONObject.quote(jsonStr)
        wv.evaluateJavascript("window.__rebookApplyAnnotations && window.__rebookApplyAnnotations($escaped);", null)
    }

    fun currentStyleSignature(): String = listOf(
        chapterPath,
        settings.fontSizeSp,
        settings.lineHeightMultiplier,
        settings.paragraphSpacingDp,
        settings.letterSpacingSp,
        settings.marginLeftDp,
        settings.marginRightDp,
        settings.marginTopDp,
        settings.marginBottomDp,
        settings.epubColumnsPerScreen,
        settings.readingMode,
        settings.verticalTextMode,
        settings.textBold,
        settings.textItalic,
        settings.textUnderline,
        settings.backgroundImagePath.orEmpty(),
        surfaceColors.background.toArgb(),
        surfaceColors.ink.toArgb(),
        surfaceColors.isDark
    ).joinToString("|")

    fun applyCssAndLayout(
        wv: WebView,
        jumpToLast: Boolean = false,
        force: Boolean = false,
        initRestore: Boolean = false,
        restorePage: Int = 0,
        restoreTotalPages: Int = 0,
        restoreRatio: Float = 0f
    ) {
        val sig = currentStyleSignature()
        if (!force && sig == lastAppliedSignature) return
        lastAppliedSignature = sig

        val hasBgImage = !settings.backgroundImagePath.isNullOrBlank()
        val bgHex = String.format("#%06X", surfaceColors.background.toArgb() and 0xFFFFFF)
        val cssBg = if (hasBgImage) "transparent" else bgHex
        val inkHex = String.format("#%06X", surfaceColors.ink.toArgb() and 0xFFFFFF)

        // Drive font sizing directly via root `html { font-size }` so slider adjustments scale
        // both publisher `rem`/`em` rules and sanitized `px`/`pt` rules smoothly and proportionally.
        val fontSp = settings.fontSizeSp.coerceIn(11f, 38f)
        val rootFontPx = String.format(Locale.US, "%.2f", fontSp * 0.90f)
        val lineHeightCss = String.format(Locale.US, "%.2f", settings.lineHeightMultiplier.coerceIn(1.1f, 2.6f))
        val paraGapPx = settings.paragraphSpacingDp.toInt().coerceIn(0, 60)
        val letterSpCss = String.format(Locale.US, "%.2f", settings.letterSpacingSp.coerceIn(-1.5f, 6f))
        wv.settings.defaultFontSize = 16
        wv.settings.minimumFontSize = 8
        wv.settings.textZoom = 100
        wv.setBackgroundColor(
            if (hasBgImage) android.graphics.Color.TRANSPARENT else surfaceColors.background.toArgb()
        )

        val cols = when (settings.epubColumnsPerScreen) {
            0 -> 0 // Auto in JS (2 if landscape else 1)
            else -> settings.epubColumnsPerScreen.coerceIn(1, 3)
        }
        val boldRule = if (settings.textBold) "font-weight: 700 !important;" else ""
        val italicRule = if (settings.textItalic) "font-style: italic !important;" else ""
        val underlineRule = if (settings.textUnderline) "text-decoration: underline !important;" else ""
        val writingRule = if (isVertical) "writing-mode: vertical-rl; -webkit-writing-mode: vertical-rl;" else ""
        val themeOverride = if (surfaceColors.isDark) {
            "body, p, div, section, article, main, span, li, td, th, blockquote, h1, h2, h3, h4, h5, h6 { color: $inkHex !important; background-color: transparent !important; }"
        } else {
            "html, body, p, div, section, article, main, span, li, h1, h2, h3, h4, h5, h6 { color: $inkHex !important; } " +
                "body, body > div, section, article, main, p { background-color: transparent !important; }"
        }

        val dpr = density.density.coerceAtLeast(1f)
        val viewWDp = (wv.width / dpr).toInt()
        val viewHDp = (wv.height / dpr).toInt()

        val js = """
            (function() {
                var head = document.head || document.documentElement;
                var vp = document.querySelector('meta[name="viewport"]');
                if (!vp) {
                    vp = document.createElement('meta');
                    vp.name = 'viewport';
                    head.appendChild(vp);
                }
                vp.content = 'width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no';

                var styleId = '__rebook_css_bridge';
                var existing = document.getElementById(styleId);
                if (!existing) {
                    existing = document.createElement('style');
                    existing.id = styleId;
                    head.appendChild(existing);
                }

                var isPaged = ${if (isPaged) "true" else "false"};
                var isVertical = ${if (isVertical) "true" else "false"};
                // Margins are already applied natively by Compose padding around the WebView
                var vw = ($viewWDp > 0) ? $viewWDp : (window.innerWidth || document.documentElement.clientWidth || 320);
                var vh = ($viewHDp > 0) ? $viewHDp : (window.innerHeight || document.documentElement.clientHeight || 560);
                var innerW = Math.max(120, vw);
                var innerH = Math.max(120, vh);

                var reqCols = $cols;
                var effCols = reqCols === 0 ? (vw > vh ? 2 : 1) : reqCols;
                var colGap = effCols > 1 ? 28 : 32;
                var colW = Math.max(80, Math.floor((innerW - (effCols > 1 ? colGap * (effCols - 1) : 0)) / effCols));
                var effInnerW = colW * effCols + (effCols > 1 ? colGap * (effCols - 1) : 0);
                var stepW = effInnerW + colGap;

                var css = 'html { font-size: ${rootFontPx}px !important; background-color: $cssBg !important; color: $inkHex !important; box-sizing: border-box !important; } '
                    + 'body { font-size: 1rem; line-height: $lineHeightCss !important; letter-spacing: ${letterSpCss}px !important; background-color: $cssBg !important; color: $inkHex !important; box-sizing: border-box !important; '
                    + '-webkit-text-size-adjust: 100% !important; text-size-adjust: 100% !important; '
                    + '-webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; '
                    + '-webkit-tap-highlight-color: transparent !important; $writingRule $boldRule $italicRule $underlineRule } '
                    + 'p, div, li, blockquote { line-height: $lineHeightCss !important; letter-spacing: ${letterSpCss}px !important; } '
                    + 'p { margin-bottom: ${paraGapPx}px !important; } '
                    + '* { -webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; } '
                    + '$themeOverride '
                    + 'img, svg { max-width: 100% !important; max-height: ' + Math.max(120, innerH - 8) + 'px !important; height: auto !important; object-fit: contain; break-inside: avoid; } '
                    + 'table { max-width: 100% !important; border-collapse: collapse; } '
                    + '.__rebook_temp_sel { background-color: rgba(59, 130, 246, 0.30) !important; border-radius: 3px; } '
                    + 'mark.__rebook_ann { color: inherit !important; border-radius: 2px; padding: 0 1px; } ';

                if (isPaged && !isVertical) {
                    // Readium/Foliate-style multi-column paginator inside Compose-padded exact viewport
                    css += 'html { width: ' + vw + 'px !important; height: ' + vh + 'px !important; '
                        + 'margin: 0 !important; padding: 0 !important; overflow: hidden !important; position: relative !important; } '
                        + 'body { width: ' + effInnerW + 'px !important; min-width: ' + effInnerW + 'px !important; max-width: none !important; '
                        + 'height: ' + innerH + 'px !important; min-height: ' + innerH + 'px !important; max-height: ' + innerH + 'px !important; '
                        + 'margin: 0 !important; padding: 0 !important; '
                        + 'column-width: ' + colW + 'px !important; -webkit-column-width: ' + colW + 'px !important; '
                        + 'column-gap: ' + colGap + 'px !important; -webkit-column-gap: ' + colGap + 'px !important; '
                        + 'column-fill: auto !important; overflow: visible !important; will-change: transform; } '
                        + 'body > div, body > section, body > article { max-width: 100% !important; height: auto !important; overflow: visible !important; } ';
                } else {
                    css += 'html { width: ' + vw + 'px !important; height: auto !important; margin: 0 !important; padding: 0 !important; '
                        + 'overflow-y: auto !important; overflow-x: hidden !important; } '
                        + 'body { width: ' + vw + 'px !important; max-width: ' + vw + 'px !important; height: auto !important; '
                        + 'min-height: 0 !important; max-height: none !important; '
                        + 'margin: 0 !important; padding: 0 !important; '
                        + 'column-width: auto !important; -webkit-column-width: auto !important; '
                        + 'transform: none !important; overflow: visible !important; } ';
                }
                existing.textContent = css;

                var prevTotal = window.__rebookTotal || 1;
                var prevCur = window.__rebookCur || 0;
                var prevRatio = prevTotal > 1 ? (prevCur / (prevTotal - 1)) : 0;

                window.__rebookStepW = stepW;
                if (${if (initRestore) "true" else "false"}) {
                    window.__rebookRestore = {
                        active: true,
                        jumpLast: ${if (jumpToLast) "true" else "false"},
                        page: ${restorePage.coerceAtLeast(0)},
                        savedTotal: ${restoreTotalPages.coerceAtLeast(0)},
                        ratio: ${String.format(Locale.US, "%.6f", restoreRatio.coerceIn(0f, 1f))}
                    };
                } else if (!window.__rebookRestore || !window.__rebookRestore.active) {
                    // Settings changed live (font size/margins/etc.) -> preserve current reading ratio across reflow
                    window.__rebookRestore = {
                        active: false,
                        jumpLast: false,
                        page: prevCur,
                        savedTotal: prevTotal,
                        ratio: prevRatio
                    };
                }

                window.__rebookApplyPageTransform = function(pageIdx) {
                    if (!isPaged || isVertical) {
                        document.body.style.transform = 'none';
                        return;
                    }
                    document.body.style.transform = 'translate3d(' + (-pageIdx * stepW) + 'px, 0, 0)';
                };

                function measureTrueContentWidth() {
                    var bodyRect = document.body.getBoundingClientRect();
                    var baseLeft = bodyRect.left;
                    var maxW = Math.max(document.body.scrollWidth || 0, document.documentElement.scrollWidth || 0, effInnerW);
                    try {
                        // Accurate Foliate/Readium-style range measurement catches columns even when body.scrollWidth under-reports
                        var range = document.createRange();
                        range.selectNodeContents(document.body);
                        var rects = range.getClientRects();
                        for (var i = 0; i < rects.length; i++) {
                            var r = rects[i];
                            if (r.width > 0 || r.height > 0) {
                                var rightRel = r.right - baseLeft;
                                if (rightRel > maxW) maxW = rightRel;
                            }
                        }
                    } catch (e) {}
                    return maxW;
                }

                window.__rebookComputePages = function() {
                    var rst = window.__rebookRestore || { active: false, jumpLast: false, page: 0, savedTotal: 0, ratio: 0 };
                    if (!isPaged || isVertical) {
                        window.__rebookTotal = 1;
                        window.__rebookCur = 0;
                        document.body.style.transform = 'none';
                        if (rst.active) {
                            var maxScroll = Math.max(0, (document.documentElement.scrollHeight || document.body.scrollHeight || 0) - window.innerHeight);
                            var targetY = rst.jumpLast ? maxScroll : Math.round((rst.ratio || 0) * maxScroll);
                            if (maxScroll > 0 && targetY > 0) {
                                window.__rebookSuppressScrollUntil = Date.now() + 350;
                                window.scrollTo(0, targetY);
                            }
                        }
                        var curMaxScroll = Math.max(1, (document.documentElement.scrollHeight || document.body.scrollHeight || 0) - window.innerHeight);
                        var curScrollRatio = Math.max(0, Math.min(1, (window.scrollY || 0) / curMaxScroll));
                        if (window.RebookBridge) window.RebookBridge.onPages(0, 1, curScrollRatio, rst.jumpLast ? true : false);
                        return;
                    }
                    document.body.style.transform = 'none';
                    var sw = measureTrueContentWidth();
                    var total = Math.max(1, Math.ceil((sw + colGap - 4) / stepW));
                    window.__rebookTotal = total;
                    var cur = 0;
                    if (rst.jumpLast) {
                        cur = total - 1;
                    } else if (rst.active) {
                        if (rst.savedTotal > 0 && rst.savedTotal === total && rst.page >= 0 && rst.page < total) {
                            cur = rst.page;
                        } else if (rst.ratio > 0) {
                            cur = Math.round(rst.ratio * (total - 1));
                        } else if (rst.page > 0) {
                            cur = Math.min(rst.page, total - 1);
                        }
                    } else if (prevTotal > 1 && prevTotal !== total) {
                        cur = Math.round((rst.ratio || 0) * (total - 1));
                    } else {
                        cur = Math.min(window.__rebookCur || 0, total - 1);
                    }
                    if (cur < 0) cur = 0;
                    if (cur >= total) cur = total - 1;
                    window.__rebookCur = cur;
                    window.__rebookApplyPageTransform(cur);
                    var frac = total > 1 ? (cur / (total - 1)) : 0;
                    if (window.RebookBridge) window.RebookBridge.onPages(cur, total, frac, rst.jumpLast ? true : false);
                };

                window.__rebookGoTo = function(idx) {
                    var total = window.__rebookTotal || 1;
                    var clamped = Math.max(0, Math.min(idx, total - 1));
                    var frac = total > 1 ? (clamped / (total - 1)) : 0;
                    window.__rebookRestore = { active: false, jumpLast: false, page: clamped, savedTotal: total, ratio: frac };
                    window.__rebookCur = clamped;
                    window.__rebookApplyPageTransform(clamped);
                    if (window.RebookBridge) window.RebookBridge.onPages(clamped, total, frac, true);
                };

                if (!window.__rebookScrollBound) {
                    window.__rebookScrollBound = true;
                    window.__rebookScrollTimer = null;
                    window.addEventListener('scroll', function() {
                        if (isPaged && !isVertical) return;
                        if (Date.now() < (window.__rebookSuppressScrollUntil || 0)) return;
                        if (window.__rebookRestore) {
                            window.__rebookRestore.active = false;
                            window.__rebookRestore.jumpLast = false;
                        }
                        if (window.__rebookScrollTimer) clearTimeout(window.__rebookScrollTimer);
                        window.__rebookScrollTimer = setTimeout(function() {
                            var maxScroll = Math.max(1, (document.documentElement.scrollHeight || document.body.scrollHeight || 0) - window.innerHeight);
                            var sf = Math.max(0, Math.min(1, (window.scrollY || 0) / maxScroll));
                            if (window.RebookBridge) window.RebookBridge.onPages(0, 1, sf, true);
                        }, 180);
                    }, { passive: true });
                }

                window.__rebookClearSelection = function() {
                    try {
                        var sel = window.getSelection();
                        if (sel) sel.removeAllRanges();
                    } catch (e) {}
                    window.__rebookSelAnchor = null;
                    var spans = document.querySelectorAll('span.__rebook_temp_sel');
                    for (var i = 0; i < spans.length; i++) {
                        var s = spans[i];
                        var p = s.parentNode;
                        if (p) {
                            while (s.firstChild) p.insertBefore(s.firstChild, s);
                            p.removeChild(s);
                            p.normalize();
                        }
                    }
                };

                function wrapRangeWithTempSel(range) {
                    if (!range || range.collapsed) return '';
                    var txt = range.toString().trim();
                    if (!txt) return '';
                    try {
                        var walker = document.createTreeWalker(
                            range.commonAncestorContainer.nodeType === 3 ? range.commonAncestorContainer.parentNode : range.commonAncestorContainer,
                            NodeFilter.SHOW_TEXT,
                            null
                        );
                        var nodes = [];
                        var n;
                        while ((n = walker.nextNode())) {
                            if (!n.nodeValue || !n.nodeValue.trim()) continue;
                            if (range.intersectsNode(n)) nodes.push(n);
                        }
                        for (var i = 0; i < nodes.length; i++) {
                            var tn = nodes[i];
                            var start = (tn === range.startContainer) ? range.startOffset : 0;
                            var end = (tn === range.endContainer) ? range.endOffset : tn.nodeValue.length;
                            if (end <= start) continue;
                            var sub = document.createRange();
                            sub.setStart(tn, start);
                            sub.setEnd(tn, end);
                            var sp = document.createElement('span');
                            sp.className = '__rebook_temp_sel';
                            sub.surroundContents(sp);
                        }
                    } catch (e) {}
                    return txt;
                }

                function expandToWordRange(node, offset) {
                    var r = document.createRange();
                    if (!node || node.nodeType !== 3) return null;
                    var text = node.nodeValue || '';
                    if (!text.length) return null;
                    var pos = Math.max(0, Math.min(offset, text.length - 1));
                    var s = pos;
                    var e = pos + 1;
                    var sep = /[\s\u00A0,.!?;:()\[\]{}"'“”‘’<>]/;
                    while (s > 0 && !sep.test(text.charAt(s - 1))) s--;
                    while (e < text.length && !sep.test(text.charAt(e))) e++;
                    r.setStart(node, s);
                    r.setEnd(node, e);
                    return r;
                }

                window.__rebookSelectAt = function(cx, cy) {
                    window.__rebookClearSelection();
                    var r = document.caretRangeFromPoint ? document.caretRangeFromPoint(cx, cy) : null;
                    if (!r || !r.startContainer) return;
                    var node = r.startContainer;
                    var off = r.startOffset;
                    if (node.nodeType !== 3) {
                        var tw = document.createTreeWalker(node, NodeFilter.SHOW_TEXT, null);
                        node = tw.nextNode();
                        off = 0;
                    }
                    if (!node) return;
                    var wr = expandToWordRange(node, off);
                    if (!wr) return;
                    window.__rebookSelAnchor = { node: wr.startContainer, start: wr.startOffset, end: wr.endOffset };
                    var txt = wrapRangeWithTempSel(wr);
                    if (txt && window.RebookBridge) {
                        window.RebookBridge.onTextSelected(txt);
                    }
                };

                window.__rebookExtendSelectTo = function(cx, cy) {
                    var anchor = window.__rebookSelAnchor;
                    if (!anchor || !anchor.node || !anchor.node.isConnected) return;
                    var r = document.caretRangeFromPoint ? document.caretRangeFromPoint(cx, cy) : null;
                    if (!r || !r.startContainer || r.startContainer.nodeType !== 3) return;
                    var targetNode = r.startContainer;
                    var targetOff = r.startOffset;

                    var spans = document.querySelectorAll('span.__rebook_temp_sel');
                    for (var i = 0; i < spans.length; i++) {
                        var s = spans[i];
                        var p = s.parentNode;
                        if (p) {
                            while (s.firstChild) p.insertBefore(s.firstChild, s);
                            p.removeChild(s);
                        }
                    }

                    try {
                        var cmpRangeA = document.createRange();
                        cmpRangeA.setStart(anchor.node, Math.min(anchor.start, anchor.node.nodeValue.length));
                        var cmpRangeB = document.createRange();
                        cmpRangeB.setStart(targetNode, Math.min(targetOff, targetNode.nodeValue.length));
                        var order = cmpRangeA.compareBoundaryPoints(Range.START_TO_START, cmpRangeB);

                        var finalRange = document.createRange();
                        if (order <= 0) {
                            finalRange.setStart(anchor.node, Math.min(anchor.start, anchor.node.nodeValue.length));
                            finalRange.setEnd(targetNode, Math.min(targetOff, targetNode.nodeValue.length));
                        } else {
                            finalRange.setStart(targetNode, Math.min(targetOff, targetNode.nodeValue.length));
                            finalRange.setEnd(anchor.node, Math.min(anchor.end, anchor.node.nodeValue.length));
                        }
                        var txt = wrapRangeWithTempSel(finalRange);
                        if (txt && window.RebookBridge) {
                            window.RebookBridge.onTextSelected(txt);
                        }
                    } catch (e) {}
                };

                window.__rebookHitAnnotationAt = function(cx, cy) {
                    var el = document.elementFromPoint(cx, cy);
                    while (el && el !== document.body) {
                        if (el.tagName && el.tagName.toLowerCase() === 'mark' && el.dataset && el.dataset.annId) {
                            return el.dataset.annId;
                        }
                        el = el.parentElement;
                    }
                    return '';
                };

                window.__rebookApplyAnnotations = function(jsonStr) {
                    var oldMarks = document.querySelectorAll('mark.__rebook_ann');
                    for (var i = 0; i < oldMarks.length; i++) {
                        var m = oldMarks[i];
                        var p = m.parentNode;
                        if (p) {
                            while (m.firstChild) p.insertBefore(m.firstChild, m);
                            p.removeChild(m);
                            p.normalize();
                        }
                    }
                    var list = [];
                    try { list = JSON.parse(jsonStr); } catch (e) { return; }
                    if (!list || !list.length) return;

                    for (var k = 0; k < list.length; k++) {
                        var ann = list[k];
                        var needle = ann.excerpt;
                        if (!needle) continue;
                        var walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null);
                        var tn;
                        while ((tn = walker.nextNode())) {
                            var val = tn.nodeValue;
                            if (!val) continue;
                            var idx = val.indexOf(needle);
                            if (idx >= 0) {
                                try {
                                    var r = document.createRange();
                                    r.setStart(tn, idx);
                                    r.setEnd(tn, idx + needle.length);
                                    var mk = document.createElement('mark');
                                    mk.className = '__rebook_ann';
                                    mk.dataset.annId = String(ann.id);
                                    if (ann.isUnderline) {
                                        mk.style.backgroundColor = 'transparent';
                                        mk.style.borderBottom = '2px solid ' + ann.ul;
                                    } else {
                                        mk.style.backgroundColor = ann.bg;
                                    }
                                    r.surroundContents(mk);
                                    break;
                                } catch (e) {}
                            }
                        }
                    }
                };

                // Schedule immediate + font-ready + image-load + ResizeObserver recomputation
                requestAnimationFrame(window.__rebookComputePages);
                if (document.fonts && document.fonts.ready) {
                    document.fonts.ready.then(function() {
                        requestAnimationFrame(window.__rebookComputePages);
                    });
                }
                if (!window.__rebookObserversBound) {
                    window.__rebookObserversBound = true;
                    var imgs = document.querySelectorAll('img');
                    for (var j = 0; j < imgs.length; j++) {
                        if (!imgs[j].complete) {
                            imgs[j].addEventListener('load', function() {
                                requestAnimationFrame(window.__rebookComputePages);
                            });
                        }
                    }
                    if (typeof ResizeObserver !== 'undefined') {
                        var ro = new ResizeObserver(function() {
                            requestAnimationFrame(window.__rebookComputePages);
                        });
                        ro.observe(document.documentElement);
                    }
                }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
        applyAnnotationsToWebView(wv)
    }

    fun goNext() {
        if (!latestIsPaged || latestIsVertical) {
            latestOnNextChapter()
            return
        }
        if (currentPageInChapter + 1 < totalPagesInChapter) {
            val next = currentPageInChapter + 1
            currentPageInChapter = next
            webViewRef.value?.evaluateJavascript("window.__rebookGoTo && window.__rebookGoTo($next);", null)
        } else {
            latestOnNextChapter()
        }
    }

    fun goPrev() {
        if (!latestIsPaged || latestIsVertical) {
            latestOnPrevChapter()
            return
        }
        if (currentPageInChapter > 0) {
            val prev = currentPageInChapter - 1
            currentPageInChapter = prev
            webViewRef.value?.evaluateJavascript("window.__rebookGoTo && window.__rebookGoTo($prev);", null)
        } else {
            latestOnPrevChapter()
        }
    }

    val latestApplyCssAndLayout by rememberUpdatedState { wv: WebView, jumpToLast: Boolean, force: Boolean, initRestore: Boolean ->
        applyCssAndLayout(
            wv = wv,
            jumpToLast = jumpToLast,
            force = force,
            initRestore = initRestore,
            restorePage = latestInitialPageIndex,
            restoreTotalPages = latestInitialTotalPages,
            restoreRatio = latestInitialChapterRatio
        )
    }
    val latestGoNext by rememberUpdatedState { goNext() }
    val latestGoPrev by rememberUpdatedState { goPrev() }

    // Re-apply CSS live whenever typography/theme/margin/mode settings change without duplicate execution
    LaunchedEffect(
        pageLoaded,
        settings.fontSizeSp,
        settings.lineHeightMultiplier,
        settings.paragraphSpacingDp,
        settings.letterSpacingSp,
        settings.marginLeftDp,
        settings.marginRightDp,
        settings.marginTopDp,
        settings.marginBottomDp,
        settings.epubColumnsPerScreen,
        settings.readingMode,
        settings.verticalTextMode,
        settings.textBold,
        settings.textItalic,
        settings.textUnderline,
        settings.backgroundImagePath,
        surfaceColors.background,
        surfaceColors.ink,
        surfaceColors.isDark
    ) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (pageLoaded) {
            // Post so WebView reflects updated Compose padding width/height before computing columns
            wv.post {
                applyCssAndLayout(wv, jumpToLast = false, force = false)
            }
        }
    }

    LaunchedEffect(pageLoaded, chapterAnnotations, surfaceColors.isDark) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (pageLoaded) {
            applyAnnotationsToWebView(wv)
        }
    }

    LaunchedEffect(hasActiveSelection) {
        if (!hasActiveSelection) {
            webViewRef.value?.evaluateJavascript("window.__rebookClearSelection && window.__rebookClearSelection();", null)
        }
    }

    LaunchedEffect(chapterUrl) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (lastLoadedChapterUrl == chapterUrl) return@LaunchedEffect
        lastLoadedChapterUrl = chapterUrl
        pageLoaded = false
        lastAppliedSignature = ""
        currentPageInChapter = latestInitialPageIndex.coerceAtLeast(0)
        totalPagesInChapter = latestInitialTotalPages.coerceAtLeast(1)
        wv.loadUrl(chapterUrl)
    }

    // Handle explicit in-chapter jumps (e.g. TOC / bookmark / search hit on the SAME chapter)
    LaunchedEffect(restoreEpoch) {
        if (restoreEpoch <= 0) return@LaunchedEffect
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (pageLoaded && lastLoadedChapterUrl == chapterUrl) {
            val jumpLast = latestLandOnLastPage
            if (jumpLast) latestOnConsumedLandOnLastPage()
            applyCssAndLayout(
                wv = wv,
                jumpToLast = jumpLast,
                force = true,
                initRestore = true,
                restorePage = latestInitialPageIndex,
                restoreTotalPages = latestInitialTotalPages,
                restoreRatio = latestInitialChapterRatio
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef.value?.let { wv ->
                wv.removeJavascriptInterface("RebookBridge")
                wv.stopLoading()
                wv.destroy()
            }
            webViewRef.value = null
        }
    }

    val tapSlopPx = with(density) { 18.dp.toPx() }
    val swipeThresholdPx = with(density) { 42.dp.toPx() }
    val padLeftDp = settings.marginLeftDp.coerceIn(0f, 120f).dp
    val padRightDp = settings.marginRightDp.coerceIn(0f, 120f).dp
    val padTopDp = (settings.marginTopDp + 12f).coerceIn(8f, 120f).dp
    val padBottomDp = (settings.marginBottomDp + 20f).coerceIn(12f, 120f).dp

    Box(
        modifier = modifier
            .fillMaxSize()
            // Handle taps & swipes on the outer margin padding area so screen edges ALWAYS turn pages
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val pagedNow = latestIsPaged && !latestIsVertical
                    if (!pagedNow) {
                        latestOnToggleHud()
                    } else {
                        val ratio = offset.x / size.width.coerceAtLeast(1).toFloat()
                        val rtlNow = latestIsRtl
                        when {
                            ratio < 0.28f -> if (rtlNow) latestGoNext() else latestGoPrev()
                            ratio > 0.72f -> if (rtlNow) latestGoPrev() else latestGoNext()
                            else -> latestOnToggleHud()
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                var accumDx = 0f
                detectHorizontalDragGestures(
                    onDragStart = { accumDx = 0f },
                    onHorizontalDrag = { _, dragAmount -> accumDx += dragAmount },
                    onDragEnd = {
                        val pagedNow = latestIsPaged && !latestIsVertical
                        if (pagedNow && abs(accumDx) >= swipeThresholdPx) {
                            val rtlNow = latestIsRtl
                            if (accumDx < 0f) {
                                if (rtlNow) latestGoPrev() else latestGoNext()
                            } else {
                                if (rtlNow) latestGoNext() else latestGoPrev()
                            }
                        }
                    }
                )
            }
            .padding(start = padLeftDp, end = padRightDp, top = padTopDp, bottom = padBottomDp)
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat().coerceAtLeast(tapSlopPx)
                RebookOriginalWebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    setBackgroundColor(
                        if (!settings.backgroundImagePath.isNullOrBlank()) android.graphics.Color.TRANSPARENT
                        else surfaceColors.background.toArgb()
                    )
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = !isPaged
                isLongClickable = false
                isHapticFeedbackEnabled = false
                setOnLongClickListener { true }

                this.settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = false
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    domStorageEnabled = false
                    builtInZoomControls = false
                    displayZoomControls = false
                    // Proper 1 CSS px == 1 Android dp viewport scaling (no DPR blow-up)
                    loadWithOverviewMode = false
                    useWideViewPort = true
                    // Allow WebView to reuse parsed fonts & CSS across chapter turns
                    cacheMode = WebSettings.LOAD_DEFAULT
                }

                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onPages(cur: Int, total: Int, scrollFraction: Float, persistPosition: Boolean) {
                            mainHandler.post {
                                currentPageInChapter = cur.coerceAtLeast(0)
                                totalPagesInChapter = total.coerceAtLeast(1)
                                latestOnPageStateChanged(
                                    currentPageInChapter,
                                    totalPagesInChapter,
                                    scrollFraction.coerceIn(0f, 1f),
                                    persistPosition
                                )
                            }
                        }

                        @JavascriptInterface
                        fun onTextSelected(text: String) {
                            mainHandler.post {
                                val cleaned = text.trim()
                                if (cleaned.isNotEmpty()) {
                                    latestOnTextSelected(cleaned)
                                }
                            }
                        }
                    },
                    "RebookBridge"
                )

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url ?: return true
                        return url.host != REBOOK_VIRTUAL_HOST
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val uri = request?.url ?: return super.shouldInterceptRequest(view, request)
                        if (uri.host != REBOOK_VIRTUAL_HOST) {
                            return super.shouldInterceptRequest(view, request)
                        }

                        val rawPath = Uri.decode(uri.encodedPath.orEmpty()).trimStart('/')
                        val normalizedRel = rawPath
                            .replace('\\', '/')
                            .split('/')
                            .filter { it.isNotEmpty() && it != "." }
                            .joinToString("/")

                        val found = latestServer.readEntryBytes(normalizedRel, sanitizeCss = true)
                        if (found != null) {
                            val (entryName, bytes) = found
                            val (mime, charset) = mimeTypeForPath(entryName)
                            return runCatching {
                                val outBytes = if (mime == "text/html") {
                                    patchHtmlViewportAndInlineCss(bytes)
                                } else {
                                    bytes
                                }
                                WebResourceResponse(mime, charset, ByteArrayInputStream(outBytes))
                            }.getOrNull()
                        }

                        val lower = normalizedRel.lowercase(Locale.US)
                        return if (lower.endsWith(".xhtml") || lower.endsWith(".html") || lower.endsWith(".htm")) {
                            val fallbackHtml = "<!doctype html><html><head><meta charset=\"utf-8\"></head><body></body></html>"
                            WebResourceResponse("text/html", "UTF-8", ByteArrayInputStream(fallbackHtml.toByteArray()))
                        } else {
                            WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (view != null) {
                            pageLoaded = true
                            val jumpLast = latestLandOnLastPage
                            if (jumpLast) latestOnConsumedLandOnLastPage()
                            latestApplyCssAndLayout(view, jumpLast, true, true)
                        }
                    }
                }

                var downX = 0f
                var downY = 0f
                var downTime = 0L
                var isLongPressSelecting = false
                var longPressRunnable: Runnable? = null

                fun cancelPendingLongPress() {
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    longPressRunnable = null
                }

                setOnTouchListener { v, ev ->
                    val wv = v as WebView
                    val dpr = density.density.coerceAtLeast(1f)
                    val pagedNow = latestIsPaged && !latestIsVertical
                    val rtlNow = latestIsRtl

                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.x
                            downY = ev.y
                            downTime = ev.eventTime
                            isLongPressSelecting = false
                            cancelPendingLongPress()

                            val cx = ev.x / dpr
                            val cy = ev.y / dpr
                            val r = Runnable {
                                isLongPressSelecting = true
                                wv.evaluateJavascript("window.__rebookSelectAt && window.__rebookSelectAt($cx, $cy);", null)
                            }
                            longPressRunnable = r
                            mainHandler.postDelayed(r, 420L)
                            pagedNow
                        }

                        MotionEvent.ACTION_MOVE -> {
                            val dx = ev.x - downX
                            val dy = ev.y - downY
                            if (isLongPressSelecting) {
                                val cx = ev.x / dpr
                                val cy = ev.y / dpr
                                wv.evaluateJavascript("window.__rebookExtendSelectTo && window.__rebookExtendSelectTo($cx, $cy);", null)
                                true
                            } else {
                                if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                                    cancelPendingLongPress()
                                }
                                pagedNow
                            }
                        }

                        MotionEvent.ACTION_UP -> {
                            cancelPendingLongPress()
                            if (isLongPressSelecting) {
                                isLongPressSelecting = false
                                return@setOnTouchListener true
                            }

                            val dx = ev.x - downX
                            val dy = ev.y - downY
                            val dt = ev.eventTime - downTime
                            val width = v.width.coerceAtLeast(1).toFloat()

                            if (abs(dx) < touchSlop && abs(dy) < touchSlop && dt < 380L) {
                                if (latestHasActiveSelection) {
                                    latestOnClearSelection()
                                    wv.evaluateJavascript("window.__rebookClearSelection && window.__rebookClearSelection();", null)
                                    return@setOnTouchListener true
                                }
                                val cx = ev.x / dpr
                                val cy = ev.y / dpr
                                val ratio = ev.x / width
                                wv.evaluateJavascript("window.__rebookHitAnnotationAt ? window.__rebookHitAnnotationAt($cx, $cy) : '';") { raw ->
                                    val idStr = raw?.trim()?.trim('"').orEmpty()
                                    val annId = idStr.toLongOrNull()
                                    if (annId != null) {
                                        latestOnAnnotationClicked(annId)
                                    } else if (!pagedNow) {
                                        latestOnToggleHud()
                                    } else {
                                        when {
                                            ratio < 0.28f -> if (rtlNow) latestGoNext() else latestGoPrev()
                                            ratio > 0.72f -> if (rtlNow) latestGoPrev() else latestGoNext()
                                            else -> latestOnToggleHud()
                                        }
                                    }
                                }
                                true
                            } else if (pagedNow && abs(dx) >= swipeThresholdPx && abs(dx) > abs(dy) * 1.15f) {
                                if (dx < 0f) {
                                    if (rtlNow) latestGoPrev() else latestGoNext()
                                } else {
                                    if (rtlNow) latestGoNext() else latestGoPrev()
                                }
                                true
                            } else {
                                pagedNow
                            }
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            cancelPendingLongPress()
                            isLongPressSelecting = false
                            pagedNow
                        }

                        else -> pagedNow
                    }
                }

                webViewRef.value = this
                lastLoadedChapterUrl = chapterUrl
                loadUrl(chapterUrl)
            }
        }
        )
    }
}

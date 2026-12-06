package com.rebook.app.ui.reader

import android.annotation.SuppressLint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.rebook.app.domain.model.Book
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.reader.EpubWebUnpacker
import com.rebook.app.reader.UnpackedEpubData
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.ReaderSurfaceColors
import java.io.File
import kotlin.math.abs

/**
 * Full EPUB 2/3 Original CSS Reader powered by:
 * 1) Rust + Rayon parallel ZIP extraction ([EpubWebUnpacker]) for instant local disk caching
 * 2) Hardware-accelerated Chromium WebView rendering 100% of publisher CSS (`@font-face`,
 *    tables, ruby annotations, blockquotes, indents, SVGs, vertical writing, multi-column pagination)
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun EpubOriginalCssReader(
    book: Book,
    currentChapterIndex: Int,
    settings: ReaderSettings,
    surfaceColors: ReaderSurfaceColors,
    effectivePageTurnDirection: PageTurnDirection,
    landOnLastPage: Boolean,
    onConsumedLandOnLastPage: () -> Unit,
    onPageStateChanged: (currentPage: Int, totalPages: Int) -> Unit,
    onNextChapter: () -> Unit,
    onPrevChapter: () -> Unit,
    onToggleHud: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val unpacked by produceState<UnpackedEpubData?>(initialValue = null, book.id, book.sourceUri) {
        value = EpubWebUnpacker.ensureUnpacked(context, book.id, book.sourceUri)
    }

    val data = unpacked
    if (data == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(color = surfaceColors.ink)
                Text(
                    text = tr("원본 CSS 리소스 병렬 압축 해제 중…", "Unpacking EPUB CSS resources…"),
                    color = surfaceColors.mutedInk,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
        return
    }

    val safeChapterIdx = currentChapterIndex.coerceIn(0, (data.chapterPaths.size - 1).coerceAtLeast(0))
    val chapterPath = data.chapterPaths[safeChapterIdx]
    val chapterUrl = remember(chapterPath) { Uri.fromFile(File(chapterPath)).toString() }

    val isPaged = settings.readingMode == ReadingMode.PAGED
    val isVertical = settings.verticalTextMode
    val isRtl = isVertical || effectivePageTurnDirection == PageTurnDirection.RTL

    var currentPageInChapter by remember(chapterPath) { mutableIntStateOf(0) }
    var totalPagesInChapter by remember(chapterPath) { mutableIntStateOf(1) }
    var pageLoaded by remember(chapterPath) { mutableStateOf(false) }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    fun applyCssAndLayout(wv: WebView, jumpToLast: Boolean = false) {
        val bgHex = String.format("#%06X", surfaceColors.background.toArgb() and 0xFFFFFF)
        val inkHex = String.format("#%06X", surfaceColors.ink.toArgb() and 0xFFFFFF)
        val padL = settings.marginLeftDp.toInt().coerceIn(0, 120)
        val padR = settings.marginRightDp.toInt().coerceIn(0, 120)
        val padT = (settings.marginTopDp + 12f).toInt().coerceIn(8, 120)
        val padB = (settings.marginBottomDp + 20f).toInt().coerceIn(12, 120)
        val zoomPct = ((settings.fontSizeSp / 17f) * 100f).toInt().coerceIn(70, 220)
        wv.settings.textZoom = zoomPct
        wv.setBackgroundColor(surfaceColors.background.toArgb())

        val cols = when (settings.epubColumnsPerScreen) {
            0 -> 0 // Auto in JS (2 if landscape else 1)
            else -> settings.epubColumnsPerScreen.coerceIn(1, 3)
        }
        val boldRule = if (settings.textBold) "font-weight: 700 !important;" else ""
        val italicRule = if (settings.textItalic) "font-style: italic !important;" else ""
        val underlineRule = if (settings.textUnderline) "text-decoration: underline !important;" else ""
        val writingRule = if (isVertical) "writing-mode: vertical-rl; -webkit-writing-mode: vertical-rl;" else ""
        val darkOverride = if (surfaceColors.isDark) {
            "body, p, div, span, li, td, th, h1, h2, h3, h4, h5, h6 { color: $inkHex !important; background-color: transparent !important; }"
        } else {
            "html, body { color: $inkHex; }"
        }

        val js = """
            (function() {
                var styleId = '__rebook_css_bridge';
                var existing = document.getElementById(styleId);
                if (!existing) {
                    existing = document.createElement('style');
                    existing.id = styleId;
                    (document.head || document.documentElement).appendChild(existing);
                }
                var isPaged = ${if (isPaged) "true" else "false"};
                var isVertical = ${if (isVertical) "true" else "false"};
                var vw = window.innerWidth || document.documentElement.clientWidth || 360;
                var vh = window.innerHeight || document.documentElement.clientHeight || 640;
                var reqCols = $cols;
                var effCols = reqCols === 0 ? (vw > vh ? 2 : 1) : reqCols;
                var gap = effCols > 1 ? 28 : 0;
                var colW = Math.max(80, Math.floor((vw - $padL - $padR - gap * (effCols - 1)) / effCols));

                var css = 'html, body { background-color: $bgHex !important; margin: 0 !important; box-sizing: border-box !important; $writingRule $boldRule $italicRule $underlineRule } '
                    + '$darkOverride '
                    + 'img, svg { max-width: 100% !important; max-height: ' + Math.max(120, vh - $padT - $padB - 8) + 'px !important; height: auto !important; object-fit: contain; break-inside: avoid; } '
                    + 'table { max-width: 100% !important; border-collapse: collapse; } ';

                if (isPaged && !isVertical) {
                    css += 'html { height: ' + vh + 'px !important; overflow: hidden !important; } '
                        + 'body { height: ' + vh + 'px !important; padding: ${padT}px ${padR}px ${padB}px ${padL}px !important; '
                        + 'column-width: ' + colW + 'px !important; -webkit-column-width: ' + colW + 'px !important; '
                        + 'column-gap: ' + (effCols > 1 ? gap : ($padL + $padR)) + 'px !important; '
                        + '-webkit-column-gap: ' + (effCols > 1 ? gap : ($padL + $padR)) + 'px !important; '
                        + 'column-fill: auto !important; overflow: hidden !important; } ';
                } else {
                    css += 'html { height: auto !important; overflow-y: auto !important; overflow-x: hidden !important; } '
                        + 'body { height: auto !important; padding: ${padT}px ${padR}px ${padB}px ${padL}px !important; } ';
                }
                existing.textContent = css;

                window.__rebookPageW = vw;
                window.__rebookComputePages = function() {
                    if (!isPaged || isVertical) {
                        window.__rebookTotal = 1;
                        if (window.RebookBridge) window.RebookBridge.onPages(0, 1);
                        return;
                    }
                    var sw = Math.max(document.documentElement.scrollWidth, document.body.scrollWidth, vw);
                    var total = Math.max(1, Math.ceil((sw - 2) / vw));
                    window.__rebookTotal = total;
                    var cur = ${if (jumpToLast) "total - 1" else "Math.min(window.__rebookCur || 0, total - 1)"};
                    window.__rebookCur = cur;
                    window.scrollTo(cur * vw, 0);
                    if (window.RebookBridge) window.RebookBridge.onPages(cur, total);
                };
                window.__rebookGoTo = function(idx) {
                    var total = window.__rebookTotal || 1;
                    var clamped = Math.max(0, Math.min(idx, total - 1));
                    window.__rebookCur = clamped;
                    window.scrollTo(clamped * (window.__rebookPageW || vw), 0);
                    if (window.RebookBridge) window.RebookBridge.onPages(clamped, total);
                };
                setTimeout(window.__rebookComputePages, 35);
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    fun goNext() {
        if (!isPaged || isVertical) {
            onNextChapter()
            return
        }
        if (currentPageInChapter + 1 < totalPagesInChapter) {
            val next = currentPageInChapter + 1
            currentPageInChapter = next
            webViewRef.value?.evaluateJavascript("window.__rebookGoTo && window.__rebookGoTo($next);", null)
        } else {
            onNextChapter()
        }
    }

    fun goPrev() {
        if (!isPaged || isVertical) {
            onPrevChapter()
            return
        }
        if (currentPageInChapter > 0) {
            val prev = currentPageInChapter - 1
            currentPageInChapter = prev
            webViewRef.value?.evaluateJavascript("window.__rebookGoTo && window.__rebookGoTo($prev);", null)
        } else {
            onPrevChapter()
        }
    }

    // Re-apply CSS live whenever typography/theme/margin/mode settings change without reloading HTML
    LaunchedEffect(
        pageLoaded,
        settings.fontSizeSp,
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
        surfaceColors.background,
        surfaceColors.ink,
        surfaceColors.isDark
    ) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (pageLoaded) {
            applyCssAndLayout(wv, jumpToLast = false)
        }
    }

    // Load new chapter URL when chapter changes
    LaunchedEffect(chapterUrl) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        pageLoaded = false
        currentPageInChapter = 0
        totalPagesInChapter = 1
        wv.loadUrl(chapterUrl)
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

    val tapSlopPx = with(density) { 16.dp.toPx() }
    val swipeThresholdPx = with(density) { 48.dp.toPx() }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                setBackgroundColor(surfaceColors.background.toArgb())
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = !isPaged

                this.settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = true
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = true
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = false
                    domStorageEnabled = false
                    builtInZoomControls = false
                    displayZoomControls = false
                    loadWithOverviewMode = true
                    useWideViewPort = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }

                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onPages(cur: Int, total: Int) {
                            mainHandler.post {
                                currentPageInChapter = cur.coerceAtLeast(0)
                                totalPagesInChapter = total.coerceAtLeast(1)
                                onPageStateChanged(currentPageInChapter, totalPagesInChapter)
                            }
                        }
                    },
                    "RebookBridge"
                )

                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val url = request?.url?.toString().orEmpty()
                        // Allow internal chapter anchors/files; block external web navigation
                        return !url.startsWith("file://")
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (view != null) {
                            pageLoaded = true
                            val jumpLast = landOnLastPage
                            if (jumpLast) onConsumedLandOnLastPage()
                            applyCssAndLayout(view, jumpToLast = jumpLast)
                        }
                    }
                }

                var downX = 0f
                var downY = 0f
                var downTime = 0L
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = ev.x
                            downY = ev.y
                            downTime = ev.eventTime
                            false
                        }
                        MotionEvent.ACTION_UP -> {
                            val dx = ev.x - downX
                            val dy = ev.y - downY
                            val dt = ev.eventTime - downTime
                            val width = v.width.coerceAtLeast(1).toFloat()

                            if (abs(dx) < tapSlopPx && abs(dy) < tapSlopPx && dt < 350L) {
                                if (!isPaged) {
                                    onToggleHud()
                                } else {
                                    val ratio = ev.x / width
                                    when {
                                        ratio < 0.28f -> if (isRtl) goNext() else goPrev()
                                        ratio > 0.72f -> if (isRtl) goPrev() else goNext()
                                        else -> onToggleHud()
                                    }
                                }
                                true
                            } else if (isPaged && abs(dx) >= swipeThresholdPx && abs(dx) > abs(dy) * 1.15f) {
                                if (dx < 0f) {
                                    if (isRtl) goPrev() else goNext()
                                } else {
                                    if (isRtl) goNext() else goPrev()
                                }
                                true
                            } else {
                                false
                            }
                        }
                        else -> isPaged && !isVertical && ev.actionMasked == MotionEvent.ACTION_MOVE
                    }
                }

                webViewRef.value = this
                loadUrl(chapterUrl)
            }
        }
    )
}

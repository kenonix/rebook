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
import com.rebook.app.reader.EpubWebUnpacker
import com.rebook.app.reader.UnpackedEpubData
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.theme.ReaderSurfaceColors
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.abs

private const val REBOOK_VIRTUAL_HOST = "rebook.local"
private const val REBOOK_VIRTUAL_ORIGIN = "https://$REBOOK_VIRTUAL_HOST"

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

private fun injectViewportMeta(htmlBytes: ByteArray): ByteArray {
    val html = String(htmlBytes, Charsets.UTF_8)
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

private fun buildVirtualChapterUrl(rootDir: File, chapterFile: File): String {
    val rootCanonical = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
    val fileCanonical = runCatching { chapterFile.canonicalPath }.getOrDefault(chapterFile.absolutePath)
    val rel = if (fileCanonical.startsWith(rootCanonical)) {
        fileCanonical.removePrefix(rootCanonical).trimStart(File.separatorChar)
    } else {
        chapterFile.name
    }
    val encodedPath = rel
        .replace(File.separatorChar, '/')
        .split('/')
        .filter { it.isNotEmpty() }
        .joinToString("/") { Uri.encode(it) }
    return "$REBOOK_VIRTUAL_ORIGIN/$encodedPath"
}

private fun buildLowercaseFileIndex(rootDir: File): Map<String, File> {
    val rootCanonical = runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
    val map = HashMap<String, File>()
    rootDir.walkTopDown().forEach { f ->
        if (f.isFile) {
            val c = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            if (c.startsWith(rootCanonical)) {
                val rel = c.removePrefix(rootCanonical).trimStart(File.separatorChar)
                    .replace(File.separatorChar, '/')
                map[rel.lowercase(Locale.US)] = f
            }
        }
    }
    return map
}

private fun argbLongToCssRgba(argb: Long): String {
    val a = ((argb ushr 24) and 0xFF) / 255.0
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", r, g, b, a)
}

/**
 * Full EPUB 2/3 Original CSS Reader powered by:
 * 1) Rust + Rayon parallel ZIP extraction ([EpubWebUnpacker]) for instant local disk caching
 * 2) Virtual HTTPS local asset serving (`https://rebook.local/`) with case-insensitive fallback
 *    to eliminate `file://` `net::ERR_FILE_NOT_FOUND` errors
 * 3) GPU `translate3d` multi-column pagination + Rebook native reader selection/annotation bridge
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

    val rootDir = remember(data.rootDir) { File(data.rootDir) }
    val canonicalRoot = remember(data.rootDir) {
        runCatching { rootDir.canonicalPath }.getOrDefault(rootDir.absolutePath)
    }
    val lowerFileIndex = remember(data.rootDir, data.chapterPaths.size) {
        buildLowercaseFileIndex(rootDir)
    }

    val safeChapterIdx = currentChapterIndex.coerceIn(0, (data.chapterPaths.size - 1).coerceAtLeast(0))
    val chapterPath = data.chapterPaths[safeChapterIdx]
    val chapterUrl = remember(data.rootDir, chapterPath) {
        buildVirtualChapterUrl(rootDir, File(chapterPath))
    }

    val isPaged = settings.readingMode == ReadingMode.PAGED
    val isVertical = settings.verticalTextMode
    val isRtl = isVertical || effectivePageTurnDirection == PageTurnDirection.RTL

    var currentPageInChapter by remember(chapterPath) { mutableIntStateOf(0) }
    var totalPagesInChapter by remember(chapterPath) { mutableIntStateOf(1) }
    var pageLoaded by remember(chapterPath) { mutableStateOf(false) }

    val webViewRef = remember { mutableStateOf<WebView?>(null) }

    // Keep latest Compose states/callbacks accessible from WebView listeners without stale closures
    val latestIsPaged by rememberUpdatedState(isPaged)
    val latestIsVertical by rememberUpdatedState(isVertical)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val latestLandOnLastPage by rememberUpdatedState(landOnLastPage)
    val latestOnConsumedLandOnLastPage by rememberUpdatedState(onConsumedLandOnLastPage)
    val latestOnPageStateChanged by rememberUpdatedState(onPageStateChanged)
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
            if (ann.type == AnnotationType.BOOKMARK || ann.type == AnnotationType.POST_IT || ann.type == AnnotationType.READING_LINE || ann.type == AnnotationType.NOTE_MEMO) continue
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

    fun applyCssAndLayout(wv: WebView, jumpToLast: Boolean = false) {
        val bgHex = String.format("#%06X", surfaceColors.background.toArgb() and 0xFFFFFF)
        val inkHex = String.format("#%06X", surfaceColors.ink.toArgb() and 0xFFFFFF)
        val padL = settings.marginLeftDp.toInt().coerceIn(0, 120)
        val padR = settings.marginRightDp.toInt().coerceIn(0, 120)
        val padT = (settings.marginTopDp + 12f).toInt().coerceIn(8, 120)
        val padB = (settings.marginBottomDp + 20f).toInt().coerceIn(12, 120)
        val fontSp = settings.fontSizeSp.coerceIn(12f, 40f)
        val zoomPct = ((fontSp / 16f) * 100f).toInt().coerceIn(85, 260)
        wv.settings.defaultFontSize = 16
        wv.settings.minimumFontSize = (fontSp * 0.72f).toInt().coerceIn(12, 26)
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

        val dpr = density.density.coerceAtLeast(1f)
        val viewWDp = (wv.width / dpr).toInt()
        val viewHDp = (wv.height / dpr).toInt()

        val js = """
            (function() {
                // Ensure 1 CSS px == 1 Android dp so left/right margin ratios match exact dp settings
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
                var vw = ($viewWDp > 0) ? $viewWDp : (window.innerWidth || document.documentElement.clientWidth || 360);
                var vh = ($viewHDp > 0) ? $viewHDp : (window.innerHeight || document.documentElement.clientHeight || 640);
                var padL = $padL;
                var padR = $padR;
                var padT = $padT;
                var padB = $padB;
                // Keep margins proportional and prevent negative content width on narrow screens
                var maxTotalH = Math.max(0, vw - 120);
                if (padL + padR > maxTotalH && (padL + padR) > 0) {
                    var hs = maxTotalH / (padL + padR);
                    padL = Math.floor(padL * hs);
                    padR = Math.floor(padR * hs);
                }
                var innerW = Math.max(120, vw - padL - padR);
                var innerH = Math.max(120, vh - padT - padB);

                var reqCols = $cols;
                var effCols = reqCols === 0 ? (vw > vh ? 2 : 1) : reqCols;
                var colGap = effCols > 1 ? 28 : 32;
                var colW = Math.max(80, Math.floor((innerW - (effCols > 1 ? colGap * (effCols - 1) : 0)) / effCols));
                var effInnerW = colW * effCols + (effCols > 1 ? colGap * (effCols - 1) : 0);
                var stepW = effInnerW + colGap;

                var css = 'html, body { background-color: $bgHex !important; box-sizing: border-box !important; '
                    + '-webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; '
                    + '-webkit-tap-highlight-color: transparent !important; $writingRule $boldRule $italicRule $underlineRule } '
                    + '* { -webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; } '
                    + '$darkOverride '
                    + 'img, svg { max-width: 100% !important; max-height: ' + Math.max(120, innerH - 8) + 'px !important; height: auto !important; object-fit: contain; break-inside: avoid; } '
                    + 'table { max-width: 100% !important; border-collapse: collapse; } '
                    + '.__rebook_temp_sel { background-color: rgba(59, 130, 246, 0.30) !important; border-radius: 3px; } '
                    + 'mark.__rebook_ann { color: inherit !important; border-radius: 2px; padding: 0 1px; } ';

                if (isPaged && !isVertical) {
                    css += 'html { width: ' + vw + 'px !important; height: ' + vh + 'px !important; '
                        + 'margin: 0 !important; padding: ' + padT + 'px ' + padR + 'px ' + padB + 'px ' + padL + 'px !important; '
                        + 'overflow: hidden !important; position: relative !important; '
                        + 'clip-path: inset(' + padT + 'px ' + padR + 'px ' + padB + 'px ' + padL + 'px); } '
                        + 'body { width: ' + effInnerW + 'px !important; min-width: ' + effInnerW + 'px !important; max-width: none !important; '
                        + 'height: ' + innerH + 'px !important; margin: 0 !important; padding: 0 !important; '
                        + 'column-width: ' + colW + 'px !important; -webkit-column-width: ' + colW + 'px !important; '
                        + 'column-gap: ' + colGap + 'px !important; -webkit-column-gap: ' + colGap + 'px !important; '
                        + 'column-fill: auto !important; overflow: visible !important; will-change: transform; } ';
                } else {
                    css += 'html { width: ' + vw + 'px !important; height: auto !important; margin: 0 !important; padding: 0 !important; '
                        + 'overflow-y: auto !important; overflow-x: hidden !important; clip-path: none !important; } '
                        + 'body { width: ' + vw + 'px !important; max-width: ' + vw + 'px !important; height: auto !important; '
                        + 'margin: 0 !important; padding: ' + padT + 'px ' + padR + 'px ' + padB + 'px ' + padL + 'px !important; '
                        + 'transform: none !important; overflow: visible !important; } ';
                }
                existing.textContent = css;

                window.__rebookStepW = stepW;
                window.__rebookApplyPageTransform = function(pageIdx) {
                    if (!isPaged || isVertical) {
                        document.body.style.transform = 'none';
                        return;
                    }
                    document.body.style.transform = 'translate3d(' + (-pageIdx * stepW) + 'px, 0, 0)';
                };

                window.__rebookComputePages = function() {
                    if (!isPaged || isVertical) {
                        window.__rebookTotal = 1;
                        window.__rebookCur = 0;
                        document.body.style.transform = 'none';
                        if (window.RebookBridge) window.RebookBridge.onPages(0, 1);
                        return;
                    }
                    document.body.style.transform = 'none';
                    var sw = Math.max(document.body.scrollWidth, effInnerW);
                    var total = Math.max(1, Math.ceil((sw + colGap - 2) / stepW));
                    window.__rebookTotal = total;
                    var cur = ${if (jumpToLast) "total - 1" else "Math.min(window.__rebookCur || 0, total - 1)"};
                    if (cur < 0) cur = 0;
                    window.__rebookCur = cur;
                    window.__rebookApplyPageTransform(cur);
                    if (window.RebookBridge) window.RebookBridge.onPages(cur, total);
                };

                window.__rebookGoTo = function(idx) {
                    var total = window.__rebookTotal || 1;
                    var clamped = Math.max(0, Math.min(idx, total - 1));
                    window.__rebookCur = clamped;
                    window.__rebookApplyPageTransform(clamped);
                    if (window.RebookBridge) window.RebookBridge.onPages(clamped, total);
                };

                // Clear any native selection and custom Rebook temporary selection highlight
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

                    // Unwrap previous temporary highlight without losing anchor reference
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
                    // Remove previous annotation marks first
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

                setTimeout(window.__rebookComputePages, 40);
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

    // Re-apply annotations whenever highlights/underlines change
    LaunchedEffect(pageLoaded, chapterAnnotations, surfaceColors.isDark) {
        val wv = webViewRef.value ?: return@LaunchedEffect
        if (pageLoaded) {
            applyAnnotationsToWebView(wv)
        }
    }

    // Clear WebView temporary highlight when ReaderScreen dismisses its toolbar
    LaunchedEffect(hasActiveSelection) {
        if (!hasActiveSelection) {
            webViewRef.value?.evaluateJavascript("window.__rebookClearSelection && window.__rebookClearSelection();", null)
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

    val tapSlopPx = with(density) { 18.dp.toPx() }
    val swipeThresholdPx = with(density) { 42.dp.toPx() }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { ctx ->
            val touchSlop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat().coerceAtLeast(tapSlopPx)
            RebookOriginalWebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setLayerType(View.LAYER_TYPE_HARDWARE, null)
                setInitialScale(100)
                setBackgroundColor(surfaceColors.background.toArgb())
                isHorizontalScrollBarEnabled = false
                isVerticalScrollBarEnabled = !isPaged
                isLongClickable = false
                isHapticFeedbackEnabled = false
                setOnLongClickListener { true }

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
                    loadWithOverviewMode = false
                    useWideViewPort = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                }

                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onPages(cur: Int, total: Int) {
                            mainHandler.post {
                                currentPageInChapter = cur.coerceAtLeast(0)
                                totalPagesInChapter = total.coerceAtLeast(1)
                                latestOnPageStateChanged(currentPageInChapter, totalPagesInChapter)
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
                        // Allow navigation within our virtual EPUB host; block external internet navigation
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

                        var target: File? = null
                        if (normalizedRel.isNotEmpty()) {
                            val direct = File(rootDir, normalizedRel)
                            val directCanonical = runCatching { direct.canonicalPath }.getOrNull()
                            if (directCanonical != null && directCanonical.startsWith(canonicalRoot) && direct.isFile) {
                                target = direct
                            } else {
                                // Case-insensitive fallback (common in Windows-authored EPUBs)
                                target = lowerFileIndex[normalizedRel.lowercase(Locale.US)]
                                    ?: lowerFileIndex[normalizedRel.substringAfterLast('/').lowercase(Locale.US)]
                            }
                        }

                        if (target != null && target.isFile) {
                            val (mime, charset) = mimeTypeForPath(target.name)
                            return runCatching {
                                if (mime == "text/html") {
                                    val patched = injectViewportMeta(target.readBytes())
                                    WebResourceResponse(mime, charset, ByteArrayInputStream(patched))
                                } else {
                                    WebResourceResponse(mime, charset, FileInputStream(target))
                                }
                            }.getOrNull()
                        }

                        // Graceful fallback instead of raw Chromium net::ERR_FILE_NOT_FOUND error page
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
                            applyCssAndLayout(view, jumpToLast = jumpLast)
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
                            // In paged mode consume ACTION_DOWN so Chromium never starts native scroll/selection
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
                                // Check if user tapped an existing highlight/underline first
                                wv.evaluateJavascript("window.__rebookHitAnnotationAt ? window.__rebookHitAnnotationAt($cx, $cy) : '';") { raw ->
                                    val idStr = raw?.trim()?.trim('"').orEmpty()
                                    val annId = idStr.toLongOrNull()
                                    if (annId != null) {
                                        latestOnAnnotationClicked(annId)
                                    } else if (!pagedNow) {
                                        latestOnToggleHud()
                                    } else {
                                        when {
                                            ratio < 0.28f -> if (rtlNow) goNext() else goPrev()
                                            ratio > 0.72f -> if (rtlNow) goPrev() else goNext()
                                            else -> latestOnToggleHud()
                                        }
                                    }
                                }
                                true
                            } else if (pagedNow && abs(dx) >= swipeThresholdPx && abs(dx) > abs(dy) * 1.15f) {
                                if (dx < 0f) {
                                    if (rtlNow) goPrev() else goNext()
                                } else {
                                    if (rtlNow) goNext() else goPrev()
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
                loadUrl(chapterUrl)
            }
        }
    )
}

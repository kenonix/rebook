package com.rebook.app.domain.model

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class VerticalAlignMode(val labelKo: String, val labelEn: String) {
    TOP("위쪽", "Top"),
    CENTER("가운데", "Center"),
    BOTTOM("아래쪽", "Bottom")
}

/**
 * Optional in-book typography / spacing / layout settings attached to a [CustomThemePreset].
 * Every field is nullable: only non-null fields are applied when the user selects the theme,
 * leaving all unselected settings untouched.
 */
data class ReaderTypographyPreset(
    val fontFamily: ReaderFontFamily? = null,
    val customFontName: String? = null,
    val customFontPath: String? = null,
    val fontSizeSp: Float? = null,
    val letterSpacingSp: Float? = null,
    val lineHeightMultiplier: Float? = null,
    val paragraphSpacingDp: Float? = null,
    val marginLeftDp: Float? = null,
    val marginRightDp: Float? = null,
    val marginTopDp: Float? = null,
    val marginBottomDp: Float? = null,
    val textAlignMode: TextAlignMode? = null,
    val textBold: Boolean? = null,
    val textItalic: Boolean? = null,
    val textUnderline: Boolean? = null,
    val textShadow: Boolean? = null,
    val textAntiAlias: Boolean? = null,
    val breakByCharacter: Boolean? = null,
    val tightSpacing: Boolean? = null,
    val verticalAlignMode: VerticalAlignMode? = null,
    val verticalTextMode: Boolean? = null,
    val readingMode: ReadingMode? = null,
    val epubColumnsPerScreen: Int? = null,
    val epubCenterEachColumn: Boolean? = null,
    val epubOriginalCssMode: Boolean? = null,
    val splitLongParagraphsInPaged: Boolean? = null,
    val warmthAlpha: Float? = null
) {
    val hasFont: Boolean
        get() = fontFamily != null || !customFontName.isNullOrBlank() || !customFontPath.isNullOrBlank()

    val hasMargins: Boolean
        get() = marginLeftDp != null || marginRightDp != null || marginTopDp != null || marginBottomDp != null

    val hasTextStyle: Boolean
        get() = textAlignMode != null || textBold != null || textItalic != null ||
            textUnderline != null || textShadow != null || textAntiAlias != null ||
            breakByCharacter != null || tightSpacing != null ||
            verticalAlignMode != null || verticalTextMode != null

    val hasLayout: Boolean
        get() = readingMode != null || epubColumnsPerScreen != null ||
            epubCenterEachColumn != null || epubOriginalCssMode != null ||
            splitLongParagraphsInPaged != null || warmthAlpha != null

    val hasAny: Boolean
        get() = hasFont || fontSizeSp != null || letterSpacingSp != null ||
            lineHeightMultiplier != null || paragraphSpacingDp != null ||
            hasMargins || hasTextStyle || hasLayout

    fun shortSummary(isEnglish: Boolean = false): String {
        val tags = mutableListOf<String>()
        if (letterSpacingSp != null) tags.add(if (isEnglish) "Tracking" else "자간")
        if (fontSizeSp != null) tags.add(if (isEnglish) "Size" else "크기")
        if (lineHeightMultiplier != null) tags.add(if (isEnglish) "Line" else "줄간격")
        if (paragraphSpacingDp != null) tags.add(if (isEnglish) "Para" else "문단")
        if (hasMargins) tags.add(if (isEnglish) "Margin" else "여백")
        if (hasFont) tags.add(if (isEnglish) "Font" else "글꼴")
        if (hasTextStyle) tags.add(if (isEnglish) "Style" else "스타일")
        if (hasLayout) tags.add(if (isEnglish) "Layout" else "보기")
        if (tags.isEmpty()) return ""
        return if (tags.size <= 3) {
            tags.joinToString("·")
        } else {
            val head = tags.take(2).joinToString("·")
            if (isEnglish) "$head +${tags.size - 2}" else "$head 외 ${tags.size - 2}"
        }
    }

    fun applyTo(
        settings: ReaderSettings,
        resolveFontByName: (String?) -> String? = { null }
    ): ReaderSettings {
        if (!hasAny) return settings
        val newLeft = marginLeftDp ?: settings.marginLeftDp
        val newRight = marginRightDp ?: settings.marginRightDp
        val newTop = marginTopDp ?: settings.marginTopDp
        val newBottom = marginBottomDp ?: settings.marginBottomDp

        val newFontFamily = if (hasFont) (fontFamily ?: settings.fontFamily) else settings.fontFamily
        val newCustomFontPath = if (hasFont) {
            val byDirectPath = customFontPath?.takeIf { it.isNotBlank() && File(it).isFile }
            val byName = resolveFontByName(customFontName ?: customFontPath?.substringAfterLast('/'))
            when {
                byDirectPath != null -> byDirectPath
                byName != null -> byName
                !customFontName.isNullOrBlank() || !customFontPath.isNullOrBlank() -> settings.customFontPath
                else -> null
            }
        } else {
            settings.customFontPath
        }

        return settings.copy(
            fontFamily = newFontFamily,
            customFontPath = newCustomFontPath,
            fontSizeSp = fontSizeSp?.coerceIn(12f, 34f) ?: settings.fontSizeSp,
            letterSpacingSp = letterSpacingSp?.coerceIn(-0.5f, 4.0f) ?: settings.letterSpacingSp,
            lineHeightMultiplier = lineHeightMultiplier?.coerceIn(1.1f, 2.4f) ?: settings.lineHeightMultiplier,
            paragraphSpacingDp = paragraphSpacingDp?.coerceIn(0f, 200f) ?: settings.paragraphSpacingDp,
            marginLeftDp = newLeft.coerceIn(0f, 200f),
            marginRightDp = newRight.coerceIn(0f, 200f),
            marginTopDp = newTop.coerceIn(0f, 200f),
            marginBottomDp = newBottom.coerceIn(0f, 200f),
            horizontalMarginDp = if (hasMargins) ((newLeft + newRight) / 2f).coerceIn(0f, 200f) else settings.horizontalMarginDp,
            verticalMarginDp = if (hasMargins) ((newTop + newBottom) / 2f).coerceIn(0f, 200f) else settings.verticalMarginDp,
            textAlignMode = textAlignMode ?: settings.textAlignMode,
            textBold = textBold ?: settings.textBold,
            textItalic = textItalic ?: settings.textItalic,
            textUnderline = textUnderline ?: settings.textUnderline,
            textShadow = textShadow ?: settings.textShadow,
            textAntiAlias = textAntiAlias ?: settings.textAntiAlias,
            breakByCharacter = breakByCharacter ?: settings.breakByCharacter,
            tightSpacing = tightSpacing ?: settings.tightSpacing,
            verticalAlignMode = verticalAlignMode ?: settings.verticalAlignMode,
            verticalTextMode = verticalTextMode ?: settings.verticalTextMode,
            readingMode = readingMode ?: settings.readingMode,
            epubColumnsPerScreen = epubColumnsPerScreen?.coerceIn(0, 3) ?: settings.epubColumnsPerScreen,
            epubCenterEachColumn = epubCenterEachColumn ?: settings.epubCenterEachColumn,
            epubOriginalCssMode = epubOriginalCssMode ?: settings.epubOriginalCssMode,
            splitLongParagraphsInPaged = splitLongParagraphsInPaged ?: settings.splitLongParagraphsInPaged,
            warmthAlpha = warmthAlpha?.coerceIn(0f, 0.35f) ?: settings.warmthAlpha
        )
    }
}

data class CustomThemePreset(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val isAppTheme: Boolean,
    val backgroundHex: Long,
    val textHex: Long,
    val accentHex: Long,
    val isDark: Boolean,
    val typography: ReaderTypographyPreset? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

object CustomThemeCodec {
    fun encodeList(presets: List<CustomThemePreset>): String {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(encodeOne(p))
        }
        return arr.toString(2)
    }

    fun encodeOne(p: CustomThemePreset): JSONObject = JSONObject().apply {
        put("id", p.id)
        put("name", p.name)
        put("isAppTheme", p.isAppTheme)
        put("backgroundHex", String.format("#%08X", p.backgroundHex.toInt()))
        put("textHex", String.format("#%08X", p.textHex.toInt()))
        put("accentHex", String.format("#%08X", p.accentHex.toInt()))
        put("isDark", p.isDark)
        put("updatedAt", p.updatedAt)
        val typo = p.typography
        if (typo != null && typo.hasAny) {
            put("typography", encodeTypography(typo))
        }
    }

    private fun encodeTypography(t: ReaderTypographyPreset): JSONObject = JSONObject().apply {
        t.fontFamily?.let { put("fontFamily", it.name) }
        t.customFontName?.takeIf { it.isNotBlank() }?.let { put("customFontName", it) }
        t.customFontPath?.takeIf { it.isNotBlank() }?.let { put("customFontPath", it) }
        t.fontSizeSp?.let { put("fontSizeSp", it.toDouble()) }
        t.letterSpacingSp?.let { put("letterSpacingSp", it.toDouble()) }
        t.lineHeightMultiplier?.let { put("lineHeightMultiplier", it.toDouble()) }
        t.paragraphSpacingDp?.let { put("paragraphSpacingDp", it.toDouble()) }
        t.marginLeftDp?.let { put("marginLeftDp", it.toDouble()) }
        t.marginRightDp?.let { put("marginRightDp", it.toDouble()) }
        t.marginTopDp?.let { put("marginTopDp", it.toDouble()) }
        t.marginBottomDp?.let { put("marginBottomDp", it.toDouble()) }
        t.textAlignMode?.let { put("textAlignMode", it.name) }
        t.textBold?.let { put("textBold", it) }
        t.textItalic?.let { put("textItalic", it) }
        t.textUnderline?.let { put("textUnderline", it) }
        t.textShadow?.let { put("textShadow", it) }
        t.textAntiAlias?.let { put("textAntiAlias", it) }
        t.breakByCharacter?.let { put("breakByCharacter", it) }
        t.tightSpacing?.let { put("tightSpacing", it) }
        t.verticalAlignMode?.let { put("verticalAlignMode", it.name) }
        t.verticalTextMode?.let { put("verticalTextMode", it) }
        t.readingMode?.let { put("readingMode", it.name) }
        t.epubColumnsPerScreen?.let { put("epubColumnsPerScreen", it) }
        t.epubCenterEachColumn?.let { put("epubCenterEachColumn", it) }
        t.epubOriginalCssMode?.let { put("epubOriginalCssMode", it) }
        t.splitLongParagraphsInPaged?.let { put("splitLongParagraphsInPaged", it) }
        t.warmthAlpha?.let { put("warmthAlpha", it.toDouble()) }
    }

    private fun decodeTypography(obj: JSONObject?): ReaderTypographyPreset? {
        if (obj == null) return null
        fun optFloatOrNull(key: String): Float? =
            if (obj.has(key) && !obj.isNull(key)) obj.optDouble(key).toFloat().takeIf { it.isFinite() } else null
        fun optBoolOrNull(key: String): Boolean? =
            if (obj.has(key) && !obj.isNull(key)) obj.optBoolean(key) else null
        fun optIntOrNull(key: String): Int? =
            if (obj.has(key) && !obj.isNull(key)) obj.optInt(key) else null
        fun optStrOrNull(key: String): String? =
            if (obj.has(key) && !obj.isNull(key)) obj.optString(key).ifBlank { null } else null

        val preset = ReaderTypographyPreset(
            fontFamily = optStrOrNull("fontFamily")?.let { runCatching { ReaderFontFamily.valueOf(it) }.getOrNull() },
            customFontName = optStrOrNull("customFontName"),
            customFontPath = optStrOrNull("customFontPath"),
            fontSizeSp = optFloatOrNull("fontSizeSp"),
            letterSpacingSp = optFloatOrNull("letterSpacingSp"),
            lineHeightMultiplier = optFloatOrNull("lineHeightMultiplier"),
            paragraphSpacingDp = optFloatOrNull("paragraphSpacingDp"),
            marginLeftDp = optFloatOrNull("marginLeftDp"),
            marginRightDp = optFloatOrNull("marginRightDp"),
            marginTopDp = optFloatOrNull("marginTopDp"),
            marginBottomDp = optFloatOrNull("marginBottomDp"),
            textAlignMode = optStrOrNull("textAlignMode")?.let { runCatching { TextAlignMode.valueOf(it) }.getOrNull() },
            textBold = optBoolOrNull("textBold"),
            textItalic = optBoolOrNull("textItalic"),
            textUnderline = optBoolOrNull("textUnderline"),
            textShadow = optBoolOrNull("textShadow"),
            textAntiAlias = optBoolOrNull("textAntiAlias"),
            breakByCharacter = optBoolOrNull("breakByCharacter"),
            tightSpacing = optBoolOrNull("tightSpacing"),
            verticalAlignMode = optStrOrNull("verticalAlignMode")?.let { runCatching { VerticalAlignMode.valueOf(it) }.getOrNull() },
            verticalTextMode = optBoolOrNull("verticalTextMode"),
            readingMode = optStrOrNull("readingMode")?.let { runCatching { ReadingMode.valueOf(it) }.getOrNull() },
            epubColumnsPerScreen = optIntOrNull("epubColumnsPerScreen"),
            epubCenterEachColumn = optBoolOrNull("epubCenterEachColumn"),
            epubOriginalCssMode = optBoolOrNull("epubOriginalCssMode"),
            splitLongParagraphsInPaged = optBoolOrNull("splitLongParagraphsInPaged"),
            warmthAlpha = optFloatOrNull("warmthAlpha")
        )
        return preset.takeIf { it.hasAny }
    }

    fun decodeList(json: String, defaultIsAppTheme: Boolean): List<CustomThemePreset> {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val out = mutableListOf<CustomThemePreset>()
            if (trimmed.startsWith("[")) {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    parseOne(arr.optJSONObject(i) ?: continue, defaultIsAppTheme)?.let { out.add(it) }
                }
            } else if (trimmed.startsWith("{")) {
                parseOne(JSONObject(trimmed), defaultIsAppTheme)?.let { out.add(it) }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun parseOne(obj: JSONObject, defaultIsAppTheme: Boolean): CustomThemePreset? {
        val name = obj.optString("name", "").trim()
        if (name.isEmpty()) return null
        val bg = parseHex(obj.optString("backgroundHex", "#FFFCFCFB"), 0xFFFCFCFBL)
        val txt = parseHex(obj.optString("textHex", "#FF18181B"), 0xFF18181BL)
        val acc = parseHex(obj.optString("accentHex", "#FF2563EB"), 0xFF2563EBL)
        val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString().take(8) }
        val isApp = if (obj.has("isAppTheme")) obj.optBoolean("isAppTheme", defaultIsAppTheme) else defaultIsAppTheme
        val isDark = if (obj.has("isDark")) obj.optBoolean("isDark", isDarkColor(bg)) else isDarkColor(bg)
        val typography = decodeTypography(obj.optJSONObject("typography"))
        val updatedAt = obj.optLong("updatedAt", 0L)
        return CustomThemePreset(
            id = id,
            name = name,
            isAppTheme = isApp,
            backgroundHex = bg,
            textHex = txt,
            accentHex = acc,
            isDark = isDark,
            typography = typography,
            updatedAt = updatedAt
        )
    }

    private fun parseHex(raw: String, fallback: Long): Long {
        val clean = raw.trim().removePrefix("#")
        return when (clean.length) {
            6 -> clean.toLongOrNull(16)?.let { 0xFF000000L or it } ?: fallback
            8 -> clean.toLongOrNull(16) ?: fallback
            else -> fallback
        }
    }

    fun isDarkColor(hex: Long): Boolean {
        val argb = hex.toInt()
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        val lum = 0.2126 * r + 0.5870 * g + 0.1140 * b
        return lum < 0.42
    }
}

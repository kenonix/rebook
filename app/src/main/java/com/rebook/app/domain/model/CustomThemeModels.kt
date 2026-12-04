package com.rebook.app.domain.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class VerticalAlignMode(val labelKo: String, val labelEn: String) {
    TOP("위쪽", "Top"),
    CENTER("가운데", "Center"),
    BOTTOM("아래쪽", "Bottom")
}

data class CustomThemePreset(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val isAppTheme: Boolean,
    val backgroundHex: Long,
    val textHex: Long,
    val accentHex: Long,
    val isDark: Boolean
)

object CustomThemeCodec {
    fun encodeList(presets: List<CustomThemePreset>): String {
        val arr = JSONArray()
        presets.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("isAppTheme", p.isAppTheme)
                    put("backgroundHex", String.format("#%08X", p.backgroundHex.toInt()))
                    put("textHex", String.format("#%08X", p.textHex.toInt()))
                    put("accentHex", String.format("#%08X", p.accentHex.toInt()))
                    put("isDark", p.isDark)
                }
            )
        }
        return arr.toString(2)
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

    private fun parseOne(obj: JSONObject, defaultIsAppTheme: Boolean): CustomThemePreset? {
        val name = obj.optString("name", "").trim()
        if (name.isEmpty()) return null
        val bg = parseHex(obj.optString("backgroundHex", "#FFFCFCFB"), 0xFFFCFCFBL)
        val txt = parseHex(obj.optString("textHex", "#FF18181B"), 0xFF18181BL)
        val acc = parseHex(obj.optString("accentHex", "#FF2563EB"), 0xFF2563EBL)
        val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString().take(8) }
        val isApp = if (obj.has("isAppTheme")) obj.optBoolean("isAppTheme", defaultIsAppTheme) else defaultIsAppTheme
        val isDark = if (obj.has("isDark")) obj.optBoolean("isDark", isDarkColor(bg)) else isDarkColor(bg)
        return CustomThemePreset(
            id = id,
            name = name,
            isAppTheme = isApp,
            backgroundHex = bg,
            textHex = txt,
            accentHex = acc,
            isDark = isDark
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
        val lum = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return lum < 0.42
    }
}

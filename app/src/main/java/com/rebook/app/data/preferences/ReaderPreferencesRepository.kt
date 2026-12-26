package com.rebook.app.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import com.rebook.app.domain.model.AppLanguage
import com.rebook.app.domain.model.AppThemeMode
import com.rebook.app.domain.model.CustomThemeCodec
import com.rebook.app.domain.model.CustomThemePreset
import com.rebook.app.domain.model.LibraryLayout
import com.rebook.app.domain.model.LibrarySort
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReaderTheme
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.domain.model.VerticalAlignMode
import com.rebook.app.domain.model.ViewDensity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "rebook_prefs")

class ReaderPreferencesRepository(private val context: Context) {

    private object Keys {
        val APP_THEME_MODE = stringPreferencesKey("app_theme_mode")
        val ACTIVE_CUSTOM_APP_THEME_ID = stringPreferencesKey("active_custom_app_theme_id")
        val CUSTOM_APP_THEMES_JSON = stringPreferencesKey("custom_app_themes_json")
        val CUSTOM_READER_THEMES_JSON = stringPreferencesKey("custom_reader_themes_json")
        val APP_LANGUAGE = stringPreferencesKey("app_language")
        val READER_THEME = stringPreferencesKey("reader_theme")
        val FONT_FAMILY = stringPreferencesKey("font_family")
        val CUSTOM_FONT_PATH = stringPreferencesKey("custom_font_path")
        val FONT_SIZE_SP = floatPreferencesKey("font_size_sp")
        val LETTER_SPACING_SP = floatPreferencesKey("letter_spacing_sp")
        val LINE_HEIGHT_MULTIPLIER = floatPreferencesKey("line_height_multiplier")
        val PARAGRAPH_SPACING_DP = floatPreferencesKey("paragraph_spacing_dp")
        val HORIZONTAL_MARGIN_DP = floatPreferencesKey("horizontal_margin_dp")
        val VERTICAL_MARGIN_DP = floatPreferencesKey("vertical_margin_dp")
        val MARGIN_LEFT_DP = floatPreferencesKey("margin_left_dp")
        val MARGIN_RIGHT_DP = floatPreferencesKey("margin_right_dp")
        val MARGIN_TOP_DP = floatPreferencesKey("margin_top_dp")
        val MARGIN_BOTTOM_DP = floatPreferencesKey("margin_bottom_dp")
        val CUSTOM_BG_HEX = longPreferencesKey("custom_bg_hex")
        val CUSTOM_TEXT_HEX = longPreferencesKey("custom_text_hex")
        val BG_IMAGE_PATH = stringPreferencesKey("bg_image_path")
        val READING_MODE = stringPreferencesKey("reading_mode")
        val PAGE_TURN_DIRECTION = stringPreferencesKey("page_turn_direction")
        val PAGED_PARAGRAPHS_PER_PAGE = intPreferencesKey("paged_paragraphs_per_page")
        val SPLIT_LONG_PARAGRAPHS = booleanPreferencesKey("split_long_paragraphs_in_paged")
        val EPUB_COLUMNS_PER_SCREEN = intPreferencesKey("epub_columns_per_screen")
        val EPUB_CENTER_EACH_COLUMN = booleanPreferencesKey("epub_center_each_column")
        val EPUB_ORIGINAL_CSS_MODE = booleanPreferencesKey("epub_original_css_mode")
        val PDF_TWO_PAGE_LANDSCAPE = booleanPreferencesKey("pdf_two_page_landscape")
        val PDF_PAGE_LAYOUT_MODE = intPreferencesKey("pdf_page_layout_mode")
        val PDF_INVERT_NIGHT = booleanPreferencesKey("pdf_invert_night")
        val PDF_ZOOM_LOCKED = booleanPreferencesKey("pdf_zoom_locked")
        val PDF_LOCKED_ZOOM_SCALE = floatPreferencesKey("pdf_locked_zoom_scale")
        val PDF_AUTO_CROP_MARGINS = booleanPreferencesKey("pdf_auto_crop_margins")
        val PDF_CROP_STRENGTH = intPreferencesKey("pdf_crop_strength")
        val PDF_DOUBLE_TAP_ZOOM = booleanPreferencesKey("pdf_double_tap_zoom")
        val PDF_PREFETCH_PAGES = intPreferencesKey("pdf_prefetch_pages")
        val PDF_DISK_CACHE_ENABLED = booleanPreferencesKey("pdf_disk_cache_enabled")
        val PDF_VOLUME_KEY_NAV = booleanPreferencesKey("pdf_volume_key_nav")
        val TEXT_ALIGN_MODE = stringPreferencesKey("text_align_mode")
        val TEXT_BOLD = booleanPreferencesKey("text_bold")
        val TEXT_ITALIC = booleanPreferencesKey("text_italic")
        val TEXT_UNDERLINE = booleanPreferencesKey("text_underline")
        val TEXT_SHADOW = booleanPreferencesKey("text_shadow")
        val TEXT_ANTI_ALIAS = booleanPreferencesKey("text_anti_alias")
        val BREAK_BY_CHARACTER = booleanPreferencesKey("break_by_character")
        val TIGHT_SPACING = booleanPreferencesKey("tight_spacing")
        val VERTICAL_ALIGN_MODE = stringPreferencesKey("vertical_align_mode")
        val VERTICAL_TEXT_MODE = booleanPreferencesKey("vertical_text_mode")
        val READING_LINE_MODE = intPreferencesKey("reading_line_mode")
        val BRIGHTNESS = floatPreferencesKey("brightness")
        val WARMTH_ALPHA = floatPreferencesKey("warmth_alpha")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val VOLUME_KEY_NAV = booleanPreferencesKey("volume_key_nav")
        val BIONIC_READING = booleanPreferencesKey("bionic_reading")
        val FOCUS_MODE = booleanPreferencesKey("focus_mode")
        val AUTO_SCROLL_SPEED = floatPreferencesKey("auto_scroll_speed")
        val TTS_RATE = floatPreferencesKey("tts_rate")
        val TTS_PITCH = floatPreferencesKey("tts_pitch")
        val DAILY_GOAL_MINUTES = intPreferencesKey("daily_goal_minutes")
        val DAILY_GOAL_UPDATED_AT = longPreferencesKey("daily_goal_updated_at")
        val READER_SETTINGS_UPDATED_AT = longPreferencesKey("reader_settings_updated_at")
        val LIBRARY_LAYOUT = stringPreferencesKey("library_layout")
        val LIBRARY_DENSITY = stringPreferencesKey("library_density")
        val LIBRARY_SORT = stringPreferencesKey("library_sort")
        val LIBRARY_FOLDER_TREE_MODE = booleanPreferencesKey("library_folder_tree_mode")
        val REMOVE_MISSING_ON_RESCAN = booleanPreferencesKey("remove_missing_on_rescan")
        val IMPORTED_FOLDER_URIS = stringSetPreferencesKey("imported_folder_uris")
        val MAIN_LIBRARY_TREE_URI = stringPreferencesKey("main_library_tree_uri")
        val MAIN_LIBRARY_FOLDER_LABEL = stringPreferencesKey("main_library_folder_label")
    }

    @Volatile
    var onDailyGoalUpdated: (() -> Unit)? = null

    @Volatile
    var onReaderSettingsUpdated: (() -> Unit)? = null

    fun resolveCustomFontByFileName(fileName: String?): String? =
        com.rebook.app.reader.CustomFontManager.resolveInstalledFontByFileName(context, fileName)

    suspend fun getReaderSettingsWithTimestamp(): Pair<ReaderSettings, Long> {
        val prefs = context.dataStore.data.first()
        val settings = settingsFlow.first()
        val updatedAt = prefs[Keys.READER_SETTINGS_UPDATED_AT] ?: 0L
        return settings to updatedAt
    }

    suspend fun applySyncedReaderSettings(
        synced: ReaderSettings,
        updatedAt: Long
    ) {
        updateSettingsInternal(
            transform = { synced },
            explicitReaderSettingsUpdatedAt = updatedAt,
            fromSync = true
        )
    }

    suspend fun getCustomThemesSnapshot(isAppTheme: Boolean): List<CustomThemePreset> {
        val key = if (isAppTheme) Keys.CUSTOM_APP_THEMES_JSON else Keys.CUSTOM_READER_THEMES_JSON
        val raw = context.dataStore.data.first()[key].orEmpty()
        return CustomThemeCodec.decodeList(raw, defaultIsAppTheme = isAppTheme)
    }

    suspend fun replaceCustomThemesFromSync(presets: List<CustomThemePreset>, isAppTheme: Boolean) {
        val key = if (isAppTheme) Keys.CUSTOM_APP_THEMES_JSON else Keys.CUSTOM_READER_THEMES_JSON
        context.dataStore.edit { prefs ->
            prefs[key] = CustomThemeCodec.encodeList(presets)
        }
    }

    suspend fun getDailyGoalWithTimestamp(): Pair<Int, Long> {
        val prefs = context.dataStore.data.first()
        val goal = (prefs[Keys.DAILY_GOAL_MINUTES] ?: 30).coerceIn(5, 600)
        val updatedAt = prefs[Keys.DAILY_GOAL_UPDATED_AT] ?: 0L
        return goal to updatedAt
    }

    suspend fun setDailyGoalMinutes(
        minutes: Int,
        updatedAt: Long = System.currentTimeMillis(),
        fromSync: Boolean = false
    ) {
        val clamped = minutes.coerceIn(5, 600)
        context.dataStore.edit { prefs ->
            prefs[Keys.DAILY_GOAL_MINUTES] = clamped
            prefs[Keys.DAILY_GOAL_UPDATED_AT] = updatedAt
        }
        if (!fromSync) {
            onDailyGoalUpdated?.invoke()
        }
    }

    suspend fun setMainLibraryFolder(treeUri: String, label: String) {
        val cleanUri = treeUri.trim()
        val cleanLabel = label.trim()
        context.dataStore.edit { prefs ->
            prefs[Keys.MAIN_LIBRARY_TREE_URI] = cleanUri
            prefs[Keys.MAIN_LIBRARY_FOLDER_LABEL] = cleanLabel
            if (cleanUri.isNotBlank()) {
                // Replace with the single canonical Main Library Folder so old parent folders never leak back
                prefs[Keys.IMPORTED_FOLDER_URIS] = setOf(cleanUri)
            }
        }
    }

    suspend fun getMainLibraryFolder(): Pair<String, String> {
        val prefs = context.dataStore.data.first()
        return (prefs[Keys.MAIN_LIBRARY_TREE_URI] ?: "") to (prefs[Keys.MAIN_LIBRARY_FOLDER_LABEL] ?: "")
    }

    suspend fun addImportedFolderUri(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.IMPORTED_FOLDER_URIS].orEmpty()
            prefs[Keys.IMPORTED_FOLDER_URIS] = current + uriString
        }
    }

    suspend fun getImportedFolderUris(): Set<String> {
        return context.dataStore.data.first()[Keys.IMPORTED_FOLDER_URIS].orEmpty()
    }

    val customAppThemesFlow: Flow<List<CustomThemePreset>> = context.dataStore.data.map { prefs ->
        CustomThemeCodec.decodeList(prefs[Keys.CUSTOM_APP_THEMES_JSON].orEmpty(), defaultIsAppTheme = true)
    }

    val customReaderThemesFlow: Flow<List<CustomThemePreset>> = context.dataStore.data.map { prefs ->
        CustomThemeCodec.decodeList(prefs[Keys.CUSTOM_READER_THEMES_JSON].orEmpty(), defaultIsAppTheme = false)
    }

    suspend fun saveCustomTheme(preset: CustomThemePreset) {
        val key = if (preset.isAppTheme) Keys.CUSTOM_APP_THEMES_JSON else Keys.CUSTOM_READER_THEMES_JSON
        val stamped = preset.copy(updatedAt = System.currentTimeMillis())
        context.dataStore.edit { prefs ->
            val list = CustomThemeCodec.decodeList(prefs[key].orEmpty(), preset.isAppTheme).toMutableList()
            val idx = list.indexOfFirst { it.id == stamped.id || it.name.equals(stamped.name, ignoreCase = true) }
            if (idx >= 0) list[idx] = stamped else list.add(stamped)
            prefs[key] = CustomThemeCodec.encodeList(list)
        }
        onReaderSettingsUpdated?.invoke()
    }

    suspend fun deleteCustomTheme(id: String, isAppTheme: Boolean) {
        val key = if (isAppTheme) Keys.CUSTOM_APP_THEMES_JSON else Keys.CUSTOM_READER_THEMES_JSON
        context.dataStore.edit { prefs ->
            val list = CustomThemeCodec.decodeList(prefs[key].orEmpty(), isAppTheme).filterNot { it.id == id }
            prefs[key] = CustomThemeCodec.encodeList(list)
            if (isAppTheme && prefs[Keys.ACTIVE_CUSTOM_APP_THEME_ID] == id) {
                prefs.remove(Keys.ACTIVE_CUSTOM_APP_THEME_ID)
            }
        }
        onReaderSettingsUpdated?.invoke()
    }

    suspend fun importCustomThemes(json: String, isAppTheme: Boolean): Int {
        val parsed = CustomThemeCodec.decodeList(json, isAppTheme).map {
            it.copy(isAppTheme = isAppTheme, updatedAt = System.currentTimeMillis())
        }
        if (parsed.isEmpty()) return 0
        val key = if (isAppTheme) Keys.CUSTOM_APP_THEMES_JSON else Keys.CUSTOM_READER_THEMES_JSON
        context.dataStore.edit { prefs ->
            val list = CustomThemeCodec.decodeList(prefs[key].orEmpty(), isAppTheme).toMutableList()
            parsed.forEach { incoming ->
                val idx = list.indexOfFirst { it.name.equals(incoming.name, ignoreCase = true) }
                if (idx >= 0) list[idx] = incoming else list.add(incoming)
            }
            prefs[key] = CustomThemeCodec.encodeList(list)
        }
        onReaderSettingsUpdated?.invoke()
        return parsed.size
    }

    val settingsFlow: Flow<ReaderSettings> = context.dataStore.data.map { prefs ->
        ReaderSettings(
            appThemeMode = prefs[Keys.APP_THEME_MODE]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.SYSTEM,
            activeCustomAppThemeId = prefs[Keys.ACTIVE_CUSTOM_APP_THEME_ID]?.ifBlank { null },
            appLanguage = prefs[Keys.APP_LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() }
                ?: AppLanguage.KO,
            readerTheme = prefs[Keys.READER_THEME]?.let { runCatching { ReaderTheme.valueOf(it) }.getOrNull() }
                ?: ReaderTheme.PAPER,
            fontFamily = prefs[Keys.FONT_FAMILY]?.let { runCatching { ReaderFontFamily.valueOf(it) }.getOrNull() }
                ?: ReaderFontFamily.SERIF,
            customFontPath = prefs[Keys.CUSTOM_FONT_PATH]?.ifBlank { null },
            fontSizeSp = prefs[Keys.FONT_SIZE_SP] ?: 17f,
            letterSpacingSp = prefs[Keys.LETTER_SPACING_SP] ?: 0f,
            lineHeightMultiplier = prefs[Keys.LINE_HEIGHT_MULTIPLIER] ?: 1.65f,
            paragraphSpacingDp = prefs[Keys.PARAGRAPH_SPACING_DP] ?: 14f,
            horizontalMarginDp = prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 22f,
            verticalMarginDp = prefs[Keys.VERTICAL_MARGIN_DP] ?: 48f,
            marginLeftDp = prefs[Keys.MARGIN_LEFT_DP] ?: (prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 22f),
            marginRightDp = prefs[Keys.MARGIN_RIGHT_DP] ?: (prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 22f),
            marginTopDp = prefs[Keys.MARGIN_TOP_DP] ?: (prefs[Keys.VERTICAL_MARGIN_DP] ?: 48f),
            marginBottomDp = prefs[Keys.MARGIN_BOTTOM_DP] ?: (prefs[Keys.VERTICAL_MARGIN_DP] ?: 48f),
            customBackgroundHex = prefs[Keys.CUSTOM_BG_HEX],
            customTextColorHex = prefs[Keys.CUSTOM_TEXT_HEX],
            backgroundImagePath = prefs[Keys.BG_IMAGE_PATH]?.ifBlank { null },
            readingMode = prefs[Keys.READING_MODE]?.let { runCatching { ReadingMode.valueOf(it) }.getOrNull() }
                ?: ReadingMode.PAGED,
            pageTurnDirection = prefs[Keys.PAGE_TURN_DIRECTION]?.let { runCatching { PageTurnDirection.valueOf(it) }.getOrNull() }
                ?: PageTurnDirection.LTR,
            pagedParagraphsPerPage = prefs[Keys.PAGED_PARAGRAPHS_PER_PAGE] ?: 3,
            splitLongParagraphsInPaged = prefs[Keys.SPLIT_LONG_PARAGRAPHS] ?: true,
            epubColumnsPerScreen = prefs[Keys.EPUB_COLUMNS_PER_SCREEN] ?: 1,
            epubCenterEachColumn = prefs[Keys.EPUB_CENTER_EACH_COLUMN] ?: true,
            epubOriginalCssMode = prefs[Keys.EPUB_ORIGINAL_CSS_MODE] ?: false,
            pdfTwoPageInLandscape = prefs[Keys.PDF_TWO_PAGE_LANDSCAPE] ?: true,
            pdfPageLayoutMode = prefs[Keys.PDF_PAGE_LAYOUT_MODE] ?: 0,
            pdfInvertNight = prefs[Keys.PDF_INVERT_NIGHT] ?: false,
            pdfZoomLocked = prefs[Keys.PDF_ZOOM_LOCKED] ?: false,
            pdfLockedZoomScale = prefs[Keys.PDF_LOCKED_ZOOM_SCALE] ?: 1f,
            pdfAutoCropMargins = prefs[Keys.PDF_AUTO_CROP_MARGINS] ?: false,
            pdfCropStrength = (prefs[Keys.PDF_CROP_STRENGTH] ?: 100).coerceIn(20, 120),
            pdfDoubleTapZoom = prefs[Keys.PDF_DOUBLE_TAP_ZOOM] ?: true,
            pdfPrefetchPages = prefs[Keys.PDF_PREFETCH_PAGES] ?: 8,
            pdfDiskCacheEnabled = prefs[Keys.PDF_DISK_CACHE_ENABLED] ?: true,
            pdfVolumeKeyNavigation = prefs[Keys.PDF_VOLUME_KEY_NAV] ?: true,
            textAlignMode = prefs[Keys.TEXT_ALIGN_MODE]?.let { runCatching { TextAlignMode.valueOf(it) }.getOrNull() }
                ?: TextAlignMode.LEFT,
            textBold = prefs[Keys.TEXT_BOLD] ?: false,
            textItalic = prefs[Keys.TEXT_ITALIC] ?: false,
            textUnderline = prefs[Keys.TEXT_UNDERLINE] ?: false,
            textShadow = prefs[Keys.TEXT_SHADOW] ?: false,
            textAntiAlias = prefs[Keys.TEXT_ANTI_ALIAS] ?: true,
            breakByCharacter = prefs[Keys.BREAK_BY_CHARACTER] ?: false,
            tightSpacing = prefs[Keys.TIGHT_SPACING] ?: false,
            verticalAlignMode = prefs[Keys.VERTICAL_ALIGN_MODE]?.let { runCatching { VerticalAlignMode.valueOf(it) }.getOrNull() }
                ?: VerticalAlignMode.TOP,
            verticalTextMode = prefs[Keys.VERTICAL_TEXT_MODE] ?: false,
            readingLineMode = (prefs[Keys.READING_LINE_MODE] ?: 0).coerceIn(0, 1),
            brightness = prefs[Keys.BRIGHTNESS] ?: -1f,
            warmthAlpha = prefs[Keys.WARMTH_ALPHA] ?: 0f,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            volumeKeyNavigation = prefs[Keys.VOLUME_KEY_NAV] ?: true,
            bionicReading = prefs[Keys.BIONIC_READING] ?: false,
            focusMode = prefs[Keys.FOCUS_MODE] ?: false,
            autoScrollSpeed = prefs[Keys.AUTO_SCROLL_SPEED] ?: 1.0f,
            ttsRate = prefs[Keys.TTS_RATE] ?: 1.0f,
            ttsPitch = prefs[Keys.TTS_PITCH] ?: 1.0f,
            dailyGoalMinutes = prefs[Keys.DAILY_GOAL_MINUTES] ?: 30,
            libraryLayout = prefs[Keys.LIBRARY_LAYOUT]?.let { runCatching { LibraryLayout.valueOf(it) }.getOrNull() }
                ?: LibraryLayout.LIST,
            libraryDensity = prefs[Keys.LIBRARY_DENSITY]?.let { runCatching { ViewDensity.valueOf(it) }.getOrNull() }
                ?: ViewDensity.MEDIUM,
            librarySort = prefs[Keys.LIBRARY_SORT]?.let { runCatching { LibrarySort.valueOf(it) }.getOrNull() }
                ?: LibrarySort.RECENT,
            libraryFolderTreeMode = prefs[Keys.LIBRARY_FOLDER_TREE_MODE] ?: true,
            removeMissingOnRescan = prefs[Keys.REMOVE_MISSING_ON_RESCAN] ?: false,
            mainLibraryTreeUri = prefs[Keys.MAIN_LIBRARY_TREE_URI] ?: "",
            mainLibraryFolderLabel = prefs[Keys.MAIN_LIBRARY_FOLDER_LABEL] ?: ""
        )
    }

    suspend fun updateSettings(transform: (ReaderSettings) -> ReaderSettings) {
        updateSettingsInternal(transform = transform, explicitReaderSettingsUpdatedAt = null, fromSync = false)
    }

    private fun hasSyncableReaderSettingChanged(a: ReaderSettings, b: ReaderSettings): Boolean {
        return a.readerTheme != b.readerTheme ||
            a.fontFamily != b.fontFamily ||
            a.customFontPath != b.customFontPath ||
            a.fontSizeSp != b.fontSizeSp ||
            a.letterSpacingSp != b.letterSpacingSp ||
            a.lineHeightMultiplier != b.lineHeightMultiplier ||
            a.paragraphSpacingDp != b.paragraphSpacingDp ||
            a.horizontalMarginDp != b.horizontalMarginDp ||
            a.verticalMarginDp != b.verticalMarginDp ||
            a.marginLeftDp != b.marginLeftDp ||
            a.marginRightDp != b.marginRightDp ||
            a.marginTopDp != b.marginTopDp ||
            a.marginBottomDp != b.marginBottomDp ||
            a.customBackgroundHex != b.customBackgroundHex ||
            a.customTextColorHex != b.customTextColorHex ||
            a.readingMode != b.readingMode ||
            a.pageTurnDirection != b.pageTurnDirection ||
            a.splitLongParagraphsInPaged != b.splitLongParagraphsInPaged ||
            a.epubColumnsPerScreen != b.epubColumnsPerScreen ||
            a.epubCenterEachColumn != b.epubCenterEachColumn ||
            a.epubOriginalCssMode != b.epubOriginalCssMode ||
            a.textAlignMode != b.textAlignMode ||
            a.textBold != b.textBold ||
            a.textItalic != b.textItalic ||
            a.textUnderline != b.textUnderline ||
            a.textShadow != b.textShadow ||
            a.textAntiAlias != b.textAntiAlias ||
            a.breakByCharacter != b.breakByCharacter ||
            a.tightSpacing != b.tightSpacing ||
            a.verticalAlignMode != b.verticalAlignMode ||
            a.verticalTextMode != b.verticalTextMode ||
            a.readingLineMode != b.readingLineMode ||
            a.warmthAlpha != b.warmthAlpha ||
            a.bionicReading != b.bionicReading ||
            a.focusMode != b.focusMode
    }

    private suspend fun updateSettingsInternal(
        transform: (ReaderSettings) -> ReaderSettings,
        explicitReaderSettingsUpdatedAt: Long?,
        fromSync: Boolean
    ) {
        var readerTypographyChanged = false
        context.dataStore.edit { prefs ->
            val current = ReaderSettings(
                appThemeMode = prefs[Keys.APP_THEME_MODE]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                    ?: AppThemeMode.SYSTEM,
                activeCustomAppThemeId = prefs[Keys.ACTIVE_CUSTOM_APP_THEME_ID]?.ifBlank { null },
                appLanguage = prefs[Keys.APP_LANGUAGE]?.let { runCatching { AppLanguage.valueOf(it) }.getOrNull() }
                    ?: AppLanguage.KO,
                readerTheme = prefs[Keys.READER_THEME]?.let { runCatching { ReaderTheme.valueOf(it) }.getOrNull() }
                    ?: ReaderTheme.PAPER,
                fontFamily = prefs[Keys.FONT_FAMILY]?.let { runCatching { ReaderFontFamily.valueOf(it) }.getOrNull() }
                    ?: ReaderFontFamily.SERIF,
                customFontPath = prefs[Keys.CUSTOM_FONT_PATH]?.ifBlank { null },
                fontSizeSp = prefs[Keys.FONT_SIZE_SP] ?: 17f,
                letterSpacingSp = prefs[Keys.LETTER_SPACING_SP] ?: 0f,
                lineHeightMultiplier = prefs[Keys.LINE_HEIGHT_MULTIPLIER] ?: 1.65f,
                paragraphSpacingDp = prefs[Keys.PARAGRAPH_SPACING_DP] ?: 14f,
                horizontalMarginDp = prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 22f,
                verticalMarginDp = prefs[Keys.VERTICAL_MARGIN_DP] ?: 48f,
                marginLeftDp = prefs[Keys.MARGIN_LEFT_DP] ?: (prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 22f),
                marginRightDp = prefs[Keys.MARGIN_RIGHT_DP] ?: (prefs[Keys.HORIZONTAL_MARGIN_DP] ?: 22f),
                marginTopDp = prefs[Keys.MARGIN_TOP_DP] ?: (prefs[Keys.VERTICAL_MARGIN_DP] ?: 48f),
                marginBottomDp = prefs[Keys.MARGIN_BOTTOM_DP] ?: (prefs[Keys.VERTICAL_MARGIN_DP] ?: 48f),
                customBackgroundHex = prefs[Keys.CUSTOM_BG_HEX],
                customTextColorHex = prefs[Keys.CUSTOM_TEXT_HEX],
                backgroundImagePath = prefs[Keys.BG_IMAGE_PATH]?.ifBlank { null },
                readingMode = prefs[Keys.READING_MODE]?.let { runCatching { ReadingMode.valueOf(it) }.getOrNull() }
                    ?: ReadingMode.PAGED,
                pageTurnDirection = prefs[Keys.PAGE_TURN_DIRECTION]?.let { runCatching { PageTurnDirection.valueOf(it) }.getOrNull() }
                    ?: PageTurnDirection.LTR,
                pagedParagraphsPerPage = prefs[Keys.PAGED_PARAGRAPHS_PER_PAGE] ?: 3,
                splitLongParagraphsInPaged = prefs[Keys.SPLIT_LONG_PARAGRAPHS] ?: true,
                epubColumnsPerScreen = prefs[Keys.EPUB_COLUMNS_PER_SCREEN] ?: 1,
                epubCenterEachColumn = prefs[Keys.EPUB_CENTER_EACH_COLUMN] ?: true,
            epubOriginalCssMode = prefs[Keys.EPUB_ORIGINAL_CSS_MODE] ?: false,
                pdfTwoPageInLandscape = prefs[Keys.PDF_TWO_PAGE_LANDSCAPE] ?: true,
                pdfPageLayoutMode = prefs[Keys.PDF_PAGE_LAYOUT_MODE] ?: 0,
                pdfInvertNight = prefs[Keys.PDF_INVERT_NIGHT] ?: false,
                pdfZoomLocked = prefs[Keys.PDF_ZOOM_LOCKED] ?: false,
                pdfLockedZoomScale = prefs[Keys.PDF_LOCKED_ZOOM_SCALE] ?: 1f,
                pdfAutoCropMargins = prefs[Keys.PDF_AUTO_CROP_MARGINS] ?: false,
                pdfCropStrength = (prefs[Keys.PDF_CROP_STRENGTH] ?: 100).coerceIn(20, 120),
                pdfDoubleTapZoom = prefs[Keys.PDF_DOUBLE_TAP_ZOOM] ?: true,
                pdfPrefetchPages = prefs[Keys.PDF_PREFETCH_PAGES] ?: 8,
                pdfDiskCacheEnabled = prefs[Keys.PDF_DISK_CACHE_ENABLED] ?: true,
                pdfVolumeKeyNavigation = prefs[Keys.PDF_VOLUME_KEY_NAV] ?: true,
                textAlignMode = prefs[Keys.TEXT_ALIGN_MODE]?.let { runCatching { TextAlignMode.valueOf(it) }.getOrNull() }
                    ?: TextAlignMode.LEFT,
                textBold = prefs[Keys.TEXT_BOLD] ?: false,
                textItalic = prefs[Keys.TEXT_ITALIC] ?: false,
                textUnderline = prefs[Keys.TEXT_UNDERLINE] ?: false,
                textShadow = prefs[Keys.TEXT_SHADOW] ?: false,
                textAntiAlias = prefs[Keys.TEXT_ANTI_ALIAS] ?: true,
                breakByCharacter = prefs[Keys.BREAK_BY_CHARACTER] ?: false,
                tightSpacing = prefs[Keys.TIGHT_SPACING] ?: false,
                verticalAlignMode = prefs[Keys.VERTICAL_ALIGN_MODE]?.let { runCatching { VerticalAlignMode.valueOf(it) }.getOrNull() }
                    ?: VerticalAlignMode.TOP,
                verticalTextMode = prefs[Keys.VERTICAL_TEXT_MODE] ?: false,
                readingLineMode = (prefs[Keys.READING_LINE_MODE] ?: 0).coerceIn(0, 1),
                brightness = prefs[Keys.BRIGHTNESS] ?: -1f,
                warmthAlpha = prefs[Keys.WARMTH_ALPHA] ?: 0f,
                keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
                volumeKeyNavigation = prefs[Keys.VOLUME_KEY_NAV] ?: true,
                bionicReading = prefs[Keys.BIONIC_READING] ?: false,
                focusMode = prefs[Keys.FOCUS_MODE] ?: false,
                autoScrollSpeed = prefs[Keys.AUTO_SCROLL_SPEED] ?: 1.0f,
                ttsRate = prefs[Keys.TTS_RATE] ?: 1.0f,
                ttsPitch = prefs[Keys.TTS_PITCH] ?: 1.0f,
                dailyGoalMinutes = prefs[Keys.DAILY_GOAL_MINUTES] ?: 30,
                libraryLayout = prefs[Keys.LIBRARY_LAYOUT]?.let { runCatching { LibraryLayout.valueOf(it) }.getOrNull() }
                    ?: LibraryLayout.LIST,
                libraryDensity = prefs[Keys.LIBRARY_DENSITY]?.let { runCatching { ViewDensity.valueOf(it) }.getOrNull() }
                    ?: ViewDensity.MEDIUM,
                librarySort = prefs[Keys.LIBRARY_SORT]?.let { runCatching { LibrarySort.valueOf(it) }.getOrNull() }
                    ?: LibrarySort.RECENT,
                libraryFolderTreeMode = prefs[Keys.LIBRARY_FOLDER_TREE_MODE] ?: true,
            removeMissingOnRescan = prefs[Keys.REMOVE_MISSING_ON_RESCAN] ?: false,
            mainLibraryTreeUri = prefs[Keys.MAIN_LIBRARY_TREE_URI] ?: "",
            mainLibraryFolderLabel = prefs[Keys.MAIN_LIBRARY_FOLDER_LABEL] ?: ""
            )
            val updated = transform(current)
            prefs[Keys.APP_THEME_MODE] = updated.appThemeMode.name
            if (!updated.activeCustomAppThemeId.isNullOrBlank()) prefs[Keys.ACTIVE_CUSTOM_APP_THEME_ID] = updated.activeCustomAppThemeId
            else prefs.remove(Keys.ACTIVE_CUSTOM_APP_THEME_ID)
            prefs[Keys.APP_LANGUAGE] = updated.appLanguage.name
            prefs[Keys.READER_THEME] = updated.readerTheme.name
            prefs[Keys.FONT_FAMILY] = updated.fontFamily.name
            if (!updated.customFontPath.isNullOrBlank()) prefs[Keys.CUSTOM_FONT_PATH] = updated.customFontPath
            else prefs.remove(Keys.CUSTOM_FONT_PATH)
            prefs[Keys.FONT_SIZE_SP] = updated.fontSizeSp
            prefs[Keys.LETTER_SPACING_SP] = updated.letterSpacingSp
            prefs[Keys.LINE_HEIGHT_MULTIPLIER] = updated.lineHeightMultiplier
            prefs[Keys.PARAGRAPH_SPACING_DP] = updated.paragraphSpacingDp
            prefs[Keys.HORIZONTAL_MARGIN_DP] = updated.horizontalMarginDp
            prefs[Keys.VERTICAL_MARGIN_DP] = updated.verticalMarginDp
            prefs[Keys.MARGIN_LEFT_DP] = updated.marginLeftDp
            prefs[Keys.MARGIN_RIGHT_DP] = updated.marginRightDp
            prefs[Keys.MARGIN_TOP_DP] = updated.marginTopDp
            prefs[Keys.MARGIN_BOTTOM_DP] = updated.marginBottomDp
            if (updated.customBackgroundHex != null) prefs[Keys.CUSTOM_BG_HEX] = updated.customBackgroundHex
            else prefs.remove(Keys.CUSTOM_BG_HEX)
            if (updated.customTextColorHex != null) prefs[Keys.CUSTOM_TEXT_HEX] = updated.customTextColorHex
            else prefs.remove(Keys.CUSTOM_TEXT_HEX)
            if (!updated.backgroundImagePath.isNullOrBlank()) prefs[Keys.BG_IMAGE_PATH] = updated.backgroundImagePath
            else prefs.remove(Keys.BG_IMAGE_PATH)
            prefs[Keys.READING_MODE] = updated.readingMode.name
            prefs[Keys.PAGE_TURN_DIRECTION] = updated.pageTurnDirection.name
            prefs[Keys.PAGED_PARAGRAPHS_PER_PAGE] = updated.pagedParagraphsPerPage
            prefs[Keys.SPLIT_LONG_PARAGRAPHS] = updated.splitLongParagraphsInPaged
            prefs[Keys.EPUB_COLUMNS_PER_SCREEN] = updated.epubColumnsPerScreen
            prefs[Keys.EPUB_CENTER_EACH_COLUMN] = updated.epubCenterEachColumn
            prefs[Keys.EPUB_ORIGINAL_CSS_MODE] = updated.epubOriginalCssMode
            prefs[Keys.PDF_TWO_PAGE_LANDSCAPE] = updated.pdfTwoPageInLandscape
            prefs[Keys.PDF_PAGE_LAYOUT_MODE] = updated.pdfPageLayoutMode
            prefs[Keys.PDF_INVERT_NIGHT] = updated.pdfInvertNight
            prefs[Keys.PDF_ZOOM_LOCKED] = updated.pdfZoomLocked
            prefs[Keys.PDF_LOCKED_ZOOM_SCALE] = updated.pdfLockedZoomScale
            prefs[Keys.PDF_AUTO_CROP_MARGINS] = updated.pdfAutoCropMargins
            prefs[Keys.PDF_CROP_STRENGTH] = updated.pdfCropStrength.coerceIn(20, 120)
            prefs[Keys.PDF_DOUBLE_TAP_ZOOM] = updated.pdfDoubleTapZoom
            prefs[Keys.PDF_PREFETCH_PAGES] = updated.pdfPrefetchPages
            prefs[Keys.PDF_DISK_CACHE_ENABLED] = updated.pdfDiskCacheEnabled
            prefs[Keys.PDF_VOLUME_KEY_NAV] = updated.pdfVolumeKeyNavigation
            prefs[Keys.TEXT_ALIGN_MODE] = updated.textAlignMode.name
            prefs[Keys.TEXT_BOLD] = updated.textBold
            prefs[Keys.TEXT_ITALIC] = updated.textItalic
            prefs[Keys.TEXT_UNDERLINE] = updated.textUnderline
            prefs[Keys.TEXT_SHADOW] = updated.textShadow
            prefs[Keys.TEXT_ANTI_ALIAS] = updated.textAntiAlias
            prefs[Keys.BREAK_BY_CHARACTER] = updated.breakByCharacter
            prefs[Keys.TIGHT_SPACING] = updated.tightSpacing
            prefs[Keys.VERTICAL_ALIGN_MODE] = updated.verticalAlignMode.name
            prefs[Keys.VERTICAL_TEXT_MODE] = updated.verticalTextMode
            prefs[Keys.READING_LINE_MODE] = updated.readingLineMode.coerceIn(0, 1)
            prefs[Keys.BRIGHTNESS] = updated.brightness
            prefs[Keys.WARMTH_ALPHA] = updated.warmthAlpha
            prefs[Keys.KEEP_SCREEN_ON] = updated.keepScreenOn
            prefs[Keys.VOLUME_KEY_NAV] = updated.volumeKeyNavigation
            prefs[Keys.BIONIC_READING] = updated.bionicReading
            prefs[Keys.FOCUS_MODE] = updated.focusMode
            prefs[Keys.AUTO_SCROLL_SPEED] = updated.autoScrollSpeed
            prefs[Keys.TTS_RATE] = updated.ttsRate
            prefs[Keys.TTS_PITCH] = updated.ttsPitch
            prefs[Keys.DAILY_GOAL_MINUTES] = updated.dailyGoalMinutes
            prefs[Keys.LIBRARY_LAYOUT] = updated.libraryLayout.name
            prefs[Keys.LIBRARY_DENSITY] = updated.libraryDensity.name
            prefs[Keys.LIBRARY_SORT] = updated.librarySort.name
            prefs[Keys.LIBRARY_FOLDER_TREE_MODE] = updated.libraryFolderTreeMode
            prefs[Keys.REMOVE_MISSING_ON_RESCAN] = updated.removeMissingOnRescan
            prefs[Keys.MAIN_LIBRARY_TREE_URI] = updated.mainLibraryTreeUri
            prefs[Keys.MAIN_LIBRARY_FOLDER_LABEL] = updated.mainLibraryFolderLabel
            if (explicitReaderSettingsUpdatedAt != null) {
                prefs[Keys.READER_SETTINGS_UPDATED_AT] = explicitReaderSettingsUpdatedAt
            } else if (!fromSync && hasSyncableReaderSettingChanged(current, updated)) {
                prefs[Keys.READER_SETTINGS_UPDATED_AT] = System.currentTimeMillis()
                readerTypographyChanged = true
            }
        }
        if (!fromSync && readerTypographyChanged) {
            onReaderSettingsUpdated?.invoke()
        }
    }
}

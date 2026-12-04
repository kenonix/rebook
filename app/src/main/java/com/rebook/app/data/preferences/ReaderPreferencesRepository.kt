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
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.domain.model.ReaderTheme
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "rebook_prefs")

class ReaderPreferencesRepository(private val context: Context) {

    private object Keys {
        val APP_THEME_MODE = stringPreferencesKey("app_theme_mode")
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
        val PDF_TWO_PAGE_LANDSCAPE = booleanPreferencesKey("pdf_two_page_landscape")
        val PDF_INVERT_NIGHT = booleanPreferencesKey("pdf_invert_night")
        val PDF_ZOOM_LOCKED = booleanPreferencesKey("pdf_zoom_locked")
        val PDF_LOCKED_ZOOM_SCALE = floatPreferencesKey("pdf_locked_zoom_scale")
        val PDF_AUTO_CROP_MARGINS = booleanPreferencesKey("pdf_auto_crop_margins")
        val TEXT_ALIGN_MODE = stringPreferencesKey("text_align_mode")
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
        val IMPORTED_FOLDER_URIS = stringSetPreferencesKey("imported_folder_uris")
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

    val settingsFlow: Flow<ReaderSettings> = context.dataStore.data.map { prefs ->
        ReaderSettings(
            appThemeMode = prefs[Keys.APP_THEME_MODE]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.SYSTEM,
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
            pdfTwoPageInLandscape = prefs[Keys.PDF_TWO_PAGE_LANDSCAPE] ?: true,
            pdfInvertNight = prefs[Keys.PDF_INVERT_NIGHT] ?: false,
            pdfZoomLocked = prefs[Keys.PDF_ZOOM_LOCKED] ?: false,
            pdfLockedZoomScale = prefs[Keys.PDF_LOCKED_ZOOM_SCALE] ?: 1f,
            pdfAutoCropMargins = prefs[Keys.PDF_AUTO_CROP_MARGINS] ?: false,
            textAlignMode = prefs[Keys.TEXT_ALIGN_MODE]?.let { runCatching { TextAlignMode.valueOf(it) }.getOrNull() }
                ?: TextAlignMode.LEFT,
            brightness = prefs[Keys.BRIGHTNESS] ?: -1f,
            warmthAlpha = prefs[Keys.WARMTH_ALPHA] ?: 0f,
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            volumeKeyNavigation = prefs[Keys.VOLUME_KEY_NAV] ?: true,
            bionicReading = prefs[Keys.BIONIC_READING] ?: false,
            focusMode = prefs[Keys.FOCUS_MODE] ?: false,
            autoScrollSpeed = prefs[Keys.AUTO_SCROLL_SPEED] ?: 1.0f,
            ttsRate = prefs[Keys.TTS_RATE] ?: 1.0f,
            ttsPitch = prefs[Keys.TTS_PITCH] ?: 1.0f,
            dailyGoalMinutes = prefs[Keys.DAILY_GOAL_MINUTES] ?: 30
        )
    }

    suspend fun updateSettings(transform: (ReaderSettings) -> ReaderSettings) {
        context.dataStore.edit { prefs ->
            val current = ReaderSettings(
                appThemeMode = prefs[Keys.APP_THEME_MODE]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                    ?: AppThemeMode.SYSTEM,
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
                pdfTwoPageInLandscape = prefs[Keys.PDF_TWO_PAGE_LANDSCAPE] ?: true,
                pdfInvertNight = prefs[Keys.PDF_INVERT_NIGHT] ?: false,
                pdfZoomLocked = prefs[Keys.PDF_ZOOM_LOCKED] ?: false,
                pdfLockedZoomScale = prefs[Keys.PDF_LOCKED_ZOOM_SCALE] ?: 1f,
                pdfAutoCropMargins = prefs[Keys.PDF_AUTO_CROP_MARGINS] ?: false,
                textAlignMode = prefs[Keys.TEXT_ALIGN_MODE]?.let { runCatching { TextAlignMode.valueOf(it) }.getOrNull() }
                    ?: TextAlignMode.LEFT,
                brightness = prefs[Keys.BRIGHTNESS] ?: -1f,
                warmthAlpha = prefs[Keys.WARMTH_ALPHA] ?: 0f,
                keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
                volumeKeyNavigation = prefs[Keys.VOLUME_KEY_NAV] ?: true,
                bionicReading = prefs[Keys.BIONIC_READING] ?: false,
                focusMode = prefs[Keys.FOCUS_MODE] ?: false,
                autoScrollSpeed = prefs[Keys.AUTO_SCROLL_SPEED] ?: 1.0f,
                ttsRate = prefs[Keys.TTS_RATE] ?: 1.0f,
                ttsPitch = prefs[Keys.TTS_PITCH] ?: 1.0f,
                dailyGoalMinutes = prefs[Keys.DAILY_GOAL_MINUTES] ?: 30
            )
            val updated = transform(current)
            prefs[Keys.APP_THEME_MODE] = updated.appThemeMode.name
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
            prefs[Keys.PDF_TWO_PAGE_LANDSCAPE] = updated.pdfTwoPageInLandscape
            prefs[Keys.PDF_INVERT_NIGHT] = updated.pdfInvertNight
            prefs[Keys.PDF_ZOOM_LOCKED] = updated.pdfZoomLocked
            prefs[Keys.PDF_LOCKED_ZOOM_SCALE] = updated.pdfLockedZoomScale
            prefs[Keys.PDF_AUTO_CROP_MARGINS] = updated.pdfAutoCropMargins
            prefs[Keys.TEXT_ALIGN_MODE] = updated.textAlignMode.name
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
        }
    }
}

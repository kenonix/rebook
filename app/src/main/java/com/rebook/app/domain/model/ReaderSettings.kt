package com.rebook.app.domain.model

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    SEPIA("Sepia"),
    NORD("Nord"),
    FOREST("Forest"),
    ROSE("Rose"),
    AMOLED("AMOLED")
}

enum class AppLanguage(val label: String) {
    KO("한국어"),
    EN("English")
}

enum class ReaderTheme(val label: String) {
    PAPER("Paper"),
    SEPIA("Sepia"),
    SLATE("Slate"),
    OBSIDIAN("Obsidian"),
    EINK("E-Ink")
}

enum class ReaderFontFamily(val label: String) {
    BOOK_ORIGINAL("책 내장 원본"),
    SANS("고딕"),
    SERIF("명조"),
    MONO("고정폭"),
    CURSIVE("필기체")
}

enum class ReadingMode(val label: String) {
    PAGED("Paged"),
    SCROLL("Scroll")
}

enum class PageTurnDirection(val label: String) {
    LTR("오른쪽 넘김"),
    RTL("왼쪽 넘김")
}

enum class TextAlignMode(val label: String) {
    LEFT("Left"),
    JUSTIFY("Justify")
}

data class ReaderSettings(
    val appThemeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val activeCustomAppThemeId: String? = null,
    val appLanguage: AppLanguage = AppLanguage.KO,
    val readerTheme: ReaderTheme = ReaderTheme.PAPER,
    val fontFamily: ReaderFontFamily = ReaderFontFamily.SERIF,
    val customFontPath: String? = null,
    val fontSizeSp: Float = 17f,
    val letterSpacingSp: Float = 0f,
    val lineHeightMultiplier: Float = 1.65f,
    val paragraphSpacingDp: Float = 14f,
    val horizontalMarginDp: Float = 22f,
    val verticalMarginDp: Float = 48f,
    val marginLeftDp: Float = 22f,
    val marginRightDp: Float = 22f,
    val marginTopDp: Float = 48f,
    val marginBottomDp: Float = 48f,
    val customBackgroundHex: Long? = null,
    val customTextColorHex: Long? = null,
    val backgroundImagePath: String? = null,
    val readingMode: ReadingMode = ReadingMode.PAGED,
    val pageTurnDirection: PageTurnDirection = PageTurnDirection.LTR,
    val pagedParagraphsPerPage: Int = 3,
    val splitLongParagraphsInPaged: Boolean = true,
    val epubColumnsPerScreen: Int = 1, // 0 = Auto (2 in landscape, 1 in portrait), 1..3 = fixed columns
    val epubCenterEachColumn: Boolean = true, // Center each column within its 1/N slot instead of clumping together
    val epubOriginalCssMode: Boolean = false, // Render EPUB with 100% publisher CSS via Rust parallel unpack + WebView
    val pdfTwoPageInLandscape: Boolean = true,
    val pdfPageLayoutMode: Int = 0, // 0 = Auto (2P in landscape), 1 = Always 1P, 2 = Always 2P
    val pdfInvertNight: Boolean = false,
    val pdfZoomLocked: Boolean = false,
    val pdfLockedZoomScale: Float = 1f,
    val pdfAutoCropMargins: Boolean = false,
    val pdfCropStrength: Int = 100, // 20..120 (%) margin crop aggressiveness
    val pdfDoubleTapZoom: Boolean = true,
    val pdfPrefetchPages: Int = 8, // 4 / 8 / 12 pages to prefetch ahead
    val pdfDiskCacheEnabled: Boolean = true,
    val pdfVolumeKeyNavigation: Boolean = true,
    val textAlignMode: TextAlignMode = TextAlignMode.LEFT,
    val textBold: Boolean = false,
    val textItalic: Boolean = false,
    val textUnderline: Boolean = false,
    val textShadow: Boolean = false,
    val textAntiAlias: Boolean = true,
    val breakByCharacter: Boolean = false,
    val tightSpacing: Boolean = false,
    val verticalAlignMode: VerticalAlignMode = VerticalAlignMode.TOP,
    val verticalTextMode: Boolean = false,
    val readingLineMode: Int = 0, // 0 = Sentence-level, 1 = Paragraph-level
    val brightness: Float = -1f, // -1f = system default
    val warmthAlpha: Float = 0f, // 0f..0.35f warm amber filter
    val keepScreenOn: Boolean = true,
    val volumeKeyNavigation: Boolean = true,
    val bionicReading: Boolean = false,
    val focusMode: Boolean = false,
    val autoScrollSpeed: Float = 1.0f, // 0.5x..3.0x
    val ttsRate: Float = 1.0f,
    val ttsPitch: Float = 1.0f,
    val dailyGoalMinutes: Int = 30,
    val libraryLayout: LibraryLayout = LibraryLayout.LIST,
    val libraryDensity: ViewDensity = ViewDensity.MEDIUM,
    val librarySort: LibrarySort = LibrarySort.RECENT,
    val libraryFolderTreeMode: Boolean = true,
    val removeMissingOnRescan: Boolean = false,
    val mainLibraryTreeUri: String = "",
    val mainLibraryFolderLabel: String = ""
)

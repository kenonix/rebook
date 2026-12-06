package com.rebook.app.ui.i18n

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import com.rebook.app.domain.model.AppLanguage
import com.rebook.app.domain.model.AppThemeMode
import com.rebook.app.domain.model.LibraryFilter
import com.rebook.app.domain.model.LibrarySort
import com.rebook.app.domain.model.PageTurnDirection
import com.rebook.app.domain.model.ReaderFontFamily
import com.rebook.app.domain.model.ReaderTheme
import com.rebook.app.domain.model.ReadingMode
import com.rebook.app.domain.model.TextAlignMode
import com.rebook.app.domain.model.ViewDensity

val LocalAppLanguage = compositionLocalOf { AppLanguage.KO }

@Composable
fun tr(ko: String, en: String): String =
    if (LocalAppLanguage.current == AppLanguage.EN) en else ko

fun AppLanguage.t(ko: String, en: String): String =
    if (this == AppLanguage.EN) en else ko

@Composable
fun LibraryFilter.localizedLabel(): String = when (this) {
    LibraryFilter.ALL -> tr("전체", "All")
    LibraryFilter.READING -> tr("읽는 중", "Reading")
    LibraryFilter.UNREAD -> tr("안 읽음", "Unread")
    LibraryFilter.COMPLETED -> tr("완독", "Completed")
    LibraryFilter.FAVORITES -> tr("즐겨찾기", "Favorites")
}

@Composable
fun LibrarySort.localizedLabel(): String = when (this) {
    LibrarySort.RECENT -> tr("최근 읽은 순", "Recent")
    LibrarySort.TITLE -> tr("제목 순", "Title")
    LibrarySort.AUTHOR -> tr("저자 순", "Author")
    LibrarySort.PROGRESS -> tr("진도 순", "Progress")
    LibrarySort.ADDED -> tr("추가 순", "Added")
}

@Composable
fun AppThemeMode.localizedLabel(): String = when (this) {
    AppThemeMode.SYSTEM -> tr("시스템", "System")
    AppThemeMode.LIGHT -> tr("라이트", "Light")
    AppThemeMode.DARK -> tr("다크", "Dark")
    AppThemeMode.SEPIA -> tr("세피아", "Sepia")
    AppThemeMode.NORD -> tr("노드", "Nord")
    AppThemeMode.FOREST -> tr("포레스트", "Forest")
    AppThemeMode.ROSE -> tr("로즈", "Rose")
    AppThemeMode.AMOLED -> "AMOLED"
}

@Composable
fun ReaderTheme.localizedLabel(): String = when (this) {
    ReaderTheme.PAPER -> tr("종이", "Paper")
    ReaderTheme.SEPIA -> tr("세피아", "Sepia")
    ReaderTheme.SLATE -> tr("슬레이트", "Slate")
    ReaderTheme.OBSIDIAN -> tr("옵시디언", "Obsidian")
    ReaderTheme.EINK -> tr("전자잉크", "E-Ink")
}

@Composable
fun ReadingMode.localizedLabel(): String = when (this) {
    ReadingMode.SCROLL -> tr("스크롤", "Scroll")
    ReadingMode.PAGED -> tr("페이지", "Paged")
}

@Composable
fun PageTurnDirection.localizedLabel(): String = when (this) {
    PageTurnDirection.LTR -> tr("좌 → 우", "L → R")
    PageTurnDirection.RTL -> tr("우 → 좌", "R → L")
}

@Composable
fun ViewDensity.localizedLabel(): String = when (this) {
    ViewDensity.SMALL -> tr("작게", "Small")
    ViewDensity.MEDIUM -> tr("중간", "Medium")
    ViewDensity.LARGE -> tr("크게", "Large")
}

@Composable
fun TextAlignMode.localizedLabel(): String = when (this) {
    TextAlignMode.LEFT -> tr("왼쪽", "Left")
    TextAlignMode.JUSTIFY -> tr("양쪽", "Justify")
}

@Composable
fun ReaderFontFamily.localizedLabel(): String = when (this) {
    ReaderFontFamily.BOOK_ORIGINAL -> tr("책 내장 원본", "Book Original")
    ReaderFontFamily.SANS -> tr("고딕", "Sans")
    ReaderFontFamily.SERIF -> tr("명조", "Serif")
    ReaderFontFamily.MONO -> tr("고정폭", "Mono")
    ReaderFontFamily.CURSIVE -> tr("필기체", "Cursive")
}

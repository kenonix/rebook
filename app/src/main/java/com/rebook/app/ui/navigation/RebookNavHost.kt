package com.rebook.app.ui.navigation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.rebook.app.di.AppContainer
import com.rebook.app.domain.model.ReaderSettings
import com.rebook.app.ui.components.CommandPaletteDialog
import com.rebook.app.ui.components.RebookDivider
import com.rebook.app.ui.i18n.LocalAppLanguage
import com.rebook.app.ui.i18n.tr
import com.rebook.app.ui.library.LibraryScreen
import com.rebook.app.ui.library.LibraryViewModel
import com.rebook.app.ui.notes.NotesScreen
import com.rebook.app.ui.notes.NotesViewModel
import com.rebook.app.ui.reader.ReaderScreen
import com.rebook.app.ui.reader.ReaderViewModel
import com.rebook.app.ui.stats.StatsScreen
import com.rebook.app.ui.stats.StatsViewModel
import com.rebook.app.ui.theme.RebookTokens

private enum class TopLevelTab(
    val route: String,
    val labelKo: String,
    val labelEn: String,
    val icon: ImageVector
) {
    LIBRARY("library", "서재", "Library", Icons.Outlined.AutoStories),
    NOTES("notes", "노트", "Notes", Icons.Outlined.BookmarkBorder),
    STATS("stats", "활동 · 설정", "Activity", Icons.Outlined.BarChart)
}

@Composable
fun RebookNavHost(
    container: AppContainer,
    incomingUri: Uri?,
    onIncomingUriConsumed: () -> Unit,
    registerVolumeKeyHandler: (((Boolean) -> Boolean)?) -> Unit
) {
    val navController = rememberNavController()
    val libraryViewModel: LibraryViewModel = viewModel(
        factory = LibraryViewModel.factory(
            container.libraryRepository,
            container.preferencesRepository,
            container.sftpConfigRepository,
            container.sftpSyncManager,
            container.bookIntegrityChecker
        )
    )
    val notesViewModel: NotesViewModel = viewModel(
        factory = NotesViewModel.factory(container.libraryRepository)
    )
    val statsViewModel: StatsViewModel = viewModel(
        factory = StatsViewModel.factory(
            container.libraryRepository,
            container.preferencesRepository,
            container.sftpConfigRepository,
            container.sftpSyncManager
        )
    )

    val libraryState by libraryViewModel.uiState.collectAsStateWithLifecycle()
    val appSettings by container.preferencesRepository.settingsFlow.collectAsStateWithLifecycle(
        initialValue = ReaderSettings()
    )
    var showCommandPalette by remember { mutableStateOf(false) }

    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            libraryViewModel.importBook(uri) { newBookId ->
                navController.navigate("reader/$newBookId")
            }
        }
    }

    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            libraryViewModel.importFolder(treeUri)
        }
    }

    val launchImport = {
        openDocumentLauncher.launch(
            arrayOf(
                "application/epub+zip",
                "application/pdf",
                "text/plain",
                "text/markdown",
                "application/octet-stream"
            )
        )
    }

    val launchFolderImport = {
        openFolderLauncher.launch(null)
    }

    // Handle external "Open with Rebook" file intents
    LaunchedEffect(incomingUri) {
        if (incomingUri != null) {
            libraryViewModel.importBook(incomingUri) { newBookId ->
                navController.navigate("reader/$newBookId")
            }
            onIncomingUriConsumed()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val isReaderRoute = currentRoute?.startsWith("reader/") == true

    CompositionLocalProvider(LocalAppLanguage provides appSettings.appLanguage) {
    Scaffold(
        containerColor = RebookTokens.colors.canvas,
        bottomBar = {
            if (!isReaderRoute) {
                RebookBottomBar(
                    currentRoute = currentRoute,
                    onSelectTab = { tab ->
                        navController.navigate(tab.route) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = TopLevelTab.LIBRARY.route,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isReaderRoute) Modifier
                    else Modifier
                        .statusBarsPadding()
                        .padding(bottom = innerPadding.calculateBottomPadding())
                )
        ) {
            composable(TopLevelTab.LIBRARY.route) {
                LibraryScreen(
                    viewModel = libraryViewModel,
                    onOpenBook = { bookId -> navController.navigate("reader/$bookId") },
                    onImportClick = launchImport,
                    onImportFolderClick = launchFolderImport,
                    onOpenCommandPalette = { showCommandPalette = true }
                )
            }

            composable(TopLevelTab.NOTES.route) {
                NotesScreen(
                    viewModel = notesViewModel,
                    onOpenBook = { bookId -> navController.navigate("reader/$bookId") }
                )
            }

            composable(TopLevelTab.STATS.route) {
                StatsScreen(viewModel = statsViewModel)
            }

            composable(
                route = "reader/{bookId}",
                arguments = listOf(navArgument("bookId") { type = NavType.LongType })
            ) { entry ->
                val bookId = entry.arguments?.getLong("bookId") ?: return@composable
                val readerViewModel: ReaderViewModel = viewModel(
                    key = "reader_$bookId",
                    factory = ReaderViewModel.factory(
                        bookId = bookId,
                        repository = container.libraryRepository,
                        preferences = container.preferencesRepository,
                        ttsController = container.ttsController
                    )
                )
                ReaderScreen(
                    viewModel = readerViewModel,
                    onBack = { navController.popBackStack() },
                    registerVolumeKeyHandler = registerVolumeKeyHandler
                )
            }
        }
    }

    if (showCommandPalette) {
        CommandPaletteDialog(
            books = libraryState.allBooks,
            onDismiss = { showCommandPalette = false },
            onOpenBook = { bookId -> navController.navigate("reader/$bookId") },
            onImportFile = launchImport,
            onImportFolder = launchFolderImport,
            onToggleTheme = libraryViewModel::cycleAppTheme,
            onToggleLanguage = libraryViewModel::toggleAppLanguage
        )
    }
    }
}

@Composable
private fun RebookBottomBar(
    currentRoute: String?,
    onSelectTab: (TopLevelTab) -> Unit
) {
    val colors = RebookTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .navigationBarsPadding()
    ) {
        RebookDivider()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TopLevelTab.entries.forEach { tab ->
                val selected = currentRoute == tab.route
                val tint = if (selected) colors.foreground else colors.foregroundSubtle
                Column(
                    modifier = Modifier
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val tabLabel = tr(tab.labelKo, tab.labelEn)
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tabLabel,
                        tint = tint,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = tabLabel,
                        color = tint,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
    }
}

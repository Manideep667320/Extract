package com.extract.whatsappcollector.ui.navigation

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.extract.whatsappcollector.ui.components.OpportunityDetailSheet
import com.extract.whatsappcollector.ui.components.OpportunityDetailViewModel
import com.extract.whatsappcollector.ui.screens.corpus.CorpusImportViewModel
import com.extract.whatsappcollector.ui.screens.corpus.ImportChatHistoryDialog
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsViewModel
import com.extract.whatsappcollector.ui.screens.discover.DiscoverScreen
import com.extract.whatsappcollector.ui.screens.discover.DiscoverViewModel
import com.extract.whatsappcollector.ui.screens.feed.MessageFeedViewModel
import com.extract.whatsappcollector.ui.screens.groups.GroupManagementViewModel
import com.extract.whatsappcollector.ui.screens.onboarding.OnboardingScreen
import com.extract.whatsappcollector.ui.screens.profile.ProfileScreen
import com.extract.whatsappcollector.ui.screens.saved.SavedScreen
import com.extract.whatsappcollector.ui.screens.saved.SavedViewModel
import com.extract.whatsappcollector.ui.screens.search.SearchScreen
import com.extract.whatsappcollector.ui.screens.search.SearchViewModel
import com.extract.whatsappcollector.ui.screens.sources.SourcesScreen
import com.extract.whatsappcollector.ui.theme.LocalExtractColors

enum class AppTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    DISCOVER("Discover", Icons.Filled.Explore, Icons.Outlined.Explore),
    SEARCH("Search", Icons.Filled.Search, Icons.Outlined.Search),
    SAVED("Saved", Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder),
    SOURCES("Sources", Icons.Filled.Forum, Icons.Outlined.Forum),
    PROFILE("Profile", Icons.Filled.Person, Icons.Outlined.PersonOutline)
}

@Composable
fun MainAppScaffold(
    discoverViewModel: DiscoverViewModel,
    searchViewModel: SearchViewModel,
    savedViewModel: SavedViewModel,
    groupViewModel: GroupManagementViewModel,
    feedViewModel: MessageFeedViewModel,
    diagnosticsViewModel: DiagnosticsViewModel,
    corpusImportViewModel: CorpusImportViewModel,
    detailViewModel: OpportunityDetailViewModel
) {
    val diagState by diagnosticsViewModel.uiState.collectAsState()
    var currentTab by remember { mutableStateOf(AppTab.DISCOVER) }
    val semantic = LocalExtractColors.current

    if (!diagState.onboardingCompleted) {
        OnboardingScreen(
            diagnosticsViewModel = diagnosticsViewModel,
            groupViewModel = groupViewModel,
            onOpenImportChat = { corpusImportViewModel.openDialog(null) },
            onCompleted = { diagnosticsViewModel.completeOnboarding() }
        )
        ImportChatHistoryDialog(viewModel = corpusImportViewModel)
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                HorizontalDivider(thickness = 1.dp, color = semantic.hairlineBorder)
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp
                ) {
                    AppTab.entries.forEach { tab ->
                        val selected = currentTab == tab
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentTab = tab },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label
                                )
                            },
                            label = { Text(tab.label, maxLines = 1, softWrap = false) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                indicatorColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        val modifier = Modifier.padding(padding)
        when (currentTab) {
            AppTab.DISCOVER -> DiscoverScreen(
                viewModel = discoverViewModel,
                onOpenItem = { detailViewModel.openItem(it) },
                onNavigateToSources = { currentTab = AppTab.SOURCES },
                modifier = modifier
            )
            AppTab.SEARCH -> SearchScreen(
                viewModel = searchViewModel,
                onOpenItem = { detailViewModel.openItem(it) },
                modifier = modifier
            )
            AppTab.SAVED -> SavedScreen(
                viewModel = savedViewModel,
                onOpenItem = { detailViewModel.openItem(it) },
                onNavigateToDiscover = { currentTab = AppTab.DISCOVER },
                modifier = modifier
            )
            AppTab.SOURCES -> SourcesScreen(
                groupViewModel = groupViewModel,
                feedViewModel = feedViewModel,
                onOpenImportChat = { group -> corpusImportViewModel.openDialog(group) },
                modifier = modifier
            )
            AppTab.PROFILE -> ProfileScreen(
                diagnosticsViewModel = diagnosticsViewModel,
                onNavigateToSources = { currentTab = AppTab.SOURCES },
                modifier = modifier
            )
        }
    }

    OpportunityDetailSheet(viewModel = detailViewModel)
    ImportChatHistoryDialog(viewModel = corpusImportViewModel)
}

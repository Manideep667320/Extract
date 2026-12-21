package com.extract.whatsappcollector.ui.screens.sources

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.extract.whatsappcollector.ui.screens.feed.MessageFeedScreen
import com.extract.whatsappcollector.ui.screens.feed.MessageFeedViewModel
import com.extract.whatsappcollector.ui.screens.groups.GroupManagementScreen
import com.extract.whatsappcollector.ui.screens.groups.GroupManagementViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(
    groupViewModel: GroupManagementViewModel,
    feedViewModel: MessageFeedViewModel,
    onOpenImportChat: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val feedState by feedViewModel.uiState.collectAsState()
    var showCorpusSheet by remember { mutableStateOf(false) }

    GroupManagementScreen(
        viewModel = groupViewModel,
        onOpenImportChat = onOpenImportChat,
        capturedMessageCount = feedState.totalCount,
        onOpenCorpus = { showCorpusSheet = true },
        modifier = modifier
    )

    if (showCorpusSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCorpusSheet = false },
            containerColor = MaterialTheme.colorScheme.background,
            dragHandle = { BottomSheetDefaults.DragHandle() }
        ) {
            MessageFeedScreen(
                viewModel = feedViewModel,
                onOpenImportChat = { grp ->
                    showCorpusSheet = false
                    onOpenImportChat(grp)
                },
                modifier = Modifier.fillMaxHeight(0.88f)
            )
        }
    }
}

package com.extract.whatsappcollector.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import com.extract.whatsappcollector.sync.WorkManagerDeadlineReminderScheduler
import com.extract.whatsappcollector.ui.components.OpportunityDetailViewModel
import com.extract.whatsappcollector.ui.navigation.MainAppScaffold
import com.extract.whatsappcollector.ui.screens.corpus.CorpusImportViewModel
import com.extract.whatsappcollector.ui.screens.diagnostics.DiagnosticsViewModel
import com.extract.whatsappcollector.ui.screens.discover.DiscoverViewModel
import com.extract.whatsappcollector.ui.screens.feed.MessageFeedViewModel
import com.extract.whatsappcollector.ui.screens.groups.GroupManagementViewModel
import com.extract.whatsappcollector.ui.screens.saved.SavedViewModel
import com.extract.whatsappcollector.ui.screens.search.SearchViewModel
import com.extract.whatsappcollector.ui.theme.WhatsAppCollectorTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val discoverViewModel: DiscoverViewModel by viewModels()
    private val searchViewModel: SearchViewModel by viewModels()
    private val savedViewModel: SavedViewModel by viewModels()
    private val feedViewModel: MessageFeedViewModel by viewModels()
    private val groupViewModel: GroupManagementViewModel by viewModels()
    private val diagnosticsViewModel: DiagnosticsViewModel by viewModels()
    private val corpusImportViewModel: CorpusImportViewModel by viewModels()
    private val detailViewModel: OpportunityDetailViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }
        setContent {
            WhatsAppCollectorTheme {
                MainAppScaffold(
                    discoverViewModel = discoverViewModel,
                    searchViewModel = searchViewModel,
                    savedViewModel = savedViewModel,
                    groupViewModel = groupViewModel,
                    feedViewModel = feedViewModel,
                    diagnosticsViewModel = diagnosticsViewModel,
                    corpusImportViewModel = corpusImportViewModel,
                    detailViewModel = detailViewModel
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        diagnosticsViewModel.checkPermission(this)
        diagnosticsViewModel.refreshAuthState()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        intent ?: return
        val reminderItemId = intent.getStringExtra(WorkManagerDeadlineReminderScheduler.EXTRA_KNOWLEDGE_ITEM_ID)
        if (!reminderItemId.isNullOrBlank()) {
            detailViewModel.openItemById(reminderItemId)
            return
        }

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                if (streamUri != null) {
                    corpusImportViewModel.loadFromUri(this, streamUri)
                } else if (!sharedText.isNullOrBlank()) {
                    corpusImportViewModel.loadFromSharedText(sharedText, subject)
                }
            }
            Intent.ACTION_VIEW -> {
                val dataUri = intent.data
                if (dataUri != null) {
                    corpusImportViewModel.loadFromUri(this, dataUri)
                }
            }
        }
    }
}

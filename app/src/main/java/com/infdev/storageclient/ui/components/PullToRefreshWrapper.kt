package com.infdev.storageclient.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll

/**
 * Wraps any scrollable content (LazyColumn, LazyVerticalGrid, etc.) with a
 * browser-style swipe-down-to-refresh spinner. The spinner is driven
 * PURELY by the drag gesture itself (state.isRefreshing flips true only
 * when the user actually pulls past the threshold) - it is deliberately
 * NOT wired to any external "is this screen loading" boolean, because
 * that was previously causing the spinner to appear during silent
 * background/tab-switch refreshes too, which should be invisible.
 *
 * onRefresh is a suspend function so the spinner stays visible for the
 * actual duration of the refresh (state.endRefresh() is only called once
 * onRefresh completes), rather than disappearing instantly.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullToRefreshWrapper(
    onRefresh: suspend () -> Unit,
    content: @Composable () -> Unit
) {
    val state = rememberPullToRefreshState()

    if (state.isRefreshing) {
        LaunchedEffect(true) {
            onRefresh()
            state.endRefresh()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(state.nestedScrollConnection)
    ) {
        content()
        PullToRefreshContainer(
            state = state,
            modifier = Modifier.align(Alignment.TopCenter),
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onBackground
        )
    }
}

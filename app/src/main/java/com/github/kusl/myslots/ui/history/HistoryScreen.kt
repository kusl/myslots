package com.github.kusl.myslots.ui.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.Odds
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.data.HistoryFilter
import com.github.kusl.myslots.data.PageKey
import com.github.kusl.myslots.data.SpinStore
import com.github.kusl.myslots.ui.Format
import com.github.kusl.myslots.ui.components.ReelTiles
import com.github.kusl.myslots.ui.components.ScreenTitle
import com.github.kusl.myslots.ui.components.TierBadge
import com.github.kusl.myslots.ui.theme.Casino
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryState(
    val filter: HistoryFilter = HistoryFilter.ALL,
    val spins: List<Spin> = emptyList(),
    val loading: Boolean = true,
    val end: Boolean = false,
)

/**
 * Pages through the spin database newest first, 100 at a time, with keyset paging so the
 * millionth spin loads as fast as the first. New spins are added to the top as they're stored.
 */
class HistoryViewModel(private val store: SpinStore) : ViewModel() {
    private val log = Logger("History")
    private val _state = MutableStateFlow(HistoryState())
    private var loadJob: Job? = null

    val state: StateFlow<HistoryState> = _state.asStateFlow()

    init {
        reload()
        viewModelScope.launch { store.changes.drop(1).collect { refreshHead() } }
    }

    fun setFilter(filter: HistoryFilter) {
        if (filter == _state.value.filter) return
        _state.value = HistoryState(filter = filter)
        reload()
    }

    private fun reload() {
        loadJob?.cancel()
        val filter = _state.value.filter
        loadJob = viewModelScope.launch {
            val page = store.page(filter, null, PAGE)
            _state.update { if (it.filter == filter) it.copy(spins = page, loading = false, end = page.size < PAGE) else it }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.end || s.spins.isEmpty()) return
        _state.update { it.copy(loading = true) }
        loadJob = viewModelScope.launch {
            val page = store.page(s.filter, PageKey.of(s.spins.last()), PAGE)
            log.d { "Loaded ${page.size} more ${s.filter} spins after ${s.spins.size}" }
            _state.update { if (it.filter == s.filter) it.copy(spins = it.spins + page, loading = false, end = page.size < PAGE) else it }
        }
    }

    private suspend fun refreshHead() {
        val s = _state.value
        val head = s.spins.firstOrNull()
        if (head == null) return reload()
        val newer = store.newer(s.filter, PageKey.of(head))
        // Nothing newer means older spins arrived (an import): start again from the top.
        if (newer.isEmpty() || newer.size >= 500) return reload()
        _state.update { if (it.filter == s.filter) it.copy(spins = newer + it.spins) else it }
    }

    private companion object {
        const val PAGE = 100
    }
}

@Composable
fun HistoryRoute(container: AppContainer, onOpenSpin: (Spin) -> Unit) {
    val vm: HistoryViewModel = viewModel { HistoryViewModel(container.store) }
    val state by vm.state.collectAsStateWithLifecycle()
    val stats by container.store.stats.collectAsStateWithLifecycle()
    HistoryContent(state, stats, vm::setFilter, vm::loadMore, onOpenSpin)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryContent(
    state: HistoryState,
    stats: SpinStats?,
    onFilter: (HistoryFilter) -> Unit,
    onLoadMore: () -> Unit,
    onOpenSpin: (Spin) -> Unit,
    listState: LazyListState = rememberLazyListState(),
) {
    LaunchedEffect(listState, state.spins.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { last -> if (last >= state.spins.size - 30) onLoadMore() }
    }
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("History", stats?.let { "${Odds.count(it.total)} spins, all kept on this phone" })
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (f in HistoryFilter.entries) {
                val count = when (f) {
                    HistoryFilter.ALL -> stats?.total
                    HistoryFilter.WINS -> stats?.wins
                    HistoryFilter.JACKPOTS -> stats?.jackpots
                }
                FilterChip(
                    selected = state.filter == f,
                    onClick = { onFilter(f) },
                    label = { Text(if (count == null) f.label else "${f.label} · ${Odds.count(count)}") },
                )
            }
        }
        if (!state.loading && state.spins.isEmpty()) {
            EmptyHistory(state.filter)
            return@Column
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(state.spins, key = { it.id.toString() }) { spin ->
                HistoryRow(spin, onOpenSpin)
                HorizontalDivider(color = Casino.cardBorder.copy(alpha = 0.5f))
            }
            if (state.loading) {
                item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            }
        }
    }
}

@Composable
private fun HistoryRow(spin: Spin, onOpen: (Spin) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(spin) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ReelTiles(spin.reels, size = 28.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    spin.outcome.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (spin.outcome.isWin) Casino.tier(spin.outcome.tier) else Casino.textDim,
                )
                TierBadge(spin.outcome)
            }
            Text(
                Format.shortTime(spin.atMillis) + if (spin.auto) " · auto" else "",
                style = MaterialTheme.typography.bodySmall,
                color = Casino.textDim,
            )
        }
        if (spin.outcome.isWin) {
            Text(Odds.oneIn(spin.outcome), style = MaterialTheme.typography.labelMedium, color = Casino.textDim)
        }
    }
}

@Composable
private fun EmptyHistory(filter: HistoryFilter) {
    val text = when (filter) {
        HistoryFilter.ALL -> "No spins yet. Every spin you make is kept here, forever."
        HistoryFilter.WINS -> "No winners yet. About 1 spin in ${Odds.count(Outcome.SPINS_PER_WIN)} wins something."
        HistoryFilter.JACKPOTS -> "No jackpots yet. They come about once in ${Odds.count(Outcome.SPINS_PER_JACKPOT)} spins; every one will be kept here."
    }
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = Casino.textDim, textAlign = TextAlign.Center)
    }
}

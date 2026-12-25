package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Index of the current section: the last one whose start index is ≤ the first visible list item (pure logic). */
internal fun currentSection(titles: List<String>, starts: Map<String, Int>, firstVisible: Int): Int {
    var cur = 0
    for ((i, t) in titles.withIndex()) {
        val s = starts[t] ?: continue
        if (s <= firstVisible) cur = i
    }
    return cur
}

/**
 * Shared section bar for screens with subheadings: highlights the section currently on screen,
 * scrolls along with it (current section on the left) and jumps to the heading on tap.
 * [starts] maps a section title to the list index of its heading (filled by the caller while building the list).
 */
@Composable
fun SectionNavBar(
    titles: List<String>,
    starts: Map<String, Int>,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val current by remember(titles) { derivedStateOf {
        // at the end of the list the last section applies, even if its heading never reaches the very top
        if (!listState.canScrollForward && listState.canScrollBackward) currentSection(titles, starts, Int.MAX_VALUE)
        else currentSection(titles, starts, listState.firstVisibleItemIndex)
    } }
    LaunchedEffect(current) { rowState.animateScrollToItem(current) }
    LazyRow(
        modifier.fillMaxWidth(), state = rowState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(titles) { i, t ->
            FilterChip(
                selected = i == current,
                onClick = { starts[t]?.let { idx -> scope.launch { listState.animateScrollToItem(idx) } } },
                label = { Text(t) },
            )
        }
    }
}

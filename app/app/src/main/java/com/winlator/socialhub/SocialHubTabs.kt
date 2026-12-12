package com.winlator.socialhub

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import com.winlator.ui.theme.WinlatorTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.function.Consumer

/**
 * Compose tab bar reskin for [SocialHubFragment].
 *
 * Presentation only: the ViewPager2, its adapter, child fragments and all
 * web/logic behavior stay exactly as before. Selection is synced both ways
 * (tab taps drive the pager; pager swipes update the selected tab here).
 */
object SocialHubTabs {
    private val selectedTabFlow = MutableStateFlow(0)

    @JvmStatic
    fun setSelectedTab(index: Int) {
        selectedTabFlow.value = index
    }

    @JvmStatic
    fun bind(view: ComposeView, titles: List<String>, onTabSelected: Consumer<Int>) {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            WinlatorTheme {
                val selectedTab by selectedTabFlow.collectAsState()
                TabRow(
                    selectedTabIndex = selectedTab.coerceIn(0, maxOf(0, titles.size - 1)),
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                ) {
                    titles.forEachIndexed { index, title ->
                        Tab(
                            selected = selectedTab == index,
                            onClick = {
                                setSelectedTab(index)
                                onTabSelected.accept(index)
                            },
                            text = { Text(title) },
                        )
                    }
                }
            }
        }
    }
}

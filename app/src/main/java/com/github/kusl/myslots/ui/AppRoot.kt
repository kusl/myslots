package com.github.kusl.myslots.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.kusl.myslots.AppContainer
import com.github.kusl.myslots.R
import com.github.kusl.myslots.ui.detail.SpinDetailRoute
import com.github.kusl.myslots.ui.history.HistoryRoute
import com.github.kusl.myslots.ui.machine.MachineRoute
import com.github.kusl.myslots.ui.settings.SettingsRoute
import com.github.kusl.myslots.ui.stats.StatsRoute
import com.github.kusl.myslots.ui.theme.Casino
import com.github.kusl.myslots.ui.theme.casinoBackground

/** The four main screens. History and results open on top of them. */
enum class Tab(val label: String, @DrawableRes val icon: Int) {
    PLAY("Play", R.drawable.ic_casino),
    HISTORY("History", R.drawable.ic_history),
    STATS("Stats", R.drawable.ic_bar_chart),
    SETTINGS("Settings", R.drawable.ic_settings),
}

/**
 * Navigation: a bottom bar on phones, a side rail on tablets, foldables and landscape. A spin's
 * detail opens over whichever tab you're on; Back closes it, then returns to Play.
 * Both survive rotation and process death.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppRoot(container: AppContainer) {
    var tabName by rememberSaveable { mutableStateOf(Tab.PLAY.name) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var everyone by rememberSaveable { mutableStateOf(false) }
    val tab = Tab.valueOf(tabName)
    val importState by container.backup.importState.collectAsStateWithLifecycle()

    BackHandler(enabled = detailId != null || tab != Tab.PLAY) {
        if (detailId != null) detailId = null else tabName = Tab.PLAY.name
    }
    val select: (Tab) -> Unit = {
        detailId = null
        tabName = it.name
    }

    BoxWithConstraints(Modifier.fillMaxSize().casinoBackground()) {
        val rail = maxWidth >= 600.dp
        val content: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier) {
                val id = detailId
                if (id != null) {
                    SpinDetailRoute(container, id, onBack = { detailId = null })
                } else {
                    when (tab) {
                        Tab.PLAY -> MachineRoute(container, onOpenSpin = { detailId = it.id.toString() })
                        Tab.HISTORY -> HistoryRoute(container, onOpenSpin = { detailId = it.id.toString() })
                        Tab.STATS -> StatsRoute(container, everyone, onEveryone = { everyone = it }, onOpenSpin = { detailId = it.id.toString() })
                        Tab.SETTINGS -> SettingsRoute(container)
                    }
                }
            }
        }
        if (rail) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(containerColor = Casino.night.copy(alpha = 0.6f)) {
                    for (t in Tab.entries) {
                        NavigationRailItem(
                            selected = t == tab,
                            onClick = { select(t) },
                            icon = { Icon(painterResource(t.icon), contentDescription = null) },
                            label = { Text(t.label) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = Casino.night,
                                indicatorColor = Casino.gold,
                                unselectedIconColor = Casino.textDim,
                                unselectedTextColor = Casino.textDim,
                                selectedTextColor = Casino.gold,
                            ),
                        )
                    }
                }
                content(
                    Modifier.weight(1f).fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)),
                )
            }
        } else {
            Scaffold(
                containerColor = Color.Transparent,
                bottomBar = {
                    NavigationBar(containerColor = Casino.night.copy(alpha = 0.85f)) {
                        for (t in Tab.entries) {
                            NavigationBarItem(
                                selected = t == tab,
                                onClick = { select(t) },
                                icon = { Icon(painterResource(t.icon), contentDescription = null) },
                                label = { Text(t.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Casino.night,
                                    indicatorColor = Casino.gold,
                                    unselectedIconColor = Casino.textDim,
                                    unselectedTextColor = Casino.textDim,
                                    selectedTextColor = Casino.gold,
                                ),
                            )
                        }
                    }
                },
            ) { padding ->
                content(
                    Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                )
            }
        }
    }

    ImportDialog(
        importState,
        onConfirm = container.backup::confirm,
        onDismiss = {
            container.backup.dismiss()
            if (importState is com.github.kusl.myslots.data.ImportState.Done) select(Tab.HISTORY)
        },
    )
}

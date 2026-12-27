package dev.cornice.launcher.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import dev.cornice.launcher.R
import dev.cornice.launcher.apps.AppEntry

/** [canSwitch]: se no c'è un workspace solo, e il suo pallino serve per togliere le app. */
class WorkspaceState(val current: Int, val apps: List<List<AppEntry>>, val canSwitch: Boolean)

class WorkspaceActions(
    val go: (Int) -> Unit,
    /** Apre il menu sopra le app. Falso se non si può: allora si apre nella Home. */
    val menu: (Int, IntRect) -> Boolean,
    val remove: (AppEntry) -> Unit,
    /** Dimentica le app di un workspace. Le finestre aperte restano: Cornice non può chiuderle. */
    val clear: (Int) -> Unit,
)

/**
 * Un pallino per workspace: quello attivo si allunga, quelli vuoti sono più spenti. Se non si può cambiare ce n'è
 * uno solo, quando ha delle app, e toccarlo apre il suo menu.
 */
@Composable
fun WorkspaceDots(state: WorkspaceState, actions: WorkspaceActions, modifier: Modifier = Modifier) {
    if (!state.canSwitch && state.apps[state.current].isEmpty()) return
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.background(colors.surfaceContainerHighest, CircleShape).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        state.apps.forEachIndexed { index, apps ->
            val active = index == state.current
            if (!active && !state.canSwitch) return@forEachIndexed
            val name = stringResource(R.string.workspace, index + 1)
            val height by animateDpAsState(if (active) 30.dp else 10.dp, label = "dot")
            val color by animateColorAsState(
                when {
                    active -> colors.primary
                    apps.isNotEmpty() -> colors.onSurfaceVariant
                    else -> colors.outlineVariant
                },
                label = "dotColor",
            )
            var menu by remember { mutableStateOf(false) }
            var onScreen by remember { mutableStateOf(IntRect.Zero) }
            val openMenu = { if (apps.isNotEmpty()) menu = !actions.menu(index, onScreen) }
            Box(
                Modifier
                    .size(width = 40.dp, height = height + 26.dp)
                    .onGloballyPositioned { onScreen = IntRect(it.positionOnScreen().round(), it.size) }
                    .semantics {
                        contentDescription = name
                        selected = active
                    }
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onLongClick = openMenu,
                        onClick = { if (state.canSwitch) actions.go(index) else openMenu() },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(10.dp).height(height).background(color, CircleShape))
                DropdownMenu(menu && apps.isNotEmpty(), onDismissRequest = { menu = false }) {
                    DotMenuItems(index, apps, actions)
                }
            }
        }
    }
}

@Composable
fun DotMenuItems(index: Int, apps: List<AppEntry>, actions: WorkspaceActions) {
    apps.forEach { app ->
        DropdownMenuItem(text = { Text(stringResource(R.string.workspace_remove, app.label)) }, onClick = { actions.remove(app) })
    }
    DropdownMenuItem(text = { Text(stringResource(R.string.workspace_clear)) }, onClick = { actions.clear(index) })
}

package dev.cornice.launcher.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.R
import dev.cornice.launcher.apps.AppEntry
import dev.cornice.launcher.apps.search

class AppActions(
    val launch: (AppEntry) -> Unit,
    val toggleDock: (AppEntry) -> Unit,
    val details: (AppEntry) -> Unit,
)

@Composable
fun Drawer(
    apps: List<AppEntry>,
    dockKeys: List<String>,
    query: String,
    onQuery: (String) -> Unit,
    actions: AppActions,
    modifier: Modifier = Modifier,
) {
    val results = remember(apps, query) { apps.search(query) }
    val grid = rememberLazyGridState()
    LaunchedEffect(query) { grid.scrollToItem(0) }

    Surface(
        modifier = modifier,
        shape = AttachedShape(Edge.Bottom),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = CornerSize + 20.dp).padding(top = 20.dp)) {
            TextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.search_apps)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQuery("") }) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.clear_search))
                        }
                    }
                },
                singleLine = true,
                shape = CircleShape,
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { results.firstOrNull()?.let(actions.launch) }),
            )

            if (results.isEmpty() && query.isNotEmpty()) {
                Text(
                    stringResource(R.string.no_apps_for, query),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                state = grid,
                contentPadding = PaddingValues(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(results, key = { it.key }) { app ->
                    AppTile(app, pinned = app.key in dockKeys, actions = actions)
                }
            }
        }
    }
}

/** [below]: spazio in più sotto le icone, quando la cornice non le tiene lontane dalla maniglia dei gesti. */
@Composable
fun Dock(apps: List<AppEntry>, actions: AppActions, onApps: () -> Unit, below: Dp, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = AttachedShape(Edge.Bottom),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = CornerSize + 12.dp).padding(top = 12.dp, bottom = 4.dp + below),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (apps.isEmpty()) {
                Text(
                    stringResource(R.string.empty_dock),
                    modifier = Modifier
                        .clip(CircleShape)
                        .tappable(onClick = onApps)
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            apps.forEach { app ->
                AppTile(app, pinned = true, actions = actions, showLabel = false, iconSize = 56.dp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.tappable(onClick: () -> Unit, onLongClick: (() -> Unit)? = null): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLongClick)

/** Icone colorate con il tema (true) oppure originali. */
val LocalThemedIcons = staticCompositionLocalOf { true }

@Composable
private fun AppIcon(app: AppEntry, description: String?, size: Dp) {
    if (LocalThemedIcons.current) {
        Image(
            bitmap = app.glyph,
            contentDescription = description,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(32))
                .background(MaterialTheme.colorScheme.secondaryContainer),
            colorFilter = ColorFilter.tint(MaterialTheme.colorScheme.onSecondaryContainer),
        )
    } else {
        Image(bitmap = app.icon, contentDescription = description, modifier = Modifier.size(size))
    }
}

@Composable
private fun AppTile(
    app: AppEntry,
    pinned: Boolean,
    actions: AppActions,
    showLabel: Boolean = true,
    iconSize: Dp = 60.dp,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(
            modifier = Modifier
                .clip(RoundedCornerShape(20.dp))
                .tappable(onClick = { actions.launch(app) }, onLongClick = { menu = true })
                .then(if (showLabel) Modifier.fillMaxWidth() else Modifier)
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AppIcon(app, description = if (showLabel) null else app.label, size = iconSize)
            if (showLabel) {
                Text(
                    app.label,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
        DropdownMenu(
            expanded = menu,
            onDismissRequest = { menu = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            ReportMenuFocus()
            DropdownMenuItem(
                text = { Text(if (pinned) stringResource(R.string.remove_from_dock) else stringResource(R.string.add_to_dock)) },
                onClick = {
                    menu = false
                    actions.toggleDock(app)
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.app_info)) },
                onClick = {
                    menu = false
                    actions.details(app)
                },
            )
        }
    }
}

package dev.cornice.launcher.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.cornice.launcher.wallpaper.Wallpaper
import android.net.Uri

data class WallpaperState(
    val open: Boolean = false,
    val hasFolder: Boolean = false,
    val loading: Boolean = false,
    /** null se la cartella non si legge. */
    val items: List<Wallpaper>? = emptyList(),
    val current: Uri? = null,
    val applying: Uri? = null,
    val failed: Boolean = false,
    val themedIcons: Boolean = true,
    /** L'esito dell'ultimo ripristino della configurazione. */
    val configMessage: String? = null,
)

class WallpaperActions(
    val toggle: () -> Unit,
    val pickFolder: () -> Unit,
    val apply: (Wallpaper) -> Unit,
    val thumbnail: suspend (Wallpaper) -> ImageBitmap?,
    val themedIcons: (Boolean) -> Unit,
    /** Apre il selettore di file nella cartella della configurazione. */
    val restoreConfig: () -> Unit,
)

/** Il pannello degli sfondi: un tocco e lo sfondo cambia, con lui i colori di tutta la Home. */
@Composable
fun WallpaperPicker(state: WallpaperState, actions: WallpaperActions, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = AttachedShape(Edge.Bottom),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(horizontal = CornerSize).padding(top = 16.dp, bottom = 8.dp)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Sfondi", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                Row(
                    Modifier
                        .clip(CircleShape)
                        .toggleable(state.themedIcons, role = Role.Switch, onValueChange = actions.themedIcons)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Icone a tema", style = MaterialTheme.typography.labelLarge)
                    Switch(checked = state.themedIcons, onCheckedChange = null)
                }
                TextButton(onClick = actions.restoreConfig) { Text("Ripristina Home") }
                if (state.hasFolder) {
                    FilledTonalButton(onClick = actions.pickFolder) { Text("Cambia cartella") }
                }
            }

            val items = state.items
            Box(Modifier.fillMaxWidth().height(172.dp), contentAlignment = Alignment.Center) {
                when {
                    !state.hasFolder -> Message(
                        "Metti i tuoi sfondi in una cartella, per esempio Immagini/Sfondi, e sceglila qui.",
                        "Scegli la cartella",
                        actions.pickFolder,
                    )
                    items == null -> Message(
                        "La cartella non è più leggibile.", "Scegline un'altra", actions.pickFolder,
                    )
                    items.isNotEmpty() -> Carousel(items, state, actions)
                    state.loading -> CircularProgressIndicator()
                    else -> Message("In questa cartella non ci sono immagini.", null) { }
                }
            }
            state.configMessage?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                )
            }
            if (state.failed) {
                Text(
                    "Non sono riuscito a impostare questo sfondo.",
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun Message(text: String, button: String?, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (button != null) Button(onClick = onClick) { Text(button) }
    }
}

@Composable
private fun Carousel(items: List<Wallpaper>, state: WallpaperState, actions: WallpaperActions) {
    val list = rememberLazyListState()
    LaunchedEffect(items) {
        val selected = items.indexOfFirst { it.uri == state.current }
        if (selected > 0) list.scrollToItem(selected - 1)
    }
    LazyRow(
        state = list,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(items, key = { it.uri.toString() }) { item ->
            WallpaperTile(
                item,
                selected = item.uri == state.current,
                applying = item.uri == state.applying,
                actions = actions,
            )
        }
    }
}

@Composable
private fun WallpaperTile(item: Wallpaper, selected: Boolean, applying: Boolean, actions: WallpaperActions) {
    val image by produceState<ImageBitmap?>(null, item.uri) { value = actions.thumbnail(item) }
    val height by animateDpAsState(if (selected) 124.dp else 100.dp, label = "altezza")
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .width(height * 1.6f)
            .clip(shape)
            .clickable(onClickLabel = "Usa come sfondo") { actions.apply(item) },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(height)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, shape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            image?.let {
                Image(
                    it,
                    contentDescription = null,
                    Modifier.fillMaxSize().padding(if (selected) 3.dp else 0.dp).clip(shape),
                    contentScale = ContentScale.Crop,
                )
            }
            if (applying) CircularProgressIndicator(Modifier.size(36.dp))
        }
        Text(
            item.name,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

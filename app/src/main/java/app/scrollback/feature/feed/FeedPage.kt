// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.feature.feed

import android.view.LayoutInflater
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.scrollback.R
import app.scrollback.data.db.MediaEntity
import app.scrollback.data.db.isVideo
import app.scrollback.ui.LocalContainer
import app.scrollback.ui.components.Fmt
import app.scrollback.ui.components.GlassIconButton
import app.scrollback.ui.components.MediaThumb
import app.scrollback.ui.components.glass
import app.scrollback.ui.components.rememberHaptics
import app.scrollback.ui.components.shareMedia
import app.scrollback.ui.theme.SbColors
import app.scrollback.ui.theme.SbMotion
import app.scrollback.ui.theme.SbRadius
import app.scrollback.ui.theme.SbSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal sealed interface FeedSheet {
    data class Playlists(val id: Long) : FeedSheet
    data class Notes(val id: Long) : FeedSheet
    data class Info(val id: Long) : FeedSheet
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FeedPage(
    item: MediaEntity,
    isCurrent: Boolean,
    videoReady: Boolean,
    player: ExoPlayer,
    bottomReserve: Dp,
    onSheet: (FeedSheet) -> Unit,
    onHold: (Boolean) -> Unit,
    onTouch: (Boolean) -> Unit,
) {
    val hold by rememberUpdatedState(onHold)
    val touch by rememberUpdatedState(onTouch)
    val container = LocalContainer.current
    val repo = container.library
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var heartAt by remember { mutableStateOf<Offset?>(null) }
    val heartScale = remember { Animatable(0f) }
    var pausedFlash by remember { mutableStateOf(false) }
    val tags by repo.tagsFor(item.id).collectAsStateWithLifecycle(emptyList())
    val membership by repo.membership(item.id).collectAsStateWithLifecycle(emptyList())

    fun like(value: Boolean) {
        haptics.confirm()
        container.appScope.launch { repo.setLiked(item.id, value) }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(SbColors.Background)
            .pointerInput(item.id, isCurrent) {
                detectTapGestures(
                    // v0.15: press and hold = 2× while held (the feed had no long-press action before).
                    onPress = {
                        if (isCurrent) {
                            touch(true)
                            tryAwaitRelease()
                            touch(false)
                            hold(false)
                        }
                    },
                    onLongPress = { if (item.isVideo && isCurrent && player.isPlaying) hold(true) },
                    onTap = {
                        if (item.isVideo && isCurrent) {
                            if (player.isPlaying) player.pause() else player.play()
                            pausedFlash = !player.playWhenReady
                        }
                    },
                    onDoubleTap = { pos ->
                        heartAt = pos
                        if (!item.liked) like(true) else haptics.tick()
                        scope.launch {
                            heartScale.snapTo(0.4f)
                            heartScale.animateTo(1.15f, SbMotion.spring())
                            delay(350)
                            heartScale.animateTo(0f, SbMotion.gentle())
                        }
                    },
                )
            },
    ) {
        MediaThumb(item, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, full = true)
        if (item.isVideo && isCurrent) {
            AndroidView(
                factory = { ctx ->
                    LayoutInflater.from(ctx).inflate(R.layout.feed_player_view, null) as PlayerView
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (videoReady) 1f else 0f },
            )
        }

        // Double-tap heart burst
        heartAt?.let { p ->
            val density = LocalDensity.current
            val half = with(density) { 48.dp.toPx() }
            Icon(
                Icons.Filled.Favorite, null, tint = SbColors.Like,
                modifier = Modifier
                    .offset { IntOffset((p.x - half).roundToInt(), (p.y - half).roundToInt()) }
                    .size(96.dp)
                    .graphicsLayer { scaleX = heartScale.value; scaleY = heartScale.value; alpha = heartScale.value.coerceIn(0f, 1f) },
            )
        }

        AnimatedVisibility(
            visible = isCurrent && pausedFlash,
            enter = scaleIn(SbMotion.spring()) + fadeIn(),
            exit = scaleOut() + fadeOut(),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(Modifier.size(72.dp).glass(SbRadius.Pill, elevation = 0.dp), contentAlignment = Alignment.Center) {
                Icon(if (pausedFlash) Icons.Filled.PlayArrow else Icons.Filled.Pause, "Paused", tint = SbColors.TextPrimary, modifier = Modifier.size(36.dp))
            }
        }

        // Right action rail
        Column(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = SbSpace.m, bottom = bottomReserve + SbSpace.l),
            verticalArrangement = Arrangement.spacedBy(SbSpace.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            GlassIconButton(
                if (item.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                if (item.liked) "Unlike" else "Like",
                onClick = { like(!item.liked) },
                tint = if (item.liked) SbColors.Like else SbColors.TextPrimary,
                label = "Like",
                elevation = 0.dp,
            )
            GlassIconButton(
                if (membership.isNotEmpty()) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                "Save to playlist",
                onClick = { haptics.tick(); onSheet(FeedSheet.Playlists(item.id)) },
                label = "Save",
                elevation = 0.dp,
            )
            GlassIconButton(
                Icons.Outlined.EditNote,
                "Notes and tags",
                { haptics.tick(); onSheet(FeedSheet.Notes(item.id)) },
                label = "Notes",
                elevation = 0.dp,
            )
            GlassIconButton(
                Icons.Outlined.Share,
                "Share",
                {
                    haptics.tick()
                    scope.launch {
                        val uri = repo.shareUri(item)
                        if (uri != null) shareMedia(context, uri, item.mime, item.name)
                        else android.widget.Toast.makeText(context, "Download it first (Info → Download) to share the file", android.widget.Toast.LENGTH_SHORT).show()
                    }
                },
                label = "Share",
                elevation = 0.dp,
            )
            GlassIconButton(
                Icons.Outlined.Info,
                "Info",
                { haptics.tick(); onSheet(FeedSheet.Info(item.id)) },
                label = "Info",
                elevation = 0.dp,
            )
        }

        // Caption block
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(0.78f)
                .padding(start = SbSpace.l, bottom = bottomReserve + SbSpace.l),
        ) {
            Text(item.name, style = MaterialTheme.typography.titleSmall, color = SbColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(item.relativePath.ifBlank { null }, Fmt.relative(item.dateModified)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = SbColors.TextSecondary,
                maxLines = 1,
            )
            if (item.note.isNotBlank()) {
                Spacer(Modifier.height(SbSpace.xs))
                Text(item.note, style = MaterialTheme.typography.bodyMedium, color = SbColors.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(SbSpace.s))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    tags.take(6).forEach { t ->
                        Text(
                            "#${t.name}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SbColors.TextPrimary,
                            modifier = Modifier.clip(SbRadius.Pill).glass(SbRadius.Pill, elevation = 0.dp).padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Pourya FA
package app.scrollback.feature.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.KeyboardDoubleArrowDown
import androidx.compose.material.icons.outlined.RepeatOne
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.scrollback.core.FeedOrder
import app.scrollback.data.db.MediaEntity
import app.scrollback.data.db.isVideo
import app.scrollback.data.prefs.Settings
import app.scrollback.ui.LocalContainer
import app.scrollback.ui.components.EmptyState
import app.scrollback.ui.components.FloatingNavReserve
import app.scrollback.ui.components.GlassIconButton
import app.scrollback.ui.components.GlassPill
import app.scrollback.ui.components.glass
import app.scrollback.ui.components.rememberHaptics
import app.scrollback.ui.theme.SbColors
import app.scrollback.ui.theme.SbMotion
import app.scrollback.ui.theme.SbRadius
import app.scrollback.ui.theme.SbSpace
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
private const val PUSHED_POS_KEY = "feed_pushed_pos"

/**
 * TikTok-style vertical feed used everywhere (tabs, playlists, liked, history, search, pictures).
 * [header] lets a tab add its own controls (reshuffle, newest/oldest) to the floating top bar.
 */
@Composable
fun FeedScreen(
    spec: FeedSpec,
    startId: Long,
    isTab: Boolean,
    savedStateHandle: androidx.lifecycle.SavedStateHandle? = null,
    onBack: (() -> Unit)? = null,
    onOpenFolders: () -> Unit = {},
    header: @Composable RowScope.() -> Unit = {},
    /** Main Feed tab: the segmented Random | Saved toggle replaces the title pill. */
    showTitle: Boolean = true,
    /** v0.15: a second row under the top bar (the Saved feed's folder chooser). */
    subHeader: (@Composable () -> Unit)? = null,
) {
    val container = LocalContainer.current
    val repo = container.library
    val session by container.session.collectAsStateWithLifecycle()
    val settings by container.settings.settings.collectAsStateWithLifecycle(Settings())
    val showHidden = session.hiddenRevealed || spec == FeedSpec.Hidden
    val rawList by remember(spec, showHidden) { spec.flow(repo, showHidden) }.collectAsStateWithLifecycle(null)
    // Songs live in Music; playlists may mix both, the feed only shows videos and pictures.
    val list = remember(rawList) { rawList?.filterNot { it.kind == app.scrollback.data.db.MediaKind.AUDIO.id } }

    // Order is snapshotted on first load so likes, history updates or rescans never make the feed jump.
    var order by remember(spec, showHidden) { mutableStateOf<List<Long>?>(null) }
    LaunchedEffect(list, spec, showHidden) {
        val l = list ?: return@LaunchedEffect
        val ids = l.map { it.id }
        val latest = if (spec is FeedSpec.Random) FeedOrder.shuffle(ids, spec.seed) else ids
        order = order?.let { FeedOrder.merge(it, latest) } ?: latest
    }
    val byId = remember(list) { list.orEmpty().associateBy { it.id } }
    val items = remember(order, byId) { order.orEmpty().mapNotNull { byId[it] } }

    val bottomReserve = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
        if (isTab) FloatingNavReserve else 24.dp

    // Remember the current item on disk for the Feed tab, and via rememberSaveable for pushed
    // feeds, so returning from the background, screen lock or process death keeps the current item.
    val isPushed = !isTab || startId >= 0
    val posKey = if (!isPushed) spec.positionKey else null
    val pushedKey = if (isPushed) spec.pushKey(startId) else null
    val seed = (spec as? FeedSpec.Random)?.seed ?: 0L
    var savedPos by remember(posKey) { mutableStateOf(posKey?.let { container.feedState.cached(it) }) }
    var pushedPosStr by androidx.compose.runtime.saveable.rememberSaveable(pushedKey) {
        mutableStateOf(savedStateHandle?.get<String>(PUSHED_POS_KEY))
    }
    var posLoaded by remember(posKey) { mutableStateOf(posKey == null || savedPos != null) }
    LaunchedEffect(posKey) {
        if (posKey != null) {
            savedPos = container.feedState.position(posKey)
            posLoaded = true
        }
    }

    var hasMountedPager by remember(spec, showHidden) { mutableStateOf(false) }
    if (order != null && posLoaded && items.isNotEmpty()) hasMountedPager = true

    Box(Modifier.fillMaxSize().background(SbColors.Background)) {
        if (hasMountedPager) {
            key(spec, showHidden) {
                FeedPager(
                    items, byId,
                    initialPage = {
                        val latest = if (isPushed) {
                            app.scrollback.core.FeedPos.decode(savedStateHandle?.get<String>(PUSHED_POS_KEY) ?: pushedPosStr)
                        } else {
                            posKey?.let { container.feedState.cached(it) } ?: savedPos
                        }
                        app.scrollback.core.FeedPos.startIndex(items.map { it.id }, startId, latest, seed)
                    },
                    onSettled = { id, index ->
                        val pos = app.scrollback.core.FeedPos(seed, id, index)
                        if (isPushed) {
                            val encoded = pos.encode()
                            pushedPosStr = encoded
                            savedStateHandle?.set(PUSHED_POS_KEY, encoded)
                        } else {
                            savedPos = pos
                            if (posKey != null) container.appScope.launch {
                                container.feedState.savePosition(posKey, pos)
                            }
                        }
                    },
                    settings = settings,
                    bottomReserve = bottomReserve,
                    topReserve = if (subHeader != null) 112.dp else 64.dp,
                )
            }
        }
        if (order != null && posLoaded && items.isEmpty()) {
            EmptyState(
                icon = if (spec is FeedSpec.Pictures) Icons.Outlined.FolderOpen else Icons.Outlined.VideoLibrary,
                title = "Nothing here yet",
                body = if (spec is FeedSpec.Random || spec is FeedSpec.Saved)
                    "Add the folders where your saved videos live. Scrollback indexes them on this device only."
                else "Items you add will show up here.",
                modifier = Modifier.align(Alignment.Center),
                action = if (spec is FeedSpec.Random || spec is FeedSpec.Saved) {
                    { GlassPill("Add folders", selected = true, onClick = onOpenFolders, icon = Icons.Outlined.FolderOpen) }
                } else null,
            )
        }
        Column {
            FeedTopBar(if (showTitle) spec.title else "", onBack, settings, header)
            subHeader?.let { Box(Modifier.padding(horizontal = SbSpace.m)) { it() } }
        }
    }
}

@Composable
private fun FeedTopBar(
    title: String,
    onBack: (() -> Unit)?,
    settings: Settings,
    header: @Composable RowScope.() -> Unit,
) {
    val container = LocalContainer.current
    val haptics = rememberHaptics()
    var speedMenu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = SbSpace.m, vertical = SbSpace.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SbSpace.s),
    ) {
        if (onBack != null) GlassIconButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onBack, size = 40.dp)
        if (title.isNotEmpty()) Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            color = SbColors.TextPrimary,
            modifier = Modifier.glass(SbRadius.Pill, elevation = 0.dp).padding(horizontal = 14.dp, vertical = 9.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        header()
        Spacer(Modifier.weight(1f))
        val openSettings = app.scrollback.ui.LocalOpenSettings.current
        if (onBack == null && openSettings != null) app.scrollback.ui.components.SettingsButton(openSettings)
        Box {
            Text(
                "${formatSpeed(settings.defaultSpeed)}×",
                style = MaterialTheme.typography.labelLarge,
                color = SbColors.TextPrimary,
                modifier = Modifier
                    .glass(SbRadius.Pill, elevation = 0.dp)
                    .pointerInput(Unit) { detectTapGestures { speedMenu = true } }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
            DropdownMenu(speedMenu, { speedMenu = false }, containerColor = SbColors.SurfaceHigh, shape = SbRadius.Card) {
                SPEEDS.forEach { s ->
                    DropdownMenuItem(
                        text = { Text("${formatSpeed(s)}×", fontWeight = if (s == settings.defaultSpeed) FontWeight.SemiBold else FontWeight.Normal) },
                        onClick = {
                            haptics.tick()
                            speedMenu = false
                            container.appScope.launch { container.settings.setDefaultSpeed(s) }
                        },
                    )
                }
            }
        }
        // v0.15: one "when it ends" menu for loop / play next / auto scroll (keeps the bar uncluttered).
        Box {
            var playMenu by remember { mutableStateOf(false) }
            GlassIconButton(
                when {
                    settings.autoScroll -> Icons.Outlined.Autorenew
                    settings.loopOne -> Icons.Outlined.RepeatOne
                    else -> Icons.Outlined.KeyboardDoubleArrowDown
                },
                when {
                    settings.autoScroll -> "Auto scroll is on"
                    settings.loopOne -> "Looping this video"
                    else -> "Auto-advance"
                },
                onClick = { haptics.tick(); playMenu = true },
                size = 40.dp,
                tint = if (settings.autoScroll) SbColors.Accent else SbColors.TextPrimary,
            )
            DropdownMenu(playMenu, { playMenu = false }, containerColor = SbColors.SurfaceHigh, shape = SbRadius.Card) {
                fun set(block: suspend () -> Unit) { haptics.tick(); container.appScope.launch { block() } }
                DropdownMenuItem(
                    text = { Text("Auto scroll", fontWeight = FontWeight.SemiBold) },
                    leadingIcon = { Icon(Icons.Outlined.Autorenew, null) },
                    trailingIcon = { app.scrollback.ui.components.SbSwitch(settings.autoScroll) { v -> set { container.settings.setAutoScroll(v) } } },
                    onClick = { set { container.settings.setAutoScroll(!settings.autoScroll) } },
                )
                if (settings.autoScroll) Row(
                    Modifier.padding(horizontal = SbSpace.m, vertical = SbSpace.xs),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Pictures", style = MaterialTheme.typography.labelMedium, color = SbColors.TextSecondary)
                    listOf(3, 5, 10).forEach { s ->
                        GlassPill("$s s", selected = settings.autoScrollPhotoSeconds == s, onClick = { set { container.settings.setAutoScrollPhotoSeconds(s) } })
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = SbColors.Divider, thickness = 0.5.dp)
                Text(
                    if (settings.autoScroll) "When a video ends (auto scroll moves on anyway)" else "When a video ends",
                    style = MaterialTheme.typography.labelMedium, color = SbColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = SbSpace.m, vertical = SbSpace.xs),
                )
                DropdownMenuItem(
                    text = { Text("Loop it", fontWeight = if (settings.loopOne) FontWeight.SemiBold else FontWeight.Normal) },
                    leadingIcon = { Icon(Icons.Outlined.RepeatOne, null) },
                    enabled = !settings.autoScroll,
                    onClick = { playMenu = false; set { container.settings.setLoopOne(true) } },
                )
                DropdownMenuItem(
                    text = { Text("Play the next one", fontWeight = if (!settings.loopOne) FontWeight.SemiBold else FontWeight.Normal) },
                    leadingIcon = { Icon(Icons.Outlined.KeyboardDoubleArrowDown, null) },
                    enabled = !settings.autoScroll,
                    onClick = { playMenu = false; set { container.settings.setLoopOne(false) } },
                )
            }
        }
    }
}

private fun formatSpeed(s: Float): String = if (s == s.toInt().toFloat()) s.toInt().toString() else s.toString()

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun FeedPager(
    items: List<MediaEntity>,
    byId: Map<Long, MediaEntity>,
    initialPage: () -> Int,
    onSettled: (id: Long, index: Int) -> Unit,
    settings: Settings,
    bottomReserve: androidx.compose.ui.unit.Dp,
    topReserve: androidx.compose.ui.unit.Dp,
) {
    val container = LocalContainer.current
    val repo = container.library
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Not rememberPagerState: its saver restores the old page *index* after process death, and a
    // reloaded list (History reorders on every watch) puts a different item there. initialPage()
    // already resolves the saved item by id, so the pager state is kept in memory only.
    val latestItems by androidx.compose.runtime.rememberUpdatedState(items)
    val pagerState = remember { androidx.compose.foundation.pager.PagerState(currentPage = initialPage()) { latestItems.size } }
    val player = remember { container.playback.newPlayer() }
    val haptics = rememberHaptics()
    var isPlaying by remember { mutableStateOf(false) }
    // v0.15: press and hold for 2×; releasing goes back to your speed.
    var holding by remember { mutableStateOf(false) }
    val currentSpeed by androidx.compose.runtime.rememberUpdatedState(settings.defaultSpeed)
    fun setHold(on: Boolean) {
        if (on == holding) return
        holding = on
        player.setPlaybackSpeed(if (on) app.scrollback.ui.components.HOLD_SPEED else currentSpeed)
        if (on) haptics.longPress()
    }
    app.scrollback.ui.components.KeepScreenOn(settings.keepScreenOn && isPlaying)
    var currentId by remember { mutableStateOf<Long?>(null) }
    var renderedItemId by remember { mutableStateOf<Long?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }
    var sheet by remember { mutableStateOf<FeedSheet?>(null) }

    // v0.15: auto scroll overrides "loop this video": a finished video always moves on.
    LaunchedEffect(settings.loopOne, settings.autoScroll) {
        player.repeatMode = if (settings.loopOne && !settings.autoScroll) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
    }
    var touching by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(true) }
    var endedId by remember { mutableStateOf<Long?>(null) }
    fun advance() = scope.launch {
        val next = pagerState.currentPage + 1
        if (next < pagerState.pageCount) pagerState.animateScrollToPage(next, animationSpec = SbMotion.gentle())
    }
    LaunchedEffect(settings.defaultSpeed) { player.setPlaybackSpeed(settings.defaultSpeed) }

    val settledItem = items.getOrNull(pagerState.settledPage)
    LaunchedEffect(settledItem?.id) {
        setHold(false)
        endedId = null
        renderedItemId = null
        val item = settledItem ?: return@LaunchedEffect
        onSettled(item.id, pagerState.settledPage)
        if (item.isVideo) {
            currentId = item.id
            val req = repo.playback(item)
            // The shared player still holds the previous video's last frame; drop it before the new
            // page's surface attaches, and tag the new item so only its own first frame counts.
            player.stop()
            player.clearMediaItems()
            player.setMediaItem(MediaItem.Builder().setUri(req.uri).setMediaId(item.id.toString()).build())
            player.prepare()
            player.playWhenReady = true
            repo.markWatched(item.id)
        } else {
            currentId = null
            player.stop()
            player.clearMediaItems()
        }
    }

    // v0.13: files Media3 can't decode (MPEG-2, VC-1, DTS, AVI/WMV…) open in the full player instead.
    val fellBack = remember { mutableSetOf<Long>() }
    DisposableEffect(player) {
        // A frame only counts once the new item is prepared (READY) *and* a first frame was reported,
        // so a stale re-report of the previous video's frame cannot reveal the surface.
        var firstFrameSeen = false
        fun markReady() {
            if (firstFrameSeen && player.playbackState == Player.STATE_READY) {
                renderedItemId = app.scrollback.core.FirstFrame.readyId(player.currentMediaItem?.mediaId, currentId)
            }
        }
        val listener = object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val id = currentId ?: return
                if (!app.scrollback.fullplayer.FullPlayer.isDecoderError(error.errorCode) || !fellBack.add(id)) return
                val item = byId[id] ?: return
                android.widget.Toast.makeText(context, "Opening in the full player…", android.widget.Toast.LENGTH_SHORT).show()
                container.appScope.launch { app.scrollback.fullplayer.FullPlayer.playMedia(context, container, item) }
            }
            override fun onRenderedFirstFrame() {
                // Only a frame of the item that is current counts (#13: when a page attaches its surface,
                // the shared player re-reports the previous video's last frame as "first frame").
                firstFrameSeen = true
                markReady()
            }
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_IDLE) firstFrameSeen = false
                if (playbackState == Player.STATE_READY) markReady()
                if (playbackState == Player.STATE_ENDED && player.repeatMode == Player.REPEAT_MODE_OFF) {
                    endedId = currentId
                }
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    // Move on after a video ends, but not while you're touching the screen, holding for 2× or
    // have a sheet open; it continues as soon as you let go or close the sheet.
    LaunchedEffect(endedId, touching, holding, sheet) {
        if (endedId != null && endedId == settledItem?.id && !touching && !holding && sheet == null) {
            endedId = null
            advance()
        }
    }
    // v0.15 auto scroll for pictures: show each one for the chosen time, then move on.
    // The timer starts over after you touch the screen or close a sheet.
    LaunchedEffect(settledItem?.id, settings.autoScroll, settings.autoScrollPhotoSeconds, touching, sheet, resumed) {
        val item = settledItem ?: return@LaunchedEffect
        if (!settings.autoScroll || item.isVideo || touching || sheet != null || !resumed) return@LaunchedEffect
        delay(settings.autoScrollPhotoSeconds.coerceIn(1, 60) * 1000L)
        advance()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_PAUSE -> { resumed = false; setHold(false); player.pause() }
                Lifecycle.Event.ON_RESUME -> { resumed = true; if (currentId != null) player.play() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    LaunchedEffect(player) {
        while (true) {
            val d = player.duration
            progress = if (d > 0) (player.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
            delay(200)
        }
    }

    Box(Modifier.fillMaxSize()) {
        VerticalPager(
            state = pagerState,
            key = { items[it].id },
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val item = items[page]
            FeedPage(
                item = item,
                isCurrent = page == pagerState.settledPage,
                videoReady = renderedItemId == item.id,
                player = player,
                bottomReserve = bottomReserve,
                onSheet = { sheet = it },
                onHold = ::setHold,
                onTouch = { touching = it },
            )
        }
        app.scrollback.ui.components.SpeedHoldPill(
            holding,
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(top = topReserve),
        )
        if (settledItem?.isVideo == true) {
            SeekBar(
                progress = { progress },
                onSeek = { f -> if (player.duration > 0) player.seekTo((player.duration * f).toLong()) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomReserve - 18.dp)
                    .padding(horizontal = SbSpace.l),
            )
        }
    }

    when (val s = sheet) {
        is FeedSheet.Playlists -> byId[s.id]?.let { PlaylistSheet(it) { sheet = null } }
        is FeedSheet.Notes -> byId[s.id]?.let { NotesSheet(it) { sheet = null } }
        is FeedSheet.Info -> byId[s.id]?.let { InfoSheet(it) { sheet = null } }
        null -> Unit
    }
}

/** Thin, draggable progress line (TikTok-like). Reads progress lazily to avoid recomposing the pager. */
@Composable
private fun SeekBar(progress: () -> Float, onSeek: (Float) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { onSeek((it.x / widthPx).coerceIn(0f, 1f)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { dragging = (it.x / widthPx).coerceIn(0f, 1f) },
                    onDragEnd = { dragging?.let(onSeek); dragging = null },
                    onDragCancel = { dragging = null },
                ) { change, _ -> dragging = (change.position.x / widthPx).coerceIn(0f, 1f) }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val h = if (dragging != null) 4.dp else 2.dp
        Box(Modifier.fillMaxWidth().height(h).clip(SbRadius.Pill).background(SbColors.GlassFillStrong))
        Box(
            Modifier
                .fillMaxWidth()
                .height(h)
                .graphicsLayer {
                    val f = dragging ?: progress()
                    scaleX = f
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0.5f)
                }
                .clip(SbRadius.Pill)
                .background(SbColors.TextPrimary),
        )
    }
}

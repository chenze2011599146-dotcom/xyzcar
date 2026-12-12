package com.ryan.xyzcar.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.ryan.xyzcar.data.Episode
import com.ryan.xyzcar.player.PlayerUi
import com.ryan.xyzcar.ui.AppViewModel
import com.ryan.xyzcar.ui.Fmt
import com.ryan.xyzcar.ui.Route
import com.ryan.xyzcar.ui.theme.Dims
import com.ryan.xyzcar.ui.theme.Xyz
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 播放列表底部弹窗（详情页/播放页专用）：
 * 只有一根拖动条，靠下拉/点蒙层关闭，**没有返回按钮**，也不跳路由。
 *
 * 内容分三段，和网易云 / QQ 的做法对齐：
 * 1. 正在播放（当前这一集永远看得见，不再「播了就消失」）
 * 2. 连播说明（队列播完之后接着听什么，会不会断）
 * 3. 队列（下一首播放 / 上移 / 下移 / 移出）
 */
@Composable
fun QueueSheet(vm: AppViewModel, onClose: () -> Unit) {
    val x = Xyz
    val q = remember(vm.queueVersion) { vm.repo.queue }
    val ps by vm.player.state.collectAsState()
    var repeatOne by remember { mutableStateOf(vm.repo.repeatOne) }

    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val sheetH = when {
        q.isEmpty() && ps.episode == null -> 360.dp
        q.isEmpty() -> 500.dp
        else -> 640.dp
    }
    val sheetPx = with(density) { sheetH.toPx() }
    var visible by remember { mutableStateOf(false) }
    val appear by animateFloatAsState(if (visible) 1f else 0f, tween(280), label = "sheetAppear")
    val drag = remember { Animatable(0f) }

    LaunchedEffect(Unit) { visible = true }

    fun dismiss() {
        scope.launch {
            visible = false
            delay(260)
            onClose()
        }
    }

    val dragState = rememberDraggableState { delta ->
        scope.launch { drag.snapTo((drag.value + delta).coerceAtLeast(0f)) }
    }

    Box(Modifier.fillMaxSize()) {
        // 蒙层：点一下就关
        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0x00000000).copy(alpha = 0.14f * appear))
                // 点蒙层也关（没有返回按钮，两个出口：点外面 / 往下拖）
                .pressable { dismiss() }
                .draggable(
                    state = dragState, orientation = Orientation.Vertical,
                    onDragStopped = { if (drag.value > 90f) dismiss() },
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetH)
                .offset { IntOffset(0, ((1f - appear) * sheetPx).roundToInt() + drag.value.roundToInt()) }
                .clip(RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp))
                .background(x.menuBg)
                // 深色模式下暖黑面板和暖黑底几乎同色，需要一道极淡描边把面板边界勾出来
                .border(1.dp, x.menuBorder, RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)),
        ) {
            // 拖动条
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .draggable(
                        state = dragState, orientation = Orientation.Vertical,
                        onDragStopped = { if (drag.value > 90f) dismiss() },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(72.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(x.sub.copy(alpha = 0.55f)))
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 32.dp, end = 24.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "播放列表",
                    style = MaterialTheme.typography.titleMedium,
                    color = x.text,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(12.dp))
                Text("共 ${q.size} 集", style = MaterialTheme.typography.bodySmall, color = x.sub)
                Spacer(Modifier.weight(1f))
                ModeChip("单集循环", active = repeatOne) {
                    repeatOne = !repeatOne
                    vm.repo.repeatOne = repeatOne
                }
                Spacer(Modifier.width(8.dp))
                QueueClearButton(vm)
            }
            QueueBody(vm, Modifier.weight(1f))
        }
    }
}

/** 弹窗和整页（[com.ryan.xyzcar.ui.screens.QueueScreen]）共用的一套内容 */
@Composable
fun QueueBody(vm: AppViewModel, modifier: Modifier = Modifier) {
    val q = remember(vm.queueVersion) { vm.repo.queue }
    val ps by vm.player.state.collectAsState()
    val playingEid by vm.player.playingEid.collectAsState()
    val cur = ps.episode
    // 上下文跟着当前这一集走：换节目、换单集都要重新读
    val ctx = remember(vm.queueVersion, cur?.eid) { vm.repo.playContext }
    val upcoming = remember(cur?.eid, ctx) { cur?.let { vm.repo.contextUpcoming(it) } ?: 0 }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 28.dp),
    ) {
        if (cur != null) item("now") { NowPlayingCard(ps, vm) }
        if (cur != null || q.isNotEmpty()) {
            item("hint") { QueueHint(queueSize = q.size, contextTitle = ctx?.title.orEmpty(), upcoming = upcoming, auto = vm.repo.autoContinue) }
        }
        if (q.isEmpty()) {
            item("empty") {
                Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (cur != null) "队列是空的，正在按当前节目顺次连播"
                        else "队列是空的；在单集旁点「下一首播放」或「加入播放列表」",
                        style = MaterialTheme.typography.bodyLarge, color = Xyz.sub,
                    )
                }
            }
        } else {
            itemsIndexed(q, key = { _, ep -> ep.eid }) { i, ep ->
                Box(Modifier.animateItem()) {
                    QueueRow(
                        ep, index = i, total = q.size, playing = playingEid == ep.eid,
                        onOpen = { vm.push(Route.EpisodeDetail(ep)) },
                        onPlay = { vm.repo.removeFromQueue(ep.eid); vm.bumpQueue(); vm.player.play(ep) },
                        onNextUp = { vm.repo.moveInQueueTo(ep.eid, 0); vm.bumpQueue() },
                        onUp = { vm.repo.moveInQueue(ep.eid, -1); vm.bumpQueue() },
                        onDown = { vm.repo.moveInQueue(ep.eid, +1); vm.bumpQueue() },
                        onRemove = { vm.repo.removeFromQueue(ep.eid); vm.bumpQueue() },
                    )
                }
            }
        }
    }
}

/**
 * 连播说明：这是原来最缺的一行——用户根本不知道队列播完会不会断。
 * 文案只讲「接下来会发生什么」，不讲内部概念。
 */
@Composable
private fun QueueHint(queueSize: Int, contextTitle: String, upcoming: Int, auto: Boolean) {
    val hasContext = contextTitle.isNotEmpty() && upcoming > 0 && auto
    val text = when {
        queueSize > 0 && hasContext -> "队列 $queueSize 集按顺序播；队列空了接着《$contextTitle》往下，后面还有 $upcoming 集"
        queueSize > 0 -> "队列 $queueSize 集按顺序播；播完就停"
        hasContext -> "队列已空，接着《$contextTitle》顺次连播，后面还有 $upcoming 集"
        upcoming > 0 && !auto -> "队列已空；自动连播已关闭，这一集播完就停"
        else -> "队列已空，这一集播完就停"
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(bottom = Dims.gapSmall),
    ) {
        Icon(McIcons.next, null, tint = Xyz.sub, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = Xyz.sub, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** 当前这一集：封面 + 进度 + 播放/暂停。原来播了就出队，列表里根本看不到自己在哪 */
@Composable
private fun NowPlayingCard(ps: PlayerUi, vm: AppViewModel) {
    val ep = ps.episode ?: return
    val x = Xyz
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Dims.gapSmall)
            .clip(RoundedCornerShape(Dims.radius))
            .background(x.fill)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Cover(ep.coverUrl, 64.dp, title = ep.podcastTitle, color = ep.color, radius = 10.dp)
        Spacer(Modifier.width(Dims.gap))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(McIcons.wave, null, tint = x.accentText, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (ps.isPlaying) "正在播放" else "已暂停",
                    style = MaterialTheme.typography.labelLarge, color = x.accentText,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "${Fmt.clock(ps.positionMs)} / ${Fmt.clock(ps.durationMs)}",
                    style = MaterialTheme.typography.bodySmall, color = x.sub,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(ep.title, style = MaterialTheme.typography.titleMedium, color = x.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (ep.podcastTitle.isNotEmpty()) {
                Text(ep.podcastTitle, style = MaterialTheme.typography.bodySmall, color = x.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(Dims.gapSmall))
        RoundIconButton(
            if (ps.isPlaying) McIcons.pause else McIcons.play,
            if (ps.isPlaying) "暂停" else "继续播放",
            size = 64.dp, onClick = { vm.player.togglePlay() },
        )
    }
}

/** 播放模式开关：单集循环。顺序是默认态，不做按钮，少一个歧义 */
@Composable
private fun ModeChip(label: String, active: Boolean, onClick: () -> Unit) {
    val x = Xyz
    val shape = RoundedCornerShape(Dims.radiusPill)
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = if (active) x.brandInk else x.sub,
        modifier = Modifier
            .clip(shape)
            .background(if (active) x.brandFill else x.fill)
            .border(1.dp, if (active) x.brand.copy(alpha = 0.3f) else x.line, shape)
            .pressable { onClick() }
            .padding(horizontal = 18.dp, vertical = 8.dp),
    )
}

/** 清空：点一次变成「确认清空」，3 秒内再点才真清；车机上不弹对话框 */
@Composable
fun QueueClearButton(vm: AppViewModel, asButton: Boolean = false) {
    val q = remember(vm.queueVersion) { vm.repo.queue }
    if (q.isEmpty()) return
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(confirm) {
        if (confirm) { delay(3000); confirm = false }
    }
    val label = if (confirm) "确认清空 ${q.size} 集" else "清空"
    val doClear = {
        vm.repo.clearQueue()
        vm.bumpQueue()
        confirm = false
    }
    if (asButton) {
        BigButton(label, secondary = true) { if (confirm) doClear() else confirm = true }
    } else {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = if (confirm) Xyz.accentText else Xyz.sub,
            modifier = Modifier
                .clip(RoundedCornerShape(Dims.radiusPill))
                .pressable { if (confirm) doClear() else confirm = true }
                .padding(horizontal = 18.dp, vertical = 8.dp),
        )
    }
}

/**
 * 队列行：车里不做长按拖拽，改成四个明确的按钮——
 * 挪到队首（= 下一首播放）、上移一位、下移一位、移出。
 */
@Composable
internal fun QueueRow(
    ep: Episode, index: Int, total: Int, playing: Boolean,
    onOpen: () -> Unit, onPlay: () -> Unit,
    onNextUp: () -> Unit, onUp: () -> Unit, onDown: () -> Unit, onRemove: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = maxWidth < QUEUE_ROW_INLINE_MIN
        val x = Xyz
        val tools: @Composable () -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RoundIconButton(
                    rememberVectorPainter(Icons.Filled.VerticalAlignTop), "挪到下一首",
                    size = 56.dp, tint = x.sub, enabled = index > 0, onClick = onNextUp,
                )
                RoundIconButton(
                    rememberVectorPainter(Icons.Filled.ArrowUpward), "上移一位",
                    size = 56.dp, tint = x.sub, enabled = index > 0, onClick = onUp,
                )
                RoundIconButton(
                    rememberVectorPainter(Icons.Filled.ArrowDownward), "下移一位",
                    size = 56.dp, tint = x.sub, enabled = index < total - 1, onClick = onDown,
                )
                RoundIconButton(McIcons.close, "移出播放列表", size = 56.dp, tint = x.sub, onClick = onRemove)
            }
        }
        if (stacked) {
            Column {
                EpisodeRow(ep, onOpen = onOpen, onPlay = onPlay, playing = playing)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { tools() }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { EpisodeRow(ep, onOpen = onOpen, onPlay = onPlay, playing = playing) }
                tools()
            }
        }
    }
}

/** 封面 96 + 标题至少 300 + 4 个按钮 304 */
private val QUEUE_ROW_INLINE_MIN = 760.dp

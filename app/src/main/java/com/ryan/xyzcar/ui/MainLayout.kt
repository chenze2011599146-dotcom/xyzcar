package com.ryan.xyzcar.ui

import com.ryan.xyzcar.ui.components.TranscriptUi
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import com.ryan.xyzcar.ui.theme.DrawerEase
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.ui.graphics.painter.Painter
import com.ryan.xyzcar.ui.components.AlbumCard
import com.ryan.xyzcar.ui.components.McIcons
import com.ryan.xyzcar.ui.components.BottomPlayerBar
import com.ryan.xyzcar.ui.components.FullPlayer
import com.ryan.xyzcar.ui.components.MiniPlayer
import com.ryan.xyzcar.ui.components.AutoNextBanner
import androidx.compose.foundation.layout.widthIn
import com.ryan.xyzcar.ui.components.PlayerActions
import com.ryan.xyzcar.ui.components.pressable
import com.ryan.xyzcar.ui.screens.ContentArea
import com.ryan.xyzcar.ui.theme.Dims
import com.ryan.xyzcar.ui.theme.Xyz

/** 顶部 tab 图标：改用媒体中心剥离来的线性矢量；选中/未选只靠 tint 与字重区分，不再有 filled/outlined 两套。 */
@Composable
fun Tab.icon(): Painter = when (this) {
    Tab.Discover -> McIcons.find
    Tab.Subscriptions -> McIcons.list
    Tab.Search -> McIcons.search
    Tab.Me -> McIcons.user
}

@Composable
fun MainLayout(vm: AppViewModel) {
    val ps by vm.player.state.collectAsState()
    val sleepEnd by vm.player.sleepEndsAt.collectAsState()
    val queueSize = remember(ps.episode?.eid, vm.queueVersion) { vm.repo.queue.size }
    val snackbar = remember { SnackbarHostState() }
    val msg by vm.player.messages.collectAsState()
    LaunchedEffect(msg) {
        msg?.let { snackbar.showSnackbar(it); vm.player.messages.value = null }
    }

    BackHandler(enabled = vm.playerExpanded || vm.stack.size > 1) { vm.back() }

    // 回到前台的检查在 MainActivity.onStart，两处共用同一个节流
    LaunchedEffect(Unit) { vm.checkUpdate(silent = true) }

    val actions = remember {
        PlayerActions(
            toggle = vm.player::togglePlay,
            back = vm.player::seekBack,
            forward = vm.player::seekForward,
            seekTo = vm.player::seekTo,
            cycleSpeed = vm.player::cycleSpeed,
            setSpeed = vm.player::setSpeed,
            openEpisode = { vm.player.state.value.episode?.let { vm.playerExpanded = false; vm.push(Route.EpisodeDetail(it)) } },
            openQueue = { vm.playerExpanded = false; vm.push(Route.Queue) },
            prevEpisode = vm.player::prevEpisode,
            nextEpisode = vm.player::nextEpisode,
            expand = { vm.playerExpanded = true },
            collapse = { vm.playerExpanded = false },
            cycleSleep = vm.player::cycleSleep,
            toggleTranscript = vm::toggleTranscript,
        )
    }
    // 旋转、分屏改宽度时内容区整体搬家，不丢状态、不重放转场
    // 「显示大小」只缩放内容区；导航和播放条保持车机触控尺寸
    val content = remember { movableContentOf { ContentScale(vm.uiScale) { ContentArea(vm) } } }

    val contentWithSnackbar = @Composable { m: Modifier ->
        Box(m) {
            content()
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)) { data ->
                Snackbar(data, shape = RoundedCornerShape(Dims.radiusPill), containerColor = Xyz.text, contentColor = Xyz.bg)
            }
        }
    }

    // 只让出「状态栏 + 挖孔」和左右系统栏，**绝不吃 ime**。
    // 原来用 safeDrawingPadding()：safeDrawing 里包含 ime，车机键盘一弹 inset 就把整个根布局压缩，
    // 即使 windowSoftInputMode=adjustNothing 也照样被 Compose 的 inset 消费挤扁（用户图一就是这个）。
    val barOnly = WindowInsets.statusBars.union(WindowInsets.displayCutout)
        .union(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal))
    BoxWithConstraints(Modifier.fillMaxSize().background(Xyz.bg).windowInsetsPadding(barOnly)) {
        val narrow = maxWidth < Dims.narrow
        val fullWidthDp = maxWidth
        if (narrow) {
            Column(Modifier.fillMaxSize()) {
                contentWithSnackbar(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
                AutoNextBanner(ps, queueSize, vm.player::cancelAutoNext, vm.player::swapAutoNext, Modifier.padding(horizontal = 12.dp))
                MiniPlayer(ps, queueSize, actions, Modifier.padding(horizontal = 12.dp))
                BottomNav(vm.currentTab, vm::selectTab)
            }
        } else {
            // 宽屏：顶部横向 tab 常驻；卡片区收起 = 左列黑胶专辑卡，展开 = 左列让位 + 底部播放通栏
            Box(Modifier.fillMaxSize()) {
            // 弹窗开关放在 Box 层：Column 收掉之后叠加层还要能看到它
            var queueSheet by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize()) {
                // 左侧卡片区是否展开：直接用 launcher 写进 Settings.Global 的 key_screen_show
                // （AppViewModel.compact，-1 = 左侧卡片区展开）。这是唯一可靠的判据，
                // 抽屉盖住我们左列时它一定会变；不要再靠窗口焦点猜。
                val drawerOpen = vm.compact
                // 左列卡片下面那一行「滚动文稿」：跟随当前单集自动取一次文字稿（和全屏播放页共用同一套接口）
                val cardEid = ps.episode?.eid
                val cardTranscript by androidx.compose.runtime.produceState<TranscriptUi?>(null, cardEid) {
                    if (cardEid == null) { value = null; return@produceState }
                    value = vm.loadTranscript(cardEid)
                }
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val closeApp: () -> Unit = { (ctx as? android.app.Activity)?.finish() }
                // 全屏详情页：两个入口——点左侧卡片（抽屉收起态）、点底部播放栏（抽屉展开态）。
                // fromBar 决定入场是从屏幕下沿往上推；dw 负责「在详情页里展开/收起系统抽屉」时的形变。
                var detail by remember { mutableStateOf(false) }
                var fromBar by remember { mutableStateOf(false) }
                BackHandler(enabled = detail) {
                    if (queueSheet) queueSheet = false else detail = false
                }
                val detailP by androidx.compose.animation.core.animateFloatAsState(
                    if (detail) 1f else 0f,
                    tween(420, easing = FastOutSlowInEasing),
                    label = "detailP",
                )
                val dw by androidx.compose.animation.core.animateFloatAsState(
                    if (detail && drawerOpen) 1f else 0f,
                    tween(420, easing = FastOutSlowInEasing),
                    label = "drawerFactor",
                )
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    // 抽屉打开时左侧卡片以「翻页 + 渐隐」方式退出：绕左缘做 rotationY + 淡出，
                    // 关闭时反向翻回。时长 300ms、余弦 ease-in-out（见 Theme.kt 的 DrawerEase）。
                    val cardAlpha by animateFloatAsState(
                        if (drawerOpen && !detail) 0f else 1f, tween(300, easing = DrawerEase), label = "cardAlpha",
                    )
                    val cardRot by animateFloatAsState(
                        if (drawerOpen && !detail) -72f else 0f, tween(300, easing = DrawerEase), label = "cardRot",
                    )
                    // 左列宽度：小卡 = 抽屉宽度；全屏详情 = 整屏（内部再留 200px 边距）
                    val railW by animateDpAsState(
                        if (detail) fullWidthDp else Dims.railWidth,
                        tween(420, easing = FastOutSlowInEasing),
                        label = "railW",
                    )
                    Box(
                        Modifier
                            .width(railW)
                            .fillMaxHeight()
                            // 从底栏进来的详情页：整页从屏幕下沿往上推入（控件本身不动，只推这一层）
                            .graphicsLayer {
                                translationY = if (fromBar && detail) (1f - detailP) * size.height else 0f
                            }
                            .background(if (detail) Xyz.bg else androidx.compose.ui.graphics.Color.Transparent)
                    ) {
                        // 左列吃满高度，宽度 = 系统抽屉展开宽度（748px / 374dp），两态切换不跳位
                        AlbumCard(
                            ps, actions,
                            modifier = Modifier.fillMaxSize().graphicsLayer {
                                alpha = cardAlpha
                                rotationY = cardRot
                                transformOrigin = TransformOrigin(0f, 0.5f)
                                cameraDistance = 12f * density
                            },
                            queueSize = queueSize,
                            onClose = if (drawerOpen || detail) null else closeApp,
                            onOpenDetail = {
                                if (drawerOpen) ps.episode?.let { vm.push(Route.EpisodeDetail(it)) }
                                else { fromBar = false; detail = true }
                            },
                            transcript = cardTranscript,
                            expanded = detail,
                            drawerFactor = dw,
                            onBack = { detail = false },
                            onQueue = { queueSheet = true },
                            // 底排 i：详情态先退出全屏，再打开这一集的单集详情（右栏路由页）
                            onInfo = {
                                ps.episode?.let { e ->
                                    detail = false
                                    vm.push(Route.EpisodeDetail(e))
                                }
                            },
                        )
                    }
                    // 右侧：顶部 tab 上移淡出、内容页渐隐（详情页全屏接管时两者都让位）
                    val sideAlpha = (1f - detailP * 1.6f).coerceIn(0f, 1f)
                    Column(Modifier.weight(1f).fillMaxHeight().padding(end = Dims.gapLarge)) {
                        // 抽屉展开时左列的 × 会被盖住 → × 搬到顶栏最左；收起时 × 回到 logo 左侧。
                        // 展开时整排 tab 右移 68dp 给 × 让位，× 自己渐显；关闭时反向。
                        Box(
                            Modifier.graphicsLayer {
                                alpha = sideAlpha
                                translationY = -60.dp.toPx() * detailP
                            },
                        ) {
                            TopTabs(vm.currentTab, vm::selectTab, onClose = if (drawerOpen) closeApp else null)
                        }
                        Box(Modifier.weight(1f).graphicsLayer { alpha = sideAlpha }) {
                            contentWithSnackbar(Modifier.fillMaxSize().padding(horizontal = Dims.gapLarge))
                        }
                        Box(Modifier.graphicsLayer { alpha = sideAlpha }) {
                            AutoNextBanner(ps, queueSize, vm.player::cancelAutoNext, vm.player::swapAutoNext)
                        }
                        Spacer(Modifier.height(Dims.gapSmall))
                    }
                }
                // 系统 dock 确认无解（前台应用时 HOME 层不绘制，见注意事项 8 节），不再预留 143px。
                // 展开态底部条从屏幕底部上移出现（300ms 同曲线），收起时回落。
                AnimatedVisibility(
                    visible = vm.compact && !detail,
                    enter = expandVertically(tween(300, easing = DrawerEase)) +
                        slideInVertically(tween(300, easing = DrawerEase)) { it } +
                        fadeIn(tween(220)),
                    exit = shrinkVertically(tween(300, easing = DrawerEase)) +
                        slideOutVertically(tween(300, easing = DrawerEase)) { it } +
                        fadeOut(tween(160)),
                ) {
                    // 展开态底部条直接贴底，只留 8dp；leadingInset 保证分割线不侵入左侧抽屉。
                    BottomPlayerBar(
                        ps, queueSize, actions,
                        leadingInset = Dims.railWidth,
                        bottomGap = 8.dp,
                        onExpand = { fromBar = true; detail = true },
                    )
                }
            }
            // 播放列表底部弹窗：必须是整屏叠加层。放进 Column 里它 fillMaxSize 会把上面的 Row 挤成 0 高。
            if (queueSheet) {
                com.ryan.xyzcar.ui.components.QueueSheet(vm) { queueSheet = false }
            }
            }
        }
        AnimatedVisibility(
            vm.playerExpanded,
            enter = slideInVertically(tween(420, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(300)),
            exit = slideOutVertically(tween(360, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(300)),
        ) {
            // 暂停时播放状态不刷新，剩余分钟自己每 10 秒算一次
            val left by androidx.compose.runtime.produceState<Int?>(null, sleepEnd) {
                while (true) {
                    value = sleepEnd?.let { ((it - android.os.SystemClock.elapsedRealtime()) / 60_000L + 1).toInt().coerceAtLeast(1) }
                    if (sleepEnd == null) break
                    kotlinx.coroutines.delay(10_000)
                }
            }
            Box(Modifier.fillMaxSize()) {
                val trEid = ps.episode?.eid
                val transcript by androidx.compose.runtime.produceState<TranscriptUi?>(null, vm.transcriptOn, trEid) {
                    if (!vm.transcriptOn || trEid == null) { value = null; return@produceState }
                    value = TranscriptUi.Loading
                    value = vm.loadTranscript(trEid)
                }
                FullPlayer(ps, left, actions, transcript = transcript)
                AutoNextBanner(
                    ps, queueSize, vm.player::cancelAutoNext, vm.player::swapAutoNext,
                    // 让开左上角的「收起」按钮（播放页左右边距 32 + 按钮 72）
                    Modifier.align(Alignment.TopCenter).padding(start = 120.dp, end = 32.dp, top = 16.dp).widthIn(max = 720.dp),
                )
            }
        }
    }
}

/**
 * 说明：左侧卡片区展开状态一律取 vm.compact（Settings.Global["key_screen_show"] == -1），
 * 不再使用窗口焦点之类的推测信号。
 */
@Composable
fun ContentScale(scale: Float, content: @Composable () -> Unit) {
    val s by androidx.compose.animation.core.animateFloatAsState(scale, tween(300), label = "contentScale")
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density * s, base.fontScale), content = content)
}

/**
 * 侧栏 item：照 A07 系统侧栏（wt_combined_sidebar）形态——
 * 宽 542、左右内边距 64/48、item 高 150、左缩进 40、图标 56、文字常态 40 / 选中 44。
 * 选中态用**向左淡出的强调色底 + 左侧实心指示条**还原系统 9-patch（wt_sidebar_item_bg_selected，蓝向左渐隐），
 * 文字与图标同步由 60% 主色提升到全值主色并放大 4px。
 * @param horizontal true = 侧栏横排（图标左、文字右）；false = 窄屏底部导航竖排
 */
@Composable
private fun NavItem(tab: Tab, selected: Boolean, modifier: Modifier, height: Dp, horizontal: Boolean, onClick: () -> Unit) {
    val x = Xyz
    val fg by animateColorAsState(if (selected) x.text else x.sub, tween(200), label = "navFg")
    val iconTint by animateColorAsState(if (selected) x.text else x.sub, tween(200), label = "navIcon")
    val tintAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (selected) 0.18f else 0f, tween(200), label = "navPill",
    )

    val label: @Composable (Modifier) -> Unit = { m ->
        Text(
            tab.label,
            // 常态 subtitle1 = 40px，选中 headline3 = 44px（系统侧栏选中放 4px）
            style = if (selected) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
            color = fg,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = m,
        )
    }

    if (horizontal) {
        Box(
            modifier
                .height(height)
                .semantics { this.selected = selected },
        ) {
            // 选中底：强调色自左向右淡出（对应系统 9-patch #E60088FF → #000088FF）
            val brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(x.accent.copy(alpha = tintAlpha), x.accent.copy(alpha = 0f)),
            )
            Box(Modifier.matchParentSize().clip(RoundedCornerShape(Dims.radiusSmall)).background(brush))
            if (tintAlpha > 0.01f) {
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(4.dp)
                        .fillMaxHeight(0.58f)
                        .clip(RoundedCornerShape(2.dp))
                        .background(x.accent.copy(alpha = (tintAlpha / 0.18f).coerceIn(0f, 1f))),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxSize()
                    .pressable(pressedScale = 0.96f) { onClick() }
                    // 系统 item 左缩进 40px → 20dp
                    .padding(start = 20.dp, end = 16.dp),
            ) {
                Icon(tab.icon(), contentDescription = tab.label, tint = iconTint, modifier = Modifier.size(Dims.railIcon))
                Spacer(Modifier.width(Dims.gapLarge))
                label(Modifier)
            }
        }
    } else {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = modifier
                .height(height)
                .clip(RoundedCornerShape(Dims.radiusSmall))
                .semantics { this.selected = selected }
                .pressable(pressedScale = 0.92f) { onClick() },
        ) {
            Icon(tab.icon(), contentDescription = tab.label, tint = iconTint, modifier = Modifier.size(24.dp))
            Spacer(Modifier.height(4.dp))
            label(Modifier)
        }
    }
}

@Composable
fun NavRail(selected: Tab?, onTab: (Tab) -> Unit) {
    // 宽 542px（= 系统侧栏）；左缘留 40px 让开系统侧边抽屉的手势热区
    BoxWithConstraints(
        Modifier
            .width(Dims.railWidth)
            .fillMaxHeight()
            .padding(start = Dims.railPadStart, end = Dims.railPadEnd, top = 24.dp, bottom = 24.dp),
    ) {
        val count = TabOrder.size
        val gap = 8.dp
        val itemH = ((maxHeight - gap * (count - 1)) / count).coerceIn(Dims.touch, Dims.railItem)
        val fits = itemH * count + gap * (count - 1) <= maxHeight
        Column(
            Modifier.fillMaxSize().then(if (fits) Modifier else Modifier.verticalScroll(rememberScrollState())),
            verticalArrangement = Arrangement.spacedBy(gap, Alignment.CenterVertically),
        ) {
            TabOrder.forEach { t -> NavItem(t, selected == t, Modifier.fillMaxWidth(), itemH, true) { onTab(t) } }
        }
    }
}

@Composable
fun BottomNav(selected: Tab?, onTab: (Tab) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        TabOrder.forEach { t -> NavItem(t, selected == t, Modifier.weight(1f), 76.dp, false) { onTab(t) } }
    }
}

/** 顶部导航顺序（照图一：推荐 / 发现 / 订阅 / 搜索 / 我的） */
val TabOrder: List<Tab> = listOf(Tab.Discover, Tab.Subscriptions, Tab.Search, Tab.Me)

/**
 * 顶部横向导航 = 一排白色胶囊按钮。
 *
 * 对齐媒体中心（QQ 音乐源）那版前端：顶栏右侧「最近播放 / 我的收藏 / 我的账号 / 搜索」
 * 是四颗同高的白色圆角胶囊（文字 + 右箭头/放大镜），不是纯文字 tab。
 * 这里保留原有 tab 语义，只把外观换成同样的胶囊语言：常态半透明白、选中纯白 + 蓝字 + 轻阴影。
 */
@Composable
fun TopTabs(selected: Tab?, onTab: (Tab) -> Unit, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val x = Xyz
    val drawerOpen = onClose != null
    // 抽屉打开：整排 tab 右移 68dp 给关闭键让位；关闭键自己渐显。关闭抽屉时反向收回。
    val shift by animateDpAsState(
        if (drawerOpen) 68.dp else 0.dp,
        tween(300, easing = DrawerEase),
        label = "tabsShift",
    )
    Box(modifier.fillMaxWidth().height(72.dp)) {
        Row(
            Modifier.fillMaxHeight().offset(x = shift),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TabOrder.forEach { t ->
                val on = selected == t
                val shape = RoundedCornerShape(Dims.radiusPill)
                // 弱化版：选中的胶囊 = 之前"未选中"那一层淡玻璃；未选中的不要底，只剩文字/图标。
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(60.dp)
                        .shadow(
                            elevation = if (on) 4.dp else 0.dp,
                            shape = shape,
                            clip = false,
                            ambientColor = Color(0x0A000000),
                            spotColor = Color(0x10000000),
                        )
                        .clip(shape)
                        .background(if (on) x.card else Color.Transparent)
                        .then(if (on) Modifier.border(1.dp, x.border, shape) else Modifier)
                        .semantics { this.selected = on }
                        .pressable(pressedScale = 0.94f) { onTab(t) }
                        .padding(horizontal = 28.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            t.icon(),
                            contentDescription = null,
                            tint = if (on) x.text else x.sub,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            t.label,
                            style = if (on) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                            color = if (on) x.text else x.sub,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = drawerOpen,
            enter = fadeIn(tween(200, delayMillis = 80)),
            exit = fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .pressable(pressedScale = 0.9f) { onClose?.invoke() },
            ) {
                Icon(McIcons.close, "关闭应用", tint = x.text, modifier = Modifier.size(30.dp))
            }
        }
    }
}

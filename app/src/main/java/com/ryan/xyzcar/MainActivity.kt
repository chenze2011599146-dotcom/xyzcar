@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.ryan.xyzcar

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.ryan.xyzcar.data.CarLab
import com.ryan.xyzcar.data.DebugLog
import com.ryan.xyzcar.ui.AppViewModel
import com.ryan.xyzcar.ui.MainLayout
import com.ryan.xyzcar.ui.screens.LoginScreen
import com.ryan.xyzcar.ui.theme.XyzCarTheme

/** 与 values/colors.xml + values-night/colors.xml 的 window_bg 对应；深色时自动取深色值 */
private fun barColor(ctx: android.content.Context): Int =
    androidx.core.content.ContextCompat.getColor(ctx, R.color.window_bg)

private fun isNight(ctx: android.content.Context): Boolean =
    (ctx.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
        android.content.res.Configuration.UI_MODE_NIGHT_YES

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        // 监听车机左侧/右侧卡片区状态（Settings.Global: key_screen_show），幂等
        vm.bindScreenMode(applicationContext)
        if (vm.loggedIn) vm.player.onForeground()
        // 车机进程常几天不退出，所以每次回前台都查（成功后 24 小时、失败后 1 小时内不重复）
        if (vm.loggedIn) vm.checkUpdate(silent = true)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        DebugLog.log("launch", CarLab.describe(this, intent, "onNewIntent"))
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        DebugLog.log("window", "multi_window_changed ${CarLab.window(this)}")
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        DebugLog.log("window", "config_changed ${CarLab.window(this)}")
        // 深浅色切换：主题（values-night）会跟着 uiMode 走，状态栏不再由代码干预
    }

    /**
     * ui44：**运行时不再对状态栏做任何声明**——这是最后一条，也是唯一稳定的一条。
     *
     * 证据链（全部实车）：
     * 1. splash 阶段（只有主题声明）图标是深色，正确；
     * 2. 进 onCreate 写入 statusBarColor / FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS 后看着也对；
     * 3. 但**切屏再回来就变白**，而且 ui43 把"焦点回调里重设"删掉后仍然白 →
     *    说明不是"我们重设"造成的，而是**只要窗口属性里的这些值与主题初始值不同**，
     *    车机在窗口 relayout（切屏回来必然发生）时按这份属性重算顶栏，就撤背景、给白图标。
     * 4. 探针 App 从头到尾没碰过状态栏（`SysBarActivity` 只在切模式时 `show/hide`），
     *    它的窗口属性永远等于主题初始值，所以切屏回来一直稳。
     *
     * 结论：这一层交给主题（`res/values/themes.xml` 的 statusBarColor + windowLightStatusBar，
     * 以及 `values-night` 的翻转）。代码里任何一次 `setStatusBarColor` /
     * `systemUiVisibility` / `isAppearanceLightStatusBars` 都是多余的，都会在 relayout 时被车机读成
     * 「应用自己管状态栏」而把顶栏画成白色。原 `applyBars()` / `applyLegacyBarFlags()` 已整体删除。
     */

    /** ui44：焦点变化不再碰状态栏（原因见上面 applyBars 的注释块）。 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) DebugLog.log("window", "focus on") else DebugLog.log("window", "focus off")
    }

    private var dockBinder: android.os.IBinder? = null
    private val dockTrail = StringBuilder()

    /** 没有 logcat 可看：把每一步探测结果直接拼到界面上，MainLayout 顶部会显示这一串。 */
    private fun appendDock(s: String) {
        dockTrail.append(if (dockTrail.isEmpty()) s else " · " + s)
        runOnUiThread { vm.dockStatus = dockTrail.toString() }
    }

    private val dockConn = object : android.content.ServiceConnection {
        override fun onServiceConnected(name: android.content.ComponentName?, service: android.os.IBinder?) {
            dockBinder = service
            appendDock("conn=${name?.packageName}")
            appendDock("tx6=${requestDockShow(true)}")
            appendDock("tx4=${requestScreenShow(-1)}")
            readDockKey("now")
            window.decorView.postDelayed({ readDockKey("after1.5s"); reportDock() }, 1500)
            // 对照：普通 App 直接写这个 Global 键能不能成（预期 SecurityException，用来确认权限边界）
            runCatching {
                android.provider.Settings.Global.putInt(contentResolver, "key_dock_show", 1)
                appendDock("direct=ok")
            }.onFailure { appendDock("direct=" + it.javaClass.simpleName) }
        }

        override fun onServiceDisconnected(name: android.content.ComponentName?) {
            dockBinder = null
            appendDock("disconnected")
        }
    }

    private fun readDockKey(tag: String) {
        runCatching {
            appendDock("$tag=" + android.provider.Settings.Global.getInt(contentResolver, "key_dock_show", -1))
        }.onFailure { appendDock("$tag=读取失败") }
    }

    /** 车机没有 logcat：把这条诊断串直接 POST 回 PC 上的探针服务（8765/upload），我这边就能看到。 */
    private fun reportDock() {
        val trail = dockTrail.toString()
        Thread {
            runCatching {
                val c = java.net.URL("http://192.168.0.100:8765/upload").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 5000
                c.readTimeout = 8000
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.setRequestProperty(
                    "X-Summary-Base64",
                    android.util.Base64.encodeToString(
                        ("dock: " + trail).toByteArray(),
                        android.util.Base64.NO_WRAP,
                    ),
                )
                c.outputStream.use { it.write(("{\"dock\":\"" + trail + "\"}").toByteArray()) }
                val code = c.responseCode
                c.disconnect()
                appendDock("post=$code")
            }.onFailure { appendDock("post=失败") }
        }.start()
    }

    /**
     * 车底 dock 开关（Launcher 侧证据，apktool 反编译 Launcher C_202608031917 得出）：
     *  ScreenUtils.getDockShowType() = Settings.Global.getInt("key_dock_show", 0)
     *  ScreenUtils.setDockShowType(v)  = Settings.Global.putInt("key_dock_show", v)
     *  MainPanelService$MyBinder.isShowDockBar()  ⇔  key_dock_show == 1
     *  MainPanelService$MyBinder.setDockBarShow(Z) → setDockShowType(1/0)
     * 服务 exported=true 且无 permission，onBind 无调用者校验；
     * AIDL 描述符 com.omosoft.launcher.ILauncherSharedOperatorAidl，setDockBarShow 事务码 6。
     */
    private fun bindDockBar() {
        runCatching {
            val pkg = "com.omosoft.launcher"
            val cls = "com.omosoft.launcher.service.MainPanelService"
            val byClass = android.content.Intent().setClassName(pkg, cls)
            val byAction = android.content.Intent(cls).setPackage(pkg)
            fun resolvable(i: android.content.Intent) =
                runCatching { packageManager.resolveService(i, 0) != null }.getOrDefault(false)
            val useAction = !resolvable(byClass) && resolvable(byAction)
            val i = if (useAction) byAction else byClass
            appendDock("resolve=" + resolvable(i) + (if (useAction) "(action)" else "(class)"))
            appendDock("bind=" + bindService(i, dockConn, android.content.Context.BIND_AUTO_CREATE))
        }.onFailure { appendDock("bind异常=" + it.javaClass.simpleName) }
    }

    private fun requestDockShow(show: Boolean): Boolean {
        val b = dockBinder ?: return false
        return runCatching {
            val data = android.os.Parcel.obtain()
            val reply = android.os.Parcel.obtain()
            data.writeInterfaceToken("com.omosoft.launcher.ILauncherSharedOperatorAidl")
            data.writeInt(if (show) 1 else 0)
            val r = b.transact(6, data, reply, 0)
            reply.recycle()
            data.recycle()
            r
        }.getOrDefault(false)
    }

    /** 事务 4 = setScreenShowType(int)：0 全屏 / -1 左侧卡片区展开 / 1 右侧展开。 */
    private fun requestScreenShow(type: Int): Boolean {
        val b = dockBinder ?: return false
        return runCatching {
            val data = android.os.Parcel.obtain()
            val reply = android.os.Parcel.obtain()
            data.writeInterfaceToken("com.omosoft.launcher.ILauncherSharedOperatorAidl")
            data.writeInt(type)
            val r = b.transact(4, data, reply, 0)
            reply.recycle()
            data.recycle()
            r
        }.getOrDefault(false)
    }

    @androidx.annotation.OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {        super.onCreate(savedInstanceState)
        DebugLog.log("launch", CarLab.describe(this, intent, if (savedInstanceState == null) "onCreate" else "onCreate_recreated"))
        // 状态栏交给主题（values / values-night），代码这里不做任何声明，见上方 ui44 注释块
        // 车机底部 dock 的显隐与「窗口是否全屏 / 系统栏 inset」无关（v10-B 让出系统栏无效，
        // 探针实测 dock 是 Launcher 自己的窗口，由 Settings.Global["key_dock_show"] 决定）。
        // 真正的开关是 Launcher 暴露的 AIDL，见 bindDockBar()。
        // dock 是 Launcher 的浮窗，全屏 2560×1600 会把它整块盖住（探针实测 dock 图标窗 y≥1452）。
        // 商店的做法就是窗口不占满屏：这里把窗口收到 2560×1440，底部 160px 让给 Launcher 的 dock。
        // ui17：窗口留白永远是纯黑（车机不会在应用前台绘制 HOME 层），所以缩窗口这条路作废，恢复全屏。
        // 改试「让 Launcher 进入面板态」：ILauncherSharedOperatorAidl 事务 4 = setScreenShowType(int)。
        // 依据：应用商店那两张截图（卡片区展开 + 底部通栏 + 底部 dock）正是 key_screen_show = -1 的形态，
        // 怀疑 Launcher 只有在面板态才把 dock 顶到最上层。
        // ui42：这里原来手改 lp.width/height = 2560/1600 + gravity TOP|START。
        // 实车证据（spash 正常、主界面白图标）：窗口尺寸正好等于整块屏幕时，车机 SystemUI 判定
        // 「应用盖住了状态栏」，于是撤掉顶栏背景 → 图标回白。应用中心不改 lp 尺寸，所以它正常。
        // 因此不再手改窗口尺寸，回到默认 MATCH_PARENT（顶部 160px 交还给车机顶栏自己画）；
        // dock 的显隐本来就走 Launcher AIDL（bindDockBar），与窗口尺寸无关。
        // ui43：窗口属性一次都不要写（连 gravity 也不写，Activity 默认就是 TOP|START）。
        // 任何 window.attributes 赋值都会 relayout，车机借机重算顶栏 → 图标回白。
        // dock 的显隐本来就走 Launcher AIDL（bindDockBar），与窗口尺寸/gravity 无关。
        // ui45：ui44 把状态栏声明全删光后，切屏回来仍是白 —— 说明问题不在声明，在**窗口矩形本身**。
        // 我们窗口是 0,0,2560,1600（覆盖状态栏那条 160px），车机首次可能算对、relayout 一次就按
        // 「应用盖住状态栏」判白；探针窗口默认从状态栏下方起，物理上不重叠，所以它稳。
        // 这里直接把窗口摆到 160..1600（高 1440），顶栏那条 160px 完全交还给 SystemUI 自己画。
        runCatching {
            val lp = window.attributes
            lp.x = 0
            lp.y = 160
            lp.width = 2560
            lp.height = 1440
            window.attributes = lp
            appendDock("win=0,160,2560,1440")
        }.onFailure { appendDock("win=" + it.javaClass.simpleName) }
        // 键盘绝对不能压缩窗口/内容：车机 IME 是独立窗口，这里再显式声明一次不 resize
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        // 验证 setLayout 到底生效没有：直接报真实 decor 尺寸
        window.decorView.post { appendDock("decor=${window.decorView.width}x${window.decorView.height}") }
        bindDockBar()
        // 演示模式（--ez demo true / Test Lab）已整体下线（ui48）：
        // 之前用它做无账号时的 UI 预览，现在模拟器上已登录真账号，demo 一旦开过就再也退不回来
        // （repo.demo 是进程内的开关，内容接口全部短路到 DemoData），表现就是「登录了但全是占位内容」。
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent {
            // 车机 densityDpi = 160、1dp ≡ 1px。App 内部按「1280×800 设计稿」写 dp/sp，
            // 这里统一 ×2 落地成 2560×1600 的物理像素（A07 原生规格），无需再改系统 dpi。
            val base = LocalDensity.current
            // 全局关掉 overscroll（下拉/上推到底的水波纹+回弹）。车机触摸屏上这个效果没有意义，
            // 而且松手后有一段"橡皮筋"复位时间，期间列表滚不动，用户反馈「翻到底就卡一下」。
            CompositionLocalProvider(
                LocalDensity provides Density(base.density * 2f, 1f),
                androidx.compose.foundation.LocalOverscrollConfiguration provides null,
            ) {
                // 状态栏只走 enableEdgeToEdge(SystemBarStyle.light) 这一条标准声明，
                // 不再叠加 InsetsController / systemUiVisibility 的二次强制（那股强制反而和车机打架）。
                XyzCarTheme {
                    // 根节点用 Surface，保证深色模式下默认文字是浅色
                    androidx.compose.material3.Surface(
                        color = androidx.compose.material3.MaterialTheme.colorScheme.background,
                        contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onBackground,
                    ) {
                        // 状态栏已改回「不透明底色 + FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS」，
                        // 与车机应用中心同一套声明，不再在画布上盖深色渐变垫底（ui39 方案已回退）。
                        androidx.compose.animation.Crossfade(vm.loggedIn, animationSpec = androidx.compose.animation.core.tween(300), label = "auth") { inApp ->
                            if (inApp) MainLayout(vm) else LoginScreen(vm)
                        }
                    }
                }
            }
        }
    }
}

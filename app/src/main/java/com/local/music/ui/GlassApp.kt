package com.local.music.ui

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.local.music.crash.CrashHandler
import com.local.music.core.ui.components.AuroraBackground
import com.local.music.core.ui.components.SkeuomorphBackground
import com.local.music.core.ui.components.BackgroundMode
import com.local.music.core.ui.components.DesktopLyricsStyle
import com.local.music.core.ui.components.GlassChrome
import com.local.music.core.ui.components.GlassLevel
import com.local.music.core.ui.components.GlassSurface
import com.local.music.core.ui.components.FlightKeys
import com.local.music.core.ui.components.LocalHazeState
import com.local.music.core.ui.components.LocalModalState
import com.local.music.core.ui.components.LocalPlayerFlight
import com.local.music.core.ui.components.LocalSystemActions
import com.local.music.core.ui.components.SystemActions
import com.local.music.core.ui.components.ModalSheetHost
import com.local.music.core.ui.components.ModalState
import com.local.music.core.ui.components.PlayerFlight
import com.local.music.core.ui.components.PhotoBackground
import com.local.music.core.ui.components.asTime
import com.local.music.core.ui.components.trackFlight
import com.local.music.core.ui.state.AppState
import com.local.music.core.ui.state.GlassScreen
import com.local.music.core.ui.state.RestoreReport
import com.local.music.core.ui.state.ThemeMode
import com.local.music.core.ui.state.VisualStyle
import com.local.music.core.ui.state.restoreReportMessage
import com.local.music.core.ui.theme.GlassMotion
import com.local.music.core.ui.theme.GlassText
import com.local.music.core.ui.theme.LibraryOrigin
import com.local.music.core.ui.theme.LocalLibraryOrigin
import com.local.music.core.ui.theme.GlassTheme
import com.local.music.core.ui.theme.LocalGlassColors
import com.local.music.core.ui.theme.MotionIntensity
import com.local.music.core.ui.theme.R
import com.local.music.core.ui.theme.S
import com.local.music.feature.library.screen.LibraryScreen
import com.local.music.feature.player.screen.PlayerScreen
import com.local.music.feature.playlist.screen.PlaylistDetailScreen
import com.local.music.feature.playlist.screen.PlaylistScreen
import com.local.music.feature.search.screen.SearchScreen
import com.local.music.feature.settings.screen.SettingsScreen
import com.local.music.lyrics.DesktopLyricsStore
import com.local.music.player.AutoStartGuide
import com.local.music.player.MediaControllerEngine
import com.local.music.player.MediaLibrary
import com.local.music.player.PhotoBackgroundStore
import com.local.music.player.MusicPlaybackService
import com.local.music.player.M3uPlaylistIO
import com.local.music.player.QueueStateStore
import com.local.music.share.ShareActions
import com.local.music.state.SettingsStore
import com.local.music.state.SnapshotReadResult
import com.local.music.update.UpdateManager
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 液态玻璃导航宿主（瘦壳）：
 * - 全部状态在 [AppState]（core:ui/state），此处只创建、驱动心跳并下发
 * - 启动申请 READ_MEDIA_AUDIO：通过后装载 /sdcard/Music 真曲库；
 *   播放经 MediaController 走 MusicPlaybackService（通知/锁屏/流体云/后台播放）
 * - 拒绝或无文件则保持演示曲库（定时器模拟播放）
 * - 所有页面共享一个极光背景；取色 = 当前歌曲封面主色（可被设置关闭）
 */
@Composable
fun GlassApp(
    /**
     * A-4（本轮）：「用户点了媒体通知回到 App」的一次性事件，由 MainActivity 记录。
     *
     * 默认 false：单测/预览直接调用 `GlassApp()` 时不跳转，行为与改动前一致。
     * 传 MutableState 而不是 Boolean 有两个原因：
     * 1. 需要**读后置回 false**（一次性事件语义），不可变参数做不到；
     * 2. MainActivity 在 onNewIntent 里写它，组合层要能在不重建 Activity 的前提下
     *    感知到（普通 Boolean 参数在 Activity 复用后不会重新求值）。
     */
    openPlayerFromNotification: androidx.compose.runtime.MutableState<Boolean>? = null,
) {
    val context = LocalContext.current
    // 导航态跨 Activity 重建保活（P2-26）。
    //
    // 为什么不用 AppState 的 DataStore 快照：那是**跨进程持久化**，重启应用后回到上次那一页
    // 反而是骚扰；而纯 remember 又撑不过重建。中间这层「只活在本次任务栈」的状态正是
    // rememberSaveable 的语义。真机症状：在播放页改系统字号（fontScale 不在 manifest 的
    // configChanges 里 → 必重建）→ 被弹回曲库首页，正在看的详情/搜索词一并丢失。
    //
    // 顺序**必须**是「先取回 savable，再造 AppState」：还原要在构造时同步做完，
    // 不能放进 LaunchedEffect —— 下面还有一条 effect 会在每次导航变化时把当前值写回
    // savedNav，两者同帧竞争时谁先跑取决于声明顺序，写回先跑就把待还原的值冲掉了。
    // 首次组合 savedNav 为 null（无还原），重建后才有值。
    val savedNav = rememberSaveable { mutableStateOf<List<String>?>(null) }
    val state = remember {
        AppState().also { s -> savedNav.value?.let { s.restoreNavigationState(it) } }
    }
    val scope = rememberCoroutineScope()
    val store = remember { SettingsStore(context) }

    // ── A-4：从媒体通知回来 → 直接进播放页 ──
    //
    // 依赖 state.hasSongs：播放页在没有队列时是一个没有内容可渲染的空白页
    // （stageBlock 的 pureMusic 要求 mediaUri != null，占位曲两者都不满足）。
    // 也就是说「点通知进来」但队列还没恢复的窗口期里跳转，会把用户送到一屏空白。
    //
    // 等 hasSongs 变 true 再消费：这是唯一的正确时机。事件本身保留在
    // openPlayerFromNotification 里，不会被「等太久」丢掉——除非用户中途自己
    // 导航去了别处（下面的 screen 判据），那说明他的意图已经变了。
    // **flag.value 必须在组合期读出来当 key**：LaunchedEffect 只在 key 变化时重启，
    // 而在协程体里读 MutableState **不建立订阅**。旧写法把 MutableState 实例本身当 key
    // （它永远是同一个对象），于是热启动路径——MainActivity.onNewIntent 写 flag=true，
    // 此时 hasSongs 早已是 true——两个 key 都不变，事件永不被消费：
    // 用户点媒体通知回到 App 落在上次那一页，而不是播放页（冷启动才碰巧生效，
    // 因为那时 hasSongs 会 false→true 触发一次重启）。残留的 true 还会在日后
    // hasSongs 翻转时突然误跳一次。
    val pendingNotificationOpen = openPlayerFromNotification?.value == true
    LaunchedEffect(pendingNotificationOpen, state.hasSongs) {
        val flag = openPlayerFromNotification ?: return@LaunchedEffect
        if (!pendingNotificationOpen) return@LaunchedEffect
        if (!state.hasSongs) return@LaunchedEffect
        flag.value = false // 消费掉：旋转/后续重组不再重复触发
        // 已经在播放页就不动（用户可能正看着它，重复 openPlayer 会重置飞行态）
        if (state.screen != GlassScreen.Player) {
            // 不走共享元素飞行：从通知进来是**冷进入**，迷你条可能还没测量出 rect，
            // 飞行会以 awaitRects 超时收场（600ms 后硬切）——那一段等待比直接进更糟。
            //
            // 返回值不看：上面的 `hasSongs` 判据与 openPlayer 的守卫同源（都是队列非空），
            // 这里必然为 true。留一个 Boolean 返回值是给「散在 UI 侧的调用点」用的守卫，
            // 本处的两条前置条件已经覆盖它。
            state.openPlayer()
        }
    }

    // ── 照片背景解码（v11）──
    // 三种触发：(a) 启动时已有 uri；(b) 用户刚选了新图；(c) 用户切回「照片」模式。
    // 全部走同一个 effect，按 (uri, mode) 作为 key —— 同一张图不会重复解码。
    //
    // **为什么解码必须离开主线程**：全屏照片降采样后仍要解出约 12MB 位图，
    // 主线程解会在中低端机卡 100ms+（正是「点了选图后界面僵一下」的成因）。
    // 解码期间 photoBacking 为 null，渲染自然回落极光，不需要额外 loading 态。
    LaunchedEffect(state.backgroundPhotoUri, state.backgroundMode) {
        val uri = state.backgroundPhotoUri
        if (uri == null) {
            state.applyPhotoBacking(null)
            return@LaunchedEffect
        }
        // 已就绪且是同一张：不重复解（切换极光/照片来回时不该重解码）
        state.photoBacking?.let { if (it.uri == uri) return@LaunchedEffect }
        val backing = withContext(Dispatchers.IO) {
            PhotoBackgroundStore.loadPersisted(context, uri)
        }
        state.applyPhotoBacking(backing)
        // 解码失败（图被删/uri 失效）：清掉设置，避免每次启动都白试一次，
        // 并让用户看到「照片没了」这个事实——静默保留一个永远失败的 uri 更难排查。
        if (backing == null) {
            state.selectBackgroundPhoto(null)
        }
    }

    // 播放现场写盘串行器（C4）：单线程 + 后写覆盖先写，避免 tick 高频写乱序
    val queueStateExecutor = remember {
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "queue-state-writer").apply { isDaemon = true }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            // **必须先解绑写入器再关执行器**：state.queueStateWriter 是个存活到 AppState 销毁的
            // lambda，它内部会 queueStateExecutor.execute(...)。若只 shutdown 不解绑，
            // dispose 之后任何一次 scheduleSave()（tick 每 20s / 用户操作）都会在已关闭的
            // executor 上 execute → RejectedExecutionException → UI 线程未捕获 → 崩溃。
            state.queueStateWriter = null
            queueStateExecutor.shutdown()
        }
    }
    val modalState = remember { ModalState() }
    // 播放页共享元素飞行动效（迷你条 ⇄ 播放页），纯 UI 态不进 AppState
    val flight = remember { PlayerFlight(scope) }

    // ── 所有文件访问（MANAGE_EXTERNAL_STORAGE）：读取任意公共目录的同名 .lrc 歌词 ──
    var allFilesGranted by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    // All-Files 自动跳转的「已提示过」标记：**跨进程持久化**，不是进程内布尔。
    // 旧实现用 remember 的 Boolean（jumpedAllFiles），注释自认「每进程一次」——但对坚持不授权的
    // 用户，"每进程一次"实际等于「每次冷启动都把人拽到系统页一次」，属每次启动的打扰。
    // 现在改为：只在从未提示过时自动跳一次，之后再进全靠设置页的手动入口（功能重复但不再打扰）。
    var allFilesPrompted by remember { mutableStateOf(true) } // 初值 true = 偏好未读完前不跳
    var allFilesPromptRead by remember { mutableStateOf(false) } // 持久化标记已读过（下面据此单点触发）
    var jumpedAllFiles by remember { mutableStateOf(false) } // 本进程内是否已自动跳过（防反复跳）
    // 音频权限上次授权态：ON_RESUME 对比检测（用户在系统设置手动授权后返回能自动装载真曲库）
    var audioGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_AUDIO) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    /** 音频权限被拒（运行时弹窗拒绝 / 从未授权）：UI 据此在曲库页与设置页给出应用内再引导入口 */
    var audioDenied by remember { mutableStateOf(false) }
    /** 本次进程内是否已经弹过一次运行时权限弹窗（判断「不再询问」态用，见 requestAudioPermission）。
     *  P3-46：rememberSaveable 而不是 remember——Activity 重建（配置变更/内存回收重启）会把
     *  remember 清零，用户勾了「不再询问」后系统弹窗秒拒，旧实现却因标记丢失再次 launch，
     *  表现为「点『去授权』没任何反应」每进程复现一次；Saveable 随实例状态恢复，重启后
     *  直接走系统详情页引导（最小修：不引入 SettingsStore 新键，该文件不在本修复写域） */
    var audioDenialShown by rememberSaveable { mutableStateOf(false) }
    /**
     * P1-②：快照读取失败（损坏/来自更新版本/IO 异常）。
     *
     * 为 true 时【不】markHydrated → [com.local.music.core.ui.state.AppState.scheduleSave]
     * 全程空转，磁盘上的旧快照原样保留（readResult 已把坏串留档到 corrupt_snapshot/）。
     * 这既是防止「默认值覆盖用户设置」的闸门，也是给 UI 的提示信号：
     * 设置页据此显示「设置快照读取失败，本次改动不会保存」，而不是静默丢设置。
     */
    var corruptSnapshot by remember { mutableStateOf(false) }

    /** 打开本应用的系统详情页（权限在「权限」子页，用户可在此手动开音频访问） */
    fun openAppDetailsPage() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    fun openAllFilesAccessPage() {
        jumpedAllFiles = true
        val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { // 个别 ROM 无直达页：退到总列表
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }
    fun maybeRequestAllFiles() {
        // 读持久化标记之前不得自动跳（初值是 true，读完后才可能放开）
        if (!allFilesPromptRead || allFilesGranted || jumpedAllFiles || allFilesPrompted) return
        allFilesPrompted = true // 先置位：跳转失败也不该每次启动重跳
        scope.launch { runCatching { store.markAllFilesPrompted() } }
        openAllFilesAccessPage()
    }

    fun loadRealLibrary(onDone: () -> Unit = {}) {
        // P2-19 取消探针：MediaLibrary.load 是阻塞式扫描（IO 线程内联跑游标循环），
        // 探针 lambda 由扫描线程调用——非 suspend lambda 里取不到协程上下文，只能
        // 在启动前捕获组合作用域的 Job 引用给探针判活。Activity 重建/离开组合时
        // rememberCoroutineScope 被取消 → Job 失活 → 游标循环开头命中 break 提前返回
        // （aborted 半截结果由 MediaLibrary.writeCache 默认路径自守卫，不会覆盖好缓存）
        val probeJob = scope.coroutineContext[Job]
        scope.launch {
            // 扫描可能因权限被撤销抛 SecurityException：容错并上报，不让协程崩溃
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    // P2-④：**始终全量扫描**（filterShort = false）。
                    //
                    // B3 的设计是「扫描/缓存全量、过滤只在输出层」，但旧实现又把开关传了进来，
                    // 于是 library 里根本没有短音频条目——输出层再想过滤也无从滤起，反过来
                    // 用户关掉过滤时也没有条目可放出来（必须重扫）。两个后果都实测到了：
                    // 「扫描过滤=ON 却显示全量 11 首」（输出层被绕过时无处兜底）以及
                    // 「拨开关不立即生效，要重扫才对」。
                    //
                    // 现在扫描恒定全量，过滤唯一生效点是 AppState.visibleLibrary()：
                    // 开关两个方向都即时生效、零重扫，library_cache.json 也自然是全量的
                    // （writeCache 里原先要靠 lastScan 兜底并入短音频的那段因此变成纯冗余）。
                    // 同时传取消探针（见上）：Activity 重建/离开后阻塞式扫描能提前 break。
                    // 用 loadWithResult 而不是 load：要把**本次扫描的指纹**一并拿到手，
                    // 写缓存时显式传下去（P3-32 防错位）。load 的返回类型是 List<DemoSong>，
                    // 拿不到指纹 → writeCache 只能回落到单例 lastScan，
                    // 并发重扫时会把另一轮的指纹配到这一轮的 songs 上。
                    MediaLibrary.loadWithResult(
                        context,
                        filterShort = false,
                        isCancelled = { probeJob?.isActive != true },
                    )
                }
            }
            result.exceptionOrNull()?.let {
                android.util.Log.e("MediaLibrary", "scan failed", it)
                state.reportEngineFailure("读取媒体库失败，请检查存储权限")
            }
            // 扫描结果（ScanResult?）：null = 重入且上一次扫描被 cancel 中止，不可写缓存
            val scan = result.getOrNull()
            // 成功判据 = 「没抛异常」**且**「拿到了可用结果」**且**「这次扫描真的跑完了」。
            //
            // 三个条件缺一不可，各自的漏掉都是一条真实缺陷：
            // 1) `result.isSuccess`：异常（权限被撤 / MediaStore 崩）不是「空曲库」；
            // 2) `scan != null`：重入 + 上次被中止时 loadWithResult 返回 null，
            //    按 isSuccess 当成功会拿空 songs 走 loadLibrary 的空库终态，把 library 清空；
            // 3) **`!scan.aborted`（本轮修复）**：主扫描路径（非重入）被取消探针中止时
            //    loadInternal 会 `break` 并返回**已组装的半截** ScanResult（aborted=true），
            //    它不是 null、也没抛异常 —— 只判前两条时半截曲库会被当作完整结果：
            //    loadLibrary 用它替换整库（未扫到的歌本会话消失），writeCache 把它写进
            //    library_cache.json 覆盖好缓存（下次冷启动只能全量重扫，万首库分钟级）。
            //
            // 特别提醒：**不能指望 writeCache 兜住第 3 条**。它的防线是
            // `if (fingerprints == null && scan?.aborted == true) return`，而本函数为了
            // P3-32（指纹与 songs 同源）必须显式传 fingerprints —— 一传就绕过了那道闸
            // （见 MediaLibrary.writeCache 的 KDoc「显式传指纹视为同源调用方已自查」）。
            // 所以「有没有 aborted」只能在这里判，这是唯一的一道闸。
            val scanOk = result.isSuccess && scan != null && !scan.aborted
            // 中止半截结果：留痕便于把「曲库没刷新」与「扫到 0 首」区分开
            if (scan?.aborted == true) {
                android.util.Log.w(
                    "GlassApp",
                    "scan aborted by cancel probe (partial=${scan.songs.size}); " +
                        "skip loadLibrary/writeCache and keep pending playback",
                )
            }
            val songs = scan?.songs.orEmpty()
            // 指纹表（与 songs 同源；scan 为 null 时不使用）。先取成局部 val，
            // 避免在下面的 IO 闭包里用 `scan!!` —— 非空断言跨协程捕获很难读，
            // 而且一旦日后有人挪动 scanOk 的定义就会立刻炸在运行期。
            val fingerprints = scan?.fingerprints
            // **尾部必须 try/finally**（本轮修复）：下面每一步都可能抛异常
            // （loadLibrary 内部的派生、writeCache 的磁盘错误、settle 系列的快照写入），
            // 而 onDone 是设置页「扫描中…」的**唯一**复位信号 —— 漏调一次，按钮就永久停在
            // 「扫描中…」直到离开该页。旧注释写着「用 runCatching 包住整个尾部，最后 finally
            // 语义地调 onDone」，实际代码只有一行裸 onDone()，承诺从未兑现。
            try {
                // **只在扫描成功时装载曲库**（修复：失败分支被下面的 loadLibrary 抢先短路）。
                // 旧写法无条件 `loadLibrary(songs)`，而失败时 songs 是 emptyList →
                // loadLibrary 走「空库终态」分支：把 library 置空、librarySettled 置 true、
                // **并 abandonPendingPlayback 清掉 pending**。于是下面那个精心写的
                // `else if (!state.librarySettled) settleLibraryKeepingPending()` 永远不执行
                // （librarySettled 已被置 true），一次 MediaStore 瞬时错误就把用户的恢复队列
                // 永久丢掉 —— 正是那段注释（302-307 行）声称已修好的问题，实际从未生效。
                if (scanOk) state.loadLibrary(songs)
                // A-1（本轮）：扫描完成给一次性反馈。
                //
                // 为什么必须给：大曲库（数千首）扫描要数十秒，期间唯一的进度信号是设置页
                // 那行「扫描中…」——而用户此刻多半停在曲库页，他看到的只是「还没有歌曲」，
                // 无从判断「正在扫」「扫完了没找到」「扫描坏了」。一次明确的结束回执
                // 是首次体验里成本最低、收益最高的一处补丁。
                //
                // 只在 scanOk 时上报：失败/中止已经有 TopBanner（reportEngineFailure）或者
                // 静默保留旧曲库，再补一条「扫描完成」会与事实矛盾。
                // 计数口径 = songs.size（全量，与 library 同源），不是 visibleLibrary()
                // ——否则用户会看到「扫描完成，共 800 首」而曲库页只有 750 行。
                if (scanOk) state.reportScanResult(songs.size)
                // 缓存写回策略按「扫描是否成功」分流，而不是按「有没有歌」——
                // 旧写法把「扫到 0 首」和「扫描失败」混在同一个 else 里，两种情况都不写缓存，
                // 于是用户删空曲库后旧 library_cache.json 仍保留全部已删曲目：冷启动读回幽灵曲库，
                // 而 librarySettled 已被置 true 使后续纠正分支永不触发，只能清应用数据才好。
                // - 成功：无论空不空都写（空库写成空数组，覆盖掉陈旧缓存）
                // - 失败：不写（一次权限异常不该把好缓存清空）
                if (scanOk) {
                    // P2-④ 起扫描恒为全量，songs 即完整曲库，缓存如实全量落盘
                    // （原先「并入 lastScan 以保留被滤掉的短音频」的兜底已成冗余，无需再依赖）。
                    // **指纹与 songs 同源**（P3-32 接线）：显式传 fingerprints，
                    // writeCache 就不再回落到单例 lastScan，并发重扫也不会错位。
                    val fps = fingerprints
                    withContext(Dispatchers.IO) {
                        runCatching { MediaLibrary.writeCache(context, songs, fps) }
                    }
                    if (songs.isEmpty() && !state.librarySettled) {
                        state.markLibrarySettled() // 扫描成功但确实没有曲目：确认无曲库终态
                    }
                } else if (!state.librarySettled) {
                    // **扫描失败 / 被中止 ≠ 确认无曲库**：旧实现在这里也调 markLibrarySettled()，
                    // 而该函数会 abandonPendingPlayback()——一次 MediaStore 瞬时错误/权限竞态
                    // 就把用户的恢复队列永久丢掉（之后重扫成功曲库会回来，播放现场却回不来了）。
                    // 中止（aborted）走同一个 else 是有意的：它同样**不是**「确认曲库为空」，
                    // 处理方式与失败一致——只放行启动门面（让 UI 不再卡在「正在整理曲库…」），
                    // **不清 pending**：pending 在后续 loadLibrary 成功时仍会被消费，
                    // 扫到空库时才由成功分支收终态。
                    state.settleLibraryKeepingPending()
                }
            } finally {
                // 无条件执行：设置页「扫描中…」的复位只认这一处
                onDone()
            }
        }
    }

    // 持久化：绑定存盘桥 + 启动恢复现场（restore 与曲库装载谁先到都幂等收敛）
    LaunchedEffect(Unit) {
        state.bindStore(store)
        // C4：播放现场的服务端副本（进程被杀后 onPlaybackResumption 靠它恢复）。
        // 切 IO 线程写：scheduleSave 由 tick 每 5s 调用，同步写会卡 UI；
        // 用单线程串行执行器保证「后写的覆盖先写的」，不会出现乱序写
        state.queueStateWriter = { specs, index, positionSec, settings ->
            // runCatching：executor 可能在 dispose 后已被 shutdown（queueStateWriter 的解绑
            // 与 shutdown 之间仍有一个极窄窗口），此处兜底避免抛到 UI 线程
            runCatching {
                queueStateExecutor.execute {
                    QueueStateStore.write(
                        context,
                        specs,
                        index,
                        positionSec,
                        // 播放模式 + 音效（P2 修复）：服务端续播时没有 AppState，
                        // 必须能从这份现场里重建，否则随机/循环/变速/EQ 全回默认值
                        shuffleOn = settings.shuffleOn,
                        repeatMode = settings.repeatMode,
                        playbackSpeed = settings.playbackSpeed,
                        eqPreset = settings.eqPreset,
                        audioFx = settings.audioFx,
                    )
                }
            }
        }
        // All-Files 引导是否已提示过（跨进程）：决定启动时会不会再自动跳系统页
        allFilesPrompted = withContext(Dispatchers.IO) {
            runCatching { store.allFilesPrompted() }.getOrDefault(false)
        }
        allFilesPromptRead = true
        // 音频权限终态记忆：冷启动时若已拒绝过，曲库页/设置页直接给出应用内再引导入口
        audioDenied = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_MEDIA_AUDIO,
        ) != PackageManager.PERMISSION_GRANTED
        // P1-②：三态读取，区分「真首装」与「快照损坏」。
        //
        // 旧写法 `store.read()` 只有 null/非 null 两态，而 null 同时表示「键不存在（首装）」
        // 和「解码失败（损坏）」。损坏时走 markHydrated() 放行存盘 → 服务端 queue_state.json
        // 恢复出的播放字段（queue/queueIndex/progressSec）被填进默认状态，tick 存盘把
        // **全默认设置**（favorites=[]、eqPreset=Off、songSort=Title…）覆盖写盘，用户改动
        // 不可恢复。实测就是这么丢的（报告 §1 P1-②）。
        //
        // 现在：损坏时**不**放行存盘（hydrated 保持 false，scheduleSave 全部空转），
        // 原坏串已由 readResult() 留档到 files/corrupt_snapshot/，磁盘上的快照保持原样；
        // 同时把「快照已损坏」这一事实暴露给 UI（corruptSnapshot 标志），让用户知道
        // 设置回落到默认是**因为读取失败**，而不是自己改丢了。
        // 只有真正的「键不存在（首装）」才 markHydrated 放行首份快照。
        val readOutcome = runCatching { store.readResult() }
        when (val readResult = readOutcome.getOrNull()) {
            // 冷启动恢复走普通 restore（不是 restoreFromBackup），场景语义见 AppState 里
            // restoreFromBackupFile 的注释：同一台设备冷启动出现失效引用是日常（删过歌），
            // 不该弹横幅；只有**备份文件恢复**才需要无条件报告迁移结果。
            is SnapshotReadResult.Ok -> state.restore(readResult.snapshot)
            // 首装：无现场可保护，放行存盘写出第一份快照
            SnapshotReadResult.Absent -> state.markHydrated()
            // 读取/解析异常：不放行存盘（保住磁盘上的旧快照，留待后续人工/版本修复），
            // 也不 restore（无可用数据）——UI 显示默认值 + 损坏提示
            is SnapshotReadResult.Corrupt -> {
                corruptSnapshot = true
                android.util.Log.e(
                    "GlassApp",
                    "snapshot corrupt (len=${readResult.raw.length}); holding writes to preserve on-disk state",
                )
            }
            // readResult 自身抛异常（DataStore IO 错误）：同损坏处理，宁可只读也不覆盖
            null -> {
                corruptSnapshot = true
                android.util.Log.e("GlassApp", "snapshot read threw; holding writes", readOutcome.exceptionOrNull())
            }
        }
        // 曲库缓存即时真实化（应用私有文件、无需权限）：恢复场景 <1s 呈现，
        // 随后的全量重扫在后台对账（新增/删除歌曲、封面刷新）并重写缓存。
        // filterShort 取**已恢复的内存态**（state.scanFilterShort）而不是磁盘独立键：
        // 两者正常时同值，但快照损坏/防抖窗口内会分叉，读磁盘会让「设置页开关」与
        // 「实际显示的曲目」互相打脸（P2-④）。快照读取在本 effect 中已先完成，
        // 这里取到的就是用户当前看到的那个开关值，两个界面必然一致。
        val cached = withContext(Dispatchers.IO) {
            runCatching {
                MediaLibrary.loadCache(context, filterShort = state.scanFilterShort)
            }.getOrNull()
        }
        // **必须门控 realLibraryLoaded**：本 effect 与「扫描 effect」是并发的两条链。
        // 增量扫描（热缓存，几十 ms）可能先于 loadCache（全量读缓存 + 每首 readLrc，数百次小文件
        // IO）完成；扫描先到会把 library 换成新结果，随后陈旧的缓存再无条件 loadLibrary 进来，
        // 走 loadLibrary 的重扫分支整引用换回旧列表 → 新歌消失 / 已删歌复活，持续整个会话。
        if (cached != null && !state.realLibraryLoaded) state.loadLibrary(cached)
    }
    // SettingsStore 持有自建 IO scope + 常驻 collector：Activity 重建（密度/字号/语言变更等
    // manifest 未吞的配置变更）会再 remember 一个新实例，旧实例的 scope 无人取消 → 泄漏。
    // 显式在组合销毁时停掉，flush 一次保住最近快照（防抖窗口内被杀会丢最后一次修改）。
    DisposableEffect(store) {
        onDispose {
            runCatching { store.flushBlocking() }
            store.cancel()
        }
    }
    // 设置变更 → 存盘（播放进度的存盘由 tick 每 5s 节流 + 各行为触发）
    LaunchedEffect(Unit) {
        snapshotFlow { state.settingsKey() }
            .drop(1)
            .collect { state.scheduleSave() }
    }
    // 导航态 → rememberSaveable（P2-26）。只在导航四项 + **搜索词**真的变化时重跑：
    // 阅读这些 state 才会建立快照订阅，其余状态（进度/播放态每 100ms 变）不会触发。
    // 写回自身这一份是纯值拷贝，不反写 AppState，因此不存在回环。
    //
    // **searchQuery 必须在 key 里**（本轮修复）：navigationState() 会把它作为第 6 项写出，
    // 但 key 漏掉它时，用户在搜索页打字这四项全不变 → effect 不重跑 → savedNav 里永远是
    // 「刚进搜索页那一刻」的空串。重建后 screen=Search 回来了、词还是空的，正是
    // navigationState() 的 KDoc 点名「症状没修掉一半」的那个状态。
    LaunchedEffect(
        state.screen, state.detail, state.detailReturn, state.playerOrigin, state.searchQuery,
        // 详情栈（本轮新增）必须进 key：栈变化时 detail 可能不变（例如回到同一目标），
        // 但导航态确实变了，不重跑就会存下旧的栈长度。
        state.detailStack,
    ) {
        val nav = state.navigationState()
        if (savedNav.value != nav) savedNav.value = nav
    }
    // 退后台立即落盘：防抖 500ms 窗口内进程被杀会丢最近一次修改；
    // 回前台刷新所有文件访问态——用户在系统页授权后回来时自动重扫曲库拾取歌词
    val activity = context as? ComponentActivity
    DisposableEffect(activity) {
        val lifecycleObserver = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                scope.launch { store.flush() }
            }
            if (event == Lifecycle.Event.ON_RESUME) {
                val grantedNow = Environment.isExternalStorageManager()
                val grantedBefore = allFilesGranted
                allFilesGranted = grantedNow
                // **不要绑 jumpedAllFiles**：那个标记只在「应用主动拉起系统页」时置位，
                // 用户自行去系统设置开「所有文件访问」再返回时它是 false，于是不重扫、
                // .lrc 不被拾取。grantedNow && !grantedBefore 已经足够表达「刚刚获得授权」。
                if (grantedNow && !grantedBefore) {
                    jumpedAllFiles = false
                    loadRealLibrary() // 授权回来：重扫拾取各目录 .lrc
                }
                // 音频权限同款对比：系统设置里手动授权（不经运行时弹窗）返回时也能触发装载
                val audioNow = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.READ_MEDIA_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                val audioBefore = audioGranted
                audioGranted = audioNow
                audioDenied = !audioNow
                if (audioNow && !audioBefore && !state.realLibraryLoaded) {
                    loadRealLibrary() // 真曲库未装载才扫：记住上次授权态，普通回前台不重扫
                }
                // 注：悬浮窗权限的回读放在**重放 LaunchedEffect** 里（见 desktopLyricsController
                // 那段），不在这里 —— 本观察者声明在桌面歌词状态之前，引用不到它们。
                // 重放路径已覆盖「权限被收回」的两个入口：App 重启（重放触发）与
                // 用户从系统设置返回后 controller 重建。普通回前台不重建 controller，
                // 那种情况下用户是主动去改权限的，回来再拨一次开关即可看到权限引导。
            }
        }
        activity?.lifecycle?.addObserver(lifecycleObserver)
        onDispose { activity?.lifecycle?.removeObserver(lifecycleObserver) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        when (result[Manifest.permission.READ_MEDIA_AUDIO]) {
            true -> {
                audioGranted = true // 同步记忆授权态：随后的 ON_RESUME 对比不再重复触发扫描
                audioDenied = false
                loadRealLibrary()
                maybeRequestAllFiles() // 音频权限落定后再引导所有文件访问
            }
            false -> {
                audioDenied = true // UI 据此给出应用内「去授权」入口（不再只能靠用户自己去系统设置）
                audioDenialShown = true // 已弹过一次：再点「去授权」要改走系统设置页
                // 曲库不可用只是**当前**状态，不是终态：保留待恢复现场（用户随时可能去授权，
                // 授权回来后 loadRealLibrary 仍能把播放现场接上）。旧实现这里用 markLibrarySettled
                // 会连带 abandonPendingPlayback，把一次拒绝升级成「现场永久丢失」。
                state.settleLibraryKeepingPending()
            }
            null -> Unit // 本次只补申请了通知权限
        }
    }

    /**
     * 申请音频权限：能弹运行时弹窗就弹，弹不出来就跳应用详情页。
     *
     * 为什么需要这条分支：READ_MEDIA_AUDIO 被拒一次之后（尤其用户勾了「不再询问」），
     * `permissionLauncher.launch(...)` 会**立刻以 denied 返回、系统连弹窗都不显示** ——
     * 用户点了「去授权」却什么都没发生，比不给入口更糟。
     * 判据（两条缺一不可）：
     * - `shouldShowRequestPermissionRationale == true` → 系统还愿意再弹；
     * - 本次进程没问过（audioDenialShown == false）→ 首装首问，弹窗必然会出现。
     * 两者都为否 = 「不再询问」态 → 只能引导用户去系统设置页。
     */
    fun requestAudioPermission() {
        val granted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_MEDIA_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            loadRealLibrary() // 已授权：直接重扫（用户可能刚从系统设置回来）
            return
        }
        val canAskAgain = (context as? Activity)?.let { act ->
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
                act, Manifest.permission.READ_MEDIA_AUDIO,
            )
        } ?: true
        if (canAskAgain || !audioDenialShown) {
            audioDenialShown = true
            permissionLauncher.launch(arrayOf(Manifest.permission.READ_MEDIA_AUDIO))
        } else {
            openAppDetailsPage()
        }
    }

    LaunchedEffect(Unit) {
        fun granted(permission: String) = ContextCompat.checkSelfPermission(
            context, permission,
        ) == PackageManager.PERMISSION_GRANTED
        val audioGranted = granted(Manifest.permission.READ_MEDIA_AUDIO)
        audioDenied = !audioGranted
        val toRequest = buildList {
            if (!audioGranted) add(Manifest.permission.READ_MEDIA_AUDIO)
            if (!granted(Manifest.permission.POST_NOTIFICATIONS)) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (audioGranted) {
            loadRealLibrary()
            // 等「已提示过」标记从磁盘读完再决定是否跳（否则会按初值跳过、或按默认值误跳）
            snapshotFlow { allFilesPromptRead }.first { it }
            maybeRequestAllFiles() // 已提示过则不再打扰：之后只从设置页手动进入
        }
        if (toRequest.isNotEmpty()) permissionLauncher.launch(toRequest.toTypedArray())
    }

    // 结果提示（成功/失败/未命中汇总）：全屏级顶部横幅的唯一数据源。
    // 声明点必须早于所有写入者（桌面歌词 / 文件 IO / 分享 / 恢复报告），
    // Kotlin 局部变量不支持前向引用——原先声明在文件 IO 段（约 650 行）时，
    // 桌面歌词段（约 570 行）赋值会报 Unresolved。
    //
    // 用 [IoBannerState] 委托而不是裸 mutableStateOf：它额外带一个**展示序号**，
    // 让「同文案重复触发」也能重新计时（见该类 KDoc）。17 个写入点的语义一字未改。
    val ioBanner = remember { IoBannerState() }
    var ioMessage by ioBanner

    // 桌面歌词（P0-8）开关状态与接线。
    // 为什么不放进 AppState：AppStateSnapshot（SettingsStore 快照 v1→v10 迁移链）已封板，
    // 为一个布尔键升版+三路迁移的风险远超功能本身，改用 lyrics 包内独立 DataStore
    // （DesktopLyricsStore，注释里有完整取舍）。UI 持有状态，服务只做显示与进度驱动。
    var desktopLyricsOn by remember { mutableStateOf(false) }

    // ── 桌面歌词外观档位（本轮新增）──
    //
    // 三个值都从独立 DataStore 读（与开关同库，见 DesktopLyricsStore 的取舍说明），
    // 初值用 UI 侧默认档，读到真值后覆盖。
    var desktopLyricsFontStep by remember { mutableIntStateOf(DesktopLyricsStyle.DEFAULT_FONT_STEP) }
    var desktopLyricsOpacityStep by remember { mutableIntStateOf(DesktopLyricsStyle.DEFAULT_OPACITY_STEP) }
    // 锁定位置（C-2）：默认不锁——首次使用应该能拖动，锁是用户主动加的保护
    var desktopLyricsLocked by remember { mutableStateOf(false) }

    // 服务连接成功后的 MediaController 引用：开关命令的发送通道。
    // 为什么不走 PlayerEngine：那是 AppState 的封板接口，为显示层开关加方法不值得；
    // 直接握 controller.sendCustomCommand（一次性命令，无监听器，随 Activity 销毁释放，
    // 不与小部件的「短命 controller」模式冲突——App 主 controller 本就常驻）。
    var desktopLyricsController by remember { mutableStateOf<MediaController?>(null) }

    /**
     * 桌面歌词开关命令下发（见 [desktopLyricsController] 的通道说明）。controller 未连上时静默丢弃。
     *
     * 本轮起**一并携带外观参数**：服务端在那条命令上先 applyStyle 再 show（顺序见
     * MusicPlaybackService 的 CMD_SET_DESKTOP_LYRICS 分支）。这样服务重连后的首次
     * 重放就已经带上用户设定的字号/透明度，不需要额外一条命令。
     */
    fun sendDesktopLyricsCommand(controller: MediaController?, on: Boolean) {
        if (controller == null) return
        val args = Bundle().apply {
            putBoolean(MusicPlaybackService.KEY_DESKTOP_LYRICS_ON, on)
            putInt(MusicPlaybackService.KEY_DESKTOP_LYRICS_FONT, desktopLyricsFontStep)
            putInt(MusicPlaybackService.KEY_DESKTOP_LYRICS_OPACITY, desktopLyricsOpacityStep)
            putBoolean(MusicPlaybackService.KEY_DESKTOP_LYRICS_LOCKED, desktopLyricsLocked)
        }
        runCatching {
            controller.sendCustomCommand(
                SessionCommand(MusicPlaybackService.CMD_SET_DESKTOP_LYRICS, Bundle.EMPTY),
                args,
            )
        }.onFailure { Log.w("GlassApp", "send desktop lyrics command failed", it) }
    }

    /**
     * 只下发外观（字号/透明度/锁定），不动开关。
     *
     * 用户正在看悬浮窗时改这些值 → 必须**立刻**生效，所以单独一条命令，
     * 不等下一次 show（理由见 MusicPlaybackService 的 CMD_SET_DESKTOP_LYRICS_STYLE 注释）。
     */
    fun sendDesktopLyricsStyle(controller: MediaController?) {
        val c = controller ?: return
        val args = Bundle().apply {
            putInt(MusicPlaybackService.KEY_DESKTOP_LYRICS_FONT, desktopLyricsFontStep)
            putInt(MusicPlaybackService.KEY_DESKTOP_LYRICS_OPACITY, desktopLyricsOpacityStep)
            putBoolean(MusicPlaybackService.KEY_DESKTOP_LYRICS_LOCKED, desktopLyricsLocked)
        }
        runCatching {
            c.sendCustomCommand(
                SessionCommand(MusicPlaybackService.CMD_SET_DESKTOP_LYRICS_STYLE, Bundle.EMPTY),
                args,
            )
        }.onFailure { Log.w("GlassApp", "send desktop lyrics style failed", it) }
    }

    // 启动：读回持久化的开关值 + 外观档位（只改本地状态，不发命令——此刻服务多半还没连上，
    // 真正的重放在下面「controller 变为非空」的 effect 里做）
    LaunchedEffect(Unit) {
        desktopLyricsOn = DesktopLyricsStore.read(context)
        // 外观三项一次读完：三者同文件，分三次 read 会触发三轮 DataStore 读盘
        val style = DesktopLyricsStore.readStyle(context)
        desktopLyricsFontStep = style.fontStep
        desktopLyricsOpacityStep = style.opacityStep
        desktopLyricsLocked = DesktopLyricsStore.readLocked(context)
    }
    // 服务连上（controller 就绪）后按最新状态重放一次：覆盖「进程被杀 → 系统续播拉起
    // 服务 → 用户再打开 App」的场景。服务端不持久化开关（悬浮窗是显示瞬态，自动弹窗
    // 反而打扰），所以每次 App 启动都要重放
    //
    // ⚠️ 重放前必须**回读权限**（P2 修复，2026-11-27 模拟器实测复现）：
    // 旧实现无条件把 `desktopLyricsOn`（磁盘上的持久化偏好）重放下去。用户在系统设置里
    // 撤销「显示在其他应用上层」后，服务端 `DesktopLyricsController.show()` 会返回 false
    // （`Settings.canDrawOverlays` 为假），但那个返回值被忽略、命令仍回 RESULT_SUCCESS；
    // 而 UI 侧只在**用户拨开关**时校验权限（见 onDesktopLyricsChange），重放路径不校验。
    // 结果：设置页仍显示「播放中显示悬浮歌词，可拖动」，实际没有任何悬浮窗，也没有提示。
    // 实测：appops 置 deny 后重启 App，副标题仍显示已开启，dumpsys 确认无 overlay 窗口。
    //
    // 修法：把「偏好」与「当前能不能真的显示」区分开 —— 权限已失效时不再重放，
    // 并把开关回滚为关闭 + 落盘，让 UI 与事实一致；同时给一条横幅说明原因。
    // 只在**重放**这条路径回滚：用户主动拨开关时走 onDesktopLyricsChange 的权限引导，
    // 那里的体验是「跳授权页」，不该被这里的静默回滚抢走。
    LaunchedEffect(desktopLyricsController) {
        val controller = desktopLyricsController ?: return@LaunchedEffect
        if (desktopLyricsOn && !Settings.canDrawOverlays(context)) {
            desktopLyricsOn = false
            scope.launch { DesktopLyricsStore.write(context, false) }
            ioMessage = "桌面歌词已关闭：悬浮窗权限被系统收回，请在系统设置中重新允许「显示在其他应用上层」"
            sendDesktopLyricsCommand(controller, false)
            return@LaunchedEffect
        }
        sendDesktopLyricsCommand(controller, desktopLyricsOn)
    }

    /**
     * 本轮：桌面歌词外观变更的统一入口（字号 / 不透明度 / 锁定）。
     *
     * ## 三件事必须同时做，少一件都会让用户看到不一致
     * 1. 改 Compose 状态 → 面板上的档位文字立刻更新；
     * 2. 下发服务 → 悬浮窗（如果正在显示）立刻变样；
     * 3. 落盘 → 下次启动仍是这个值。
     *
     * 顺序上「改状态 → 下发 → 落盘」：状态是同步的（UI 立刻正确），
     * 下发与落盘都是异步/可能失败，放在后面且失败只记日志——它们是显示层偏好，
     * 坏了不该打扰用户（与 DesktopLyricsStore.write 的既有取舍一致）。
     *
     * 服务端未连上时下发会被静默丢弃（sendDesktopLyricsStyle 内部 return），
     * 但状态与磁盘已更新，服务连上后的重放会补上。
     */
    fun onDesktopLyricsStyleChange(
        fontStep: Int = desktopLyricsFontStep,
        opacityStep: Int = desktopLyricsOpacityStep,
        locked: Boolean = desktopLyricsLocked,
    ) {
        desktopLyricsFontStep = fontStep.coerceIn(0, DesktopLyricsStyle.FontSteps.lastIndex)
        desktopLyricsOpacityStep = opacityStep.coerceIn(0, DesktopLyricsStyle.OpacitySteps.lastIndex)
        desktopLyricsLocked = locked
        sendDesktopLyricsStyle(desktopLyricsController)
        scope.launch {
            DesktopLyricsStore.writeFontStep(context, desktopLyricsFontStep)
            DesktopLyricsStore.writeOpacityStep(context, desktopLyricsOpacityStep)
            DesktopLyricsStore.writeLocked(context, desktopLyricsLocked)
        }
    }

    /**
     * 设置页「桌面歌词」开关回调（含权限引导）。
     *
     * 未授权悬浮窗权限时**不真正开开关**、跳系统授权页并给出横幅提示；
     * 用户授权后回到 App 再拨一次开关即可（授权页跳转不 kill 本进程，状态都在）。
     * 关闭方向无权限门槛，直接生效。
     */
    fun onDesktopLyricsChange(enable: Boolean) {
        if (!enable) {
            desktopLyricsOn = false
            sendDesktopLyricsCommand(desktopLyricsController, false)
            scope.launch { DesktopLyricsStore.write(context, false) }
            return
        }
        // 权限判定 + 授权页跳转都在这里（feature:settings 只拿哑回调，framework 细节不外泄）
        if (!Settings.canDrawOverlays(context)) {
            val opened = DesktopLyricsStore.openPermissionPage(context)
            ioMessage = if (opened) {
                "请在系统设置中允许「显示在其他应用上层」，返回后再开启桌面歌词"
            } else {
                "未能打开系统设置，请手动前往「设置 → 应用 → 音乐 → 显示在其他应用上层」"
            }
            return
        }
        desktopLyricsOn = true
        sendDesktopLyricsCommand(desktopLyricsController, true)
        scope.launch {
            val ok = DesktopLyricsStore.write(context, true)
            // 服务此刻可能还没连上（controller=null，命令被丢弃）：状态已落盘，
            // 服务连上后重放会补发。这里不做 UI 回滚——回滚会让「刚才明明开了」的
            // 用户看到开关自己弹回去，反而困惑。
            if (!ok) Log.w("GlassApp", "desktop lyrics switch persist failed")
        }
    }

    // 连接播放服务：MediaController 就绪后注入 AppState（通知/锁屏/后台由 service 承担）
    DisposableEffect(Unit) {
        val future = MediaController.Builder(
            context,
            SessionToken(context, ComponentName(context, MusicPlaybackService::class.java)),
        ).buildAsync()
        future.addListener(
            {
                val controller = runCatching { future.get() }.getOrNull()
                if (controller != null) {
                    state.attachPlayer(MediaControllerEngine(controller, context.applicationContext))
                    // 桌面歌词（P0-8）：握住 controller 作为开关命令通道（随 Activity 销毁置空）
                    desktopLyricsController = controller
                } else {
                    state.reportEngineFailure("播放服务连接失败，无法播放本地音频")
                }
            },
            ContextCompat.getMainExecutor(context),
        )
        onDispose {
            // 非阻塞释放：内部等 future 就绪后再 release（future.get() 会卡主线程）
            desktopLyricsController = null
            runCatching { MediaController.releaseFuture(future) }
        }
    }

    // 播放进度心跳：真引擎读播放位置，演示模式定时推进（tick 内部处理歌尾）
    LaunchedEffect(Unit) {
        while (true) {
            delay(100)
            state.tick()
        }
    }
    // 动效强度 → 全局过渡时长乘数
    LaunchedEffect(state.motionLevel) {
        GlassMotion.scale = state.motionLevel.factor
    }
    // 深浅色 → 系统栏图标外观（浅色模式用深色图标）；首帧后重设一次，
    // 部分 ROM（ColorOS）在窗口装饰初始化时会吃掉启动期的 isAppearanceLight 设置
    val view = LocalView.current
    LaunchedEffect(state.themeMode) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        val light = state.themeMode == ThemeMode.Light
        fun apply() {
            controller.isAppearanceLightStatusBars = light
            controller.isAppearanceLightNavigationBars = light
        }
        apply()
        withFrameNanos { }
        apply()
        view.post { apply() }
    }
    // 应用内更新：启动 5s 后静默检查（失败无声，有新版点亮设置行）
    val updateManager = remember { UpdateManager(context, scope) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(5_000)
        updateManager.checkSilently()
    }
    // 回前台续装：用户被跳去系统页授权「安装未知应用」，回来时自动接着装。
    // 不接这条的话，授权页对用户就是一次「点了更新 → 跳到一堆看不懂的开关 → 回来还是
    // 原来那行」的死循环（UpdateManager.resumeInstallIfWaiting 的 KDoc 有完整推导）。
    //
    // **必须用生命周期而不是 snapshotFlow**：用户按返回键回来时 awaitingInstallPermission
    // 仍是 true（值没变），snapshotFlow 不会重发——那样只在「刚被置位」那一刻触发一次，
    // 而那一刻正好是 App 正在离开前台的瞬间。ON_RESUME 才是「用户从系统页回来了」这个
    // 事件本身。判据仍在 manager 内部（只在等待授权时动作），普通切后台不会拉起安装器。
    DisposableEffect(activity, updateManager) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) updateManager.resumeInstallIfWaiting()
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }

    // ── D2/D3 文件 IO：SAF 选择器（导出 M3U / 导入 M3U / 导出备份 / 恢复备份）──
    // 结果通过一次性回调交给发起方（设置页行 / 歌单详情菜单），避免把 SAF 逻辑散到各屏
    var pendingM3uExportPlaylist by remember { mutableStateOf<com.local.music.core.ui.components.DemoPlaylist?>(null) }
    // ioMessage 已上移到「桌面歌词」段之前：它是全屏级的横幅状态，被桌面歌词、文件 IO、
    // 分享、恢复报告等多处写入，声明点必须早于所有写入点（Kotlin 局部变量不支持前向引用）。

    val m3uExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/x-mpegurl"),
    ) { uri ->
        val playlist = pendingM3uExportPlaylist
        pendingM3uExportPlaylist = null
        if (uri == null || playlist == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { M3uPlaylistIO.export(context, uri, playlist) }
            }
            ioMessage = result.fold(
                onSuccess = { "已导出「${playlist.title}」${it.written} 首" },
                onFailure = { "导出失败：${it.message ?: "无法写入"}" },
            )
        }
    }
    /**
     * 导出 M3U 的统一入口（歌单详情 / 歌单墙长按 / 曲库歌单 tab 长按三个调用点共用）。
     *
     * 为什么不各自内联：三处需要完全相同的四步（构造 DemoPlaylist → sanitize 文件名 →
     * 拉起 SAF → 结果回执）。此前只有详情页接了线，另外两个入口的「导出 M3U」整项不渲染
     * ——同一个歌单换个入口就没有这个能力，是本仓一贯判为缺陷的那类不一致。
     * 抽成一处后，接线本身只剩「传不传这个 lambda」，不可能再漏。
     */
    val exportPlaylistM3u: (
        playlistId: String,
        title: String,
        tracks: List<com.local.music.core.ui.components.DemoSong>,
    ) -> Unit =
        { playlistId, title, tracks ->
            pendingM3uExportPlaylist = com.local.music.core.ui.components.DemoPlaylist(
                // id 用调用方给的（歌单墙/曲库传的是被长按的那张卡，详情页传 state.detail.id），
                // 统一成一个参数来源后不会出现「同一张歌单两个入口导出成不同 id」的漂移
                id = playlistId,
                title = title,
                meta = "${tracks.size} 首",
                art = tracks.firstOrNull()?.art
                    ?: com.local.music.core.ui.components.ArtStyle.Night,
                tracks = tracks,
            )
            // 文件名经 sanitize：歌单名不受限（用户可输入 / 等非法字符），
            // 原实现直接拼 "$title.m3u8" 交给 SAF，部分 ROM 会拒绝或截断
            m3uExportLauncher.launch(M3uPlaylistIO.suggestedFileName(title))
        }

    val m3uImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { M3uPlaylistIO.import(context, uri, state.library) }
            }
            ioMessage = result.fold(
                onSuccess = { r ->
                    if (r.matchedIds.isEmpty()) {
                        "未匹配到任何曲目（共 ${r.unmatched.size} 行未命中）"
                    } else {
                        // 新建 user- 歌单承载，复用现有 addToPlaylist 单点提交
                        val name = r.title?.takeIf { it.isNotBlank() }
                            ?: M3uPlaylistIO.displayNameOf(context, uri)
                            ?: M3uPlaylistIO.fallbackNameOf(uri)
                        val pl = state.createPlaylist(name)
                        r.matchedIds.forEach { state.addToPlaylist(pl.id, it) }
                        buildString {
                            append("已导入「${pl.title}」${r.matchedIds.size} 首")
                            if (r.unmatched.isNotEmpty()) append("，${r.unmatched.size} 首未匹配")
                        }
                    }
                },
                onFailure = { "导入失败：${it.message ?: "无法读取"}" },
            )
        }
    }
    // ── 照片背景选择器（v11）──
    // 用 OpenDocument 而不是 GetContent：后者给的 uri 是**一次性临时授权**，
    // 重启后读不了；OpenDocument 才允许 takePersistableUriPermission。
    // 即便拿到持久授权，PhotoBackgroundStore 仍会把图复制到私有目录 —— 双保险，
    // 因为用户可以随时在系统设置里撤销这个应用的授权。
    val pickBackgroundPhotoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 持久授权失败不阻断流程（私有副本才是真正用的那份），只记一条日志便于排查
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }.onFailure { android.util.Log.w("GlassApp", "takePersistableUriPermission failed", it) }
        // 只存 uri；解码与落盘由下面的 LaunchedEffect 统一做（与启动路径同一份逻辑，
        // 不在这里另写一遍 decode —— 两条路径分叉是本仓反复踩过的坑）
        state.selectBackgroundPhoto(uri.toString())
        ioMessage = "正在载入背景照片…"
    }
    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // **快照必须在主线程取**（本轮修复）：state.snapshot() 会遍历 favorites /
            // playCounts / userPlaylists / addedTracks 等 Compose SnapshotState 集合，
            // 而它们由主线程的 tick（100ms）/ 播放回调持续写入。在 Dispatchers.IO 上
            // 无 snapshot 上下文地读这些集合，轻则读到不一致的中间态（导出半截备份），
            // 重则抛 IllegalStateException 让「导出备份失败」。
            // 所以这里先在主线程把纯数据快照取出来，再把它传进 IO 块做 JSON 编码 + 落盘。
            val snapshot = state.snapshot()
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val json = SettingsStore.encodeForBackup(snapshot)
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入所选位置")
                }.isSuccess
            }
            ioMessage = if (ok) "备份已导出" else "备份导出失败"
        }
    }
    // ── 崩溃日志导出（04 报告 #3 的最后一环）──
    // CrashHandler 早就把未捕获异常写进了 filesDir/crash/，但此前**没有任何导出入口**：
    // 日志躺在用户手机里，开发者永远拿不到，等于「用户反馈闪退时你手上只有 0 条信息」
    // 这个问题根本没解决。这里复用备份导出的同一套 SAF CreateDocument 通道，
    // 把它做成「用户崩了 → 进设置 → 导出 → 发给你」的闭环。
    //
    // 为什么用 text/plain 而不是 application/json：内容是人类可读的崩溃栈合集，
    // 用 text/plain 能让用户在文件管理器里直接点开预览，不必先猜该用什么打开。
    val crashLogCount = remember { mutableStateOf(0) }
    // 每次进入设置页时重新数一遍：用户可能在别处崩过、也可能刚清空过
    LaunchedEffect(state.screen) {
        if (state.screen == GlassScreen.Settings) {
            crashLogCount.value = withContext(Dispatchers.IO) { CrashHandler.list(context).size }
        }
    }
    val crashExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    // bundle() 返回 null 表示「此刻没有日志」——可能是刚才被系统清理了。
                    // 这时不能写空文件骗用户说导出成功，必须如实提示
                    val text = CrashHandler.bundle(context) ?: error("没有可导出的崩溃日志")
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入所选位置")
                    CrashHandler.list(context).size
                }
            }
            ok.onSuccess { count ->
                ioMessage = "已导出 $count 份崩溃日志"
            }.onFailure {
                ioMessage = "崩溃日志导出失败：${it.message ?: "无法写入"}"
            }
        }
    }
    val backupImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: error("无法读取所选文件")
                    SettingsStore.decodeBackup(raw) ?: error("备份文件格式无法识别")
                }
            }
            snapshot.onSuccess {
                // 与启动恢复同一路径：设置/歌单/收藏立即生效，播放现场走 pending。
                // **必须走 restoreFromBackup 而不是 restore**：前者多打一个「本次是备份文件恢复」
                // 的标记，供 re-match 决定提示强度——冷启动读本地快照时出现失效引用是日常
                // （用户删过歌），不该弹横幅；而备份恢复出现失效项必须告诉用户。
                state.restoreFromBackup(it)
                // 运行时曲库已装载，loadLibrary 不会再调来消费 pending：就地应用恢复的播放现场
                // （否则界面不切到备份现场，scheduleSave 还会把 pending 原样回写）
                state.applyRestoredPlayback()
                state.scheduleSave()
                // 旧实现这里固定是「备份已恢复」——对「换了台手机、路径全变」的用户是句谎话：
                // 他的歌单可能是空的，而界面只说了「已恢复」。改为把 re-match 的统计
                // （复用/重匹配/未找到）原样呈现，见 SongRematch.RestoreReport 的 KDoc。
                ioMessage = restoreReportMessage(
                    state.restoreReport ?: RestoreReport(reused = 0, resolved = 0, missing = 0),
                )
                // 报告已上屏：消费掉，避免它在下一次无关的 I/O 提示里又冒出来
                state.consumeRestoreReport()
            }.onFailure {
                ioMessage = "恢复失败：${it.message ?: "文件无法解析"}"
            }
        }
    }

    // 返回键：模态面板优先关闭 → 详情回来源页 → 播放页逆向飞行收起 → **设置二级页退一层**
    // → 其余回曲库（曲库页面板开着时也要拦截：否则返回直接穿透 finish 掉 Activity）
    //
    // ## 设置二级页为什么必须在**这里**兜（P1 修复）
    //
    // 设置页的分组层级（首页 → 外观/播放/曲库/数据/关于 → 支持开发者）过去是
    // `feature:settings` 内部的 `rememberSaveable`，而本 BackHandler 在 :app 模块，
    // **看不到那个局部状态**。于是「设置 → 外观 → 系统返回」会一路落到 `else` 分支，
    // 把 screen 打回 Library：用户被弹出设置页，跳过了设置首页这一层。
    //
    // 本轮已把这一层导航态提升到 AppState（`settingsGroup` / `settingsReturnGroup`，
    // 见 `backInSettings()` 的 KDoc），于是这里可以问一句「设置页还有下级可以退吗」。
    // 顺序放在 Player 之后、else 之前是刻意的：设置页是 tab 页，不存在「盖在别的页之上」
    // 的关系，所以只要 screen == Settings 且还有下级页，返回键就属于下级页。
    BackHandler(enabled = state.screen != GlassScreen.Library || modalState.isOpen) {
        when {
            modalState.isOpen -> modalState.requestDismiss()
            state.screen == GlassScreen.Detail -> state.backFromDetail()
            // 播放页收起走 closePlayer（回 playerOrigin），而不是飞行算出的 entrySource：
            // 覆盖层模型下「来源页」由 AppState 单点持有，两者语义相同但前者永远正确
            state.screen == GlassScreen.Player -> flight.beginExit(state.currentSong) { state.closePlayer() }
            // 设置页：有二级/三级页就先退一层（返回 true 表示已消费），
            // 已在设置首页则落回 else 的「设置 → 曲库」既有链路
            state.screen == GlassScreen.Settings && state.backInSettings() -> Unit
            else -> state.screen = GlassScreen.Library
        }
    }

    // 面板不跨屏存活（旧结构面板随屏卸载的等价语义）：切屏即请求关闭。
    // 覆盖唯一无 scrim 拦截的入口——详情/搜索页 alpha=0 让位的悬浮 Chrome 仍可点击
    // （graphicsLayer 只隐不挡触摸），其飞行进入播放页时面板由此在幕后收场；
    // 面板自身动作触发的切屏（如集合面板「全部播放」）已先 requestDismiss，此处为 no-op
    LaunchedEffect(state.screen) {
        if (modalState.isOpen) modalState.requestDismiss()
    }

    // ── 系统集成动作（P0-5 A：分享歌曲 / 设为铃声 / 分享歌单）──
    //
    // 这里把 :app 侧的实现（ShareActions，依赖 Intent/FileProvider/RingtoneManager）
    // 经 CompositionLocal 下发到 :core:ui 的操作面板。面板在 core:ui 不能反向依赖 :app，
    // 所以走 SystemActions 这层函数式桥（见该文件 KDoc 里「为什么不用形参」的说明）。
    //
    // remember 的空 key：三个 lambda 只捕获 context（Application 级，跨重组稳定）与
    // 会随每次调用重新读 state 的闭包；不捕获任何会变的 Compose 状态，
    // 所以整棵树的 LocalSystemActions 引用在进程内恒定 —— 这也是用
    // staticCompositionLocalOf 的前提（该值永不变，读取不记订阅）。
    val systemActions = remember {
        SystemActions(
            shareSong = { song -> ioMessage = ShareActions.shareSong(context, song).message },
            setRingtone = { song -> ioMessage = ShareActions.setAsRingtone(context, song).message },
            sharePlaylist = { title, tracks ->
                ioMessage = ShareActions.sharePlaylist(context, title, tracks).message
            },
            // ── C-1（本轮）：桌面歌词提到播放选项面板 ──
            //
            // 六个 lambda 读/写的是本组合作用域里的 `desktopLyrics*` 状态。**注意这里
            // 与上面三个不同：它们捕获了会变的状态**，所以严格说 `remember {}` 的
            // 「零 key」前提不再成立——闭包会把**初次组合时**的 setter 引用固定下来。
            //
            // 为什么这样仍然正确：`onDesktopLyricsStyleChange` 与 `onDesktopLyricsChange`
            // 是**函数**，而 Compose 的局部函数在被闭包捕获时读到的是可变的 state
            // 访问器（`by remember { mutableStateOf }` 的委托对象），不是快照值。
            // 也就是说闭包里每次调用都读到**当下**的 desktopLyricsFontStep 等值。
            // 同理 `onDesktopLyricsStyleChange` 内部对它们的赋值也落到同一个委托对象上。
            // （若这里捕获的是局部 val 快照值就会失效——这正是本注释存在的理由。）
            desktopLyricsOn = { desktopLyricsOn },
            toggleDesktopLyrics = {
                // 关闭方向无权限门槛，直接走既有回调（内含权限引导与横幅提示）
                onDesktopLyricsChange(!desktopLyricsOn)
            },
            desktopLyricsFontStep = { desktopLyricsFontStep },
            setDesktopLyricsFontStep = { step -> onDesktopLyricsStyleChange(fontStep = step) },
            desktopLyricsOpacity = { desktopLyricsOpacityStep },
            setDesktopLyricsOpacity = { step -> onDesktopLyricsStyleChange(opacityStep = step) },
        )
    }

    CompositionLocalProvider(
        LocalModalState provides modalState,
        LocalPlayerFlight provides flight,
        LocalSystemActions provides systemActions,
    ) {
        GlassTheme(
            palette = state.palette,
            isDark = state.themeMode == ThemeMode.Dark,
            glassIntensity = state.glassLevel,
            // 视觉风格（快照 v12）：玻璃 = 半透明 + haze 真模糊；拟物 = 不透明贴面 + 斜面 + 投影。
            // 这是**材质语言**级的开关，不是玻璃强度那一维的另一档——后者只调玻璃的浓度，
            // 本参数决定「用的还是不是玻璃」。两者正交，故各自独立下发。
            visualStyle = state.visualStyle,
        ) {
            val appHazeState = rememberHazeState()
            // 播放页世界的 haze 源（2026-11-29 上提到根层，原在覆盖层内创建）：模态面板宿主
            // 在播放页打开时也要采样「播放页的世界」，见 ModalSheetHost 调用点的换源注释。
            // 宿主只在 !flight.isActive 时渲染，而渲染时覆盖层必在组合中——上提不改变任何时序。
            val playerHazeState = rememberHazeState()
            // 真曲库无封面占位走极光派生色；演示内容保留设计稿色（R8 #10/#11）
            val origin = if (state.realLibraryLoaded) LibraryOrigin.Live else LibraryOrigin.Demo
            CompositionLocalProvider(LocalHazeState provides appHazeState, LocalLibraryOrigin provides origin) {
                // 播放页是**盖在内容之上的覆盖层**，不是路由里的一屏。
                // 下层始终渲染「播放页的来源页」（playerOrigin），于是收起时无需页面切换动画。
                val playerOpen = state.screen == GlassScreen.Player
                val baseScreen = if (playerOpen) state.playerOrigin else state.screen
                // 下层随播放页升起而后退，营造纵深（0 = 正常，1 = 完全后退）
                //
                // **退出飞行期间提前回稳**（衔接修复①）：旧实现只看 playerOpen，而收起时
                // playerOpen 要等飞行跑到 t≤0.15 才翻 false —— 于是 500ms 飞行的最后
                // ~165ms（迷你条真身淡入窗口）里，真身仍被压在 0.962~0.989 的缩放里，
                // 替身却稳稳落在 unscaleMini 还原出的 1.0 几何上：双影错位最宽可达 ~14px，
                // 落地后底栏还要再花 ~245ms 才「长」到 1.0，观感就是落地那一下「顿一下再撑开」。
                // 把 phase != Exiting 并入条件：点收起即开始回稳，420ms 回稳与 500ms 飞行
                // 并行，进入 12% 落地窗口时缩放已到 ~0.998（错位 <1px），且「背景随收起前移」
                // 的纵深叙事也更连贯。
                // 中止路径安全：abort()/忙时中止都会把 phase 立刻置 Idle → 条件回退为
                // playerOpen（仍是 1f），不会出现「播放页还开着但背景已复原」的跳变。
                val recededForExit = flight.phase == PlayerFlight.Phase.Exiting
                val recede by animateFloatAsState(
                    targetValue = if (playerOpen && !recededForExit) 1f else 0f,
                    animationSpec = GlassMotion.tweenSheet(),
                    label = "playerRecede",
                )
                // 退出飞行的迷你条端点修正（见 PlayerFlight.backingScaleProvider）：播放页盖在
                // tab 页上时 Chrome 仍组合在 0.96 后退层里，其 trackFlight 注册的是**缩放后**
                // 的 root 坐标；飞行落点必须对齐接管瞬间（recede 已归零）的真身，据此在
                // beginExit 内把端点还原。Chrome 不在组合中（详情/搜索来源）时端点本就是
                // 未缩放的冻结值，返回 1 保持原样。
                flight.backingScaleProvider = {
                    if (state.playerOrigin in TAB_SCREENS) lerp(1f, RecedeScale, recede) else 1f
                }
                // 根尺寸变化失效：configChanges 吞掉旋转/分屏/自由窗口，组合不重建，只能在此感知。
                // remember 上次尺寸跳过首组合的初值回调，尺寸真变化才取消飞行并清空 rect
                // 注册表（防 keepOnDispose 冻结的迷你条旧几何把替身带向旧坐标）
                var lastRootSize by remember { mutableStateOf<IntSize?>(null) }
                Box(
                    Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            val last = lastRootSize
                            if (last != null && last != size) flight.onRootSizeChanged()
                            lastRootSize = size
                        }
                        // 飞行期指针闸门（P3-22 收窄）：只吞 **up**（Initial 隧道先行），down/move 全放行。
                        // 旧实现吞掉所有事件——等待期（最长 1.8s）全屏点不动也滑不动，体感像卡死。
                        // 为什么只吞 up 就能挡「点」：点击类手势（clickable/combinedClickable）必须
                        // 拿到未被消费的 up 才成立，up 在隧道层被吃掉后 tap 全部落空（按压涟漪闪
                        // 一下即复位，可接受；双击迷你条的第二击同样在此被拦）。
                        // 为什么**不能**连 down 一起吞：滑动检测（awaitFirstDown 默认要求未被消费的
                        // down）看到 consumed down 会跳过继续等，滑动手势永远起不来——那比挡不住
                        // 点击更糟。代价（设计取舍）：长按在超时瞬间即触发、不看 up，飞行期长按菜单
                        // 仍可能弹出；滑动手势最后一帧的 up 被吞会让该次 drag 以 cancel 收场（无
                        // 惯性 fling），仅发生在 0.5~2.3s 的飞行窗口内。
                        .then(
                            if (flight.isActive) Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach {
                                            if (it.changedToUp()) it.consume()
                                        }
                                    }
                                }
                            } else Modifier,
                        )
                        .trackFlight(FlightKeys.AppRoot, keepOnDispose = true),
                ) {
                    // 根层极光（视觉审计 D4 / 增-P2-B）：播放页完全盖住它之后停表。
                    //
                    // 改前：播放页覆盖层自带一份极光（见下方 playerOpen 分支），根层这份
                    // 被完全遮住却仍在逐帧重绘三条 infinite tween——纯浪费 GPU。
                    // 现在按 recede 门控：稳态全开/全关时单份极光在跑，420ms 过渡期两份
                    // 并存（softAlpha 交叉淡化需要下面那份真的在动，否则过渡看起来是静止的）。
                    //
                    // **recede 不能直接进组合期读**：它是 animateFloatAsState 的值，每帧变，
                    // 直接 `if (recede < 1f)` 会让整个 GlassApp（含曲库列表/Chrome/覆盖层）
                    // 在 420ms 内逐帧重组——这正是本文件压暗层注释里点名的错误写法。
                    // 用 derivedStateOf 把连续值折成**布尔**：只有「走满 1f」那一刻结果才变，
                    // 组合期只重组两次（开、关），过渡期零额外重组。
                    val rootAuroraVisible by remember { derivedStateOf { recede < 1f } }
                    // 照片模式：极光让位（两份背景同时画没有意义，且照片是不透明的）。
                    val photoActive = state.backgroundMode == BackgroundMode.Photo &&
                        state.photoBacking?.bitmap != null
                    // ── 极光源必须**常驻组合**：P0 修复（飞行一次后迷你条变不透明）──
                    //
                    // appHazeState 上有两个源：这份极光、和下面的内容区。双源的采样叠放
                    // 次序由 `HazeState._areas` 的插入序 + `sortBy(zIndex)` 决定。
                    //
                    // 旧写法把 `if (rootAuroraVisible)` 套在**整个 hazeSource Box 外面**：
                    // 播放页完全打开时 recede==1f → 整个源离开组合 → `onDetach` 把它的 area
                    // 从列表里摘掉；退出飞行时重新组合 → 新的 HazeSourceNode → `onAttach`
                    // 把 area **追加到列表末尾**。两个源都用默认 zIndex=0f，sortBy 是稳定
                    // 排序、挡不住这种反转，于是顺序从 [极光, 内容] 翻成 [内容, 极光]
                    // → 采样时极光（不透明全屏渐变）画在内容之上 → 内容被完全遮死
                    // → 模糊结果退化成一片纯色 → 迷你条读作**不透明板**，
                    // 且此后一直不恢复（只有重启进程才复原）。
                    //
                    // 修复：把门控**下沉到源内部**，只控制「画不画极光」，不再控制源本身
                    // 的组合。源始终在组合里，area 从头到尾是同一个对象、位置不变，
                    // 插入序永远 [极光, 内容] —— 顺序问题从根上消失。
                    //
                    // 为什么不改用 zIndex 给两个源定序：haze 对「位于某个源子树内部的
                    // effect」会用 `area.zIndex < ancestorSourceNode.zIndex` 过滤
                    // （HazeEffectNode.updateEffect）。改动 zIndex 会连带改变内容区内部
                    // 玻璃（曲库搜索胶囊等）的采样集合，属于不可控的行为变化；
                    // 而「常驻源 + 内部门控」只修 P0，不触碰任何既有采样语义。
                    //
                    // 性能不倒退：原优化要省的是「播放页完全盖住后仍在跑三条 infinite tween」，
                    // 而那是 AuroraBackground 自身的动画开销 —— 门控下沉后它照样不组合，
                    // 省下的正是那部分；多出来的只是一个空源的图层（全屏透明，绘制无成本）。
                    Box(Modifier.fillMaxSize().hazeSource(appHazeState)) {
                        if (rootAuroraVisible && !photoActive) {
                            // 拟物档（2026-11 真机修正）：**不画极光，改画机身**。
                            // 真机验证发现：切到拟物后所有面板都成了不透明实体，但背后仍是
                            // 会漂移的彩色极光，读作「塑料机身浮在极光里」——既不是实体设备
                            // 也不是玻璃。拟物的物理前提是「一块放在桌上的设备」，背景必须是
                            // 机身本身。机身背景同样在 hazeSource 内：玻璃档切回来时飞行替身
                            // 仍需一份可采样的底（且拟物档本身不消费，无额外代价）。
                            if (state.visualStyle == VisualStyle.Skeuomorph) {
                                SkeuomorphBackground()
                            } else {
                                AuroraBackground()
                            }
                        }
                    }

                    // 后退层：内容 + chrome 一起随播放页升起而后退（缩放由 recede 驱动）。
                    // hazeSource 的父层被缩放会让模糊采样产生约 4% 偏移，只在 420ms 过渡期存在
                    // 且作用于一个正被覆盖的模糊迷你条，视觉不可辨（方案「已知代价」③）。
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val s = lerp(1f, RecedeScale, recede)
                                scaleX = s
                                scaleY = s
                            },
                    ) {
                        // 内容区：三个主屏（曲库/歌单/设置）按 tab 顺序整屏左右平移，其余页淡入上移。
                        // 恒全高——Chrome 悬浮在根层后绘，显隐不再挤占布局（飞行两端/模态开合零 reflow）
                        //
                        // baseContentAlpha：飞行期让位给飞行替身。旧结构靠 AnimatedContent 换屏时的
                        // fadeOut 实现，覆盖层结构下不再换屏，必须显式补这条曲线（见 Flight 注释）。
                        Box(
                            Modifier
                                .fillMaxSize()
                                .hazeSource(appHazeState)
                                .graphicsLayer { alpha = flight.baseContentAlpha() },
                        ) {
                            // 照片背景（v11）：**必须在这个 hazeSource 子树内**，否则
                            // 玻璃只把它当普通底色 tint、拿不到模糊（见 PhotoBackground 的 KDoc）。
                            // 它画在内容之下、不参与 alpha 门控（baseContentAlpha 是给内容让位
                            // 飞行替身用的，背景一淡就会露出底下的极光层，闪过一帧深色）。
                            if (photoActive) {
                                Box(Modifier.graphicsLayer { alpha = 1f }) {
                                    PhotoBackground(
                                        bitmap = state.photoBacking!!.bitmap!!,
                                        tint = state.photoBacking?.tint,
                                    )
                                }
                            }
                            if (!state.librarySettled) {
                                // 启动收敛中（曲库缓存/首扫未到）：不渲染任何演示内容。
                                // 视觉审计 B1/E2：这是「首帧用户看到的唯一文字」，用 Caption 档
                                // 而不是 12sp 裸值——它是状态说明，不该比正式内容更轻也不该更重
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(
                                        "正在整理曲库…",
                                        color = LocalGlassColors.current.textSecondary,
                                        style = GlassText.Caption,
                                    )
                                }
                            } else AnimatedContent(
                            // 播放页是覆盖层（见下方 playerOpen），不进这层 AnimatedContent。
                            // 下层始终渲染「播放页的来源页」：收起播放页时下层已经是正确的那一页，
                            // 无需任何页面切换动画 —— 播放页离场，来源页原地显现。
                            targetState = baseScreen,
                            transitionSpec = {
                                when {
                                    // 共享元素飞行·进入：播放页元素自理（EnterTransition.None），旧 tab 页淡出
                                    flight.isActive && targetState == GlassScreen.Player -> {
                                        EnterTransition.None togetherWith fadeOut(GlassMotion.tweenFlight())
                                    }
                                    // 共享元素飞行·退出中段翻页：库页淡入接管，播放页元素已全透明离场
                                    flight.isActive && initialState == GlassScreen.Player -> {
                                        fadeIn(
                                            tween(((GlassMotion.Flight * GlassMotion.scale * 0.6f)).toInt().coerceAtLeast(1),
                                                easing = GlassMotion.Curve),
                                        ) togetherWith ExitTransition.None
                                    }
                                    else -> {
                                val order = mapOf(
                                    GlassScreen.Library to 0,
                                    GlassScreen.Playlist to 1,
                                    GlassScreen.Settings to 2,
                                )
                                val from = order[initialState]
                                val to = order[targetState]
                                if (from != null && to != null) {
                                    val forward = to > from
                                    // 纯不透明 push（去掉 fadeIn/fadeOut）：旧 slide+fade 双向叠加
                                    // 让中段两屏各 ~50% alpha 且水平错开半屏 → 中心区域双列表
                                    // double-exposure（录屏 tab 切换叠影）。不透明滑动无叠影。
                                    (
                                        slideInHorizontally(GlassMotion.tweenPage()) { full ->
                                            if (forward) full else -full
                                        }
                                        ).togetherWith(
                                        slideOutHorizontally(GlassMotion.tweenPage()) { full ->
                                            if (forward) -full else full
                                        },
                                    )
                                } else {
                                    (fadeIn(GlassMotion.tweenPage()) +
                                        slideInVertically(GlassMotion.tweenPage()) { it / 20 })
                                        .togetherWith(fadeOut(GlassMotion.tweenPage()))
                                }
                                    }
                                }
                            },
                            label = "screen",
                            ) { target ->
                                when (target) {
                                    // 播放页由根层覆盖层渲染（见下方 AnimatedVisibility），
                                    // 不进内容层：它盖在内容之上，而不是与之平级的一屏。
                                    // baseScreen 永不等于 Player，此分支仅为穷尽性而存在。
                                    GlassScreen.Player -> Unit
                                    // 音频权限被拒时曲库页给出空态 + 应用内「去授权」入口
                                    // （否则拒绝后只剩一片空白，用户不知道该怎么救）
                                    GlassScreen.Library -> LibraryScreen(
                                        state,
                                        audioDenied = audioDenied,
                                        onRequestAudioPermission = ::requestAudioPermission,
                                        // 歌单 tab 长按卡片 → 集合面板；与歌单墙/详情页同源接线
                                        onExportM3u = exportPlaylistM3u,
                                    )
                                    GlassScreen.Playlist -> PlaylistScreen(
                                        state,
                                        // 歌单墙长按卡片 → 集合面板；同上
                                        onExportM3u = exportPlaylistM3u,
                                    )
                                    GlassScreen.Detail -> PlaylistDetailScreen(
                                        state,
                                        // D2：导出 M3U（选位置 → 写文件）
                                        onExportM3u = exportPlaylistM3u,
                                    )
                                    GlassScreen.Search -> SearchScreen(state)
                                    GlassScreen.Settings -> SettingsScreen(
                                        state,
                                        onRescan = { onDone -> loadRealLibrary(onDone) },
                                        // getter 形态：更新面板经 modal.show 挂根层宿主后，
                                        // 只有活读 snapshot 态才能在宿主作用域持续收到下载进度
                                        update = { updateManager.state },
                                        currentVersionName = remember {
                                            try {
                                                context.packageManager
                                                    .getPackageInfo(context.packageName, 0).versionName ?: ""
                                            } catch (e: Exception) {
                                                // 仅影响设置页「当前版本」文案（显示空串）；记一条日志便于排查
                                                android.util.Log.e("GlassApp", "read versionName failed", e)
                                                ""
                                            }
                                        },
                                        onCheckUpdate = updateManager::check,
                                        onStartUpdate = updateManager::startUpdate,
                                        onInstallUpdate = updateManager::install,
                                        /**
                                         * 更新验签失败时的唯一出路（P2 修复）。
                                         *
                                         * 验签失败意味着「下载到的 APK 与本机已装应用的签名不一致」，
                                         * 重试必然拿到同一份坏字节 → 再失败，所以不能给「重试」。
                                         * 正确的出口是让用户去发布页手动下载安装（需先卸载旧版）。
                                         * 这一行过去**有按压反馈、有按钮语义，点了却什么都不做**
                                         * （onClick 的 when 里 Verify 分支是空实现）——
                                         * 一个承诺了出口却没有出口的死行。
                                         *
                                         * 这里接上发布页：用浏览器打开 GitHub 仓库的 releases 页。
                                         * 为什么不用应用内 WebView：多引一个组件只为跳一次外链，
                                         * 而系统浏览器本来就有下载管理与「安装未知应用」的既有流程。
                                         */
                                        onOpenReleasePage = {
                                            val opened = runCatching {
                                                context.startActivity(
                                                    Intent(
                                                        Intent.ACTION_VIEW,
                                                        Uri.parse(RELEASE_PAGE_URL),
                                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                                )
                                                true
                                            }.getOrDefault(false)
                                            if (!opened) {
                                                ioMessage = "未能打开浏览器，请手动访问 $RELEASE_PAGE_URL"
                                            }
                                        },
                                        allFilesGranted = allFilesGranted,
                                        onAllFilesAccess = {
                                            if (allFilesGranted) {
                                                loadRealLibrary() // 已授权：重扫刷新歌词
                                            } else {
                                                openAllFilesAccessPage()
                                            }
                                        },
                                        // 音频权限被拒时的应用内再引导（否则只能靠用户自己去系统设置）
                                        audioDenied = audioDenied,
                                        onRequestAudioPermission = ::requestAudioPermission,
                                        // P1-②：快照损坏 → 横幅可见 + 用户确认后才解除写冻结
                                        corruptSnapshot = corruptSnapshot,
                                        onRebuildFromCorrupt = {
                                            // 先清标志再放行：横幅据此即时消失，
                                            // 且顺序保证 rebuild 内部第一次 scheduleSave 已不受限
                                            corruptSnapshot = false
                                            state.rebuildFromCurrentState()
                                        },
                                        // D2 导入 M3U / D3 备份恢复
                                        onImportM3u = {
                                            m3uImportLauncher.launch(
                                                arrayOf("audio/x-mpegurl", "audio/mpegurl", "text/plain", "*/*"),
                                            )
                                        },
                                        onExportBackup = {
                                            backupExportLauncher.launch("music-backup.json")
                                        },
                                        // 照片背景（v11）：选择器在 app 层持有（SAF/uri 权限是
                                        // framework 细节），屏内只发起。清除时连私有副本一起删——
                                        // 否则「恢复极光」后磁盘上还留着 1MB 全屏图，
                                        // 而这个 App 的 allowBackup=false，它永远不会被清理。
                                        onPickBackgroundPhoto = {
                                            pickBackgroundPhotoLauncher.launch(arrayOf("image/*"))
                                        },
                                        onClearBackgroundPhoto = {
                                            PhotoBackgroundStore.clear(context)
                                            state.selectBackgroundPhoto(null)
                                        },
                                        // 副标题用「有没有存过照片」，而不是「当前是不是照片模式」——
                                        // 后者会让副标题在下拉切档时跳变，而这一行本来就在说同一件事
                                        backgroundPhotoSelected = state.backgroundPhotoUri != null,
                                        onImportBackup = {
                                            backupImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                                        },
                                        // 崩溃日志：有记录才让用户点导出（无记录时按钮点击会落到
                                        // 下面的「清空」分支，所以这里显式判空并给提示，避免打开一个
                                        // 空的选择器让用户白跑一趟）
                                        crashLogCount = crashLogCount.value,
                                        onExportCrashLogs = {
                                            if (crashLogCount.value <= 0) {
                                                ioMessage = "暂无崩溃记录可导出"
                                            } else {
                                                crashExportLauncher.launch("music-crash-logs.txt")
                                            }
                                        },
                                        onClearCrashLogs = {
                                            scope.launch {
                                                val removed = withContext(Dispatchers.IO) {
                                                    CrashHandler.clear(context)
                                                }
                                                crashLogCount.value = withContext(Dispatchers.IO) {
                                                    CrashHandler.list(context).size
                                                }
                                                ioMessage = if (removed > 0) {
                                                    "已删除 $removed 份崩溃日志"
                                                } else {
                                                    "没有可删除的崩溃日志"
                                                }
                                            }
                                        },
                                        // E2：自启动引导（仅国产省电 ROM 显示）
                                        autoStartGuideSubtitle = if (AutoStartGuide.shouldSuggest()) {
                                            AutoStartGuide.subtitle()
                                        } else {
                                            null
                                        },
                                        onAutoStartGuide = {
                                            if (!AutoStartGuide.open(context)) {
                                                ioMessage = "未能打开系统设置，请手动前往「设置 → 电池 → 应用启动管理」"
                                            }
                                        },
                                        // 桌面歌词（P0-8）：哑开关 + 权限引导都在 app 层做（见 onDesktopLyricsChange）
                                        desktopLyricsEnabled = desktopLyricsOn,
                                        onDesktopLyricsEnabledChange = ::onDesktopLyricsChange,
                                        // ── 桌面歌词外观（本轮）──
                                        // 三行开关由 desktopLyricsOnChangeAvailable 门控：
                                        // app 层已接线，所以恒 true。用参数而不是在 feature 模块里
                                        // 硬编码 true，是为了保留「未接线即隐藏」这条能力
                                        // （预览/单测直接调本屏时不会渲染点了没反应的行）。
                                        desktopLyricsOnChangeAvailable = true,
                                        desktopLyricsFontStep = desktopLyricsFontStep,
                                        onDesktopLyricsFontStepChange = { step ->
                                            onDesktopLyricsStyleChange(fontStep = step)
                                        },
                                        desktopLyricsOpacityStep = desktopLyricsOpacityStep,
                                        onDesktopLyricsOpacityStepChange = { step ->
                                            onDesktopLyricsStyleChange(opacityStep = step)
                                        },
                                        desktopLyricsLocked = desktopLyricsLocked,
                                        onDesktopLyricsLockedChange = { locked ->
                                            onDesktopLyricsStyleChange(locked = locked)
                                        },
                                        onDesktopLyricsPermission = {
                                            // 副标题引导专用入口（开关回调内已含权限分支，这里保底给手动路径）
                                            if (!DesktopLyricsStore.openPermissionPage(context)) {
                                                ioMessage = "未能打开系统设置，请手动前往「设置 → 应用 → 音乐 → 显示在其他应用上层」"
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        // 底部 Chrome（迷你条 + 导航）：悬浮于根层、与内容区同层后绘——
                        // 显隐只控组合不控布局，内容区恒全高，飞行两端/模态开合/tab 切换均无 reflow。
                        //
                        // 飞行期条件与旧结构等价：
                        // - **进入期不组合**：覆盖层里有「导航胶囊渐隐替身」按 entryNavSelected
                        //   原地绘制，Chrome 若还在就会在替身下再画一个真胶囊（双份重叠）。
                        //   旧结构靠 screen=Player 让这个条件自然失效，现在 baseScreen 恒为来源页。
                        // - **退出期组合**：miniSharedAlpha / navAlpha 只在最后 12% 淡入，
                        //   与替身接位；不组合的话迷你条与胶囊会在飞行结束时整块pop出来。
                        // 注意这里只读 phase（低频），不读 t.value —— 后者每帧变，会让整个
                        // GlassApp 每帧重组。淡入淡出交给 Chrome 内部的 graphicsLayer lambda。
                        //
                        // **面板开合不再卸载 Chrome**：旧实现把 `!modalState.isOpen` 放进组合
                        // 条件，于是从曲库/歌单/设置打开任意面板时，迷你条与导航胶囊**瞬间消失**、
                        // 关闭后又瞬间 pop 回来。而搜索页/详情页对同一动作走的是 360ms 渐变
                        // （searchChromeAlpha / detailChromeAlpha），播放页控制台也是渐变让位
                        // （P3-63）——同一个 App 三种语言。这里对齐成渐变。
                        // alpha=0 不挡触摸，但面板自带全屏 scrim 拦截，隐形 Chrome 不会被误点。
                        val tabChromeAlpha by animateFloatAsState(
                            targetValue = if (modalState.isOpen) 0f else 1f,
                            animationSpec = GlassMotion.tweenPage(),
                            label = "tabChromeAlpha",
                        )
                        if (baseScreen in TAB_SCREENS && state.librarySettled &&
                            flight.phase != PlayerFlight.Phase.Entering
                        ) {
                            GlassChrome(
                                song = state.currentSong,
                                playing = state.playing,
                                // 传取值函数而不是 Float：进度 10Hz 变，以值传入会让调用方
                                // （整个 GlassApp 组合）每 tick 重组一次。见 GlassChrome 的说明。
                                progressProvider = { state.progressFraction },
                                // 空曲库时迷你条不渲染播放/下一首（否则是可点但无反应的死按钮）
                                hasSongs = state.hasSongs,
                                navSelected = when (baseScreen) {
                                    GlassScreen.Playlist -> 1
                                    GlassScreen.Settings -> 2
                                    else -> 0
                                },
                                onNavSelect = { index ->
                                    // 本轮导航重设计：切主模块必须**清空详情栈**。
                                    // 否则从「专辑 → 艺术家」两层详情直接点「歌单」，
                                    // 栈里还留着旧模块的两帧；下次从歌单进详情再按返回，
                                    // 会退到上一个模块的艺术家页——用户完全无法理解。
                                    state.clearDetailStack()
                                    state.screen = when (index) {
                                        0 -> GlassScreen.Library
                                        1 -> GlassScreen.Playlist
                                        else -> GlassScreen.Settings
                                    }
                                },
                                onOpenPlayer = {
                                    // **空队列必须整体拦在飞行之前**（P1 修复）。
                                    //
                                    // `GlassChrome` 的 hasSongs 只挡住了迷你条里的「播放/下一首」
                                    // 两个按钮，**整条迷你条的点击没有门控**。于是音频权限被拒 /
                                    // 曲库为空时点迷你条，会进入一个「占位播放页」：标题写「暂无歌曲」，
                                    // 舞台是占位封面，播放/上一首/下一首/收藏/进度条全部点了没反应
                                    // （它们各自内部都有 hasSongs 守卫）。
                                    //
                                    // 拦截点必须在**起飞之前**而不是只靠 openPlayer 的返回值：
                                    // beginEntry 会立刻启动 500ms 共享元素飞行，而 openPlayer 此刻
                                    // 拒绝切屏 —— 用户看到一次「飞起来了又落回原处」，比什么都不发生更糟。
                                    // openPlayer() 自身的守卫仍然保留（见其 KDoc：它是唯一切屏入口，
                                    // 散在 UI 侧的补丁漏一处就复发），这里是第二道、也是体验更好的一道。
                                    if (state.hasSongs) {
                                        val navSelected = when (baseScreen) {
                                            GlassScreen.Playlist -> 1
                                            GlassScreen.Settings -> 2
                                            else -> 0
                                        }
                                        // 忙时兜底直切（同 PlaylistDetailScreen）：飞行中不重入共享元素动画。
                                        // **必须先 abort()**：只改 screen 的话，正在跑的 exitJob 尾部仍会
                                        // navigate(目标屏)，用户落进播放页后被弹回曲库（约 100-225ms 后）。
                                        if (flight.isActive) {
                                            flight.abort()
                                            state.openPlayer()
                                        } else {
                                            flight.beginEntry(
                                                state.currentSong, navSelected,
                                                { state.openPlayer() }, baseScreen,
                                            )
                                        }
                                    }
                                },
                                onPlayPause = state::togglePlayPause,
                                onNext = { state.next() },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .graphicsLayer { alpha = tabChromeAlpha },
                            )
                        }

                        // 模态面板宿主已移到播放页覆盖层之后（见下方），此处不再挂载。
                    } // ← 后退层结束（内容 + Chrome 同受 recede 缩放）

                    // 压暗层：播放页升起时渐显，强化「下层后退」的纵深。
                    // **recede 只在绘制阶段读**（drawBehind 的 lambda）：它是动画值，
                    // 若在组合期读（如 if (recede > 0f)），420ms 过渡期每一帧都会重组整个
                    // GlassApp（含曲库列表/Chrome/覆盖层），纯属浪费；这里只失效绘制。
                    Box(
                        Modifier
                            .fillMaxSize()
                            .drawBehind {
                                val a = 0.28f * recede
                                if (a > 0f) drawRect(Color.Black, alpha = a)
                            },
                    )

                    // ── 播放页覆盖层 ──
                    // 盖在内容之上，而不是与之平级的一屏。自带极光背景：否则整屏透明，
                    // 会透视到下层曲库（下层此刻仍在渲染来源页）。
                    //
                    // 与旧实现的关键差异：旧结构里播放页是 AnimatedContent 的一屏，
                    // 进出必然伴随「换屏」——下层页面被销毁重建，于是收起时下层要重排、
                    // 返回目标要靠 entrySource 猜。现在下层恒为 playerOrigin 且不被销毁，
                    // 收起即「播放页离场、来源页原地显现」，无换屏、无重排。
                    AnimatedVisibility(
                        visible = playerOpen,
                        modifier = Modifier.fillMaxSize(),
                        // 进入/退出都走整屏升降（方案语义）；共享元素飞行可用时由飞行接管，
                        // 此处只做「无飞行兜底」——两条转场语言不能同时对同一动作生效
                        enter = if (flight.isActive) {
                            EnterTransition.None
                        } else {
                            fadeIn(GlassMotion.tweenSheet()) +
                                slideInVertically(GlassMotion.tweenSheet()) { it }
                        },
                        exit = if (flight.isActive) {
                            ExitTransition.None
                        } else {
                            fadeOut(GlassMotion.tweenPage()) +
                                slideOutVertically(GlassMotion.tweenPage()) { it }
                        },
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            // 播放页 haze 源（**创建点已上提到根层**，原在 PlayerScreen 内创建）：
                            // 控制台玻璃必须模糊「它背后」的背景，而背景（极光/照片）是本 Box 的
                            // 子层、不在 PlayerScreen 子树内。旧结构 playerHaze 源只含顶栏+舞台，
                            // 控制台区域采样为空 → 玻璃退化为奶白/黑平板、背后内容不糊（透字）。
                            // 上收后背景与控制台消费同一状态，控制台真正糊到背后的极光/照片。
                            // 上提到根层的额外收益：模态面板宿主可在播放页打开时切到同一世界。
                            CompositionLocalProvider(LocalHazeState provides playerHazeState) {
                            // 覆盖层自带背景（否则整屏透明会透视到下层曲库），
                            // 但**透明度必须跟播放页内容的揭示曲线同步**（softAlpha）：
                            // 飞行期播放页是「先不可见、随 t 渐显」的，极光若一上来就不透明，
                            // 点击瞬间背景会从根层极光硬换成覆盖层极光（两份漂移相位不同）→ 闪一下。
                            // 跟着 softAlpha：起飞时透出根层极光（与旧结构连续），
                            // 随播放页内容一起显影；收起时反向淡出，下层曲库重新露出来。
                            //
                            // 照片模式（v11）：这里也换成同一张照片 —— 播放页的 haze 源是
                            // **自己那套** playerHaze，它采样的是本覆盖层子树。若这里仍画极光，
                            // 播放页的控制台玻璃会模糊到极光而不是照片，出现「同一个 App
                            // 两块玻璃背后不是同一个世界」的断裂。
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .hazeSource(playerHazeState)
                                    .graphicsLayer { alpha = flight.softAlpha() },
                            ) {
                                if (photoActive) {
                                    PhotoBackground(
                                        bitmap = state.photoBacking!!.bitmap!!,
                                        tint = state.photoBacking?.tint,
                                    )
                                } else if (state.visualStyle == VisualStyle.Skeuomorph) {
                                    // 拟物档：播放页背景也是机身（与根层同一组件、同一 token），
                                    // 否则播放页仍是一片彩色极光，与它的不透明控制台打架。
                                    SkeuomorphBackground()
                                } else {
                                    AuroraBackground()
                                }
                            }
                            PlayerScreen(state)
                            }
                        }
                    }

                    // ── 模态面板宿主：全 App GlassSheet 的唯一挂载点 ──
                    // **必须挂在播放页覆盖层之后**（z 序最高）：播放页的「播放选项」
                    // 与「歌曲操作」也经 modal.show 打开，宿主若在覆盖层之下，
                    // 面板会被整屏播放页盖住 —— 点了没反应。
                    // 同时它不在后退层内，面板玻璃不受 recede 缩放影响（本就该全屏正立）。
                    //
                    // **面板玻璃按「当前世界」采样**（2026-11-29 缺陷「队列面板后透出其他专辑图」）：
                    // 面板 blurVeil 消费 LocalHazeState；宿主在根层拿到的是 appHazeState，
                    // 其源 = 根层极光（播放页打开时已停画）+ 后退层内容箱 = **仍全亮组合的曲库页**。
                    // 播放页自己的不透明极光属于 playerHazeState（另一个 HazeState），
                    // 既不参与采样、也挡不住采样结果——haze 画的是「注册源的模糊」，不是
                    // 「视觉背后」——于是面板渲染出「白霜 + 模糊后的曲库」，亮封面
                    // （春风十里白 / 稻香金）以光斑形式穿透 8dp 霜层（真机截图圈证实证）。
                    // 播放页打开时把宿主切到 playerHazeState：面板背后变为播放页极光 +
                    // 已被 sheetAlpha 淡出的控制台/歌名组/歌词 rail，曲库不再进入采样；
                    // 关闭播放页后切回 appHazeState，来源页面板的采样语义不变。
                    // 飞行期不渲染：结构性保证「飞行期无面板」（旧设计=屏内 sheet 随屏卸载）
                    if (!flight.isActive) {
                        CompositionLocalProvider(
                            LocalHazeState provides if (playerOpen) playerHazeState else appHazeState,
                        ) {
                            ModalSheetHost(modalState)
                        }
                    }

                    // 顶部提示区：IO 结果（导出/导入/备份）与播放错误共用同一个纵向栈。
                    //
                    // **必须同栈**：旧实现两条提示各自 `align(TopCenter) + padding(top = 8.dp)`，
                    // 是同一个父 Box 里的两个兄弟 → 同时出现时后绘的那条直接盖住前一条，
                    // 用户只看到一条、另一条 4s 后无声消失（例如导出失败期间恰好播放出错）。
                    // 放进 Column 后两条按顺序堆叠，谁也盖不住谁；单条时视觉与原来完全一致。
                    Column(
                        Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = S.Gap8.dp)
                            .fillMaxWidth(),
                        // 间距交给 Arrangement：它只在**真实存在的子项之间**留缝。
                        // 旧实现用 `if (ioMessage != null) Spacer(6dp)` 手写间距，判据与
                        // 实际相邻关系对不上——扫描回执是第一条，它上面反而多出 6dp，
                        // 而它与下面的 IO 提示之间是 0 间距；恢复报告/播放错误同理。
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        // A-1（本轮）：扫描完成回执。走与 IO 提示同一个纵向栈（同一时刻可能
                        // 与「备份已导出」之类并存，同栈才不会互相盖住）。
                        //
                        // 停留 3s 而不是 IO 提示的 4s：这是一条**纯状态回执**（不需要用户
                        // 行动、没有可读的细节），4s 会显得黏；而 2s 又不够从「盯着空曲库」
                        // 的视线里被捕捉到。
                        state.scanResultToast?.let { message ->
                            LaunchedEffect(message) {
                                delay(3_000)
                                state.consumeScanResult()
                            }
                            TopBanner(
                                message,
                                maxLines = 2,
                                onClick = { state.consumeScanResult() },
                                // 扫描完成不是错误：中性档。即便「没有找到音频文件」也只是
                                // 事实陈述而非操作失败——用 Error 红条会把「手机里本来就没歌」
                                // 渲染成一次故障。
                                tone = BannerTone.Neutral,
                            )
                        }
                        // 文件 IO 结果提示（D2/D3：导出/导入/备份恢复）：4s 自动消退。
                        // 视觉审计 E2：按消息内容判档——失败类给 Error 色条，
                        // 成功类保持中性。判据用消息前缀（横幅的唯一数据源就是这一条 String，
                        // 为它引入结构化状态会牵动 8 个写入点；而中文失败文案在本工程是
                        // 统一的「X 失败：原因」句式，前缀判据与实际语义一致）。
                        ioMessage?.let { message ->
                            // key 并入展示序号：同文案重复触发（4s 内连点两次导出）时
                            // message 不变，只靠它计时会让第二条提示提前消失
                            LaunchedEffect(message, ioBanner.seq) {
                                delay(4000)
                                ioMessage = null
                            }
                            TopBanner(
                                message,
                                maxLines = 3,
                                onClick = { ioMessage = null },
                                tone = if (message.contains("失败")) BannerTone.Error else BannerTone.Neutral,
                            )
                        }
                        // 备份恢复的 re-match 报告（P0-5 B）：冷启动/后台恢复也可能产生
                        // （备份文件恢复那条路径已经就地消费掉了自己的报告，走到这里的一般
                        // 是「曲库稍后才装载完」的时序）。**停留时间比普通 IO 提示长**：
                        // 「已恢复 37 首，12 首未找到」是用户需要读完并据此行动的信息，
                        // 4s 一闪而过等于没提示。点击可提前关闭。
                        //
                        // **冷启动的「全部命中」不弹**（本轮修复，fromBackup 的原始设计意图）：
                        // 同一台设备冷启动时用户可能只是删过几首歌，出现失效引用是日常行为，
                        // 而旧实现无条件 `restoreReport?.let { ... }` 显示 9 秒 —— 于是每次
                        // 冷启动都可能弹一条「N 首未找到」，把一次性的迁移报告变成噪音。
                        // 显示条件 = 来自备份文件（用户明确做了迁移，必须告知结果）
                        //         ∨ 真的发生了重绑定（路径变了，用户需要知道「不是丢了」）
                        //         ∨ 有未找到项（坏消息，不能静默）。
                        // `needsAttention` 恰好就是后两条的合取，见 SongRematch.RestoreReport。
                        val visibleRestoreReport = state.restoreReport
                            ?.takeIf { it.fromBackup || it.needsAttention }
                        visibleRestoreReport?.let { report ->
                            LaunchedEffect(report) {
                                delay(9000)
                                state.consumeRestoreReport()
                            }
                            // 恢复报告里有「N 首未找到」这类坏消息时给 Error 档——
                            // 但注意它是**信息性**的（「12 首未找到」不等于操作失败，
                            // 是换设备/删歌后的正常结果），所以只有措辞里带「失败」才升档，
                            // 未找到仍保持中性。这就是为什么判据不是「有坏消息」而是「操作失败」。
                            val text = restoreReportMessage(report)
                            TopBanner(
                                text,
                                maxLines = 3,
                                onClick = { state.consumeRestoreReport() },
                                tone = if (text.contains("失败")) BannerTone.Error else BannerTone.Neutral,
                            )
                        }
                        // 播放错误提示条（4s 自动消退，点击关闭）
                        state.playbackError?.let { message ->
                            LaunchedEffect(message) {
                                delay(4000)
                                state.dismissPlaybackError()
                            }
                            TopBanner(
                                message,
                                maxLines = 2,
                                onClick = { state.dismissPlaybackError() },
                                // 这条通道只有错误语义（引擎失败/读取媒体库失败），恒 Error
                                tone = BannerTone.Error,
                            )
                        }
                    }

                    // 共享元素飞行覆盖层：6 个替身（玻璃/封面/歌名/作者/播放/下一首）+ 迷你进度线，
                    // 纯绘制不挡触摸。进度传取值函数（10Hz 变，绘制期读，不牵动重组）
                    PlayerFlightOverlay(flight, playing = state.playing, progressProvider = { state.progressFraction })
                }
            }
        }
    }
}

/** 底部 Chrome 承载的三个主屏（导航顺序：曲库 0 / 歌单 1 / 设置 2） */
private val TAB_SCREENS = setOf(GlassScreen.Library, GlassScreen.Playlist, GlassScreen.Settings)

/** 播放页升起时下层后退缩放：Chrome 在播放页打开期间也被缩放（退出飞行端点还原用） */
private const val RecedeScale = 0.96f

/**
 * 发布页地址（应用内更新验签失败时的唯一出路）。
 *
 * 与 `UpdateManager` 的三链分发（gh-proxy → raw → jsDelivr）不同：这里只是**用浏览器
 * 打开一个给人看的页面**，所以直接用 github.com 的仓库地址，不走代理、也不需要
 * HTTP 客户端。仓库地址与 UpdateManager 的 MANIFEST_URLS 同源（R4gM9Xk/music），
 * 改仓库时要一起改——两处都指向同一个项目的两个用途（机器读的清单 / 人看的页面）。
 */
private const val RELEASE_PAGE_URL = "https://github.com/R4gM9Xk/music/releases"

/**
 * 顶部单条玻璃提示（IO 结果 / 播放错误 / 备份恢复报告共用）：样式单点定义，避免多条各写
 * 一份后漂移。
 *
 * **状态语义（视觉审计 E2）**：改前成功/失败/错误共用同一套 Hi 玻璃 + 13sp 白字，
 * 「备份已导出」和「恢复失败：文件无法解析」长得一模一样——错误信息混在成功提示里，
 * 用户扫一眼根本不会停下来读。现在加 [tone] 分两档：
 * - [Tone.Neutral]：确认类（已导出/已删除/恢复报告）。保持原观感。
 * - [Tone.Error]：失败类。左缘加一条 3dp 的 destructive 色条。
 *
 * 为什么用「左缘色条」而不是整块染红/加红色边框：整块染红会把玻璃变成告警条（廉价感，
 * 且深色模式红底上白字对比反而更差）；红色边框则与玻璃描边打架、四个角都在喊。
 * 左缘一条 3dp 竖条是**最低成本的语义标记**——它不改变底色的通透，只在视觉扫描路径
 * （左对齐阅读的起点）上给一个「这条不一样」的信号，成熟系统通知条普遍这么做。
 *
 * 读屏（无障碍 P0-4）：这个横幅是**可点的**（点击关闭），但 GlassSurface 内部只走
 * combinedClickable，不带 role——读屏会把 [message] 当成一整段文字念完就过去，
 * 盲用户既不知道它可点、也不知道点了会怎样。补 role = Button 与 onClick 的标签
 * （「关闭提示」）后，读屏念「<消息内容>，按钮，双击即可关闭提示」。
 *
 * 为什么不把「关闭提示」写进 contentDescription：那会**覆盖** message，把横幅真正的
 * 内容（播放错误原因、备份恢复了几首）吞掉——而内容才是这条横幅的全部价值。
 * 用 onClick(label=...) 的方式追加动作名，才能既保留内容又表达可点性。
 */
private enum class BannerTone { Neutral, Error }

/**
 * 顶部 IO 横幅的状态载体：文案 + **展示序号**。
 *
 * ## 为什么需要序号
 * 自动消退用 `LaunchedEffect(message)` 计时，而 message 本身就是 key——
 * 4 秒内连点两次「导出备份」时第二次赋的是**同一个字符串**，key 不变 → effect 不重启
 * → 第二条提示在第一次的剩余时间里就消失了（用户刚点完，回执一闪就没）。
 * 序号在每次非空赋值时自增，把它并入 key 即可重新计时。
 *
 * ## 为什么用委托属性
 * 写入点有 17 处（分享/铃声/导入导出/备份/崩溃日志/权限引导…）。改成 `showIoMessage(...)`
 * 要逐处改写且容易漏；委托属性让 `ioMessage = x` 的写法与语义完全不变，
 * 序号在 setter 里自动维护，**不可能漏**。
 */
private class IoBannerState {
    private val seqState = mutableIntStateOf(0)
    private var value by mutableStateOf<String?>(null)

    /** 展示序号：组合期读它即建立订阅，每次新提示都会让计时 effect 重启 */
    val seq: Int get() = seqState.intValue

    operator fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>): String? = value

    operator fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, v: String?) {
        value = v
        if (v != null) seqState.intValue++
    }
}

@Composable
private fun TopBanner(
    message: String,
    maxLines: Int,
    onClick: () -> Unit,
    tone: BannerTone = BannerTone.Neutral,
) {
    val glass = LocalGlassColors.current
    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = S.Gap20.dp)
            .semantics {
                this.role = Role.Button
                // 动作名而不是内容替换：见函数 KDoc
                onClick(label = "关闭提示") {
                    onClick()
                    true
                }
            },
        level = GlassLevel.Hi,
        shape = RoundedCornerShape(R.Card14.dp),
        onClick = onClick,
    ) {
        // 左缘语义色条：只在 Error 档画。
        //
        // **必须用 matchParentSize() 而不是 fillMaxHeight()**：GlassSurface 是
        // `Box(modifier, content)`，高度由子元素撑开（wrap content）。fillMaxHeight 会去
        // 填充父约束的 maxHeight（可能是整屏高），把横幅撑成一大块；而 matchParentSize
        // 的参与者在测量阶段被忽略、最后按父（=Text 撑出的）实际尺寸放置——这正是要的。
        // 画完后由 GlassSurface 的 clip(shape) 裁掉左端的圆角，色条自然贴合胶囊轮廓。
        if (tone == BannerTone.Error) {
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(
                            color = glass.destructive,
                            size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height),
                        )
                    },
            )
        }
        Text(
            message,
            color = glass.textPrimary,
            style = GlassText.Body,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            // 胶囊内光学 padding，豁免 S 刻度（同「胶囊内 padding 不入刻度」的既有规则）：
            // 横向 14 要给 Error 档左缘那条 3dp 色条留出视觉间距，纵向 10 是单行/多行
            // 都能接受的居中量。两者都是**这块胶囊内部**的对齐参数，换成刻度值反而会
            // 让 3dp 色条贴住文字、或让两行文案上下发挤。
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

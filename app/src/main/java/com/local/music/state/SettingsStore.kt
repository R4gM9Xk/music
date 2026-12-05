package com.local.music.state

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.local.music.core.ui.state.AppStateSnapshot
import com.local.music.core.ui.state.AudioFxSettings
import com.local.music.core.ui.state.PlaylistSnapshot
import com.local.music.core.ui.state.SnapshotStore
import com.local.music.core.ui.state.SongRematch
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * DataStore 实例工厂（**可重建**，这是 P1-② 的关键）。
 *
 * 为什么不能用 `by preferencesDataStore(name = ...)` 委托：那个委托返回的是
 * **进程级单例**，内部把「读失败」也缓存进状态里。一旦 `preferences_pb` 的 protobuf
 * 层损坏，单例进入永久失败态——即使事后把坏文件删掉，**同一个实例**的 `edit{}` 仍会
 * 先重放那次失败、继续抛 CorruptionException，形成「删了也没用」的只读死锁。
 * 真机实测确认（横幅消失、日志显示 deleted=true，但磁盘从此永远写不进去）。
 *
 * 因此改为自管实例 + [resetAppDataStore]：损坏时连同实例一起丢弃重建，
 * 这样下一次 `edit{}` 才会真的从干净文件开始。
 *
 * 有意**不**使用 `ReplaceFileCorruptionHandler`：那会在读取期就把坏文件静默替换成空
 * preferences，于是宿主拿到的是「键不存在」（首装语义）→ 默认值直接覆盖写盘，
 * 正是 P1-② 要防的那条链。保留 CorruptionException 才能让宿主区分「首装」与「损坏」。
 */
@Volatile
private var appDataStoreInstance: androidx.datastore.core.DataStore<Preferences>? = null

/** 自管 scope：重建实例前必须先取消它，否则旧实例仍持有文件锁（见 [resetAppDataStore]） */
@Volatile
private var appDataStoreScope: kotlinx.coroutines.CoroutineScope? = null

private val appDataStoreLock = Any()

private fun Context.appDataStore(): androidx.datastore.core.DataStore<Preferences> {
    appDataStoreInstance?.let { return it }
    return synchronized(appDataStoreLock) {
        appDataStoreInstance ?: run {
            val scope = kotlinx.coroutines.CoroutineScope(
                kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO,
            )
            androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(
                scope = scope,
                produceFile = {
                    File(applicationContext.filesDir, "datastore/glass_app_state.preferences_pb")
                },
            ).also {
                appDataStoreInstance = it
                appDataStoreScope = scope
            }
        }
    }
}

/**
 * 丢弃当前实例（下次 [appDataStore] 调用会重新创建并重新读盘）。
 *
 * **必须先取消旧 scope**：DataStore 在 `FileStorage.createConnection` 里做了
 * 「同一文件不允许两个活跃实例」的检查，只置空引用而不取消协程，旧实例的文件连接
 * 仍然算活跃 → 新实例抛 IllegalStateException（真机实测：
 * "There are multiple DataStores active for the same file"）。
 * 取消 scope 后 DataStore 会关闭其 storage connection，新实例才能接管。
 */
private fun resetAppDataStore() {
    synchronized(appDataStoreLock) {
        // runCatching：scope 可能已因宿主 cancel 而失效，取消失败不影响后续重建
        runCatching { appDataStoreScope?.cancel() }
        appDataStoreScope = null
        appDataStoreInstance = null
    }
}

/**
 * P2-27：快照读取三态。旧 [SettingsStore.read] 的「null = 首次启动 or 损坏」二义性
 * 让 GlassApp 把损坏数据当首次启动处理（markHydrated 放行存盘）→ 残留的坏字节被默认值
 * 快照覆盖，用户全部设置/歌单静默归零。三态让宿主能区分「安全放行」与「需要提示」。
 */
sealed class SnapshotReadResult {
    /** 键不存在：真正的首次启动（宿主可安全 markHydrated 放行存盘） */
    object Absent : SnapshotReadResult()

    /** 解码成功（宿主正常 restore） */
    data class Ok(val snapshot: AppStateSnapshot) : SnapshotReadResult()

    /** 数据损坏或来自更新版本（P3-62）：原始串已由 [SettingsStore.readResult] 留档到私有目录 */
    data class Corrupt(val raw: String) : SnapshotReadResult()
}

/**
 * 持久化实现（DataStore Preferences）：
 * - 快照编码为带版本号的 JSON（v6），歌单名 / 搜索词等用户文本无需转义
 * - 旧版控制字符分隔格式（v1）在读取时一次性迁移
 * - schedule 防抖 500ms 写盘；write 失败只记日志（不杀死防抖 collector）；
 *   flush 供退后台 / 关键节点立即落盘
 * - scanFilterShort 另存独立 Preferences 键（只写不读，见 KEY_SCAN_FILTER_SHORT 的注释）
 * - All-Files 引导的一次性标记同样走独立键（见 allFilesPrompted）：权限页无回调，只能靠磁盘记住「已提示过」
 * - 生命周期由宿主掌控：Activity 重建前须调 [cancel]，否则自建 scope 与防抖 collector 逐次泄漏
 */
class SettingsStore(context: Context) : SnapshotStore {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = MutableStateFlow<AppStateSnapshot?>(null)

    init {
        scope.launch {
            pending.filterNotNull().debounce(500).collect { write(it) }
        }
    }

    override fun schedule(snapshot: AppStateSnapshot) {
        pending.value = snapshot
    }

    /** 立即落盘最近一次待写快照（退后台 / 进程可能被杀的关键节点调用） */
    suspend fun flush() {
        pending.value?.let { write(it) }
    }

    /**
     * 释放自建 IO 作用域（宿主在 onDispose 调用）。
     *
     * 为什么必须显式提供：scope 是类内自建的（不是 rememberCoroutineScope 的），
     * Activity 每次重建（配置变更 / 深浅色切换 / 进程内重组）GlassApp 的 remember{}
     * 都会新建一个 store——旧实例没人取消的话，它的 scope 与 [init] 里那条
     * debounce collector 会永久活着：重建几次就泄漏几条协程链，而且它们还攥着
     * 最后一份 pending 快照与 Application 上下文。取消后本实例不可再用（宿主随重建新建）。
     */
    fun cancel() {
        scope.cancel()
    }

    /**
     * 「所有文件访问（MANAGE_EXTERNAL_STORAGE）」引导是否已提示过——跨进程的一次性标记。
     *
     * 为什么需要持久化：该权限只能跳系统授权页，**没有授权结果回调**。用户拒绝后返回，
     * GlassApp 里的 `jumpedAllFiles` 只是进程内变量，重启即失忆 → 每次冷启动都再弹一次
     * 系统设置页，属于骚扰。把「已提示过」落到磁盘，才能真正做到「每台设备只引导一次」。
     *
     * 与 scanFilterShort 的独立键同款：不经过 AppStateSnapshot（不走 SharedPreferences，
     * 免第二条 IO 通道），也不进快照——引导状态不是用户设置，不该随备份/恢复曲库迁移。
     */
    suspend fun allFilesPrompted(): Boolean = withContext(Dispatchers.IO) {
        runCatching { appContext.appDataStore().data.first()[KEY_ALL_FILES_PROMPTED] ?: false }
            .getOrDefault(false)
    }

    /** 标记引导已提示过（见 [allFilesPrompted]）：写失败只记日志，下次冷启动仍会再提示一次 */
    suspend fun markAllFilesPrompted() {
        runCatching { appContext.appDataStore().edit { it[KEY_ALL_FILES_PROMPTED] = true } }
            .onFailure { Log.e(TAG, "markAllFilesPrompted failed", it) }
    }

    /**
     * [flush] 的阻塞版：供 `DisposableEffect.onDispose` 这类**没有协程可挂起**的收尾点调用
     * （Activity 销毁时要把防抖窗口里的最后一次修改抢在 [cancel] 之前落盘）。
     *
     * 为什么这里可以阻塞主线程：调用点只有一个，即组合销毁，而且写的是几十 KB 的 JSON；
     * 阻塞上限由 [timeoutMs] 兜住（DataStore edit 自己也在 IO 线程跑，正常情况下是个位数毫秒）。
     * 超时只记日志不抛：宁可丢这一次快照，也不能在 onDispose 里卡住甚至 ANR——
     * 丢失的代价是「最后一次设置改动回退」，卡死的代价是整个界面销毁流程停摆。
     */
    fun flushBlocking(timeoutMs: Long = FLUSH_BLOCKING_TIMEOUT_MS) {
        val snapshot = pending.value ?: return
        // 用独立 runBlocking 作用域而不是类内 scope：onDispose 里 flush 与 cancel 的调用顺序
        // 是宿主决定的，即便反过来调（scope 已取消）也要尽力写出去，不能静默跳过
        runBlocking {
            withTimeoutOrNull(timeoutMs) { write(snapshot) }
                ?: Log.w(TAG, "flushBlocking timed out after ${timeoutMs}ms; last snapshot dropped")
        }
    }

    // 已删除：`suspend fun read(): AppStateSnapshot?`（本轮清理）。
    // 它被 readResult() 的三态读取取代 —— 那个二态签名把「键不存在（真首装）」与
    // 「解码失败（损坏）」混成同一个 null，正是 P1-② 数据丢失的根因。
    // 保留它只会在下一个人手里重新制造那条链，故直接删掉而不是标注 @Deprecated。

    /**
     * P2-27：三态读取（宿主接线点：GlassApp 启动恢复）。
     *
     * 为什么要三态：旧的二态 `AppStateSnapshot?` 把「键不存在（真首装）」与
     * 「解码失败（损坏）」混成同一个 null，宿主只能一律 markHydrated 放行存盘——
     * 于是损坏快照被全默认状态覆盖写盘，用户设置不可恢复（P1-②）。
     *
     * decode 失败时把原始串另存一份到私有目录（`app_state_snapshot.corrupt.<ts>`，保留最近
     * [CORRUPT_KEEP] 份），给「数据损坏」留人工恢复的证据，然后返回 [SnapshotReadResult.Corrupt]——
     * 宿主据此可以提示用户而不是静默重置。文件级 IO 也可能失败（磁盘满等）：留档失败不影响
     * 读取结果本身，照常返回 Corrupt。
     */
    suspend fun readResult(): SnapshotReadResult = withContext(Dispatchers.IO) {
        val raw = appContext.appDataStore().data.first()[KEY_STATE]
            ?: return@withContext SnapshotReadResult.Absent
        // 损坏判定前先重试一次：DataStore 首次读取可能撞上「atomic 重命名刚完成」的瞬时窗口，
        // 读到半截文件会让 decode 失败，而一次失败就判损坏会白白冻住存盘（反而更糟）。
        // 只重试一次（总耗时 <10ms 量级）：真损坏重试也不会变好，不做无谓反复。
        val snapshot = decode(raw) ?: run {
            kotlinx.coroutines.delay(READ_RETRY_DELAY_MS)
            val retryRaw = runCatching {
                appContext.appDataStore().data.first()[KEY_STATE]
            }.getOrNull() ?: raw
            decode(retryRaw)?.let { return@withContext SnapshotReadResult.Ok(it) }
            null
        }
        if (snapshot != null) {
            SnapshotReadResult.Ok(snapshot)
        } else {
            dumpCorrupt(raw)
            SnapshotReadResult.Corrupt(raw)
        }
    }

    /** 损坏原始串留档（保留最近 [CORRUPT_KEEP] 份，旧的清掉）；失败只记日志 */
    private fun dumpCorrupt(raw: String) {
        runCatching {
            val dir = File(appContext.filesDir, "corrupt_snapshot")
            dir.mkdirs()
            val file = File(dir, "app_state_snapshot.corrupt.${System.currentTimeMillis()}")
            file.writeText(raw)
            // 超额清理：按修改时间留最新 N 份
            dir.listFiles { f -> f.name.startsWith("app_state_snapshot.corrupt.") }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(CORRUPT_KEEP)
                ?.forEach { runCatching { it.delete() } }
            Log.e(TAG, "corrupt snapshot dumped to ${file.name} (len=${raw.length})")
        }.onFailure { Log.e(TAG, "corrupt snapshot dump failed", it) }
    }

    private suspend fun write(snapshot: AppStateSnapshot) {
        try {
            appContext.appDataStore().edit {
                it[KEY_STATE] = encode(snapshot)
                it[KEY_SCAN_FILTER_SHORT] = snapshot.scanFilterShort // 与快照原子同写：扫描侧同步读取的单一事实源
            }
        } catch (e: Exception) {
            // 写失败不能让 collector 协程死亡（否则之后所有 schedule 都不再落盘）
            Log.e(TAG, "snapshot write failed", e)
            // P1-② 补强：DataStore 的 **protobuf 文件本身**损坏时（不是我们那层 JSON 解不开，
            // 而是 preferences_pb 连 protobuf 都读不出来），`edit{}` 每次都必须先读旧文件，
            // 于是**永远**抛 CorruptionException —— 「只读死锁」：放行了、用户点了重建，
            // 可是写盘依然失败，磁盘永远停在坏文件上。真机实测确认了这个死锁。
            //
            // 修复要点有两个，缺一不可：
            //   1) 删掉坏文件（resetDataStoreFile）；
            //   2) **丢弃并重建 DataStore 实例** —— `preferencesDataStore` 委托是进程级单例，
            //      它把「读取失败」缓存在自己的状态里，光删文件同一个实例照样失败
            //      （实测：deleted=true 之后仍写不进去）。换新实例才会重新读盘。
            // 之后立即重试一次：这一次落在干净文件上，必然成功——用户选的是「放弃旧快照
            // 重新开始」，所以此刻写入磁盘正是他期望的结果。
            if (e is androidx.datastore.core.CorruptionException ||
                e.cause is androidx.datastore.core.CorruptionException
            ) {
                resetDataStoreFile()
                resetAppDataStore()
                runCatching {
                    appContext.appDataStore().edit {
                        it[KEY_STATE] = encode(snapshot)
                        it[KEY_SCAN_FILTER_SHORT] = snapshot.scanFilterShort
                    }
                    Log.w(TAG, "datastore rebuilt; snapshot written on retry")
                }.onFailure { Log.e(TAG, "retry after datastore reset failed", it) }
            }
        }
    }

    /**
     * 删除损坏的 DataStore 文件，让下一次 `edit{}` 从干净状态重建。
     *
     * 时机约束：**只在写路径已经确认 payload 可编码**之后调用（见 [write] 的 catch）——
     * 这样「删掉旧文件」紧跟一次会成功的重建写入，不存在「删了又写不成」导致彻底丢数据的窗口。
     * 坏文件本身不删丢弃：先拷一份到 corrupt_snapshot/ 留证（`*_preferences.pb`），
     * 供人工排查；拷贝失败也继续（用户已经选择放弃旧快照）。
     */
    private suspend fun resetDataStoreFile() = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(appContext.filesDir, "datastore")
            val file = File(dir, "$DATASTORE_NAME.preferences_pb")
            if (file.isFile) {
                // 留档：原始坏文件（二进制）复制一份，便于事后分析真正损坏原因
                runCatching {
                    val keep = File(File(appContext.filesDir, "corrupt_snapshot"), "preferences.${System.currentTimeMillis()}.pb")
                    keep.parentFile?.mkdirs()
                    file.copyTo(keep, overwrite = true)
                    Log.e(TAG, "dead datastore dumped to ${keep.name}")
                }
                // DataStore 的 .tmp 兄弟文件同样可能是脏的，一并清掉
                File(dir, "$DATASTORE_NAME.preferences_pb.tmp").delete()
                val deleted = file.delete()
                Log.e(TAG, "corrupted datastore file deleted=$deleted; next write will rebuild")
            }
        }.onFailure { Log.e(TAG, "resetDataStoreFile failed", it) }
    }

    companion object {
        private const val TAG = "SettingsStore"
        private val KEY_STATE = stringPreferencesKey("app_state_snapshot")

        /**
         * 扫描过滤开关的**独立** Preferences 键（与快照原子同写，见 [write]）。
         *
         * **当前没有任何调用点读取它**（本轮核对；旧 KDoc 声称「MediaLibrary.load 扫描线程
         * 专用」已不成立）：P2-④ 之后扫描恒定全量（`GlassApp.loadRealLibrary` 写死
         * `filterShort = false`），过滤只发生在 `AppState.visibleLibrary()` 的输出层，
         * 而那一层读的是内存里的 `state.scanFilterShort`。
         *
         * **保留写入、不提供读取 API**（原 `fun readScanFilterShort(context)` 已删除）：
         * 1) 磁盘上已有这个键，贸然停写会让「从旧版本升级回来的用户」看到一次分叉；
         * 2) 将来若确实需要「不经 AppState 就知道当前开关」的入口（例如把扫描挪到
         *    WorkManager 进程），这个键是现成的单一事实源。
         * 但**不要**再写一个 readScanFilterShort 然后忘记接线 —— 那正是它变成死代码的方式。
         */
        private val KEY_SCAN_FILTER_SHORT = booleanPreferencesKey("scan_filter_short")
        /** All-Files 引导一次性标记（见 [allFilesPrompted]）：与快照无关，故独立键 */
        private val KEY_ALL_FILES_PROMPTED = booleanPreferencesKey("all_files_prompted")
        /**
         * 快照 schema 版本。
         *
         * v10：新增 `trackRefs`（曲目指纹表，换机 re-match 用）。
         * 为什么升版（而不是像 scanFilterShort/playCounts 那样靠 opt 默认值悄悄兼容）：
         * v 号是「这个文件可能包含旧版本读不懂的东西」的唯一信号，而本字段体积可达 1MB 级，
         * 一旦被旧版 App 静默忽略后再写回，用户那份备份的指纹就永久没了（旧版无法恢复它）。
         * 升版后旧版解码会走 P3-62 的「来自更新版本」拒绝分支，宁可明确失败也不静默拆解。
         *
         * v11：新增 `backgroundMode` / `backgroundPhotoUri`（照片背景）。
         * **这一版其实不必升**——两个字段都很小、靠 opt 默认值即可零迁移，而且丢了也只是
         * 「背景回到极光」，不属于用户数据丢失。但**照旧升**：本 App 的版本策略是
         * 「宁可明确拒绝，也不让旧版静默拆解后再写回」，一个版本一个号比逐字段辩论
         * 哪个字段够重要更不容易出错。代价：v10 及更早的 App 读不了 v11 备份
         * （提示「来自更新版本」，用户升级即可）。
         */
        private const val VERSION = 12

        /** P2-27：损坏快照留档份数上限（见 [dumpCorrupt]），够人工排查即可 */
        private const val CORRUPT_KEEP = 3

        /** 判定损坏前的单次重试间隔：避开 DataStore 原子重命名的瞬时窗口（见 [readResult]） */
        private const val READ_RETRY_DELAY_MS = 30L

        /**
         * DataStore 文件名（必须与顶部 `preferencesDataStore(name = ...)` 一致）：
         * [resetDataStoreFile] 需要按路径直接操作 `files/datastore/<name>.preferences_pb`，
         * 而 DataStore 没有公开 API 让你删掉自己的 backing file（只能走这个约定路径）。
         */
        private const val DATASTORE_NAME = "glass_app_state"

        /** [flushBlocking] 的阻塞上限：只是兜底，正常 DataStore edit 是个位数毫秒 */
        private const val FLUSH_BLOCKING_TIMEOUT_MS = 400L

        /**
         * 宽松读取字符串数组（P1 修复）。
         *
         * ⚠️ 旧实现是 `List(length()) { getString(it) }` —— 全文件唯一一处**严格**读取，
         * 其余全部走 `opt*`。任一元素不是字符串（第三方工具改过的备份、手工编辑、
         * 旧版本写坏）就抛 `JSONException` → `decode()` 的 runCatching 返回 null →
         * `readResult()` 返回 Corrupt → GlassApp 保持 `hydrated = false` →
         * `scheduleSave()` 的 `if (!hydrated) return` 让**此后所有改动都不落盘**。
         * 用户看到的是：设置全变默认，且收藏 / 建歌单 / 改设置全部静默丢失，
         * 只能手动点「重建」自救。
         *
         * 现在：非字符串元素**跳过而不是整份作废**。数据损坏应当只损失坏掉的那几项，
         * 不该连累整份设置与持久化能力 —— 这与本文件其他所有读取的容错口径一致。
         */
        private fun JSONArray.strings(): List<String> =
            (0 until length()).mapNotNull { i ->
                // 逐元素容错：非字符串（数字/对象/数组/null）只跳过该元素，
                // 而不是像旧的 `getString(i)` 那样抛异常导致**整份快照作废**。
                // 注意不能用 `opt(i) as? String`：JVM 单测里 android.jar 的
                // `isReturnDefaultValues = true` 会让 `get()` 返回 null，
                // 那样连正常数据都会被判成非字符串、全部丢掉。getString + runCatching
                // 在真机与单测里行为一致（真机抛 JSONException，单测返回默认值/抛同样的异常）。
                runCatching { getString(i) }.getOrNull()
            }

        private fun JSONObject.stringSet(key: String): Set<String> =
            optJSONArray(key)?.strings()?.toSet() ?: emptySet()

        private fun JSONObject.stringList(key: String): List<String> =
            optJSONArray(key)?.strings() ?: emptyList()

        // ── v2：JSON 编码 ──────────────────────────────────

        /**
         * 备份导出（D3）：当前快照 → JSON 文本。与快照同 schema（含 v 号），
         * 恢复时直接走 [decode] 的兼容链，零新增解析逻辑。
         */
        fun encodeForBackup(s: AppStateSnapshot): String = encode(s)

        /** 备份恢复（D3）：解析备份文件文本（含旧格式兼容），失败返回 null */
        fun decodeBackup(raw: String): AppStateSnapshot? = decode(raw)

        private fun encode(s: AppStateSnapshot): String = JSONObject().apply {
            put("v", VERSION)
            put("followCover", s.followCover)
            put("lyricEnabled", s.lyricEnabled)
            put("glassLevel", s.glassLevel)
            put("motionLevel", s.motionLevel)
            put("eqPreset", s.eqPreset)
            put("themeMode", s.themeMode)
            put("excludedFolders", JSONArray(s.excludedFolders.toList()))
            put("favorites", JSONArray(s.favorites.toList()))
            put("searchHistory", JSONArray(s.searchHistory))
            put("playedIds", JSONArray(s.playedIds))
            put(
                "userPlaylists",
                JSONArray().apply {
                    s.userPlaylists.forEach { p ->
                        put(
                            JSONObject().apply {
                                put("id", p.id)
                                put("title", p.title)
                                put("tracks", JSONArray(p.trackIds))
                            },
                        )
                    }
                },
            )
            put(
                "addedTracks",
                JSONObject().apply {
                    s.addedTracks.forEach { (id, tracks) -> put(id, JSONArray(tracks)) }
                },
            )
            put("hiddenPlaylists", JSONArray(s.hiddenBuiltInPlaylists.toList()))
            put("queueIds", JSONArray(s.queueIds))
            put("queueIndex", s.queueIndex)
            put("progressSec", s.progressSec.toDouble())
            put("currentSongId", s.currentSongId ?: JSONObject.NULL)
            put("songSort", s.songSort)
            put("shuffleOn", s.shuffleOn)
            put("repeatMode", s.repeatMode)
            put("playbackSpeed", s.playbackSpeed.toDouble())
            put("scanFilterShort", s.scanFilterShort)
            // 播放次数（v7）：id → 次数；类型 nullable 但 encode 侧来源恒为 state 的非空快照值，
            // 空表也写（结构稳定，解码侧 has() 区分「字段缺失=保留现有」与「显式空=如实清零」）
            put(
                "playCounts",
                JSONObject().apply { s.playCounts.orEmpty().forEach { (id, n) -> put(id, n) } },
            )
            // 自定义主题色（v7）：null 存 JSONObject.NULL，解码侧 isNull 判断
            put("customSeedArgb", s.customSeedArgb ?: JSONObject.NULL)
            // 队列语境标签（v8）：null 存 JSONObject.NULL（「来自『…』」展示）
            put("queueSource", s.queueSource ?: JSONObject.NULL)
            // 睡眠定时器（v9）：分钟档模式 + 到期时间戳；0 值照写（结构稳定，读侧 opt 默认值同型）
            put("sleepTimerMode", s.sleepTimerMode)
            put("sleepTimerDeadlineMs", s.sleepTimerDeadlineMs)
            // 音效链（v10）：响度归一 / 低音增强 / 虚拟环绕。
            //
            // **为什么压成一个嵌套对象而不是 5 个平铺键**：这 5 个值是一组状态，
            // 服务端收到的是整组覆盖（CMD_SET_AUDIO_FX 一次带全）。嵌套后「缺失」只有一种含义
            // （整组没设过 → 默认全关），不会出现「bassBoost 读到、bassLevel 缺失」这种半套状态；
            // 平铺 5 键则必须接受任意组合缺失，读侧要写 5 个 opt 默认值，且它们的组合不保证合法。
            //
            // 默认全关是硬要求：旧备份（≤v9）没有这段 → 解码走 AudioFxSettings() 默认值
            // （三项全关）→ 用户升级后听到的声音与升级前逐比特一致。
            put(
                "audioFx",
                JSONObject().apply {
                    put("loudnessNorm", s.audioFx.loudnessNorm)
                    put("bassBoost", s.audioFx.bassBoost)
                    put("bassLevel", s.audioFx.bassLevel)
                    put("virtualizer", s.audioFx.virtualizer)
                    put("virtualLevel", s.audioFx.virtualLevel)
                },
            )
            // 曲目指纹表（v10）：换机 re-match 的唯一输入。
            //
            // **为什么必须存**：曲目 id = "f" + 绝对路径，换机后路径全变，而 id 里推不出
            // 标题/艺术家/专辑/时长——没有这张表，恢复时只能按文件名硬碰，
            // 「用户改了文件名」或「文件被并入扁平目录」就彻底找不回来。
            //
            // 编码形态：每个曲目压成一个 4 元数组 [title, artist, album, durationSec]，
            // 而不是嵌套对象。理由是体积：万首曲库用对象形态多出约 4 倍键名开销
            // （每首约 60 字节 × 4 个键名 × 10000 首 ≈ 2.4MB 纯键名），而备份文件
            // 是用户要上传到网盘/发微信的东西。数组形态下每首约 40-120 字节。
            //
            // 空表也照写：结构稳定，读侧靠 has() 区分「字段缺失（≤v9 旧备份）」与
            // 「显式空表（新版本但曲库为空）」——两者行为一致（都退化为纯文件名匹配），
            // 但显式写出让将来排查问题时能一眼看出备份是哪个版本产生的。
            put(
                "trackRefs",
                JSONObject().apply {
                    s.trackRefs.forEach { (id, ref) ->
                        put(id, JSONArray().apply {
                            put(ref.title)
                            put(ref.artist)
                            put(ref.album)
                            put(ref.durationSec)
                        })
                    }
                },
            )
            // 照片背景（v11）：模式名 + 照片 uri。
            //
            // **只存 uri 不存图**：全屏照片解码后是 10MB 级位图，塞进快照会把几百 KB 的
            // JSON 撑到不可用，而且位图本来就不可序列化。uri 失效（用户删图/换相册）时
            // 解码侧返回 null，渲染回落极光——这条路径必须有，不能假定 uri 永远可读。
            put("backgroundMode", s.backgroundMode)
            put("backgroundPhotoUri", s.backgroundPhotoUri ?: JSONObject.NULL)
            // 视觉风格（v12）：全 App 的材质语言（液态玻璃 / 拟物）。
            // 存名字而不是序号——序号会在增删枚举成员时静默错位（同 glassLevel 口径）。
            put("visualStyle", s.visualStyle)
        }.toString()

        /**
         * JSON 优先；非 JSON（旧格式）走 legacy 解析迁移；损坏数据记日志后返回 null。
         *
         * P3-62：解析前先做 v 号前瞻——备份来自更新版本（v > VERSION）未来 schema 会被
         * decodeJson 的 opt 默认值静默拆解成半空快照，宁可判失败也不吞。
         */
        private fun decode(raw: String): AppStateSnapshot? {
            // v 号前瞻（P3-62）：JSON 格式才看 v；旧格式（v1）无 v 号直接走 legacy
            if (raw.trimStart().startsWith("{")) {
                val v = runCatching { JSONObject(raw).optInt("v", 0) }.getOrDefault(0)
                if (v > VERSION) {
                    Log.e(TAG, "snapshot from newer version (v=$v > $VERSION); refusing to decode")
                    return null
                }
            }
            // 两条分支都必须**兜住异常并降级为 null**，不能只包一条：
            // - decodeJson 里大量 `.optXxx` 本身不会抛，但 `JSONObject(raw)` 构造会
            //   （非法 JSON / 超大嵌套），且 stringSet/listOfPlaylists 这类辅助函数里有
            //   `getString` 之类的强类型读取，坏数据照样抛
            // - decodeLegacy 有 `require(size >= 15)`，旧格式被截断时必抛
            // 任何一条漏包，坏快照就会一路冒到调用方，表现为「一启动就闪退」——
            // 而快照损坏本身是可恢复的（三态读取会把它留档重建），绝不能让它变成崩溃。
            //
            // 注：这里曾出现过一处调试残留（把上面的 runCatching 去掉、只留注释
            // "TEMP-DEBUG: 让异常直接冒出来"），导致 else 分支的 `.getOrNull()` 类型不匹配、
            // **release 编译直接失败**。debug 分支当时因为另一处逻辑不同而侥幸能编过，
            // 属于典型的「只有 release 挂、最容易漏」的问题。恢复时两条分支一并写全。
            val snapshot = runCatching {
                if (raw.trimStart().startsWith("{")) {
                    decodeJson(JSONObject(raw))
                } else {
                    decodeLegacy(raw)
                }
            }.getOrNull()
            if (snapshot == null) Log.e(TAG, "snapshot decode failed; ignoring (len=${raw.length})")
            return snapshot
        }

        private fun decodeJson(o: JSONObject): AppStateSnapshot = AppStateSnapshot(
            followCover = o.optBoolean("followCover", true),
            lyricEnabled = o.optBoolean("lyricEnabled", true),
            glassLevel = o.optString("glassLevel", "Standard"),
            motionLevel = o.optString("motionLevel", "Standard"),
            eqPreset = o.optString("eqPreset", "Off"),
            themeMode = o.optString("themeMode", "Dark"),
            excludedFolders = o.stringSet("excludedFolders"),
            favorites = o.stringSet("favorites"),
            searchHistory = o.stringList("searchHistory"),
            playedIds = o.stringList("playedIds"),
            userPlaylists = o.optJSONArray("userPlaylists")?.let { arr ->
                // 与 strings() 同一容错口径（P1）：坏掉的**单个**歌单只跳过它自己，
                // 不能让整份快照作废。旧实现用 getJSONObject + getString("id") 严格读取，
                // 一个缺 id / 非对象的元素就抛异常 → 全 App 设置变默认 + 写盘冻结。
                // 同样用 runCatching 而不是 optJSONObject：JVM 单测的
                // isReturnDefaultValues 会让 opt* 返回 null，把正常数据也丢掉。
                (0 until arr.length()).mapNotNull { i ->
                    val p = runCatching { arr.getJSONObject(i) }.getOrNull() ?: return@mapNotNull null
                    val id = runCatching { p.getString("id") }.getOrNull()
                        ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    PlaylistSnapshot(
                        id = id,
                        title = p.optString("title", ""),
                        trackIds = p.optJSONArray("tracks")?.strings() ?: emptyList(),
                    )
                }
            } ?: emptyList(),
            addedTracks = o.optJSONObject("addedTracks")?.let { obj ->
                buildMap {
                    obj.keys().forEach { id -> put(id, obj.optJSONArray(id)?.strings() ?: emptyList()) }
                }
            } ?: emptyMap(),
            hiddenBuiltInPlaylists = o.stringSet("hiddenPlaylists"),
            queueIds = o.stringList("queueIds"),
            queueIndex = o.optInt("queueIndex", 0),
            progressSec = o.optDouble("progressSec", 0.0).toFloat(),
            currentSongId = o.optString("currentSongId").takeIf { o.has("currentSongId") && !o.isNull("currentSongId") },
            songSort = o.optString("songSort", "Title"),
            shuffleOn = o.optBoolean("shuffleOn", false), // 旧版本（≤v3）无此字段：走默认值零迁移
            repeatMode = o.optString("repeatMode", "Off"),
            playbackSpeed = o.optDouble("playbackSpeed", 1.0) // 旧版本（≤v4）无此字段：走默认值零迁移
                .toFloat().takeIf { it > 0f } ?: 1f,
            scanFilterShort = o.optBoolean("scanFilterShort", true), // 旧版本（≤v5）无此字段：走默认值零迁移
            // 播放次数三态：键缺失（≤v6 旧备份）→ null（恢复时保留现有计数不清零）；
            // 键存在（含显式空对象）→ 解析出 Map（空表 = 如实清零）
            playCounts = if (o.has("playCounts")) {
                o.optJSONObject("playCounts")?.let { obj ->
                    buildMap { obj.keys().forEach { id -> put(id, obj.optInt(id, 0)) } }
                } ?: emptyMap()
            } else null,
            customSeedArgb = o.takeIf { it.has("customSeedArgb") && !it.isNull("customSeedArgb") }
                ?.optInt("customSeedArgb"), // 旧版本（≤v6）无此字段：null 零迁移
            queueSource = o.takeIf { it.has("queueSource") && !it.isNull("queueSource") }
                ?.optString("queueSource"), // 旧版本（≤v7）无此字段：null 零迁移
            sleepTimerMode = o.optInt("sleepTimerMode", 0), // 旧版本（≤v8）无此字段：默认 0 零迁移
            sleepTimerDeadlineMs = o.optLong("sleepTimerDeadlineMs", 0L), // 旧版本（≤v8）无此字段：默认 0 零迁移
            // 音效链（v10）：旧版本（≤v9）无此字段 → 整组默认（三项全关，听感不变）。
            // 逐项 opt 默认值兜住「对象在但某个键缺失」的残缺写法；档位索引的越界由
            // AudioFxSettings.safeBassLevel / safeVirtualLevel 在**使用侧**钳制
            // （存进来的是不是越界值不重要，用的时候一定合法，不会被数组越界打断）。
            audioFx = o.optJSONObject("audioFx")?.let { fx ->
                AudioFxSettings(
                    loudnessNorm = fx.optBoolean("loudnessNorm", false),
                    bassBoost = fx.optBoolean("bassBoost", false),
                    bassLevel = fx.optInt("bassLevel", AudioFxSettings.DEFAULT_LEVEL),
                    virtualizer = fx.optBoolean("virtualizer", false),
                    virtualLevel = fx.optInt("virtualLevel", AudioFxSettings.DEFAULT_LEVEL),
                )
            } ?: AudioFxSettings(),
            // 曲目指纹表（v10）：换机 re-match 的输入。旧版本（≤v9）无此字段 → 空表零迁移，
            // 此时 SongRematch 退化为「只按文件名匹配」，仍然远好于旧实现「匹配不上就静默丢弃」。
            // 逐项容错：单个条目的数组残缺/类型错乱只丢弃该条，不让整份备份解码失败——
            // 指纹是「锦上添花」的数据，绝不能因为它坏而让用户的歌单/收藏一起读不出来。
            trackRefs = parseTrackRefs(o.optJSONObject("trackRefs")),
            // 照片背景（v11）：旧版本（≤v10）无此字段 → 默认极光 + 无照片，观感不变。
            // 模式名的合法性由 AppState.restore 的 valueOf 容错兜住（坏值回落极光），
            // 这里不重复校验 —— 背景是装饰，不能因为它让整份快照解码失败。
            backgroundMode = o.optString("backgroundMode", "Aurora"),
            backgroundPhotoUri = o.takeIf { it.has("backgroundPhotoUri") && !it.isNull("backgroundPhotoUri") }
                ?.optString("backgroundPhotoUri"),
            // 视觉风格（v12）：旧版本（≤v11）无此字段 → 默认液态玻璃，老用户升级观感逐像素不变。
            // 合法性由 AppState.restore 的 valueOf 容错兜住（坏值回落玻璃），这里不重复校验——
            // 风格是装饰，不能因为它让整份快照解码失败。
            visualStyle = o.optString("visualStyle", "Glass"),
        )

        /**
         * 解析曲目指纹表（见 [encode] 的 trackRefs 段）。
         *
         * 每条独立 runCatching：坏一条只丢一条。这是有意为之——备份文件可能经过
         * 各种中转（云盘、微信、编辑器），个别条目损坏时用户宁可「少几条文件名的匹配
         * 能力」，也不能接受「整份备份读不出来、歌单全丢」。
         */
        private fun parseTrackRefs(obj: JSONObject?): Map<String, SongRematch.TrackRef> {
            if (obj == null) return emptyMap()
            val out = HashMap<String, SongRematch.TrackRef>(obj.length() * 2)
            obj.keys().forEach { id ->
                runCatching {
                    val arr = obj.optJSONArray(id) ?: return@runCatching
                    out[id] = SongRematch.TrackRef(
                        title = arr.optString(0, ""),
                        artist = arr.optString(1, ""),
                        album = arr.optString(2, ""),
                        durationSec = arr.optInt(3, 0),
                    )
                }
            }
            return out
        }

        // ── v1（旧版）：\u001F 分字段 / \u001E 分集合项 / \u001D 分子字段，仅作迁移 ──

        private const val F = "\u001F"
        private const val I = "\u001E"
        private const val S = "\u001D"

        @Suppress("DEPRECATION")
        private fun decodeLegacy(raw: String): AppStateSnapshot {
            val f = raw.split(F)
            require(f.size >= 15) { "bad legacy snapshot" }
            fun set(i: Int) = f[i].split(I).filter { it.isNotEmpty() }.toSet()
            fun list(i: Int) = f[i].split(I).filter { it.isNotEmpty() }
            fun playlists(i: Int) = list(i).mapNotNull { item ->
                val p = item.split(S)
                if (p.size < 2) null else PlaylistSnapshot(p[0], p[1], p.getOrElse(2) { "" }.split(',').filter { it.isNotEmpty() })
            }
            fun tracks(i: Int): Map<String, List<String>> = list(i).mapNotNull { item ->
                val p = item.split(S)
                if (p.size < 2) null else p[0] to p[1].split(',').filter { it.isNotEmpty() }
            }.toMap()
            return AppStateSnapshot(
                followCover = f[0] == "true",
                lyricEnabled = f[1] == "true",
                glassLevel = f[2],
                motionLevel = f[3],
                eqPreset = f[4],
                themeMode = f.getOrElse(5) { "Dark" },
                excludedFolders = set(6),
                favorites = set(7),
                searchHistory = list(8),
                playedIds = list(9),
                userPlaylists = playlists(10),
                addedTracks = tracks(11),
                queueIds = list(12),
                queueIndex = f[13].toIntOrNull() ?: 0,
                progressSec = f[14].toFloatOrNull() ?: 0f,
                currentSongId = null, // 旧格式没有当前曲 id：恢复时按原索引兜底
            )
        }
    }
}

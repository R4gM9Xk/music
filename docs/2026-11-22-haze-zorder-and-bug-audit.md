# 飞行一次后迷你条变不透明：根因与全量缺陷审计

日期：2026-11-22
方式：**纯读码**（未启动模拟器、未跑 gradle）。所有结论均标注了可复核的 file:line。

---

## 一、用户报告的缺陷（P0）：飞行一次后迷你条「变回不透明」

### 结论

不是模糊半径、不是 tint 浓度、不是退化路径 —— 是 **haze 采样图层的 z 序在飞行后被反转了**，
导致迷你条模糊到的是「盖在内容之上的不透明极光」，而不是「内容列表」。

一句话机制：**根极光在 `recede == 1f` 时被卸载，退出飞行时重新组合，于是它的
`HazeArea` 被 `addArea` 追加到列表末尾；两个 `hazeSource` 都用默认 `zIndex = 0f`，
稳定排序保持插入序 → 极光排到了内容之后 → 采样时极光画在内容之上（全屏不透明）
→ 模糊结果是一片纯色渐变 → 玻璃读作不透明板。**

### 证据链

**1. 根极光是条件组合的**（`GlassApp.kt:1295-1319`）

```kotlin
val rootAuroraVisible by remember { derivedStateOf { recede < 1f } }
if (rootAuroraVisible && !photoActive) {
    Box(Modifier.fillMaxSize().hazeSource(appHazeState)) {   // :1312  ← 极光采样区
        ... AuroraBackground() / SkeuomorphBackground()
    }
}
```

播放页完全打开时 `recede == 1f` → 这段**整个离开组合**。退出飞行时
`recededForExit`（`:1234-1236`）让 `recede` 回落到 0 → `rootAuroraVisible` 翻真
→ 极光 Box **重新组合** → 一个**新的** `HazeSourceNode` → `onAttach()` 执行
`state.addArea(area)`。

**2. `HazeState` 的 area 是插入序列表**（haze 1.6.10 `Haze.kt:38-56`）

```kotlin
private val _areas = mutableStateListOf<HazeArea>()
val areas: List<HazeArea> get() = _areas.toList()
internal fun addArea(area: HazeArea) { _areas += area }      // 追加到末尾
internal fun removeArea(area: HazeArea) { _areas -= area }
```

内容区的 `hazeSource`（`:1341`）**全程组合**，它的 area 一直在列表里。
所以极光重挂后列表顺序从 `[极光, 内容]` 变成 `[内容, 极光]`。

**3. 排序按 zIndex，而两个源都用默认 0f**（`HazeEffectNode.kt:450-471`）

```kotlin
state?.areas.orEmpty()
    ...
    .toMutableList()
    .apply { sortBy(HazeArea::zIndex) }     // 稳定排序：zIndex 相同则保持插入序
```

全仓 `hazeSource(` 共 **8 处实际调用**（另有 1 处出现在 `PhotoBackground.kt:32` 的注释里），
**没有一处传 `zIndex`**（已 grep 确认）：

```
GlassApp.kt:1312   .hazeSource(appHazeState)        ← 极光（后挂）
GlassApp.kt:1341   .hazeSource(appHazeState)        ← 内容（常驻）
GlassApp.kt:1759   .hazeSource(playerHaze)
PlayerScreen.kt:1208 / :1257, SearchScreen.kt:173, PlaylistDetailScreen.kt:244 / :303
```

**4. 采样时按该顺序依次 `drawLayer`，后画的覆盖先画的**（`BlurEffect.kt:143-176`）

```kotlin
layer.record(size = scaledLayerSize) {
    ...
    for (area in node.areas) {          // 顺序 = 上面 sortBy 的结果
        ...
        drawLayer(areaLayer)            // 后画的在上层
    }
}
```

**5. 极光底色是不透明的**（`AuroraBackground.kt:74-78`、`GlassTheme.kt:118-123`）

```kotlin
val baseBrush = Brush.linearGradient(listOf(palette.deep, palette.deep2), ...)
onDrawBehind { drawRect(baseBrush) }     // alpha = 1.0
```

`deep` / `deep2` 由 `hsvColor(...)` 生成，alpha 恒为 1。所以极光 area 一旦画在内容 area
之上，**内容被完全遮死**，模糊采样到的就是一片平滑渐变。对平滑渐变做高斯模糊 ≈ 它本身
→ 玻璃里看不到任何背后内容 → 观感就是「不透明」。

### 为什么「飞行一次」才出现、且之后一直不复原

| 时刻 | `_areas` 顺序 | 采样结果 | 观感 |
|---|---|---|---|
| 冷启动 / 首次进入 | `[极光, 内容]` | 内容在极光之上 | ✅ 通透，能看见雾化的列表文字 |
| 进入播放页（`recede→1`） | 极光 area 被 `removeArea` | — | 播放页用自己的 `playerHaze`，不受影响 |
| 退出飞行（`recede→0`） | `[内容, 极光]` ← **反转** | 极光盖住内容 | ❌ 不透明板 |
| 之后稳态 | 保持 `[内容, 极光]` | 同上 | ❌ 一直不透明 |

只有进程重启（全新组合、极光先组合）才会恢复。这与用户描述
「经过一次飞行转场后，min 条就会变回不透明」**逐字吻合**。

### 一个可证伪的旁证：照片模式下不会复现

这条根因有一个很强的预测力——**照片背景模式下这个 bug 不应出现**，因为结构不同：

- 极光模式：极光是一个**独立源**（`:1312`），内容区是**另一个源**（`:1341`）→ 双源 → 可反转。
- 照片模式：`rootAuroraVisible && !photoActive` 为假 → 根极光**根本不组合**；
  而照片被放在**内容区那个源之内**（`:1348-1355`，符合 `PhotoBackground.kt:31-33`
  写下的约定「照片与内容区必须在同一个 `.hazeSource` 容器里」）→ **单源** → 无从反转。

所以：**如果用户在「照片背景」下反复进出飞行，迷你条不会变不透明；切回极光背景后
进出一次，立刻变不透明** —— 这条对照实验只要两次点击就能做，且不需要模拟器，
是最省事的确认方式。它同时反证了「模糊半径 / tint / 退化路径」这类猜测
（那些与背景模式无关，两种模式下都会同样表现）。

### 为什么之前没暴露

`2ba8819` 之前迷你条自带 `GlassSurface(blur = Hi, scrim = glassVeil())`，
`glassVeil()` 是一层实打实的黑 32% / 白 62% 内衬（`Glass.kt:124-128`），
它压在模糊结果上，把「采样内容差」这件事掩盖掉了。重设计把迷你条改成
`blurVeil = BlurVeilKind.Chrome`，并且**在 blurVeil 生效时显式跳过 scrim**
（`Glass.kt:579`）：

```kotlin
if (scrim != null && !(blurVeil != null && hazed)) m = m.background(scrim)
```

于是玻璃 100% 依赖「模糊采样对不对」。采样一错，没有任何遮罩兜底，
缺陷立刻可见。

**准确的归因**：z 序缺陷本身是**既有的**（`2ba8819^` 里极光就已经是独立源、
内容也是独立源，结构完全相同），重设计并没有「制造」它。重设计做的是**撤掉了兜底**：
旧的 `glassVeil()` 32% 黑内衬让「糊错对象」看起来像一块偏暗的玻璃，新的
`blurVeil` 配方把内衬整体去掉、把遮挡职责全交给模糊。**一个一直被掩盖的缺陷，
在兜底被撤掉后立刻显形** —— 所以用户感觉是「重设计之后才出现的」。

### 修复建议（按优先级）

**方案 A（推荐）：把极光与内容收进同一个 `hazeSource`，从结构上消灭双源**

照片模式已经证明这个形状是对的（`PhotoBackground.kt:31-33` 明文要求「照片与内容区
必须在同一个 `.hazeSource` 容器里」），而极光模式恰好漏了这一步。改法与
`GlassApp.kt:1312` / `:1341` 的结构合并等价：

```kotlin
Box(Modifier.fillMaxSize().hazeSource(appHazeState)) {
    if (!photoActive && state.visualStyle == VisualStyle.Skeuomorph) SkeuomorphBackground()
    else if (!photoActive) AuroraBackground()
    // 照片 / 内容都放在同一个源里
    ...
}
```

单源之后**顺序问题不复存在**，且与照片模式、`PlayerScreen` 的形状统一。
代价：`rootAuroraVisible` 的「播放页盖住后停表」优化需要保留（把极光换成
`if (rootAuroraVisible)` 的条件绘制，而不是条件组合源本身）。

**方案 B（最小改动）：给极光源一个更低的 `zIndex`**

```kotlin
Box(Modifier.fillMaxSize().hazeSource(appHazeState, zIndex = -1f))   // 极光
Box(Modifier.fillMaxSize().hazeSource(appHazeState, zIndex = 0f))    // 内容
```

排序后与组合顺序解耦，重挂多少次都不会反转。**但要注意一个副作用**：
`HazeEffectNode.kt:464` 对「位于某个源子树内部的 effect」用
`area.zIndex < ancestorSourceNode.zIndex` 过滤。改成 `-1/0` 之后，
内容区内部的玻璃（如曲库页搜索胶囊）会从「采样为空」变成「只采到极光」。
这大概率是改善（原先等于没有背景可糊），但属于行为变化，需要一并目视确认。
**不要反过来给内容源设 `zIndex = 1f`** —— 那会让内容区内部所有玻璃的
`ancestorSourceNode.zIndex` 变成 1，从而把极光（0）也纳入采样，同时把内容自身
排除，效果不可控。

### 复核方法（无需模拟器）

打开 haze 日志（`HazeLogger`）后连续做一次进出飞行，观察
`Background Areas observing:` 打印出的列表顺序：飞行前是 `[aurora, content]`，
飞行后变成 `[content, aurora]` 即为确诊。

---

## 二、其他缺陷

### P0 / P1

**1. `AppState.kt:1361` — 刚设的分钟定时被下一次 `syncEngineModes` 撤销**（P1，已确认）

```kotlin
private fun sleepTimerMinutesForEngine(): Int? {
    if (sleepTimerNeedsCancel) return 0        // ← 先看陈旧的一次性撤销标记
    if (sleepTimerMode <= 0) return null
```

`restore()` 在 `:1862` 置 `sleepTimerNeedsCancel = snapshot.sleepTimerMode < 0`，
而 `setSleepTimer()`（`:2538-2547`）**只写 `sleepTimerArmed`，从不清理这个标记**。
于是「Activity 重建前开过播完档」→ 重建后用户选「15 分钟」→ 服务端协程起来了
→ 下一次 `startCurrent → syncEngineModes`（`:1296-1300`）算出 `minutes = 0`、
`stamp = (gen, 0L)` ≠ `sleepTimerArmed = (gen, deadlineMs)` → 下发 `setSleepTimer(0)`。
**面板仍在倒计时，实际永不暂停。**

**2. `AppState.kt:2232-2260` — 从队列/详情/搜索点歌不会清「播完当前首」回显**（P1，已确认）

`next()`（`:2300`）与 `prev()`（`:2347`）都调 `cancelOneShotSleepTimer()`，
但 `playSong()` 没有。服务端在 `MusicPlaybackService.kt:407-414` 对**任意**
transition 消费旗标（`if (stopAfterCurrent) { stopAfterCurrent = false; ... }`），
所以从列表里点一首歌就把旗标吃掉了，UI 却继续显示「播完当前首 · 已开启」。
**音乐整夜不停**，且这个陈旧的 `-1` 会被 `snapshot()` 写进快照，下次 `restore()`
再触发一次 P1-1 的撤销。

**3. `ReplayGainParser.kt:39-40` — 钳位宽了 10 倍（±240 dB 而非 ±24 dB）**（P1，已确认）

```kotlin
private const val MIN_GAIN_MB = -24_000 // 注释写 -24 dB
private const val MAX_GAIN_MB =  24_000 // 注释写 +24 dB
```

mB 单位下 ±24 dB 应为 `±2_400`（`ReplayGainParserTest.kt:71` 自己就断言了
`+24.00 dB == 2_400`，与 `:69-70` 的「±240 dB」互相矛盾）。
现在 `+300 dB` 会被钳到 `24_000`（= +240 dB）原样交给
`LoudnessEnhancer.setTargetGain`。`ReplayGainParserTest.kt:57-63` 把错误值
写成了断言，所以测试也拦不住。**一个损坏标签 = 极端增益，而不是「不补偿」。**

**4. `MusicPlaybackService.kt:802-804` — 开启响度归一时套用了上一首的增益**（P1，已确认）

```kotlin
if (loudnessJustEnabled && currentTrackGainMb == null) {
    scheduleTrackGainRead(...)     // 只有缓存为 null 才重读
}
```

`currentTrackGainMb` 只在 `scheduleTrackGainRead`（`:861`）里清空，而切歌时仅在
`audioFxSettings.loudnessNorm` 为真才调用它（`:387`）。所以「响度关着的时候切了几首歌」
→ 缓存里还是旧歌的值 → 一开启就把旧歌增益套到当前曲，`le.setTargetGain` 直接生效。
**当前曲音量突跳，直到下一次切歌才自愈。**

**5. `MediaControllerEngine.kt:446`（+ `:360-382`）— 最多 48 次封面解码/JPEG 压缩在主线程**（P1，已确认）

`withArtwork` 用 `order.take(CoverArtBitmap.MAX_ATTEMPTS)`，`MAX_ATTEMPTS = 48`
（`CoverArtBitmap.kt:59`）。预算 `break` 只约束**字节数**，不约束**尝试次数**：
封面缺失或很小的队列照样跑满 48 次 `BitmapFactory.decode` + `compress`。
`loadQueue` 由 `AppState.startCurrent` 在 UI 线程同步调用。
**点播放/切歌卡 0.3–1 s，低端机有 ANR 风险。**

**6. `SettingsStore.kt:369` — 一个非字符串元素就让整份设置变成「损坏」并冻结写盘**（P1，已确认）

```kotlin
private fun JSONArray.strings(): List<String> = List(length()) { getString(it) }
```

全文件其他读取都用 `opt*`，唯独这里是严格 `getString`。任一元素不是字符串 →
抛异常 → `decode()` 的 `runCatching` 返回 null → `readResult()` 返回 `Corrupt`
→ `GlassApp.kt:520-526` 保持 `hydrated = false` → `scheduleSave()` 的
`if (!hydrated) return`（`AppState.kt:1391`）让**此后所有改动都不落盘**。
**恢复一份被第三方工具改过的备份后，设置全变默认，且收藏/建歌单/改设置全部静默丢失。**

### P2

**7. `HazeGlass.kt:310` — `CHROME_BLUR_RADIUS = 26.dp` 是死代码**（P2，已确认）

全仓仅此一处出现（grep 确认），`blurVeil` 走的是 `BlurVeilKind.radius`
（12/14/10 dp）。但它的 KDoc 大段论证「chrome 半径取 26dp」，与现行 12dp 直接矛盾——
留着会误导后续调参。

**8. `Chrome.kt:616` — 传了 `scrim = glassVeil()` 但被静默忽略**（P2，已确认）

`Glass.kt:579` 在 blurVeil 生效时跳过 scrim，所以这个参数在正常设备上完全无效，
只有退化路径才生效。调用点读起来像是「迷你条有内衬」，实际没有。建议显式传 `null`
并注明由 `blurVeil` 的 tint 承担（`Glass.kt:449-450` 的 KDoc 本来就要求调用方这么做）。

**9. `AppState.kt:558-618` — 导航快照漏存设置分组与搜索滚动位置**（P2，已确认）

`navigationState()` 没有 `settingsGroup` / `settingsReturnGroup` / `searchScrollIndex` /
`searchAlbumsExpanded` 的槽位。改系统字号（必重建）后：设置页被弹回首页、
搜索列表回到顶部、专辑区收起。

**10. `PlayerScreen.kt:296-298` — 舞台手势没有纵向主导判定**（P2，已确认）

只累加 `totalDx`，一次以纵向为主、横向漂移 ≥24dp 的拖动会被判成 seek。
**在封面上上下滑动会意外跳 ±10 秒。**

**11. `PlayerScreen.kt:322-334` — seek 提示不读钳位后的真实结果**（P2，已确认）

`AppState.seekBy` 返回钳位后的目标（KDoc 明确说是给 UI 反馈用的），调用点丢弃返回值。
**0:03 时向左滑仍显示「-10s」，实际只退了 3 秒。**

**12. `MusicPlaybackService.kt:944-959` — 淡出被中途打断时会晚一个 `FADE_MS` 才暂停**（P2，已确认）

注意边界：`delay(totalMs - FADE_MS)` 已把时间点推到 deadline−10s，所以
「起渐弱时已暂停」那条路径（`:990-994` 立刻返回 false）**恰好**在 deadline 落地，
是对的。真正晚的是**渐弱进行到一半被打断**（`:1002` 的 `fadeAborted`）：
此时已经过去 `elapsed`，再 `delay(FADE_MS)` 就把暂停推到 `deadline + elapsed`，
最多晚 10 秒。修法：把剩余时长按已消耗量扣减，而不是固定补一个 `FADE_MS`。

**13. `DesktopLyricsController.kt:130-166` — 外部改路径时仍渲染上一首的歌词一行**（P2，已确认，范围窄）

正常切歌是安全的：`onMediaItemTransition → onTrackChanged → reloadLyrics`
（`:343-349`）**同步**换掉 `lines`，下一 tick 已是新词。只有「路径被外部改变、
但没有 transition 回调」这一条路（跨设备续播、引擎重建，`:164-166`）会出现：
tick 先用旧 `lines` 算出文本并启动淡出，之后才 `reloadLyrics`。
**约 250ms 的旧词**，范围比「每次切歌」小得多。

**14. `MusicPlaybackService.kt:285-289` — 悬浮窗权限被收回后仍报成功**（P2，已确认）

`desktopLyrics.show()` 返回 false 时被忽略，命令仍回 `RESULT_SUCCESS`；
`GlassApp` 只在开关时校验权限，重连回放不校验。
**设置页仍显示「桌面歌词已开启」，但没有任何窗口，也没有提示。**

---

## 二·补、UI / 列表层（第三轮审计，已逐条复核）

以下 7 项来自子代理的 UI 审计，但**全部经我重新核算**后才并入；其中 1 项被我降级、
2 项被我改判（见每项的「复核」标注）。

### U1（P1）：队列拖拽的目标槽位整体偏移约 2 行 —— 长按不动也会移动歌曲

`ReorderableLazyList.kt:117` 的 `fingerListY()` 是**段内相对**坐标
（`dragFrom` 由 `Sheet.kt:1196` 传入的是 `upcomingIndex`，即「接下来」段内下标），
但 `updateTarget()`（`:120-125`）又减去了**绝对**内容坐标 `sectionTopPx`：

```kotlin
internal fun fingerListY(): Float =
    dragFrom * rowPx + touchInRow + dragOffset + (listOffsetPx() - scrollStart)   // 段内相对
internal fun updateTarget() {
    val center = fingerListY() - touchInRow + rowPx / 2f
    val sectionIndex = ((center - sectionTopPx) / rowPx).toInt()                 // ← 多减一次
```

**对照组就是同仓的非懒版** `ReorderableList.kt:137`，它算的是 `(center / rowPx)`，
**不减** `sectionTopPx`。两者语义应当一致，懒版多减了一次。

实算（`SongRowHeight = 64dp`，`SheetSectionLabelHeight = 30dp`）：

| safeIndex | `sectionTopPx` | 等效行数 | 长按「接下来」第 3 行松手 → 实际落点 |
|---|---|---|---|
| 0 | 30+64+30 = **126dp** | 1.97 行 | `3 → 1` |
| 20 | 30+20×64+64+30+30 = **1434dp** | 22.4 行 | 全部钳到 `0` |

**症状**：在「接下来」段长按第 3 行、**手指完全不动**就松手，队列会静默把这首歌
上移两格（`endDrag` 只判 `target == from`，见 `:157`）；已播曲目较多时，
任何拖拽都只能落到段首。**队列重排没有撤销**，用户只能自己拖回来。

**为什么是必然而不是「抖动偶发」**：自动滚动协程 `LaunchedEffect(state.dragFrom)`
（`:288-308`）每帧都无条件调 `state.updateTarget()`（`:307`，在 `if (dtSec > 0f)`
之外）。所以起拖后的**第一帧**目标槽位就已经被算错并写入 `dragTarget`，
与手指是否移动无关——只要长按后松手，就必然按错误槽位提交。

**修法**：`updateTarget()` 里的 `center` 已是段内相对坐标，不应再减 `sectionTopPx`；
与 `ReorderableList.kt:137` 对齐成 `(center / rowPx).toInt()` 即可。
若保留 `sectionTopPx`，则 `fingerListY()` 必须改用绝对下标，二者只能选一边。

**复核**：子代理标 P1，我确认 P1。它给的「前缀 124dp」我实算为 126dp，
结论不变。另外它提到的「段头 32dp vs 常量 30dp」的 2dp 漂移属同一处常量失配，
不单列。

### U2（P1，条件触发）：添加歌曲面板用裸 id 作 LazyColumn key，未去重

`ActionsSheet.kt:678`：

```kotlin
items(songs, key = { it.id }) { song ->
```

`songs` 来自 `state.sortedSongs()` → `visibleLibrary()`（`AppState.kt:3220-3232`），
**全程没有 `distinctBy`**。而本仓其他所有列表都显式做了这一步，且注释点名了崩溃：

- `LibraryScreen.kt:280-284`：「key 必须唯一，重复 id 会直接抛
  `IllegalArgumentException` 崩溃……不能只有搜索自保、曲库裸奔」
- `SearchScreen.kt:95-98`（P3-40 同款）
- `PlaylistDetailScreen.kt:302`

**症状**：曲库中出现两条同 id 记录时，打开「添加歌曲」面板直接崩溃
（`Key "…" was already used`）——面板打不开，且没有降级路径。

**复核**：子代理标 P0。我**降为 P1（条件触发）**：id = `"f" + 绝对路径`
（`MediaLibrary.kt:382`），只有 MediaStore 返回重复路径才会撞上，不是无条件崩溃。
但它是全仓唯一漏掉这道防御的列表，属明确的一致性缺口。

### U3（P2）：`GlassSheetLazy` 扣减的面板骨架高度已过期 10dp

`Sheet.kt:425`：

```kotlin
val chromeDp = 48 + 12 + 16 + 4 + 38 // navbar + padTop + padBottom + 把手 + 标题
```

与实际骨架对不上：内容列 `top = 4.dp`（`:672`）、把手 `.height(20.dp)`（`:701`）、
标题 Heading LH22 + `top 12` + `bottom 6` = 40dp（`:730-737`）。
实际应为 `4+20+40+16+48 = 128dp`，常量仍是 118dp。

**症状**：LazyColumn 被声明得比卡片实际裁剪区高 10dp，最后一行底部被卡片边缘切掉、
脚注条与之重叠——正是该常量存在的目的（`:412-415` 记录了上一次同类事故）。

**复核**：确认 P2。这是纯常量失配，无争议。

### U4（P2）：添加歌曲面板的搜索键是死键

`ActionsSheet.kt:661-665` 没有传 `onSearch`，而 `Field.kt:97` 默认
`imeAction = ImeAction.Search`、`Field.kt:145-148` 只在 `onSearch != null` 时接线：

```kotlin
keyboardActions = KeyboardActions(
    onSearch = { onSearch?.invoke() },     // null → 什么都不做
    onDone = { onSearch?.invoke() },
)
```

**症状**：键盘右下角显示放大镜，按下去毫无反应，键盘也不收起。这是全 App 唯一
「本身就是一个搜索框」的面板，死键恰好落在最该工作的地方。

### U5（P2）：两处破坏性/退出动作的点击热区偏小（约 36×24dp）

两处都是「文字 + 小 padding」的可点区，实算下来仍低于本仓自定的 44dp 下限：

- `Sheet.kt:1167-1177`「清空」：`CaptionMedium` 两字 ≈24×16dp + `padding(6dp,4dp)`
  → **≈36×24dp**。这是面板里**丢弃整个待播段**的动作。
- `SearchScreen.kt:164`「取消」：两字 ≈26×18dp + `padding(4dp)`
  → **≈34×26dp**。这是搜索页唯一的退出通道。

对照同文件里被显式保护的写法：`Sheet.kt:1245` 的撤销键与 `SearchScreen.kt:217` 的
「清空搜索历史」都用了 `.sizeIn(minWidth = 44.dp, minHeight = 44.dp)`，注释里也写明
「用 sizeIn 而不是加大 padding」。**改法照抄这两处即可。**

**复核（我改判了子代理的机制）**：子代理称「padding 在 clickable 之后，所以落在
触摸节点之外、热区不扩大」——**这条是错的**。Compose 的修饰符链左外右内，
`.clickable().padding()` 中 clickable 在外层，其命中区**包含**内层 padding，
这正是「小视觉、大热区」的惯用写法。所以缺陷不是「padding 无效」，而是
**padding 太小、加起来仍不到 44dp**。结论仍是 P2，但理由必须改对——
否则会有人按错误理由去「修」（把 padding 移到 clickable 之前），反而让热区变小。

### U6（P2，疑似）：设置页下拉浮层没有向上翻转/边界钳制

`SettingDropdown.kt:198-206` 恒为 `offset = IntOffset(0, triggerHeightPx + gapPx)` +
`Alignment.TopEnd`，不测窗口底部剩余空间。靠下的行（如外观组第 7 行「动效强度」）
展开约 180dp 的浮层时会越过屏幕下沿，末尾选项不可见也不可点。
**复核**：机制确认，但是否越界取决于行位置与窗口高度，标**疑似**，需真机确认。

### U7（P2，疑似/潜伏）：曲库列表的 `remember` 键漏了 `excludedFolders`

`LibraryScreen.kt:153`：`remember(state.library, state.songSort, state.scanFilterShort)`
→ `state.sortedSongs()`，而 `sortedSongs()` → `visibleLibrary()` **还会**按
`excludedFolders` 过滤（`AppState.kt:3228`）。`SearchScreen.kt:90-94` 同款。

**复核**：机制成立，但**潜伏**——改排除目录必须进设置页，而 `GlassApp` 的
`AnimatedContent` 换屏会销毁曲库组合，回来时 remember 自然重算。只有「曲库与设置
同屏」这类未来改动才会显形。**标潜伏，不建议现在改**（应改的是让它与
`scanFilterShort` 同款入键，属清理而非修 bug）。

---

## 三、未验证 / 需要真机确认

- **P0 的像素级验证**：需要真机（模拟器 SwiftShader 下 haze 退化为零模糊，
  无法判定通透度——见 `docs/2026-11-08-emulator-full-test.md`）。
  代码层证据已完整，建议按上面「复核方法」用 haze 日志确认顺序。
- 播放器 `insertWithShuffleFix`（`MusicPlaybackService.kt:560`）在
  `addMediaItems` 前读 `current` 索引，所有现存调用点都插在当前索引之后，
  故当前无实际影响，不列为缺陷。

---

## 四、优先级建议

| 优先级 | 项 | 理由 |
|---|---|---|
| 立即 | P0 haze 双源 z 序 | 用户直接报告的观感回归；方案 A 改一处结构即可根治 |
| 立即 | **U1 队列拖拽偏移** | 长按不动就改队列、且无撤销——数据被静默改坏 |
| 立即 | P1-1 / P1-2 定时 | 定时静默失效是「用户以为安全、实际整夜外放」 |
| 立即 | P1-3 ReplayGain 钳位 | 一行常量，且测试把错值固化了 |
| 本迭代 | P1-4 / P1-5 / P1-6 | 音量突跳、主线程卡顿、设置静默丢失 |
| 本迭代 | U2 添加歌曲 key 去重 | 一行 `distinctBy`，补齐全仓一致性 |
| 排期 | U3 / U4 / U5 / U6 | 常量失配、死键、热区、浮层越界 |
| 不做 | U7 潜伏项 | 现有导航结构下不可达，改它属清理 |

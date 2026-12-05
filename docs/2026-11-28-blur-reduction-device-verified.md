# 底部 Chrome 模糊降低（第六~八轮）· 真机验证

日期：2026-11-28
设备：一加 13（PJZ110，1440×3168 @640dpi，font_scale 1.0）
触发：用户连续要求「再次降低模糊程度」→「能再压低一点吗」
最终：用户确认「效果 OK」

---

## 一、最重要的发现：`HazeInputScale` 的语义被我搞反过一次

第六轮我改出过一个**方向性错误**，用户立刻察觉「不是我感觉文字的模糊程度上升了」。
根因是对 haze 1.6.10 `inputScale` 的理解反了。

### 反编译结论（`HazeEffectNodeKt.calculateInputScaleFactor`）

`inputScale` 是**降采样比例 s**：先把背景缩到 s 倍再模糊，最后放大回原尺寸。
所以屏幕上的**表观模糊 = radius / s**：

| `HazeInputScale` | s | 表观模糊 | 说明 |
|---|---|---|---|
| `None` | 1.0 | **= radius** | 全分辨率，最轻 |
| `Auto` + radius < 7dp | 1.0 | = radius | Auto 的轻档 |
| `Auto` + radius ≥ 7dp + progressive/mask | 0.5 | **= 2 × radius** | 默认常见路径 |
| `Auto` + radius ≥ 7dp 无 progressive/mask | 0.3334 | **= 3 × radius** | 默认最重路径 |
| `Fixed(0.5f)` | 0.5 | **= 2 × radius** | 我误用的那个 |

我第六轮写的是「`Fixed(0.5f)` 让半径 1:1 生效」——**完全相反**，它是把模糊放大一倍。
当时的实测数据立刻暴露了这一点（条内高频能量 2.23 → **0.56**，越低越糊），
只是我先把它误读成「修正生效」，直到用户反馈才回头查。

**教训**：`inputScale` 是「背景降采样比例」，不是「效果强度系数」。数值越小越糊。

---

## 二、真机 A/B 数据（同一主题、同一位置、同一算法）

测量口径：条内 3×3 均值滤波残差（高频能量 hf）。
- hf **越低** = 文字笔画残留越少 = **越糊**
- hf **越高** = 笔画越清晰 = **越不糊**

| 版本 | inputScale | 表观模糊 | mini hf | nav hf | 用户判断 |
|---|---|---|---|---|---|
| 12dp Auto（原始） | Auto → 0.5 | ≈24dp | 2.23 | 1.85 | 起点 |
| **8dp Fixed(0.5)**（错） | Fixed 0.5 | **≈16dp** | **0.56** | **0.58** | **「模糊上升了」** |
| 12dp None | None | 12dp | 2.24 | 2.20 | 「压到 8dp」 |
| 8dp None | None | 8dp | 2.28 | 2.24 | 「能再压低一点吗」 |
| **6dp None**（最终） | None | **6dp** | 2.28 | 2.18 | **「效果 OK」** |

关键读法：
- 错误版本 0.56 与所有正确版本（2.2+）差了一个数量级 —— 那不是「略微更糊」，
  而是**文字被彻底抹成均匀色块**（用户能一眼看出）。
- 12dp / 8dp / 6dp 的 hf 值非常接近（2.18–2.28），说明**高频能量已触到测量下限**：
  剩下的是 chrome 自身文字与噪声，背景笔画残留已不是主导项。
  也就是说 6dp 与 8dp 的差别主要在**低频结构**（背景轮廓可见度），不在高频。

---

## 三、最终配方

`core/ui/.../components/HazeGlass.kt`：

```kotlin
private val BlurVeilKind.radius: Dp
    get() = when (this) {
        BlurVeilKind.Chrome -> 6.dp     // 迷你条 / 导航胶囊
        BlurVeilKind.Panel  -> 8.dp     // 队列 / 动作面板
        BlurVeilKind.Popup  -> 5.dp     // 设置页下拉浮层
    }

// blurVeil() 内：
this.inputScale = HazeInputScale.None        // s=1.0，表观模糊 = radius
```

三个表面（chrome / 面板 / 下拉浮层）共用同一份 `blurVeil` 实现，差别只在档位参数。
遮挡职责全部交给模糊，**不叠 scrim**（仅 haze 退化路径兜底）。

### 6dp 是实用下限（实测 + 推导双重确认）

1. **文字会重新可读**：6dp 时 σ ≈ 2px，而列表标题 15sp SemiBold 在 640dpi 下
   笔画宽约 4–5px。再降一档（4dp）σ ≈ 1.3px，笔画会重新分离成能认出的字。
2. **采样窗瑕疵**：haze 的采样窗外扩 `Rect.inflate(r)` 在 6dp 时只剩 12dp 量级，
   已接近迷你条内边距（12dp），再小会出现「中间糊、上下沿清晰」的条带。

**若后续还要更透**，正确路径是降 `veilTint` 浓度（改明度、不碰模糊核），
而不是继续压半径。这条已写进 `radius` 的 KDoc。

---

## 四、飞行替身同步（三处都必须一致）

`app/.../ui/PlayerFlightOverlay.kt` 的 `FlightGlassPanel`：

```kotlin
blurRadius = lerp(6.dp, 26.dp, t)            // 起点对齐 chrome 档，终点对齐 Liquid 真身
this.inputScale = HazeInputScale.None        // 必须与真身同源
```

三处任一不同源都会在 420ms 飞行途中产生可见跳变：
- **半径**不同源 → 起飞第一帧模糊量跳变
- **inputScale** 不同源 → 更隐蔽：两端半径都对，但降采样比例不同，整段飞行的
  模糊量是错的（Auto 会因「挂了 progressive」取 0.5，表观翻倍）

---

## 五、验证

- `:app:assembleDebug`：BUILD SUCCESSFUL（APK 41,016,351 bytes）
- `:core:ui:testDebugUnitTest`：**181/181 通过**
- `:app:lintDebug`：**0 error**
- 真机：深色 / 浅色双主题目视 + 像素量化，用户确认「效果 OK」

## 六、证据文件

`project/.tmp/device-verify/`：
- `AB-3way.png` — 12dp Auto / 8dp Fixed(错) / 12dp None 三联对比
- `AB-8-vs-6.png` — 8dp None vs 6dp None 对比
- `base-12dp-dark.png`、`v7-8dp-dark.png`、`v8-6dp-dark.png`、`new-none-dark.png`
- `energy.py`、`ab3.py` — 测量脚本

## 七、环境

真机当前为**浅色主题**（测试过程中切换过），`font_scale` 1.0。
如需恢复深色，App 内右上角主题按钮切换即可。

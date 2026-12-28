# 设计说明

说明主要设计取舍与实现约束。

## 为什么用 SPI 而不是直接依赖 XServer

几个分支的 `XServer` 类不在同一个包下。bionic 系是 `com.winlator.cmod.xserver.XServer`，
上游是 `com.winlator.xserver.XServer`。就算源码内容一模一样，对 Java 来说也是两个不同的
类，一个库不可能同时依赖两个。

早先的做法是定义一个桥接接口，让宿主实现。这个方向是对的，但接口设计得偏窄——只有一个
`sendKeyEvent(code, keysym, pressed)` 加上 `getKeySym` / `setKeySym`，实际上把"桩键复用"
这一种实现方式固化进去了。

现在是两层：

- `ServerPort`：`press` / `release` / `isAvailable`，所有宿主都得实现
- `MutableKeymap`：`getKeysym` / `setKeysym`，只有需要改写键盘映射的策略才用

核心层拿到 `ServerPort` 之后会做一次 `instanceof MutableKeymap` 判断，有就用改写，
没有就走"只携带键符"的路径。这样专用键那种宿主不必勉强实现用不上的方法。

## keysym 是怎么进到 Wine 的

这一点必须说清楚，不然会误以为「往事件里塞什么 Wine 就收什么」。

实际链路是：

```
setKeyPress(keycode, keysym)
  → InputDeviceManager.onKeyPress
      → 如果 keycode 当前没映射这个 keysym：
            keyboard.setKeysyms(keycode, keysym, keysym)    写进 keymap
            sendEvent(MappingNotify(KEYBOARD, keycode, 1))   通知客户端映射变了
      → sendEvent(KeyPress(keycode, ...))                   发按键，只带 keycode
```

**KeyPress 事件里没有 keysym**，只有键码。keysym 是通过 keymap 让客户端自己查的，
Wine 收到 MappingNotify 后会重新拉一次 keyboard mapping，更新自己的映射表，
再在收到 KeyPress 时用 keycode 查出 keysym，最后按 Wine 的规则转成字符。

Wine 端那条规则在 `winex11.drv` 里：keysym 落在 `0x01000000~0x0110ffff` 区间时，
减去 `0x01000000` 就是 Unicode 码位。所以标准写法能出字，是把 keysym 伪装成了
Wine 认识的 Unicode keysym；裸码位落在普通 keysym 区间，Wine 按普通符号去查，
中文查不到。

明白这一点之后，「三种写法」其实只有两种真实存在：

- 标准 Unicode（`0x01000000 | 码位`，ASCII 不加）：bionic 系和 ewt45 系都用这个
- 全加前缀（对 ASCII 也加）：少数分支这么干

「裸码位」没有找到实际在用的分支，留在策略里只是为了排查假设，不作为推荐。

即便如此，仍然做成策略而不是写死一种。两个原因：换分支时不用改核心代码，只改一行配置；
排查「某个游戏里打不出字」时可以逐一切换排除，不用重新编一版去试。

```java
.keysymPolicy(KeysymPolicies.alwaysPrefixed())   // 换一行
```

不用改核心逻辑，也不用重编另一个分支的版本。

## 为什么键位也要可插拔

字符得挂在某个物理键码上发。不同宿主能用的键位不一样：

- 只能占小键盘边角键的：需要借用时保存原键符，发完还原
- 有专用 IME 键的：不用改写，一个键码包打天下
- 有一组自定义键位的：从池里挑一个空的

这三种对 `MutableKeymap` 的依赖不同，所以键位也做成策略。`SlotPolicies.stub()` 是
小键盘池，`SlotPolicies.dedicated(keycode)` 是单键，`SlotPolicies.custom(...)` 留给自己填。

## 队列为什么存码位不存 char

`char` 是 UTF-16 的一个码元。常用中文都在基本平面内，一个 `char` 够了，但 emoji 和
部分生僻字是两个 `char`（代理对）。如果队列按 `char` 存，一个字符会被拆成两个，
算出来的 keysym 是两个代理值，发出去两个都不对。

所以入队前先展开：遇到高代理后面跟低代理就合成一个完整码位，队列里只存码位。
`commitText` 里那段循环就是干这个的，单测里有一条专门验证 emoji 只发一次。

## 诊断层为什么单独做

输入这类问题最难的地方在于它不可复现。同一个分支，某个游戏里打不出字，换个游戏就正常；
同一个游戏，换个 Wine 版本就好了。出现"打不出字"时如果没有计数，只能逐项
尝试不同配置。

有了计数至少能把问题分到三类：

- 入队数和派发数差得多 → 堵在队列或键位池，跟 keysym 无关
- 失败数在涨 → 宿主抛异常，日志里有键码
- 两个都正常但游戏里不出字 → 事件发出去了，Wine 不认，问题在 keysym 写法

分桶而不是存全量样本，是因为高频输入时采样会占内存，而分桶已经够判断"是不是慢"了。

## 分支预设为什么单列一层

三个分支的注入参数不是"差不多"，是实打实的三个值：bionic 系固定拿小键盘 0 当载体、
keysym 超出 Latin-1 才加前缀；nm 拿 KEY_IME(120)、所有码位一律加前缀；ewt45 系从自定义
键池借键并改写映射。

把这些参数写在文档里让人手抄，抄错一位就是"能跑但打不出字"，而且很难看出来。
放在 `branch/BranchPresets` 里，接入时选一个，出问题也只用查一处。

预设只给出策略组合，不包含宿主对象，所以仍然不依赖任何分支的类。

## bionic 预设为什么要保存/还原键符

bionic 系的 `InputDeviceManager.onKeyPress` 在键位表没有目标 keysym 时会自动
`setKeysyms` 并发 `MappingNotify`，但 `onKeyRelease` 不还原。照搬它的写法用
`dedicated(90)`，小键盘 0 会永久停在最后输入的那个字上。

所以 `BranchPresets.bionic()` 配的是 `SlotPolicies.custom(new int[]{90}, true,
"BIONIC_KP0")`，由派发器保存原键符、注入后写回。这类策略声明了
`needsMutableKeymap=true`，宿主没实现 `MutableKeymap` 时 `WinlatorInput.create`
直接抛 `IllegalArgumentException`，不静默跳过还原；宿主自己在 setKeysym 里写键位表
并广播 `MappingNotify`。

## 兜底通道为什么是文本而不是字符

队列满和 XServer 断开时，逐个字符重试没有意义——对方已经收不了事件了。这时候唯一
还可用的载体是剪贴板：把这段时间的字符攒成一段文本，交给宿主去粘贴。

攒满一段就交付一次，宿主也可以主动调 `flushFallback()`。缓冲有上限，不会无限涨。
交付发生在后台线程，宿主自己负责切主线程。

## 剪贴板粘贴为什么单独一条通道

逐字注入对老游戏或自带输入框的程序会丢字、断字，部分分支里另外做了「模拟 Ctrl+V」：
把整段文本挂到 X11 CLIPBOARD，再发 Ctrl+V。库把它拆成 `WinlatorClipboard`：
`ClipboardPort` 只让宿主做「设选区 + 发 Ctrl+V」两个动作，`X11ClipboardSelection`
负责 `UTF8_STRING` / `STRING` / `TARGETS` / `TIMESTAMP` 的应答编码，排队、1900ms
最小间隔和切换模式时的取消都在库内。

它和 `WinlatorInput` 是两条并列通路，按 `chinese_input_mode` 二选一。旧
`ChineseInputPro` 是读安卓剪贴板后仍然逐字注入，不是这条 X11 选区粘贴。

## 快速注入时序为什么按段切换

BionicHub 的注入模式对一段文本按长度选时序：不超过 30 字时按下 15ms、间隔 25ms，
超过 30 字整段改成按下 8ms、间隔 15ms。队列项因此带着按下和间隔时间入队：
`offer(int)` 用普通时序，`offerText` 先数码位，超过阈值时整段换成快速时序，
不会出现一段文本里前慢后快。阈值默认关闭，`BranchPresets.bionic()` 打开并配成
15/25 与 30 字以上 8/15。

## KeyEvent 桥接为什么不做成 Android 类

`ACTION_MULTIPLE` 的字符在 `getCharacters()` 里，`ACTION_DOWN` 的字符在
`getUnicodeChar()` 里，取这几个值只需要宿主传进来，不需要 android.jar。

所以桥接是纯 Java 的静态方法，能在沙箱里直接跑测试。它同时处理
`ACTION_MULTIPLE` 的 `repeatCount`（对应 Winlator 11.3 / NeuralScale v6 `KeyInput.enqueueRepeat`），
并提供 `handleClipboard` 把剪贴板模式下的整段文本交给 `WinlatorClipboard`。
Android 侧只剩一行调用。

## 双通道路由为什么单独一层

两条通道并存时，宿主代码容易散落三件事：当前模式判断、切模式清另一边的队列、
删除/换行这类控制键到底走哪边。`WinlatorTextRouter` 把这三件事收在一起：

- 文本按当前模式提交；
- 纯控制文本（单独的换行、Tab、退格、DEL）和非法的代理项交给注入通道，避免
  剪贴板粘贴换行在对话框里不生效，或把非法代理项粘成替换字符；
- 退格/Delete 始终走注入，剪贴板模式下也能正常编辑；
- `setMode` 只取消旧通道未完成的内容，不打断已发出的当前字符/粘贴。

`KeyEventBridge.handleClipboard` 仍只接 `ACTION_MULTIPLE`，`ACTION_DOWN` 的单键事件
交回宿主物理键位路径，保持与原分支一致。

## InputConnection 路径为什么缓存 composing

Winlator 的 XServer 画面没有可编辑输入框，部分输入法只有在焦点 View 返回
`InputConnection` 时才用 `commitText` 上屏。`WinlatorInputConnection` 与
`ImeTextBuffer` 只记住最新一段 composing，不把拼音字母或候选预览注入 Wine：

- `commitText` 提交最终文本并清缓存；
- `finishComposingText` 提交剩余 composing；
- 组合期间的退格、`deleteSurroundingText` 先删缓存，不够的才发宿主退格/Delete，
  不误删 Wine 里已经上屏的文字。

状态机 `ImeTextBuffer` 是纯 Java，可在 JVM 上直接测组合、取消、代理对删除；
`InputCaptureView` 只负责提供一个 1x1 的聚焦载体和合适的 `EditorInfo`，真实输入法
兼容性仍要在真机上验证。

## 剪贴板队列为什么有界

粘贴通道按 1900ms 节流，连续提交长文本时无界队列会一直堆积过期内容。现在默认
排队上限 16 条，满了返回 `DROPPED_QUEUE_FULL`；宿主需要自定义时用
`WinlatorClipboard.create(port, minIntervalMs, logger, capacity)`。

注入队列溢出时，`CharDispatcher` 原本就会把字符攒进兜底缓冲。`ClipboardFallbackSink`
把兜底直接转给 `WinlatorClipboard`，队列满或宿主不可用时会自动落到粘贴通道。
派发时若发现宿主已断开或键位池耗尽，也会把当前字符转入兜底；`press` 本身抛异常时
只计失败并保证抬键，不再补发到兜底，避免按键已经发出后重复出字。

## X11 系显示后端为什么不影响本库，Wayland / gamescope 为什么要单独适配

核对 Winlator 11.3、BionicHub 4、NeuralScale v6 的代码后确认：OpenGL / Vulkan /
EGL / DisplayX / NativeX11 / SurfaceFlinger（`ASurfaceRenderer`）这些 X11 系显示
后端只替换 `XServerRendererView` 的实现和原生合成方式；Activity 的
`dispatchKeyEvent` 仍然进入 Java `XServer.keyboard.onKeyEvent`，注入仍然经
`XServer.injectKeyPress` 改写 keymap + 发 `KeyPress`。因此库核心不按这些显示后端
分叉，宿主只需按实际 XServer 实例接线，并把悬浮面板/输入捕获视图挂在根
FrameLayout。DisplayX 的公开说明提到可绕过传统 XServer 合成路径，但输入是否旁路
仍以对应分支源码/真机为准。

Wayland 后端不一样。WinNative / Bannerlator 的 Wayland 会话让 Wine 走
`winewayland.drv`，文本由内嵌 compositor 通过 `zwp_text_input_v3` 的
`commit_string` / `preedit_string` 送入，按键由 `wl_keyboard` 的 evdev 键码送入，
compositor 用固定的 xkb keymap；X11 的 `injectKeyPress(keycode, keysym)` 改的是
Java XServer 的 keymap，WinNative 镜像给 compositor 的只有 evdev 键码，Bannerlator
的 Wayland 路径则直接发 `nativeSendKey`。所以 Wayland 文本走后
`WaylandTextRouter` + `WaylandTextPort`，把提交、preedit 和删除交给宿主
`WaylandCompositor.textInputCommit / textInputPreedit / textInputDelete`；
`winewayland` 不处理 `delete_surrounding_text`，删除在 compositor 侧转成
Backspace / Delete 按键。`WinlatorInput` / `WinlatorClipboard` 仍只服务 X11 系。

WinNative / Bannerlator / GameNative 还有 Linux Steam 运行时
（`runtime=gamescope`，proot + gamescope + Xwayland）。Bannerlator / WinNative 把
gamescope 当宿主内嵌 Wayland compositor 的客户端，输入仍可挂到
`WaylandTextRouter` + `WaylandTextPort`；GameNative 用独立的 `GamescopeInputSink`
把 Android `XServer` 的输入转给 gamescope 的 Wayland seat，`keyPress` 只发 evdev，
无键位字符经 `XServer.injectCharacter` → `InputEventSink.text` → `nativeText` 走
gamescope input method。因此 `WinlatorInput` 的 keysym 改写对 GameNative gamescope
无效。`GamescopeTextRouter` + `GamescopeTextPort` 单独处理这类会话：提交文本交给
宿主的文本入口，删除交给宿主转成 evdev Backspace / Delete，`preedit` 不提交，
`handleKeyEvent` 只消费 `ACTION_MULTIPLE`，单键仍走 evdev。Bannerlator / WinNative
的 gamescope 会话仍优先用 `WaylandTextRouter` + `WaylandTextPort`。手柄在 Linux
运行时走 `FAKE_EVDEV_MEMFD_PATHS` 的假 evdev / udev 适配，和文本路由分开。
代码位置、其他输入环境和宿主侧检查清单见 [DISPLAY_BACKENDS.md](DISPLAY_BACKENDS.md)。

## 已知取舍

**没有做按键序列的合并**。连续输入时每个字符都是独立的 press/release，不合并事件。
`gapDurationMs` 只控制抬起到下一次按下的停顿（对齐分支实现的注入节奏），不改变顺序；
代价是极快输入时事件数量多，真遇到问题再考虑合并。

**Wine 剪贴板同步不在库里**。各分支的 `WineRequestHandler`（端口 20000，格式 13 为
UTF-16LE）和 `WinHandler.setClipboardData` 属于应用层的安卓↔Wine 剪贴板同步，
不是字符注入；库只通过 `ClipboardPort` 暴露 X11 选区这一侧，宿主已有剪贴板桥时
自行决定所有权（见 `share_android_clipboard` 说明）。

**旧 API 没有转调新核心**。`ChineseInput` 还是原来的实现，和新核心并存。
两套都用同一条 X 注入链，但各自有队列和键位池，接同一个宿主时会让两条线程抢同一个
桩键。宿主侧不要同时接：新接入走 `WinlatorInput`（逐字注入）或 `WinlatorClipboard`
（剪贴板粘贴），按模式二选一，别再另外建 `ChineseInput` / `ChineseInputPro`。

**没有做 XIM**。Winlator 的 XServer 没有实现 XIM 协议，Wine 那边就算支持也没有对端。
所以走的是直接构造键盘事件这条路，这也是唯一可走的路。

**DroidDeck 那边用不上**。那是真 Linux + Proton，输入走 fcitx/ibus，没有这个 Java
XServer，两套东西不通用。

# 设计说明

记录几个当时为什么这么定的决定，方便以后回来看，也方便别人接手时不用猜。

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
同一个游戏，换个 Wine 版本就好了。用户反馈"打不出字"的时候如果没有计数，只能让对方
试一遍所有配置。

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

## 兜底通道为什么是文本而不是字符

队列满和 XServer 断开时，逐个字符重试没有意义——对方已经收不了事件了。这时候唯一
还可用的载体是剪贴板：把这段时间的字符攒成一段文本，交给宿主去粘贴。

攒满一段就交付一次，宿主也可以主动调 `flushFallback()`。缓冲有上限，不会无限涨。
交付发生在后台线程，宿主自己负责切主线程。

## KeyEvent 桥接为什么不做成 Android 类

`ACTION_MULTIPLE` 的字符在 `getCharacters()` 里，`ACTION_DOWN` 的字符在
`getUnicodeChar()` 里，取这两个值只需要宿主传进来，不需要 android.jar。

所以桥接是纯 Java 的两个静态方法，能在沙箱里直接跑测试。Android 侧只剩一行调用。

## 已知取舍

**没有做按键序列的合并**。连续输入时每个字符都是独立的 press/release，不做节流。
好处是逻辑简单、不会因为合并导致顺序错乱；代价是极快输入时事件数量多。真遇到问题
再考虑加。

**旧 API 没有转调新核心**。`ChineseInput` 还是原来的实现，和新核心并存。
两套都用同一条 X 注入链，但各自有队列和键位池，接同一个宿主时会让两条线程抢同一个
桩键。宿主侧应当只接一条：新接入走 `WinlatorInput`，粘贴也交给它，别另外建一个
`ChineseInputPro`。

**没有做 XIM**。Winlator 的 XServer 没有实现 XIM 协议，Wine 那边就算支持也没有对端。
所以走的是直接构造键盘事件这条路，这也是唯一可走的路。

**DroidDeck 那边用不上**。那是真 Linux + Proton，输入走 fcitx/ibus，没有这个 Java
XServer，两套东西不通用。

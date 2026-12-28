# winlator-input-kit

往 Winlator 这类跑在 Android 上的 Wine 环境里输入字符的小库。主要解决中文输入，
同时把"不同分支用的写法不一样"这件事做成配置，换个值就能适配，不用改代码。

## 库里有什么

- `WinlatorInput`（`dev.mihsian.input.api`）：新门面，注入策略配置化，推荐接入入口
- `WinlatorClipboard`（`dev.mihsian.input.api`）：X11 剪贴板粘贴通道，对应分支里的
  「模拟 Ctrl+V」模式；`X11ClipboardSelection` 负责选区应答编码
- `WinlatorTextRouter`（`dev.mihsian.input.api`）：注入/剪贴板统一路由，按模式提交
  文本、切换时清旧通道、控制字符和删除键固定走注入
- `WaylandTextRouter` / `WaylandTextPort`（`dev.mihsian.input.api` / `spi`）：
  Wayland 显示后端的文本路由，把提交、组合文本和删除接到宿主的
  `zwp_text_input_v3` compositor 入口（`TextInputRouter` 为三种路由的公共接口）
- `GamescopeTextRouter` / `GamescopeTextPort`（`dev.mihsian.input.api` / `spi`）：
  Linux Steam 运行时（gamescope + Xwayland）的文本路由，提交走宿主
  `injectCharacter` / `InputEventSink.text` / `nativeText`，删除由宿主转成
  Backspace / Delete，组合文本不提交
- `ClipboardFallbackSink`（`dev.mihsian.input.api`）：把注入兜底直接接到剪贴板粘贴
- `WinlatorInputConnection` / `InputCaptureView`（`dev.mihsian.input.android`）：
  补上输入法只走 `InputConnection.commitText` / `finishComposingText` 的路径，
  两种路由通用
- `ChineseInput` / `ChineseInputPro`（`com.winlator.input`）：最早的小键盘桩键池通路，
  Pro 版读安卓剪贴板后逐字注入（不是 X11 选区粘贴）
- `ServerPort` / `MutableKeymap` / `ClipboardPort` / `XServerBridge`（SPI）：宿主实现的薄接口
- `KeyEventBridge`：把 `ACTION_MULTIPLE`、`ACTION_DOWN`、repeatCount 路由到逐字注入或
  `WinlatorClipboard`
- `SoftKeyboard`（`dev.mihsian.input.android`）：弹起系统软键盘（SDK>29 延迟 500ms，
  与各分支 `AppUtils.showKeyboard` 一致）
- `FloatingPanel`（`com.winlator.input.ui`）：悬浮按钮面板，拖拽换位 + 位置记忆，
  按钮尺寸与面板透明度可配置并持久化，从按钮上也能拖，拖拽和恢复位置会夹在容器范围内，
  纯 android.* 实现

## 解决什么问题

Winlator 的 XServer 是 Java 写的，Wine 连上来之后，字符要变成 X11 键盘事件才能进去。
Android 的输入法上屏走的是 `KeyEvent` 里的字符，这条路本身是通的，问题出在
"字符怎么包装成 keysym"这一步——各个分支的做法不一样，互相不认。

实测几种做法：

| 写法 | ASCII | 中文 | 出处 |
|---|---|---|---|
| 标准 Unicode | 原码位 | `0x01000000 \| 码位` | bionic 系、ewt45 系都用这个 |
| 全加前缀 | `0x01000000 + 码位` | 同左 | 少数分支对 ASCII 也加 |
| 裸码位 | 原码位 | 原码位 | **仅作排查用，未找到实际在用的分支** |

前两种里，标准写法在码位小于前缀时与「全加前缀」结果一致，唯一差别是对 ASCII
的处理——标准写法不加，全加写法加。第三种是把码位直接当 keysym 发出去，
Wine 端按 `0x01000000 | 码位` 的规则解不出来，所以不建议用，留在代码里只是
为了排查「有的分支自己会包装码位」这种假设。

## 接入

宿主实现 `ServerPort` 告诉库怎么发按键：

```java
WinlatorInput input = WinlatorInput.create(
    new ServerPort() {
        public void press(int keycode, int keysym) { xServer.injectKeyPress(map[keycode], keysym); }
        public void release(int keycode)            { xServer.injectKeyRelease(map[keycode]); }
        public boolean isAvailable()                { return xServer.isConnected(); }
    },
    InputConfig.builder().slotPolicy(SlotPolicies.dedicated(120)).build()
);

input.commitText("你好");
```

桩键池（`SlotPolicies.stub()`、`InputConfig.defaults()`、`BranchPresets.bionic()`）
需要保存/还原键符，宿主还要实现 `MutableKeymap`；只实现 `ServerPort` 时
`WinlatorInput.create` 会直接抛 `IllegalArgumentException`：

```java
public int  getKeysym(int keycode)              { return keyboard.getKeysym(keycode); }
public void setKeysym(int keycode, int keysym)  { keyboard.setKeysyms(keycode, keysym, keysym); /* 并广播 MappingNotify */ }
```

**换分支只需改 `ServerPort` / `MutableKeymap` 里那几行**，核心逻辑不用动。
剪贴板整段粘贴（逐字注入会丢字的老游戏）用 `WinlatorClipboard.create(clipboardPort)`，
`ClipboardPort` 实现设 X11 CLIPBOARD 选区 + 模拟 Ctrl+V；默认 1900ms 节流、未处理文本
有界排队，`X11ClipboardSelection` 直接用于宿主 `ConvertSelection` 的应答编码。
两种模式都要用、或者想按偏好随时切换时，用 `WinlatorTextRouter` 统一处理：

```java
WinlatorInput input = WinlatorInput.create(port, BranchPresets.bionic()
        .fallbackSink(new ClipboardFallbackSink(clipboard)) // 队满/断开自动转粘贴
        .build());
WinlatorTextRouter router = new WinlatorTextRouter(input, clipboard,
        WinlatorTextRouter.Mode.CLIPBOARD);

router.commit("你好");
router.deleteBackward(1);                 // 剪贴板模式下退格仍走注入
router.setMode(WinlatorTextRouter.Mode.INJECT); // 清掉旧通道未处理文本
```

显示后端按输入链路分成三类：OpenGL / Vulkan / EGL / DisplayX / NativeX11 /
SurfaceFlinger 这些 X11 系后端只影响画面合成，不改变 Java `XServer.keyboard` →
`XServer.injectKeyPress` 的键符注入链路，库不需要按它们分叉；Wayland 后端
（`winewayland.drv` + 内嵌 compositor）走 `zwp_text_input_v3` 和 `wl_keyboard`，
不走 X11 keysym，需要改用 `WaylandTextRouter`；Linux Steam 运行时
（gamescope + Xwayland，WinNative / Bannerlator / GameNative）里，
Bannerlator/WinNative 仍走宿主内嵌 compositor 的 Wayland 路径（需真机确认
gamescope 的文本输入代理），GameNative 则通过自己的 Wayland injector 注入 seat，
`XServer` 只转发 evdev，文本走 `InputEventSink.text` / `nativeText`，改用
`GamescopeTextRouter` + `GamescopeTextPort`，不沿用 `WinlatorInput` 的
keymap + keysym 改写。

Wayland 接入示例：

```java
WaylandTextRouter waylandRouter = new WaylandTextRouter(new WaylandTextPort() {
    public void commitText(String text)            { WaylandCompositor.textInputCommit(text); }
    public void preedit(String text)               { WaylandCompositor.textInputPreedit(text, -1); }
    public void deleteSurroundingText(int b, int a){ WaylandCompositor.textInputDelete(b, a); }
    public boolean isAvailable()                   { return WaylandSession.hasActiveSession(); }
});
```

GameNative gamescope 接入示例：

```java
GamescopeTextRouter gamescopeRouter = new GamescopeTextRouter(new GamescopeTextPort() {
    public void commitText(String text) {
        // 宿主转发到 XServer.injectCharacter / InputEventSink.text → nativeText
        hostForwardText(text);
    }
    public void deleteSurroundingText(int before, int after) {
        // 按 before/after 次数发 libgamenative_drm 的 evdev Backspace / Delete
        hostForwardDelete(before, after);
    }
    public boolean isAvailable() { return hostGamescopeActive(); }
});
```

`GamescopeTextRouter.preedit` 为 no-op；`handleKeyEvent` 只消费
`ACTION_MULTIPLE` 的整段文本，单键按下/抬起继续走宿主 evdev 路径。

宿主侧检查清单和 Wayland 细节见 [docs/DISPLAY_BACKENDS.md](docs/DISPLAY_BACKENDS.md)，
详细接线见 [docs/INTEGRATION.md](docs/INTEGRATION.md)。

## 配置

```java
InputConfig.builder()
    .keysymPolicy(KeysymPolicies.unicode())   // unicode / alwaysPrefixed / raw
    .slotPolicy(SlotPolicies.stub())          // 小键盘边角键池；或 dedicated(键码)
    .queueCapacity(1024)
    .pressDurationMs(8)
    .gapDurationMs(0)                         // 抬起到下一个字按下的间隔
    .fastInjection(30, 8, 15)                 // 可选：一段超过 30 字改用 8ms/15ms
    .logger(myLogger)
    .build()
```

`BranchPresets.bionic()` 已按 BionicHub 注入模式配好普通 15ms/25ms 与超过 30 字的
8ms/15ms 快速时序；`fastInjection` 按单次 `commitText` 的码位数整段切换，不影响单独
`commit()` 的字符。

不确定目标分支该用哪组合？`BranchPresets` 里有现成的：

```java
InputConfig cfg = BranchPresets.bionic()   // 或 nm() / pulse(customKeycodes) / generic()
    .fallbackSink(sink)                    // 队列满、连接断了转剪贴板
    .build();
```

预设参数来自对各 Winlator 分支实现的核对，不同分支的载体键和 keysym 前缀各不相同，
别混用。

`logger` 是个小接口，宿主可以接到 `android.util.Log`，纯 JVM 测试里接 `System.out`
或者不接。核心层不依赖 Android SDK，所以单测可以直接在 JVM 上跑。

## 出问题怎么排查

`input.diag()` 返回一份快照，直接 `toString()` 贴出来：

```
入队 1204 / 派发 1204 / 失败 0
丢弃 队列满 0 / 宿主不可用 0
队列峰值 37 / 平均耗时 8.2ms / 最大 12ms
耗时分布 <1:0 <5:0 <10:1201 <20:3 <50:0 >=50:0
```

能区分的情况：

- `派发` 数和 `入队` 数差很多 → 队列堵了，可能键位池被占满
- `失败` 有值 → 宿主抛异常，看日志里的键码
- 全部正常但游戏里还是不出字 → keysym 写法不对，换 `keysymPolicy` 再试

## 兼容情况

| 分支 | 键位 | 说明 |
|---|---|---|
| bionic 系（`com.winlator.cmod`） | 小键盘桩键 | 需要 `MutableKeymap` |
| 上游 `com.winlator` | 小键盘桩键 | 同上 |
| 有专用 IME 键的分支 | `dedicated(键码)` | 不需要改写映射 |
| Wayland 系（WinNative / Bannerlator） | `WaylandTextRouter` + `WaylandTextPort` | 走 `zwp_text_input_v3`，不走 X11 keysym |
| Linux 运行时（gamescope） | Bannerlator / WinNative 用 `WaylandTextRouter`；GameNative 用 `GamescopeTextRouter` + `GamescopeTextPort` | GameNative 提交走 `InputEventSink.text` / `nativeText`，不走 X11 keymap |

宿主包名不同、`XServer` 类型不同都没关系，`ServerPort` 这层把它们隔开。

## 旧版 API

`com.winlator.input` 下的 `ChineseInput` / `ChineseInputPro` 保留着，没删。
新写的东西在 `dev.mihsian.input`，两套互不影响。旧 API 内部还是原来的实现，
不转调新核心——等新架构在设备上验过再合并，避免一上来两处都改。

## 目录

```
library/src/main/java/dev/mihsian/input/
├── api/        WinlatorInput  WinlatorClipboard  WinlatorTextRouter
│              WaylandTextRouter  GamescopeTextRouter  TextInputRouter  ClipboardFallbackSink
│              InputConfig  CommitResult  Logger
├── core/       CharDispatcher  ClipboardPaster  SlotPool
├── clipboard/  X11ClipboardSelection
├── spi/        ServerPort  MutableKeymap  ClipboardPort  WaylandTextPort  GamescopeTextPort  FallbackSink
├── policy/     KeysymPolicies  SlotPolicies
├── branch/     BranchPresets
├── android/    KeyEventBridge  ImeTextBuffer  WinlatorInputConnection  InputCaptureView  SoftKeyboard
└── diag/       Counters  DiagSnapshot
```

设计取舍写在 [docs/DESIGN.md](docs/DESIGN.md)；显示后端核对见
[docs/DISPLAY_BACKENDS.md](docs/DISPLAY_BACKENDS.md)。

## 测试

单测在 plain JVM 上跑，不依赖 Android：

```
javac -d build $(find library/src/main/java/dev -name '*.java')
javac -cp build:junit.jar:hamcrest.jar -d testbuild $(find library/src/test/java/dev -name '*.java')
java -cp build:testbuild:junit.jar:hamcrest.jar org.junit.runner.JUnitCore dev.mihsian.input.CharDispatcherTest
```

覆盖了 keysym 三种写法、键位池借还、代理对展开、键符还原、队列满、宿主不可用、
取消未完成注入、普通/快速时序切换、X11 选区应答编码、剪贴板粘贴节流与排队上限、
KeyEvent 重复字符与剪贴板路由、双模式切换、注入兜底转粘贴、IME 组合文本删除、
Wayland 文本/组合文本/删除端口转发与可用性降级、gamescope 文本/删除端口转发与
不可用/异常降级。

## License

[MIT](LICENSE)

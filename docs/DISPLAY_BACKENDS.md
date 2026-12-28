# 显示后端与输入路径

## 结论

显示后端按输入链路分成三类：

- **X11 系后端**（Winlator 11.3、BionicHub 4、NeuralScale v6 的 OpenGL / Vulkan /
  EGL / DisplayX / NativeX11 / SurfaceFlinger）：只替换
  `XServerRendererView` / `HostRenderer` 和原生合成方式，键盘事件仍进入 Java
  `XServer.keyboard`，字符注入仍走 `XServer.injectKeyPress` →
  `Keyboard.setKeyPress` / keymap + `MappingNotify`。
  `winlator-input-kit` 的 `WinlatorInput` / `WinlatorClipboard` /
  `WinlatorTextRouter` 不需要按这些渲染器分叉。
- **Wayland 后端**（WinNative、Bannerlator 等内嵌 Wayland compositor +
  `winewayland.drv`）：不是换一个渲染视图，输入链路独立。文本走
  `zwp_text_input_v3`（`commit_string` / `preedit_string`），按键走
  `wl_keyboard` 的 evdev 键码，compositor 使用固定 xkb keymap；没有 X11 的
  per-key keysym 改写，也不会有 `X11ClipboardSelection` 的 X11 选区协议。
  因此 Wayland 会话不能用 `WinlatorInput` / `MutableKeymap` 往 Wine 里输中文，
  要走 `WaylandTextRouter` + 宿主实现的 `WaylandTextPort`。
- **Linux Steam 运行时（gamescope + Xwayland）**（WinNative、Bannerlator、
  GameNative 的 `runtime=gamescope`）：不是 Wine prefix，而是 proot 下的 glibc
  rootfs，由 gamescope 管理显示和输入，Steam 客户端和游戏默认经 Xwayland 使用
  X11。它既不走 Java `XServer` 的 keymap，也不一定有 `winewayland.drv`；文本和
  指针键鼠分别由宿主注入 gamescope 的 Wayland seat，需要单独的文本端口。

补充：SurfaceFlinger（Bannerlator / GameNative 的 `ASurfaceRenderer`）和
Winlator 分支里的 EGL / VirGL 等属于宿主合成器或图形驱动选择，不产生新的键盘 /
文本协议。DisplayX 的公开说明提到基于 SurfaceFlinger + HWC、可绕过传统 XServer
合成路径；其输入是否仍走 Java `XServer` 需按对应分支源码和真机核实，不能仅凭
渲染器名称判断。

Wayland 下需要宿主自己保留的部分：

- 物理按键、触摸、指针、手柄仍由宿主的 `wl_keyboard` / pointer / controller 路径
  处理；本库的 Wayland 路由只接管输入法文本、组合文本和删除。
- 安卓↔Wayland 剪贴板同步由宿主现有的 `WaylandClipboardSync` 或等价桥接负责；
  `X11ClipboardSelection` 只适用于 X11 系后端。
- 宿主若已启用 WinNative / Bannerlator 自带的 `WaylandTextInput`，它已经在
  SurfaceView 上返回了 `InputConnection`。再接本库的 `WinlatorInputConnection` 会
  出现两个 `InputConnection` 争抢输入法，二选一。

## X11 系路径

### Winlator 11.3（`com.winlator`）

- 显示：`XServerView extends GLSurfaceView`，`GLRenderer` / `EffectComposer` 负责
  OpenGL ES 合成；Vulkan 只出现在 guest 图形驱动和 `VirGLRendererComponent` /
  `VortekRendererComponent` 这类组件侧，不是独立的 Java 显示视图。
- 键盘：`XServerDisplayActivity.dispatchKeyEvent` → `xServer.keyboard.onKeyEvent`。
- 注入：`XServer.injectKeyPress` → `Keyboard.setKeyPress` → `InputDeviceManager` 写
  keymap、发 `MappingNotify` 和 `KeyPress`。

### BionicHub 4（`com.winlator.cmod`）

- 显示：容器 `display_driver_entries` 提供 EGL、DisplayX、Vulkan 三项。
  `XServerDisplayActivity.setupUI` 在 `displayDriver` 为 `vulkan` 时创建
  `VulkanXServerView`，其余（EGL / DisplayX）创建 `XServerView`；两者都继承
  `XServerRendererView`。DisplayX 走 `XServerView` 的 `nativeInit` /
  `nativeCreateSurface` 原生合成路径。
- 键盘：`dispatchKeyEvent` 仍然先给 `InputControlsView` / `WinHandler`，再交给
  `xServer.keyboard.onKeyEvent`，与选中哪个显示视图无关。
- 剪贴板：`X11ClipboardManager` 的选区应答和 Ctrl+V 时序通过 XServer 注入。
  悬浮面板挂在 `FLXServerDisplay` 根 FrameLayout 上，不依赖 renderer view。

### NeuralScale v6（Cmod 13 系，`com.winlator.cmod`）

- 显示：`displayServer` 额外配置默认 `"native"`。`isNativeX11Enabled()` 为真时创建
  `NativeX11View`，原生 backend 为 `Vulkan` / `EGL` / `DisplayX` 三选一；
  `NativeX11InputProxy extends XServer` 只覆写指针注入，不覆写键盘。非 native 模式
  创建 `XServerView` 或 `VulkanXServerView`。
- 键盘：`XServerDisplayActivity.dispatchKeyEvent` 仍调用
  `xServer.keyboard.onKeyEvent`；`NativeX11View` 另外注册
  `Keyboard.OnKeyboardListener`，把按键转发给 `nativeInput`。Java `XServer` 的
  `Keyboard` / `InputDeviceManager` 仍在链路上，按 keysym 注入的字符仍通过
  `MutableKeymap` 写入 + `MappingNotify` 生效。
- 注意宿主拿到的 `xServer` 实际类型可能是 `NativeX11InputProxy`（它是 `XServer`
  子类），`ServerPort` / `MutableKeymap` 要绑定这个实例，不要另外新建一个 XServer。

## Wayland 路径

以下内容按 WinNative 与 Bannerlator 公开仓库的当前代码核对；两者都由
`WaylandCompositor` 内嵌 compositor，Wine 侧使用 `winewayland.drv`，但宿主包装
细节略有不同。

### WinNative（`com.winlator.cmod`）

- 显示：`WaylandSession` 把 `WaylandTextInput.SurfaceInputView` 挂到根容器，
  启动内嵌 compositor；Wine 使用 `WAYLAND_DISPLAY=wayland-0`，`winex11.drv` 被
  禁用，画面走 `winewayland.drv`。
- 输入链路：Activity 的 `dispatchKeyEvent` 仍先走 `xServer.keyboard.onKeyEvent`；
  `XServer.injectKeyPress` 更新 Java `Keyboard` 的 keymap 后，通过
  `XServer.InputSink.onKey(evdev, pressed)` 把键码镜像给
  `WaylandCompositor.nativeSendKey`。**镜像的只有 evdev 键码**，Java 侧的 keysym
  改写不会进入 Wayland 客户端；compositor 发的是固定资源
  `assets/wayland/keymap.xkb`。
- 文本：`WaylandTextInput` 实现 `WaylandCompositor.TextInputListener`，只在
  程序启用输入法且报告了光标矩形时返回 `GuestInputConnection`：
  `commitText` → `WaylandCompositor.textInputCommit`，
  `setComposingText` → `textInputPreedit`，
  `deleteSurroundingText` → `textInputDelete`。按键的 `sendKeyEvent` 仍交给
  `Activity.dispatchKeyEvent`，走 wl_keyboard 镜像路径。
- 原生层：`waylandcomp/src/wl_text_input.c` 实现 `zwp_text_input_manager_v3` v1，
  对宿主提交调用 `commit_string` / `preedit_string` + `done`。
  `text_input_host_delete` 不使用 `delete_surrounding_text`（文件注释说明
  `winewayland` 对该请求的处理为空），而是通过
  `wnc_inject_key(KEY_BACKSPACE / KEY_DELETE)` 在 `wl_keyboard` 上发键。
- 剪贴板：`WaylandClipboardSync` 监听 Android 剪贴板并调用
  `WaylandCompositor.setClipboardText`，反向由 compositor 回传 guest 选区文本。

### Bannerlator（`com.winlator.star`）

- 显示：`WaylandCompositor` + `WaylandTextInput` + `WaylandClipboardSync`，
  `XServerDisplayActivity` 在 `waylandMode` 下走内嵌 compositor。
- 按键：`XServerDisplayActivity.dispatchKeyEvent` 在 `waylandMode` 且非手柄事件时
  把 Android keyCode / scanCode / UnicodeChar 映射成 evdev，直接调用
  `WaylandCompositor.nativeSendKey(evdev, state)`，不经过 XServer 键盘；系统键
  （Back/Home/音量等）留给 Android。
- 文本：`WaylandTextInput.GuestInputConnection` 的 `commitText` 调
  `WaylandCompositor.textInputCommit`，组合文本调 `textInputPreedit`，删除调
  `textInputDelete`。另外 `GuestWaylandTyper` 在文本输入可用时用
  `textInputCommit` 提交整段文本，否则把 ASCII 映射为 US 布局 evdev 键。
- 原生层：`waylandcomp/src/wl_text_input.c` 与 WinNative 同源，同样使用
  `zwp_text_input_v3`，删除转成 wl_keyboard 的 Backspace / Delete 按键。
- 剪贴板：`WaylandClipboardSync` 负责 Android↔Wayland 双向同步，Android 侧只先
  通告“有待读文本”，等 guest 真正粘贴请求时才读取。

### 对 `winlator-input-kit` 的影响

- Wayland 会话里不要用 `WinlatorInput`（逐字注入）或 `MutableKeymap` 输送文本：
  它们的终点是 Java XServer keymap + X11 key 事件，无法把非 US 布局字符带到
  `winewayland.drv`。
- 用 `WaylandTextRouter` 包一个宿主 `WaylandTextPort`：提交文本 → compositor 的
  `textInputCommit`，组合文本 → `textInputPreedit`，删除 → `textInputDelete`。
  `WinlatorTextRouter` 的注入/剪贴板模式继续用于 X11 系后端。
- `WinlatorInputConnection` 和 `InputCaptureView` 现在接受 `TextInputRouter`
  接口，X11 系传 `WinlatorTextRouter`，Wayland 传 `WaylandTextRouter`；组合文本
  会通过路由转给 compositor 的 preedit。
- `WinlatorClipboard` / `X11ClipboardSelection` 是 X11 选区 + Ctrl+V 方案，Wayland
  不接这套；Wayland 下直接提交文本比走剪贴板更可靠。若宿主要显式支持 Ctrl+V，需
  自己实现 `ClipboardPort`（`WaylandCompositor.setClipboardText` +
  `WaylandCompositor.nativeSendKey` 发 Ctrl+V），并和
  `WaylandClipboardSync` 协商选区所有权。

Wayland 接入示例：

```java
WaylandTextPort port = new WaylandTextPort() {
    @Override public void commitText(String text) {
        WaylandCompositor.textInputCommit(text);
    }
    @Override public void preedit(String text) {
        WaylandCompositor.textInputPreedit(text, -1);
    }
    @Override public void deleteSurroundingText(int before, int after) {
        WaylandCompositor.textInputDelete(before, after);
    }
    @Override public boolean isAvailable() {
        return WaylandSession.hasActiveSession(); // Bannerlator 换成自己的会话状态
    }
};

WaylandTextRouter router = new WaylandTextRouter(port);
InputCaptureView capture = InputCaptureView.attach(rootFrame, router);

// dispatchKeyEvent 里先调 router.handleKeyEvent；它只消费 ACTION_MULTIPLE，
// ACTION_DOWN 返回 false，继续走宿主自己的 wl_keyboard 路径。
if (router.handleKeyEvent(event.getAction(), event.getCharacters(),
        event.getUnicodeChar(), event.getRepeatCount())) return true;
```

## Linux 运行时：gamescope + Xwayland

WinNative、Bannerlator、GameNative 都有 `runtime=gamescope` 或 `RUNTIME_GAMESCOPE`
会话：proot 启动 glibc rootfs，gamescope 作为会话 compositor 和窗口管理器，Steam
客户端和游戏以 `GDK_BACKEND=x11` / `QT_QPA_PLATFORM=xcb` / `SDL_VIDEODRIVER=x11`
经 Xwayland 运行；会话里没有 Wine prefix。输入栈与 X11 / Wayland Wine 会话都不同，
且三家实现分成两种。

### Bannerlator / WinNative

- 显示会话：`Container.RUNTIME_GAMESCOPE` 会把 `waylandMode` 固定为 true，注释写明
  gamescope 是宿主内嵌 Wayland compositor 的客户端；会话环境同时导出
  `XDG_SESSION_TYPE=wayland`、`WAYLAND_DISPLAY=wayland-0`，脚本以
  `gamescope --backend wayland --expose-wayland` 启动，内部程序再切回 Xwayland。
- 键盘/指针：`waylandMode` 下 Activity 把 Android 按键映射成 evdev 后调用
  `WaylandCompositor.nativeSendKey`，指针/触摸走宿主的 Wayland 输入路径。
- 文本：宿主自带的 `WaylandTextInput` 通过 `WaylandTextPort` 等价的
  `textInputCommit` / `textInputPreedit` / `textInputDelete` 发给内嵌 compositor；
  gamescope 是否把 `zwp_text_input_v3` 代理到里面的 Xwayland 窗口，需要真机确认。
  公开页把 Linux Steam 会话的软键盘列为“已构建但未在设备上验证”，因此不能直接
  按 Wine Wayland 会话的结论套用。
- 剪贴板：走宿主的 `WaylandClipboardSync`，不经过 X11 `CLIPBOARD` 选区。
- 手柄：不是文本链路。Bannerlator 通过 `libfakeinput.so` + `FAKE_EVDEV_MEMFD_PATHS`
  把宿主手柄槽位暴露成 4 个假 evdev pad，并由 `libblsession` 的 udev 适配层补
  `/sys/class/input` 信息；WinNative 对应 `libwninput.so` 与 `inputudev.c` /
  `udevmon.c`。这些只服务手柄/震动/Steam Input，不负责键盘文本。

### GameNative

- 显示会话：`GamescopeServerComponent` 启动 `libgamenative_drm.so` 的显示 daemon 与
  Wayland injector（连接 `gamescope-0`），由 gamescope 自己起 Xwayland；没有给
  guest 用的 Winlator X11 显示服务。
- 输入收集：Activity 仍保留 `XServer` 作为 Android 输入汇聚层，但通过
  `XServer.setInputEventSink(GamescopeInputSink)` 把指针、按键、文本全部转给
  gamescope 的 Wayland seat。`GamescopeInputSink.keyPress` 只发送 evdev 键码，
  **不携带 keysym**；字符没有对应键位时由 `XServer.injectCharacter` 走
  `InputEventSink.text` → `GameNativeDrm.nativeText`（gamescope 的 input method）。
- 结论：现有 `WinlatorInput` / `WinlatorTextRouter` 的“改 keymap + 发 keysym”
  在 GameNative gamescope 下不会出中文。库内提供 `GamescopeTextRouter` +
  `GamescopeTextPort`：提交转宿主 `injectCharacter` / `InputEventSink.text` /
  `nativeText`，删除由宿主转成 evdev Backspace / Delete，preedit 为 no-op，
  `handleKeyEvent` 只消费 `ACTION_MULTIPLE`。X11 模式的 GameNative 仍按 X11 系路径处理。

### 对 `winlator-input-kit` 的影响

- Bannerlator / WinNative 的 gamescope 会话优先复用 `WaylandTextRouter` +
  `WaylandTextPort`，但 `isAvailable` 要绑定当前 Linux 会话，且必须真机确认
  gamescope 的文本输入代理；没有证实前不要把这条路径当成已支持中文。
- GameNative 用 `GamescopeTextRouter` + `GamescopeTextPort`，端口以宿主
  `injectCharacter` / `InputEventSink.text` / `nativeText` 提交文本，删除转 evdev
  Backspace / Delete；不要让 `WinlatorInput` 去改 keymap，也不要在该会话接入
  `X11ClipboardSelection`。
- 两种实现都遵守 Wayland 会话同样的规则：输入法 `InputConnection` 只保留一个，
  剪贴板所有权只保留一条桥。

## 其他影响输入的环境

按对中文输入链路的影响排序：

1. **软件键盘与输入法差异（P0）**：Gboard / 搜狗 / 百度 / 讯飞 / 厂商输入法对
   `commitText`、`setComposingText`、`ACTION_MULTIPLE`、`sendKeyEvent` 和回车键的
   实现不同；全屏抽取模式、候选栏、密码框/无联想输入框的 `EditorInfo` 也会改变
   回调路径。GameNative 1.4.2 预发布版专门补了 Cyrillic、CJK 和带重音字母的软键盘
   支持，说明多语言文本输入在生态里仍是活跃缺口。
2. **剪贴板（P0/P1）**：X11 系是 `CLIPBOARD` 选区 + Ctrl+V（含 1900ms 节流）；
   Wayland / gamescope 走各自的 `WaylandClipboardSync`；Android 10+ 后台剪贴板限制、
   Android 13+ 剪贴板浮层、`share_android_clipboard` 宿主同步都可能与库的选区桥
   冲突，必须保持单所有权。
3. **Linux 运行时输入桥与 Steam 宿主键盘（P1）**：除假 evdev 手柄桥外，
   GameNative 的 headless Steam 宿主还有独立的键盘请求协议
   （`SteamHostKeyboardProtocol`）：宿主每 500ms 轮询 Floating / Modal 请求，携带
   `existingText`、`maxChars`、密码/多行标志和 UTF-8 百分号编码，提交文本不经过
   Android `InputConnection`。面向 GameNative 或 Steam 宿主时，这条请求链需要单独
   弹软键盘/文本对话框，不能用本库的提交路由替代。
4. **外接屏 / 多屏输入法（P1）**：GameNative 在外接屏场景用独立 `displayContext`
   创建 `IMEInputReceiver`，软键盘绑定到外接屏后用 `commitText` →
   `xServer.injectCharacter`、`deleteSurroundingText` → Backspace；无键位字符在
   gamescope 下同样落到 `InputEventSink.text`。外接屏的输入法焦点、显示上下文和
   宿主自带 US 布局屏幕键盘（`ExternalOnScreenKeyboardView`）是单独适配点。
5. **物理键盘与布局（P1/P2）**：Wayland / gamescope 的 seat 只吃 evdev 键码，使用
   固定 US xkb keymap；外接蓝牙/USB 键盘的布局、AltGr、死键、输入法切换需要宿主
   自己映射。Bannerlator 在 `waylandMode` 下专门补过软键盘符号键和 Shift 映射，
   说明“软键盘字符反查键码”本身容易出错。
6. **触摸、指针与显示变换（P2）**：fit / stretch / fill / integer / 对齐方式的
   坐标映射、SurfaceFlinger 多窗口层、外部显示器、折叠屏、多窗口/PiP 都会改变
   触摸落点；本库只负责文本路由，宿主需把自己的触摸/指针映射和根布局挂载点按这些
   模式验证。
7. **会话生命周期与 Android 焦点（P2）**：Android 11+ 软键盘需要焦点 View 和
   Insets，切后台、分屏、锁屏、Activity 重建、Wayland compositor 会话保留与重新
   attach 都会丢 `InputConnection`；恢复时要重新请求焦点并绑定当前会话的路由。
8. **Wine / rootfs / locale（P2）**：Wine 侧 `winex11.drv` 与 `winewayland.drv`
   的输入驱动不同；Linux 会话脚本统一设 `LANG=C.UTF-8`，rootfs 是否带
   `xkb-data`、XIM/fcitx/ibus、以及目标程序是否绕过 Wine 输入法直接读键盘事件，
   决定同一输入方案在不同 rootfs / 游戏里表现不同，需要按 rootfs 列真机矩阵。
9. **不构成独立输入栈的项**：VirGL、Turnip/Freedreno/Zink、Vortek、DXVK /
   VKD3D / D7VK、Box64 / FEX 属于 GPU、D3D 或 CPU 翻译层，不改变键盘 / 文本协议；
   但 GPU / ABI 会影响可用组合（例如 WinNative 的 Wayland 仅 Adreno + aarch64
   Proton + Wayland Turnip 可用，Mali / Xclipse / x86_64 层仍留在 X11），适配时
   先确认会话最终落到哪条输入栈。

## 宿主侧按后端检查的清单

### X11 系后端

1. **视图与容器**：`XServerView`、`VulkanXServerView`、`NativeX11View` 都是
   `XServerRendererView` 子类；悬浮面板 `FloatingPanel.attach(activity,
   R.id.FLXServerDisplay, ...)` 和 `InputCaptureView.attach(rootFrame, router)` 挂根
   FrameLayout，不要挂进 renderer view。
2. **指针/触摸**：留给各 View / `NativeX11InputProxy` 处理；本库不接管触摸坐标。
3. **剪贴板**：DisplayX / NativeX11 仍走 Java `XServer` 选区协议；`ClipboardPort`
   实现要针对当前活动的 `XServer` 实例注册选区、应答 `ConvertSelection`。若宿主开了
   安卓↔Wine 剪贴板同步（`share_android_clipboard`），确保同一时间只有一条桥拥有
   `CLIPBOARD` 选区。
4. **输入法入口**：`dispatchKeyEvent` 调 `WinlatorTextRouter.handleKeyEvent` 接收
   `ACTION_MULTIPLE`；部分输入法只走 `InputConnection`，用 `InputCaptureView` +
   `SoftKeyboard.show(activity)` 补上 `commitText` / `finishComposingText` 路径。
   两条入口互补，不随 X11 显示后端变化。

### Wayland 后端

1. **按会话选路由**：Wayland 会话用 `WaylandTextRouter` + 宿主 `WaylandTextPort`；
   X11 会话才创建 `WinlatorInput` / `WinlatorTextRouter`。不要在同一个会话里同时
   启用两套输入。
2. **只保留一个 InputConnection**：宿主自带的 `WaylandTextInput` 已处理
   `zwp_text_input_v3` 时，要么继续用它，要么换成 `WinlatorInputConnection`/
   `InputCaptureView`，不要两边同时监听输入法。
3. **端口实现线程安全**：`WaylandTextPort` 的方法可能被输入法或后台线程调用，直接
   转给 `WaylandCompositor` 时要确认对应 JNI 入口允许跨线程调用（WinNative /
   Bannerlator 的 `textInputCommit` / `textInputPreedit` / `textInputDelete` 内部
   会切到 compositor 线程或使用线程安全队列）。
4. **删除走宿主能力**：`WaylandTextPort.deleteSurroundingText` 对应宿主
   `WaylandCompositor.textInputDelete`；如果宿主 compositor 没有实现删除转按键，
   需要在端口实现里自行通过 `nativeSendKey` 发 Backspace / Delete。
5. **剪贴板单所有权**：Wayland 的选区由宿主的 `WaylandClipboardSync` /
   compositor 管理；不要同时注册 `X11ClipboardSelection`。`WinlatorClipboard` 的
   1900ms Ctrl+V 节流不适用于 Wayland 文本输入。
6. **回车若需物理键**：`WinlatorInputConnection` 目前把 Enter 作为 `"\n"` 交给路由
   提交；若宿主希望 Enter 走 `wl_keyboard`，在宿主的输入连接或
   `performEditorAction` 里转发 `KeyEvent.KEYCODE_ENTER` 到 Activity 的
   `dispatchKeyEvent`。

### Linux 运行时（gamescope）

1. **先确认宿主实现**：Bannerlator / WinNative 的 gamescope 是内嵌 Wayland
   compositor 的客户端，文本先尝试 `WaylandTextRouter` + 宿主 `WaylandTextPort`，
   并确认 gamescope 是否把 `zwp_text_input_v3` 转发给内部 Xwayland 程序；未确认前
   不要把中文输入标为已支持。
2. **GameNative 接 `GamescopeTextRouter`**：实现 `GamescopeTextPort`，把
   `commitText` 转到宿主 `XServer.injectCharacter` / `InputEventSink.text` /
   `GameNativeDrm.nativeText`，把 `deleteSurroundingText(before, after)` 按次数转成
   evdev Backspace / Delete；端口实现保持线程安全，并绑定当前 gamescope 会话可用性。
   `GamescopeTextRouter` 的 preedit 为 no-op，不要把它接成 X11 注入。
3. **不要混用 X11 桥**：gamescope 会话不要注册 `X11ClipboardSelection`、不要用
   `WinlatorInput` 改 keymap，也不要和宿主自带的输入法连接同时挂两个
   `InputConnection`。
4. **手柄走独立通道**：Bannerlator / WinNative 的假 evdev（`libfakeinput.so` /
   `libwninput.so`）负责手柄槽位和震动，不属于文本路由；文本异常时不要把问题归到
   手柄桥上。

## 未在真机覆盖的部分

以上结论来自对 X11 系分支、WinNative / Bannerlator / GameNative 公开代码和公开
说明的核对。`VulkanXServerView`、`NativeX11View`（DisplayX / EGL / Vulkan）在具体
机型上的画面表现、输入法弹起延迟和焦点切换需要在对应分支真机上验证；WinNative /
Bannerlator 的 Wayland 会话，以及 Bannerlator / WinNative / GameNative 的
gamescope Linux Steam 会话中，中文输入法上屏、preedit、删除、回车、软键盘代理和
剪贴板所有权同样需要在真机上验证；外接屏 `IMEInputReceiver`、GameNative 的
`SteamHostKeyboardProtocol` 和 fake evdev 手柄槽位也属于待真机验证项。库侧 JVM 单测
覆盖路由、队列、键符还原、IME 组合文本状态机、Wayland 端口转发和 gamescope
文本端口转发。

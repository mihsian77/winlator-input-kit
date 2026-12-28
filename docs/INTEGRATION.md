# 集成指南

本文说明如何把 `winlator-input-kit` 集成到你的 Winlator 分支中。

---

## 一、在 bionic-plus（或其他 Winlator 7.x 分支）中集成

### 1. 引入库模块

把本仓库的 `library/` 目录整体复制到你工程根目录，然后：

**`settings.gradle`**
```gradle
rootProject.name = "你的工程名"
include ':app'
include ':library'   // 新增
```

**app 模块 `build.gradle`**
```gradle
dependencies {
    implementation project(':library')
}
```

### 2. 实现 XServerBridge

`XServerBridge` 是本库与你工程 XServer 之间的唯一契约。下面是一个对接 Winlator
风格 XServer 的示例（方法名按你工程实际 XServer 类调整）：

```java
public class WinlatorXServerBridge implements XServerBridge {
    private final XServer xServer; // 你工程里的 XServer 实例

    public WinlatorXServerBridge(XServer xServer) {
        this.xServer = xServer;
    }

    @Override
    public void sendKeyEvent(int keyCode, int keysym, boolean pressed) {
        // 调用你工程中发送按键事件的方法。常见签名类似：
        // xServer.sendKeyEvent(keyCode, pressed);
        // 若你的 XServer 直接以 keysym 驱动，则把 keysym 一并传入。
        xServer.sendKeyEvent(keyCode, pressed);
    }

    @Override
    public int getKeySym(int keyCode) {
        // 读取键位表中该 keyCode 当前的 keysym
        return xServer.getKeyMapping(keyCode);
    }

    @Override
    public void setKeySym(int keyCode, int keysym) {
        // 改写键位表
        xServer.setKeyMapping(keyCode, keysym);
    }

    @Override
    public boolean isAvailable() {
        return xServer != null && xServer.isRunning();
    }
}
```

> 不同分支的 XServer 方法名可能不同（`sendKeyCode` / `injectKey` / `keyAction` 等），
> 按实际签名对接即可。核心是三件事：**发键、读键符、写键符**。

> **陷阱：`setKeySym` 必须能写也必须能还原，不能留空。** bionic 系（`com.winlator.cmod`）
> 的 `InputDeviceManager.onKeyPress` 在 KeyPress 时发现 keysym 不在当前 keymap，会自动
> 改写映射并发 `MappingNotify`——但这条自动路径**只有改写，没有恢复**，`onKeyRelease`
> 也不还原。桥如果留空，桩键会被永久改成上一次输入的字符：用户退出中文输入后按小键盘
> 0，打出来的是最后输入的那个字。
>
> 正确做法是宿主实现 `MutableKeymap`：`getKeysym` 读键位表，`setKeysym` 写键位表并广播
> `MappingNotify`（给所有已完成握手的客户端，只发焦点窗口的话切窗口后对方还在用旧映射），
> 注入完由派发器把原 keysym 写回去。`BranchPresets.bionic()` 已经配成
> `SlotPolicies.custom(new int[]{90}, true, "BIONIC_KP0")`；宿主没实现 `MutableKeymap`
> 时 `WinlatorInput.create` 会直接抛 `IllegalArgumentException`，不会静默跳过还原。
> 只有宿主自己的自动映射自带恢复时，才适合用 `SlotPolicies.dedicated(90)`。

### 3. 在 Activity 中持有并使用

在 `XServerDisplayActivity` 中：

```java
private ChineseInputPro chineseInput;

@Override
protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    XServerBridge bridge = new WinlatorXServerBridge(getXServer());
    chineseInput = new ChineseInputPro(bridge);
    chineseInput.setDebugEnabled(true);
    chineseInput.setCallback(new InputCallback() {
        @Override public void onInputStarted(int total) {}
        @Override public void onCharProcessed(char ch, int i, int total) {}
        @Override public void onInputComplete(boolean success) {}
        @Override public void onError(String msg) { Log.e("cn", msg); }
    });
}

// 拦截 Ctrl+V 粘贴
@Override
public boolean onKeyDown(int keyCode, KeyEvent event) {
    if (chineseInput.interceptPasteShortcut(event, this)) {
        return true; // 已消费粘贴事件
    }
    return super.onKeyDown(keyCode, event);
}

@Override
protected void onDestroy() {
    chineseInput.release();
    super.onDestroy();
}
```

### 4. 接入 IME 提交文本

在你自定义输入法/输入框的 `InputConnection.commitText()` 回调里：

```java
@Override
public boolean commitText(CharSequence text, int newCursorPosition) {
    chineseInput.enqueueString(text.toString());
    return true; // 已接管，不再走默认通道
}
```

---

## 二、在其他 Winlator 分支中集成

1. 同上引入 `library` 模块；
2. 关键是**对齐键位表**：先确认你分支 XServer 里小键盘键的真实 keyCode，
   再通过 `chineseInput.setKeyPool(intArray)` 覆盖默认值；
3. 用 `setDebugEnabled(true)` 打开日志，观察每字符注入的 keyCode / keysym 是否符合预期。

---

## 三、常见问题排查

| 现象 | 排查方向 |
|------|----------|
| 完全没反应 | `XServerBridge.isAvailable()` 是否返回 true；日志是否打印"XServer 不可用" |
| 丢字 / 断字 | 调大 `setCharDelayMs`（如 12~20ms）；或改用 `ChineseInputPro` 粘贴模式 |
| 输入乱码 | 检查 `setKeySym` 是否真的改写了键位表；keysym 是否为 `0x01000000\|codepoint` |
| 某游戏按键失灵 | 该游戏可能用到了默认小键盘键，用 `setKeyPool()` 换成该游戏不用的键 |
| ANR / 卡顿 | 确认没有在主线程调用 `enqueueString` 之外的阻塞方法；本库内部已用后台线程 |
| 重复输入 | `handleAndroidKeyEvent` / `commitText` 返回 true 后，确保不再把事件转发给 Winlator |
| 映射通知收不到 | 宿主实现 `MutableKeymap.setKeysym` 时要写键位表并广播 `MappingNotify`，不要留空（见上文陷阱） |

---

## 四、用 WinlatorInput 快速接入（推荐）

`ChineseInput`/`ChineseInputPro` 是最早的桩键池通路；新代码用 `WinlatorInput`（逐字符
注入）和 `WinlatorClipboard`（X11 剪贴板整段粘贴），注入策略都在配置里改，换分支基本
不用碰代码。

### 1. 注入端口（bionic 系要同时实现 MutableKeymap）

```java
final class BionicPort implements ServerPort, MutableKeymap {
    private final XServer xServer;
    BionicPort(XServer xServer) { this.xServer = xServer; }

    @Override public void press(int keycode, int keysym) {
        XKeycode x = xServer.keyboard.getMappedKeycode(keycode);
        if (x != null) xServer.injectKeyPress(x, keysym);
    }
    @Override public void release(int keycode) {
        XKeycode x = xServer.keyboard.getMappedKeycode(keycode);
        if (x != null) xServer.injectKeyRelease(x);
    }
    @Override public boolean isAvailable() { return xServer != null; }
    @Override public int getKeysym(int keycode) {
        return xServer.keyboard.getKeysym(keycode);          // 按分支实际方法名调整
    }
    @Override public void setKeysym(int keycode, int keysym) {
        byte id = (byte) keycode;
        xServer.keyboard.setKeysyms(id, keysym, keysym);
        xServer.windowManager.rootWindow.sendEvent(          // 广播给所有客户端
                new MappingNotify(MappingNotify.Request.KEYBOARD, id, 1));
    }
}
```

`BranchPresets.bionic()` 的键位策略是 `BIONIC_KP0`（需要保存/还原键符），端口没有实现
`MutableKeymap` 会直接在 `WinlatorInput.create` 抛 `IllegalArgumentException`。
宿主自己支持按次携带 keysym 且能还原的分支，才改用 `SlotPolicies.dedicated(键码)`。

### 2. 两个输入模式

分支里的 `chinese_input_mode` 偏好（默认 `"clipboard"`，可选 `"inject"`）可以直接沿用：

```java
private WinlatorInput input;          // 字符注入
private WinlatorClipboard clipboard;  // X11 剪贴板 + 模拟 Ctrl+V

void initInput(XServer xServer) {
    input = WinlatorInput.create(new BionicPort(xServer), BranchPresets.bionic().build());
    clipboard = WinlatorClipboard.create(clipboardPort); // 见第 5 节
}

void applyMode(boolean inject) {
    if (inject) {
        clipboard.cancelPending();     // 切换时清掉没粘的
    } else {
        input.cancelPending();         // 清掉没注入的，当前字符正常抬键
    }
}
```

输入来源建议优先接 `InputConnection.commitText`：不少输入法上屏中文时只走
`commitText`，不派发 `ACTION_MULTIPLE`。

```java
@Override
public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
    return new BaseInputConnection(this, false) {
        @Override
        public boolean commitText(CharSequence text, int newCursorPosition) {
            if (active) {
                if (injectMode) input.commitText(text);
                else clipboard.submit(text.toString());
                return true;
            }
            return super.commitText(text, newCursorPosition);
        }
    };
}

// 兼容走 KeyEvent 的输入法
@Override
public boolean dispatchKeyEvent(KeyEvent event) {
    if (active) {
        if (injectMode) {
            if (KeyEventBridge.handle(input, event.getAction(), event.getCharacters(),
                    event.getUnicodeChar(), event.getRepeatCount())) {
                return true;
            }
        } else if (KeyEventBridge.handleClipboard(clipboard,
                event.getAction(), event.getCharacters())) {
            return true;
        }
    }
    return super.dispatchKeyEvent(event);
}
```

`BranchPresets.bionic()` 默认按 BionicHub 注入模式配了普通 15ms/25ms、超过 30 字
整段 8ms/15ms 的时序；宿主想改可以用 `InputConfig.Builder.pressDurationMs` /
`gapDurationMs` / `fastInjection` 覆盖。

### 3. 统一路由与 InputConnection 捕获（推荐）

模式切换、按键桥接和删除键可以统一交给 `WinlatorTextRouter`：

```java
private WinlatorTextRouter router;

void initInput(XServer xServer) {
    clipboard = WinlatorClipboard.create(clipboardPort); // 见第 5 节
    WinlatorInput input = WinlatorInput.create(new BionicPort(xServer), BranchPresets.bionic()
            .fallbackSink(new ClipboardFallbackSink(clipboard)) // 可选：队满/断开转粘贴
            .build());
    router = new WinlatorTextRouter(input, clipboard,
            injectMode ? WinlatorTextRouter.Mode.INJECT : WinlatorTextRouter.Mode.CLIPBOARD);
}

@Override
public boolean dispatchKeyEvent(KeyEvent event) {
    if (active && router.handleKeyEvent(event.getAction(), event.getCharacters(),
            event.getUnicodeChar(), event.getRepeatCount())) {
        return true;
    }
    return super.dispatchKeyEvent(event);
}
```

`ACTION_MULTIPLE` 的整段字符走当前模式；`ACTION_DOWN` 单键在剪贴板模式下返回 false，
交回物理键位路径。退格/Delete 始终走注入，失败或不可用时由兜底缓冲接住，宿主在合适
时机调 `router.flushFallback()`。

有些输入法只走 `InputConnection.commitText`，不派发 `ACTION_MULTIPLE`。把
`InputCaptureView` 挂到宿主的根 FrameLayout（例如 `FLXServerDisplay`），点击悬浮键盘
按钮时让它取得焦点再弹键盘：

```java
InputCaptureView capture = InputCaptureView.attach(rootFrame, router);
// 弹键盘：
capture.focusAndShowKeyboard(activity);
```

`WinlatorInputConnection` 会等到 `commitText` / `finishComposingText` 再提交文本，
组合区里的退格和 `deleteSurroundingText` 只改组合缓存，不会误删 Wine 已上屏的内容。
原有 `dispatchKeyEvent` 桥接要保留，两种输入法路径互补。

剪贴板排队上限默认 16 条，满时返回 `DROPPED_QUEUE_FULL`；需要调整时用
`WinlatorClipboard.create(port, minIntervalMs, logger, capacity)`。

### 4. 显示后端差异检查

OpenGL / Vulkan / EGL / DisplayX / NativeX11 这些 X11 系后端不改变 Java
`XServer.keyboard` 到 `XServer.injectKeyPress` 的注入链路，本库核心不需要按它们分叉；
不同后端下需要宿主确认的视图类型、XServer 子类实例（例如 `NativeX11InputProxy`）和
剪贴板选区所有权见 [DISPLAY_BACKENDS.md](DISPLAY_BACKENDS.md)。

Wayland 后端（WinNative / Bannerlator 的 `winewayland.drv` + 内嵌 compositor）不走
X11 keysym，改用 `WaylandTextRouter`：

```java
WaylandTextPort waylandPort = new WaylandTextPort() {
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
        return WaylandSession.hasActiveSession(); // 换成当前宿主的会话状态
    }
};

WaylandTextRouter waylandRouter = new WaylandTextRouter(waylandPort);
InputCaptureView capture = InputCaptureView.attach(rootFrame, waylandRouter);
// 点击悬浮键盘按钮：capture.focusAndShowKeyboard(activity);
```

`WinlatorInputConnection` 已经接受 `TextInputRouter`，Wayland 下传
`WaylandTextRouter` 即可；`handleKeyEvent` 只消费 `ACTION_MULTIPLE`，`ACTION_DOWN`
返回 false，继续交给宿主的 `wl_keyboard` 路径。不要和宿主自带的
`WaylandTextInput` 同时挂两个 `InputConnection`；不要把 `WinlatorInput` /
`WinlatorClipboard` / `X11ClipboardSelection` 接到 Wayland 会话。WinNative 虽然
仍创建 X server 做输入记账，但镜像给 compositor 的是 evdev 键码，不是 Java keymap
里的 keysym。

Linux Steam 运行时（`runtime=gamescope`）先确认宿主实现：Bannerlator / WinNative
把 gamescope 作为内嵌 Wayland compositor 的客户端，可复用
`WaylandTextRouter` + `WaylandTextPort`，但必须真机确认 gamescope 对
`zwp_text_input_v3` 的代理；GameNative 的 `GamescopeInputSink` 只把 `keyPress`
转成 evdev（keysym 被丢弃），无键位字符走 `XServer.injectCharacter` →
`InputEventSink.text` → `nativeText`，改用 `GamescopeTextRouter`：

```java
GamescopeTextPort gamescopePort = new GamescopeTextPort() {
    @Override public void commitText(String text) {
        // 宿主转发到 XServer.injectCharacter / InputEventSink.text → nativeText
        hostGamescopeText(text);
    }
    @Override public void deleteSurroundingText(int before, int after) {
        // 按次数发送 libgamenative_drm 的 evdev Backspace / Delete
        hostGamescopeDelete(before, after);
    }
    @Override public boolean isAvailable() {
        return hostGamescopeSessionActive();
    }
};

GamescopeTextRouter gamescopeRouter = new GamescopeTextRouter(gamescopePort);
InputCaptureView capture = InputCaptureView.attach(rootFrame, gamescopeRouter);
```

`GamescopeTextRouter.preedit` 为 no-op；`handleKeyEvent` 只消费 `ACTION_MULTIPLE`，
`ACTION_DOWN` 返回 false 继续走宿主 evdev 路径。`GamescopeTextPort` 实现必须线程安全，
删除按键由宿主按 `before`/`after` 次数发 Backspace / Delete。不要在该会话使用
`WinlatorInput` / `WinlatorClipboard` / `X11ClipboardSelection`。完整清单见
[DISPLAY_BACKENDS.md](DISPLAY_BACKENDS.md)。

### 5. X11 剪贴板粘贴通道

`X11ClipboardSelection` 负责保存文本和按 target 编码 `UTF8_STRING` / `STRING` /
`TARGETS` / `TIMESTAMP`，XServer 侧只需接线：

```java
// 创建（atom 编号以宿主 XServer 的 Atom 表为准）
X11ClipboardSelection selection = new X11ClipboardSelection(
        Atom.internAtom("UTF8_STRING"), Atom.getId("STRING"),
        Atom.internAtom("TARGETS"), Atom.internAtom("TIMESTAMP"));

ClipboardPort clipboardPort = new ClipboardPort() {
    public void setClipboardText(String text) {
        selection.setText(text);
        selectionManager.setSelection(clipboardAtom, null, null, 0);
        selectionManager.setSelection(clipboardAtom, rootWindow, null, 0);
    }
    public void sendPasteShortcut() {
        xServer.injectKeyPress(XKeycode.KEY_CTRL_L); sleep(20);
        xServer.injectKeyPress(XKeycode.KEY_V);      sleep(50);
        xServer.injectKeyRelease(XKeycode.KEY_V);    sleep(20);
        xServer.injectKeyRelease(XKeycode.KEY_CTRL_L); sleep(30);
    }
    public boolean isAvailable() { return xServer != null; }
};

// XClientRequestHandler 收到 ConvertSelection(24) 时：
X11ClipboardSelection.Data data = selection.encode(target, time);
if (data != null) {
    requestor.modifyProperty(property, data.type,
            data.format == X11ClipboardSelection.FORMAT_INT_ARRAY
                    ? Property.Format.INT_ARRAY : Property.Format.BYTE_ARRAY,
            Property.Mode.REPLACE, data.bytes());
    sendSelectionNotify(client, time, requestorId, selection, target, property);
} else {
    sendSelectionNotify(client, time, requestorId, selection, target, 0);
}
```

`WinlatorClipboard` 默认两次粘贴间隔 1900ms（沿用分支的 `MIN_INPUT_INTERVAL_MS`），
`submit` 可能在后台线程读选区，宿主自己处理线程切换。

`share_android_clipboard`（Winlator 11.3 / NeuralScale v6 默认 false）是宿主策略，不是库里的开关：开启后
`setClipboardText` 不要把 `CLIPBOARD` 选区抢到自己名下（宿主自己同步安卓与 Wine 剪贴板，
`ConvertSelection` 回 `property=0`），`sendPasteShortcut` 仍照常发 Ctrl+V；两条桥只能
有一条拥有选区。BionicHub 4 的 `WineRequestHandler`（TCP 20000，格式 13 为 UTF-16LE）属于
应用层剪贴板同步，不在本库内。

两个模式按偏好二选一，不要再同时接旧版 `ChineseInput`/`ChineseInputPro`：旧 API 有
自己的队列和桩键，和 `WinlatorInput` 同时用会抢同一个键位和选区。onDestroy 里调
`input.shutdown()` / `clipboard.shutdown()`。

---

## 五、悬浮按钮面板

`com.winlator.input.ui.FloatingPanel` 是纯 android.* 的悬浮按钮组件（无 androidx、
无资源文件），带拖拽换位和位置记忆，配合输入开关用正好：

```java
FloatingPanel panel = FloatingPanel.attach(activity, R.id.FLXServerDisplay,
        PreferenceManager.getDefaultSharedPreferences(activity), "floating_btn",
        new FloatingPanel.Callback() {
            public void onClick(String tag, TextView button) {
                if ("keyboard".equals(tag))
                    button.setText(activity.toggleChineseInput() ? "中文输入" : "键盘");
                else if ("pause".equals(tag))
                    button.setText(togglePause() ? "继续" : "暂停");
            }
            public boolean onLongClick(String tag, TextView button) {
                if ("keyboard".equals(tag)) { paste(); return true; }
                return false;
            }
        });
panel.addButton("pause", "暂停");
panel.addButton("keyboard", "键盘");
```

位置记忆键用 `前缀_x` / `前缀_y` 存在传入的 SharedPreferences 里，老用户已记忆的
位置沿用旧键名即可无损升级。拖拽和恢复位置会夹在容器可见范围内。

面板尺寸与透明度由 `FloatingPanel` 自己持久化：

```java
float sizeDp = prefs.getInt("floating_button_size", 44);          // BionicHub 4 默认 44dp
float alpha = prefs.getInt("floating_button_alpha", 255) / 255f;  // BionicHub 4 默认不透明
panel.setButtonSizeDp(sizeDp); // 0 表示按内容自适应，上限 160dp
panel.setAlpha(alpha);         // 0f~1f，只影响绘制，不改变点击区域
```

两项分别写入 `前缀_button_size_dp` 与 `前缀_alpha`，重新 attach 时自动恢复。

BionicHub 4 的悬浮键盘按钮偏好可以直接接上：

```java
// 1. 点击按钮弹起软键盘（与各分支 AppUtils.showKeyboard 同实现）
SoftKeyboard.show(activity);

// 2. 尺寸/透明度用 FloatingPanel 配置（见上）
TextView btn = panel.addButton("keyboard", "⌨");
// 需要图标按钮时可用 ImageView 自行替换，或把按钮文案换成图标字符

// 3. 只有 show_floating_keyboard 为 true 时才 attach 面板
if (prefs.getBoolean("show_floating_keyboard", false)) { panel = FloatingPanel.attach(...); }
```

BionicHub 4 把位置存成 `keyboard_btn_center_x/y` 浮点中心坐标、默认左下角；`FloatingPanel`
存的是左上角整数 `前缀_x/y`、默认右上角。要沿用旧位置可读取后换算成左上角再通过
`SharedPreferences` 写入新键；旧位置越界时会被夹回容器内。

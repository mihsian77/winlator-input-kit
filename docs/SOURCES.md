# 三家实现对照

记录这次排查读到的具体位置和结论，方便以后核对，也方便别人接手时不用再扒一遍。

## 排查范围

- bionic 系（`com.winlator.cmod`）：`X11ClipboardManager` / `Keyboard` / `XServer` / `InputDeviceManager` / `XServerDisplayActivity` / `KeyboardRequests`
- 上游系（`com.winlator`）：`E02_KeyInput`（`com.ewt45.winlator` 包）/ `Keyboard` / `XServer`
- 第三个分支：`Keyboard.injectUnicodeChar` 与 `XKeycode.KEY_IME`

## 相同的部分

这几个类三家逐行一致，差异只在 jadx 反编译时写进去的注释行：

| 类 / 方法 | 说明 |
|---|---|
| `XServer.injectKeyPress(XKeycode, int)` | 都是加锁后转调 `keyboard.setKeyPress(id, keysym)` |
| `Keyboard.setKeyPress(byte, int)` | 修饰键处理、`pressedKeys` 去重、`triggerOnKeyPress` 完全一致 |
| `KeyboardRequests` | keymap 查询的序列化逻辑一致 |
| `InputDeviceManager.onKeyPress(byte, int)` | 选窗口、算坐标、构造事件的过程一致 |

**所以三家的字符注入在 Java 层走的是同一条路，差别不在这一层。**

## keysym 到 Wine 的实际路径

这是排查中最容易搞错的一点。`onKeyPress` 的实现是：

```java
if (keysym != 0 && !keyboard.hasKeysym(keycode, keysym)) {
    keyboard.setKeysyms(keycode, keysym, keysym);          写进 keymap
    eventWindow.sendEvent(new MappingNotify(KEYBOARD, keycode, 1));   通知客户端
}
eventWindow.sendEvent(1, new KeyPress(keycode, ...));      发按键，只带 keycode
```

**`KeyPress` 事件里没有 keysym 字段。** keysym 是通过 keymap 传递给客户端的：
Wine 收到 `MappingNotify` 后重新拉一次 keyboard mapping，更新本地映射表，
收到 `KeyPress` 时用 keycode 查出 keysym，再转换成字符。

Wine 侧的转换规则在 `winex11.drv`：keysym 落在 `0x01000000 ~ 0x0110ffff` 时，
`codepoint = keysym - 0x01000000`。这就是标准写法能出字的原因。

## 三家的中文输入实现

| 项 | bionic 系 | ewt45 系 | 第三家 |
|---|---|---|---|
| 入口 | `X11ClipboardManager.handleAndroidKeyEvent` | `E02_KeyInput.handleAndroidKeyEvent` | `Keyboard.injectUnicodeChar` |
| 触发条件 | `ACTION_MULTIPLE` + `getCharacters()` | `ACTION_MULTIPLE` + `getCharacters()` | 外部直接调用方法 |
| keysym 公式 | `cp > 0xFF ? 16777216 \| cp : cp` | `cp > 0xFF ? cp \| 0x01000000 : cp` | `16777216 + cp` |
| 载体键 | 单个 `KEY_KP_0` | `availableKeycodes` 池 | `KEY_IME(120)` |
| 队列 | `LinkedBlockingQueue<String>`，无界 | `LinkedBlockingQueue<CharacterTask>`，有界 | 无队列，同步 |
| 线程 | `Chinese-Inject-Thread` | `processLoop` | 调用方线程 |
| 延迟 | 未固定，逐字符 `injectKeyPress` → `injectKeyRelease` | `KEY_PRESS_DURATION_MS` | `Thread.sleep(10L)` |
| 剪贴板兜底 | 有（`injectMode=false` 时走 `setClipboardText`） | 有（`pasteMode`） | 无 |

**关键结论：bionic 系和 ewt45 系的 keysym 公式完全相同**，都是标准 Unicode 写法、
ASCII 不加前缀。两家真正的区别只是载体键——一个是固定单键，一个是池。

第三家是异类：它对所有码位都加前缀，ASCII 也不例外。

## 一处需要说明的误判

最初读 `Keyboard.onKeyEvent` 时看到这一行：

```java
xServer.injectKeyPress(xKeycode, xKeycode != XKeycode.KEY_ENTER ? event.getUnicodeChar() : 0);
```

据此以为 bionic 系用裸码位当 keysym。**这是错的。** 那行处理的是**单键**（物理键盘或
输入法逐键提交），走的是 `ACTION_DOWN`，参数是 `getUnicodeChar()` 的返回值。
中文上屏走的是 `ACTION_MULTIPLE`，在 `X11ClipboardManager` 里，用的是标准 Unicode 写法。

两条路的区别：

- `ACTION_DOWN`：一次一个字符，`getUnicodeChar()` 拿码位，直接当 keysym
- `ACTION_MULTIPLE`：一次一整串，`getCharacters()` 拿字符串，逐字符算 `0x01000000 | cp`

输入法上屏中文属于后者。

## 第三家为什么可能不完整

第三家走 `PostMessage WM_CHAR` 那条通道，需要在 Wine 进程里跑一个辅助程序；
X11 那条是备用，用的是 `KEY_IME(120)` 这个非常规键码，Wine 侧未必有映射。
两条路任何一条不通，表现就是「中文打不出来」或者「打出来不完整」。

这与代码层看到的现象一致：它的写法在格式上更规范（专用键 + 标准前缀），
但实际依赖的通道条件更苛刻。

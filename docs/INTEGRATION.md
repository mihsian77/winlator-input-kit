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

> **陷阱：`setKeySym` 必须能写也必须能还原，不能留空。** 部分 Winlator 分支（nm 及
> 其衍生）的 InputDeviceManager 在 KeyPress 时发现 keysym 不在当前 keymap，会自动
> 改写映射并发 MappingNotify——但这条自动路径**只有改写，没有恢复**。桥如果留空，
> 桩键会被永久改成上一次输入的字符：用户退出中文输入后按小键盘 0，打出来的是最后
> 输入的那个字。
>
> 正确做法是桥真写键位表并广播 MappingNotify，注入完由派发器把原 keysym 写回去。
> 先写数组会不会让"该键位是否已映射"的检查误判？会，所以写的时候要同时改映射和发
> 通知，别指望宿主的自动机制兜底。宿主需要在键位改动后广播 MappingNotify 给所有
> 已完成握手的客户端，只发焦点窗口的话，切窗口后对方还在用旧映射。
>
> 这种情况下别直接用 `BranchPresets.bionic()`：它配的是 `dedicated(90)`，、
> `needsMutableKeymap=false`，派发器不会保存和还原键符。改成
> `SlotPolicies.custom(new int[]{90}, true, "BIONIC_KP0")`，同时让桥实现
> `MutableKeymap`。只有当宿主的自动映射自带恢复时，才继续用 `bionic()`。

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
| 映射通知收不到 | 宿主若带自动键位映射机制，`setKeySym` 要留空（见上文陷阱）；两者只能选一个做映射改写 |

---

## 四、用 WinlatorInput 快速接入（推荐）

`ChineseInput`/`ChineseInputPro` 是最早的桩键池通路；新代码建议用 `WinlatorInput`
门面，注入策略（键符写法、键位池、兜底）都在 `InputConfig` 里配，换分支基本不用
碰代码。完整接法三步：

```java
// 1. Activity 里惰性创建，BranchPresets 选与你分支键位一致的预设
public boolean toggleChineseInput() {
    if (input == null) {
        input = WinlatorInput.create(new ServerPort() {
            public void press(int keycode, int keysym) {
                XKeycode x = xServer.keyboard.getMappedKeycode(keycode);
                if (x != null) xServer.injectKeyPress(x, keysym);
            }
            public void release(int keycode) {
                XKeycode x = xServer.keyboard.getMappedKeycode(keycode);
                if (x != null) xServer.injectKeyRelease(x);
            }
            public boolean isAvailable() { return xServer != null; }
        }, BranchPresets.bionic().build());
    }
    active = !active;
    return active; // 激活后 AppUtils.showKeyboard(activity) 弹软键盘
}

// 2. dispatchKeyEvent 里拦截输入法上屏的字符
@Override
public boolean dispatchKeyEvent(KeyEvent event) {
    if (active && KeyEventBridge.handle(input,
            event.getAction(), event.getCharacters(), event.getUnicodeChar())) {
        return true;
    }
    return super.dispatchKeyEvent(event);
}

// 3. 粘贴模式（可选）：ChineseInputPro 走 XServerBridge，与 WinlatorInput 并存互不干扰
public int pasteChineseInput() {
    if (pasteInput == null) pasteInput = new ChineseInputPro(bridge);
    return pasteInput.pasteFromClipboard(this).length();
}
```

两条通路可以并存：`WinlatorInput` 管软键盘逐字上屏，`ChineseInputPro` 管剪贴板
整段粘贴（给逐字注入会丢字的软件用）。onDestroy 里各 `release()` / `shutdown()`。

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
位置沿用旧键名即可无损升级。

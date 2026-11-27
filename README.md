# winlator-input-kit

往 Winlator 这类跑在 Android 上的 Wine 环境里输入字符的小库。主要解决中文输入，
同时把"不同分支用的写法不一样"这件事做成配置，换个值就能适配，不用改代码。

## 库里有什么

- `WinlatorInput`（`dev.mihsian.input.api`）：新门面，注入策略配置化，推荐接入入口
- `ChineseInput` / `ChineseInputPro`（`com.winlator.input`）：小键盘桩键池通路，
  Pro 版带剪贴板粘贴模式
- `ServerPort` / `XServerBridge`（SPI）：宿主只需要实现的两个薄接口
- `FloatingPanel`（`com.winlator.input.ui`）：悬浮按钮面板，拖拽换位 + 位置记忆，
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

宿主侧只需要实现两个方法，告诉库怎么发按键：

```java
WinlatorInput input = WinlatorInput.create(
    new ServerPort() {
        public void press(int keycode, int keysym) { xServer.injectKeyPress(map[keycode], keysym); }
        public void release(int keycode)            { xServer.injectKeyRelease(map[keycode]); }
        public boolean isAvailable()                { return xServer.isConnected(); }
    },
    InputConfig.defaults()
);

input.commitText("你好");
```

如果宿主的注入方法还要改写键盘映射（桩键复用那种），额外实现 `MutableKeymap`
的两个方法就行，库会自动检测：

```java
public int  getKeysym(int keycode)              { return keyboard.getKeysym(keycode); }
public void setKeysym(int keycode, int keysym)  { keyboard.setKeysym(keycode, keysym); }
```

**换分支只需改 `ServerPort` 里那两行**，核心逻辑不用动。

## 配置

```java
InputConfig.builder()
    .keysymPolicy(KeysymPolicies.unicode())   // unicode / alwaysPrefixed / raw
    .slotPolicy(SlotPolicies.stub())          // 小键盘边角键池；或 dedicated(键码)
    .queueCapacity(1024)
    .pressDurationMs(8)
    .logger(myLogger)
    .build()
```

不确定目标分支该用哪组合？`BranchPresets` 里有现成的：

```java
InputConfig cfg = BranchPresets.bionic()   // 或 nm() / pulse(customKeycodes) / generic()
    .fallbackSink(sink)                    // 队列满、连接断了转剪贴板
    .build();
```

预设参数来自对两个整合版 APK 的逆向，三个分支的载体键和 keysym 前缀都不一样，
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

宿主包名不同、`XServer` 类型不同都没关系，`ServerPort` 这层把它们隔开。

## 旧版 API

`com.winlator.input` 下的 `ChineseInput` / `ChineseInputPro` 保留着，没删。
新写的东西在 `dev.mihsian.input`，两套互不影响。旧 API 内部还是原来的实现，
不转调新核心——等新架构在设备上验过再合并，避免一上来两处都改。

## 目录

```
library/src/main/java/dev/mihsian/input/
├── api/      WinlatorInput  InputConfig  CommitResult  Logger
├── core/     CharDispatcher  SlotPool
├── spi/      ServerPort  MutableKeymap  FallbackSink
├── policy/   KeysymPolicies  SlotPolicies
├── branch/   BranchPresets
├── android/  KeyEventBridge
└── diag/     Counters  DiagSnapshot
```

设计取舍写在 [docs/DESIGN.md](docs/DESIGN.md)。

## 测试

单测在 plain JVM 上跑，不依赖 Android：

```
javac -d build $(find library/src/main/java/dev -name '*.java')
javac -cp build:junit.jar:hamcrest.jar -d testbuild $(find library/src/test/java/dev -name '*.java')
java -cp build:testbuild:junit.jar:hamcrest.jar org.junit.runner.JUnitCore dev.mihsian.input.CharDispatcherTest
```

覆盖了 keysym 三种写法、键位池借还、代理对展开、键符还原、队列满和宿主不可用。

## License

[MIT](LICENSE)

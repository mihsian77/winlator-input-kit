package dev.mihsian.input;

import dev.mihsian.input.android.ImeTextBuffer;
import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.api.ClipboardFallbackSink;
import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.api.WinlatorClipboard;
import dev.mihsian.input.api.WinlatorInput;
import dev.mihsian.input.api.WinlatorTextRouter;
import dev.mihsian.input.policy.KeysymPolicies;
import dev.mihsian.input.spi.ClipboardPort;
import dev.mihsian.input.spi.FallbackSink;
import dev.mihsian.input.spi.MutableKeymap;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

/**
 * 双通道路由、InputConnection 组合文本状态机、剪贴板排队上限与兜底适配的测试。
 */
public class RouterAndImeTest {

    static final class RecordingPort implements MutableKeymap {
        final List<int[]> presses = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> releases = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, Integer> keymap = new ConcurrentHashMap<>();
        volatile boolean available = true;
        volatile CountDownLatch gate = null;
        volatile CountDownLatch entered = null;
        volatile boolean throwOnPress = false;

        @Override public void press(int keycode, int keysym) {
            if (entered != null) entered.countDown();
            CountDownLatch g = gate;
            if (g != null) {
                try { g.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            }
            presses.add(new int[]{keycode, keysym});
            if (throwOnPress) throw new IllegalStateException("press boom");
        }
        @Override public void release(int keycode) { releases.add(keycode); }
        @Override public boolean isAvailable() { return available; }
        @Override public int getKeysym(int keycode) {
            Integer v = keymap.get(keycode);
            return v != null ? v : 0;
        }
        @Override public void setKeysym(int keycode, int keysym) { keymap.put(keycode, keysym); }
    }

    static final class RecordingClipboardPort implements ClipboardPort {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final List<Long> pasteTimes = Collections.synchronizedList(new ArrayList<>());
        volatile CountDownLatch gate = null;
        final CountDownLatch entered = new CountDownLatch(1);

        @Override public void setClipboardText(String text) { events.add("set:" + text); }
        @Override public void sendPasteShortcut() {
            events.add("paste");
            pasteTimes.add(System.currentTimeMillis());
            entered.countDown();
            CountDownLatch g = gate;
            if (g != null) {
                try { g.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            }
        }
        @Override public boolean isAvailable() { return true; }
    }

    static final class RecordingSink implements FallbackSink {
        final List<String> delivered = Collections.synchronizedList(new ArrayList<>());
        @Override public void deliver(String text) { delivered.add(text); }
    }

    private WinlatorInput input;
    private WinlatorClipboard clipboard;
    private WinlatorTextRouter router;

    @After
    public void tearDown() {
        if (router != null) router.shutdown();
        if (input != null) input.shutdown();
        if (clipboard != null) clipboard.shutdown();
    }

    private static void waitFor(BooleanSupplier cond, long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) return;
            Thread.sleep(5);
        }
    }

    private static InputConfig fastConfig() {
        return InputConfig.builder()
                .keysymPolicy(KeysymPolicies.unicode())
                .pressDurationMs(1)
                .gapDurationMs(0)
                .build();
    }

    // ------------------------------------------------------------ 路由模式

    @Test
    public void routerInjectModeHandlesTextKeysAndDeletion() throws Exception {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, fastConfig());
        router = WinlatorTextRouter.injectOnly(input);

        assertEquals(CommitResult.ACCEPTED, router.commit("中"));
        assertTrue(router.handleKeyEvent(KeyEventBridge.ACTION_MULTIPLE, "中文", 0));
        assertEquals(CommitResult.ACCEPTED, router.deleteBackward(2));
        assertEquals(CommitResult.ACCEPTED, router.deleteForward(1));

        waitFor(() -> port.presses.size() >= 6, 3000);
        assertEquals(6, port.presses.size());
        assertEquals(0x01004E2D, port.presses.get(0)[1]);
        assertEquals(0x01004E2D, port.presses.get(1)[1]);
        assertEquals(0x01006587, port.presses.get(2)[1]);
        assertEquals(KeysymPolicies.XK_BACKSPACE, port.presses.get(3)[1]);
        assertEquals(KeysymPolicies.XK_BACKSPACE, port.presses.get(4)[1]);
        assertEquals(KeysymPolicies.XK_DELETE, port.presses.get(5)[1]);
    }

    @Test
    public void routerClipboardModeRoutesTextAndKeepsControlOnInjection() throws Exception {
        RecordingPort port = new RecordingPort();
        RecordingClipboardPort cbPort = new RecordingClipboardPort();
        input = WinlatorInput.create(port, fastConfig());
        clipboard = WinlatorClipboard.create(cbPort, 0);
        router = new WinlatorTextRouter(input, clipboard, WinlatorTextRouter.Mode.CLIPBOARD);

        assertEquals(CommitResult.ACCEPTED, router.commit("你好"));
        assertEquals(CommitResult.DROPPED_INVALID, router.commit("\uD800"));
        assertEquals(CommitResult.ACCEPTED, router.commit(0x4E2D));
        assertEquals(CommitResult.ACCEPTED, router.commit("\n"));
        assertEquals(CommitResult.ACCEPTED, router.deleteBackward(1));
        assertTrue(router.handleKeyEvent(KeyEventBridge.ACTION_MULTIPLE, "粘贴", 0));
        assertFalse("剪贴板模式下单键按下交回物理键位路径",
                router.handleKeyEvent(KeyEventBridge.ACTION_DOWN, null, 'a'));

        waitFor(() -> cbPort.events.size() >= 6, 3000);
        waitFor(() -> port.presses.size() >= 2, 3000);
        assertEquals(Arrays.asList("set:你好", "paste", "set:中", "paste", "set:粘贴", "paste"),
                cbPort.events);
        assertEquals(KeysymPolicies.XK_RETURN, port.presses.get(0)[1]);
        assertEquals(KeysymPolicies.XK_BACKSPACE, port.presses.get(1)[1]);
    }

    @Test
    public void setModeCancelsOldChannelOnly() throws Exception {
        RecordingPort port = new RecordingPort();
        port.gate = new CountDownLatch(1);
        port.entered = new CountDownLatch(1);
        input = WinlatorInput.create(port, fastConfig());
        RecordingClipboardPort cbPort = new RecordingClipboardPort();
        clipboard = WinlatorClipboard.create(cbPort, 0);
        router = new WinlatorTextRouter(input, clipboard, WinlatorTextRouter.Mode.INJECT);

        router.commit('a');
        assertTrue(port.entered.await(2, TimeUnit.SECONDS));
        router.commit('b');
        assertEquals(1, router.pendingInput());

        router.setMode(WinlatorTextRouter.Mode.CLIPBOARD);
        assertEquals("切到剪贴板时清掉待注入字符", 0, router.pendingInput());

        port.gate.countDown();
        waitFor(() -> port.releases.size() >= 1, 2000);

        cbPort.gate = new CountDownLatch(1);
        router.commit("第一段");
        assertTrue(cbPort.entered.await(2, TimeUnit.SECONDS));
        router.commit("第二段");
        assertEquals(1, router.pendingClipboard());

        router.setMode(WinlatorTextRouter.Mode.INJECT);
        assertEquals("切回注入时清掉待粘贴文本", 0, router.pendingClipboard());
        cbPort.gate.countDown();
        Thread.sleep(150);
        assertEquals(1, cbPort.pasteTimes.size());
    }

    @Test
    public void setModeRejectsMissingClipboard() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, fastConfig());
        router = WinlatorTextRouter.injectOnly(input);
        try {
            router.setMode(WinlatorTextRouter.Mode.CLIPBOARD);
            fail("没有剪贴板通道时应拒绝切换");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("WinlatorClipboard"));
        }
    }

    // ------------------------------------------------------------ 剪贴板上限与兜底

    @Test
    public void clipboardQueueIsBounded() throws Exception {
        RecordingClipboardPort cbPort = new RecordingClipboardPort();
        cbPort.gate = new CountDownLatch(1);
        clipboard = WinlatorClipboard.create(cbPort, 0, null, 1);

        assertEquals(CommitResult.ACCEPTED, clipboard.submit("a"));
        assertTrue(cbPort.entered.await(2, TimeUnit.SECONDS));
        assertEquals(CommitResult.ACCEPTED, clipboard.submit("b"));
        assertEquals(CommitResult.DROPPED_QUEUE_FULL, clipboard.submit("c"));
        assertEquals(1, clipboard.pending());

        cbPort.gate.countDown();
        waitFor(() -> cbPort.pasteTimes.size() >= 2, 2000);
        assertEquals(2, cbPort.pasteTimes.size());
    }

    @Test
    public void clipboardFallbackSinkDeliversOverflow() throws Exception {
        RecordingPort port = new RecordingPort();
        port.available = false;
        RecordingClipboardPort cbPort = new RecordingClipboardPort();
        clipboard = WinlatorClipboard.create(cbPort, 0);
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .gapDurationMs(0)
                .fallbackSink(new ClipboardFallbackSink(clipboard))
                .fallbackLimit(64)
                .build());

        input.commitText("你好");
        input.flushFallback();

        waitFor(() -> cbPort.events.size() >= 2, 2000);
        assertEquals(Arrays.asList("set:你好", "paste"), cbPort.events);
    }

    @Test
    public void dispatchFailureUsesFallbackAfterHostDisconnects() throws Exception {
        RecordingPort port = new RecordingPort();
        port.gate = new CountDownLatch(1);
        port.entered = new CountDownLatch(1);
        RecordingSink sink = new RecordingSink();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .gapDurationMs(0)
                .fallbackSink(sink)
                .fallbackLimit(64)
                .build());

        input.commit('a');
        assertTrue(port.entered.await(2, TimeUnit.SECONDS));
        input.commit('b');
        port.available = false;
        port.gate.countDown();
        waitFor(() -> port.presses.size() >= 1 && input.pending() == 0, 2000);

        input.flushFallback();
        assertEquals(1, sink.delivered.size());
        assertEquals("b", sink.delivered.get(0));
        assertEquals(1, input.diag().failed);
    }

    // ------------------------------------------------------------ 非法码位与组合文本

    @Test
    public void clipboardModeRejectsMixedInvalidSurrogates() throws Exception {
        RecordingPort port = new RecordingPort();
        RecordingClipboardPort cbPort = new RecordingClipboardPort();
        input = WinlatorInput.create(port, fastConfig());
        clipboard = WinlatorClipboard.create(cbPort, 0);
        router = new WinlatorTextRouter(input, clipboard, WinlatorTextRouter.Mode.CLIPBOARD);

        assertEquals(CommitResult.DROPPED_INVALID, router.commit("a\uD800"));
        assertEquals(CommitResult.DROPPED_INVALID, router.commit("\uD800a"));
        assertEquals(CommitResult.ACCEPTED, router.commit("你好"));

        waitFor(() -> cbPort.events.size() >= 2, 2000);
        assertEquals(Arrays.asList("set:你好", "paste"), cbPort.events);
        assertTrue("非法代理项不应进入注入通道", port.presses.isEmpty());
        assertEquals(0, input.pending());
    }

    @Test
    public void invalidCodePointsAreRejected() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, fastConfig());

        assertEquals(CommitResult.DROPPED_INVALID, input.commitChar('\uD800'));
        assertEquals(CommitResult.DROPPED_INVALID, input.commit(0x110000));
        assertEquals(CommitResult.DROPPED_INVALID, input.commit(-1));
        assertEquals(0, input.pending());
        assertTrue(port.presses.isEmpty());
    }

    @Test
    public void imeTextBufferTracksCompositionAndDeletion() {
        ImeTextBuffer buffer = new ImeTextBuffer();
        buffer.setComposing("nih");
        assertEquals("nih", buffer.composingText());
        assertEquals(0, buffer.deleteBefore(1));
        assertEquals("ni", buffer.composingText());
        assertFalse("组合区非空时退格只改缓存", buffer.backspace());
        assertEquals("n", buffer.composingText());
        assertEquals("你好", buffer.commit("你好"));
        assertTrue(buffer.isEmpty());
        assertNull(buffer.finish());

        buffer.setComposing("你好");
        assertEquals("你好", buffer.finish());
        assertNull(buffer.finish());

        buffer.setComposing("ab");
        assertEquals("", buffer.commit(""));
        assertNull("commitText 空串取消组合", buffer.finish());

        buffer.setComposing("ab");
        assertFalse("组合区非空时向后删除由组合区处理", buffer.deleteForward());
        assertEquals(3, buffer.deleteBefore(5));
        assertTrue(buffer.isEmpty());
        assertEquals(2, buffer.deleteAfter(2));

        buffer.setComposing("😀");
        assertEquals(0, buffer.deleteBefore(1));
        assertTrue("按码点删除，不能留下半个代理对", buffer.isEmpty());
        assertTrue(buffer.deleteForward());
    }
}

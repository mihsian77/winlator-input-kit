package dev.mihsian.input;

import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.api.WinlatorClipboard;
import dev.mihsian.input.api.WinlatorInput;
import dev.mihsian.input.branch.BranchPresets;
import dev.mihsian.input.spi.ClipboardPort;
import dev.mihsian.input.spi.FallbackSink;
import dev.mihsian.input.spi.MutableKeymap;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * 分支预设、兜底通道、KeyEvent 桥接的测试。
 *
 * <p>兜底测试全部用 latch 钉住派发线程，不依赖 sleep 时序。</p>
 */
public class BranchAndFallbackTest {

    static final class RecordingPort implements MutableKeymap {
        final List<int[]> presses = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> releases = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, Integer> keymap = new ConcurrentHashMap<>();
        volatile boolean available = true;
        CountDownLatch gate = null;
        CountDownLatch entered = null;

        @Override public void press(int keycode, int keysym) {
            if (entered != null) entered.countDown();
            if (gate != null) {
                try { gate.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            }
            presses.add(new int[]{keycode, keysym});
        }
        @Override public void release(int keycode) { releases.add(keycode); }
        @Override public boolean isAvailable() { return available; }
        @Override public int getKeysym(int keycode) {
            Integer v = keymap.get(keycode);
            return v != null ? v : 0;
        }
        @Override public void setKeysym(int keycode, int keysym) { keymap.put(keycode, keysym); }
    }

    static final class RecordingSink implements FallbackSink {
        final List<String> delivered = Collections.synchronizedList(new ArrayList<>());
        @Override public void deliver(String text) { delivered.add(text); }
    }

    private WinlatorInput input;

    @After
    public void tearDown() {
        if (input != null) input.shutdown();
    }

    // ------------------------------------------------------------ 分支预设

    @Test
    public void bionicPresetUsesKpZeroCarrierWithKeymapRestore() {
        InputConfig cfg = BranchPresets.bionic().build();
        assertEquals("BIONIC_KP0", cfg.slotPolicy().name());
        assertArrayEquals(new int[]{90}, cfg.slotPolicy().keycodes());
        assertTrue("bionic 宿主只改写不还原，必须走键符保存/还原", cfg.slotPolicy().needsMutableKeymap());
        assertEquals("UNICODE", cfg.keysymPolicy().name());
        assertEquals(0x01004E2D, cfg.keysymPolicy().toKeysym(0x4E2D));
        assertEquals(0x61, cfg.keysymPolicy().toKeysym('a'));
        assertEquals(15, cfg.pressDurationMs());
        assertEquals(25, cfg.gapDurationMs());
        assertEquals(30, cfg.fastThreshold());
        assertEquals(8, cfg.fastPressDurationMs());
        assertEquals(15, cfg.fastGapDurationMs());
    }

    @Test
    public void nmPresetUsesImeKeyAndAlwaysPrefixed() {
        InputConfig cfg = BranchPresets.nm().build();
        assertArrayEquals(new int[]{120}, cfg.slotPolicy().keycodes());
        assertEquals("ALWAYS_PREFIXED", cfg.keysymPolicy().name());
        assertEquals(0x01000061, cfg.keysymPolicy().toKeysym('a'));
        assertEquals(0xFF0D, cfg.keysymPolicy().toKeysym('\n'));
    }

    @Test
    public void pulsePresetUsesCustomPoolWithKeymapRewrite() {
        int[] keys = {1000, 1001, 1002};
        InputConfig cfg = BranchPresets.pulse(keys).build();
        assertEquals("PULSE_CUSTOM", cfg.slotPolicy().name());
        assertTrue(cfg.slotPolicy().needsMutableKeymap());
        assertArrayEquals(keys, cfg.slotPolicy().keycodes());
    }

    @Test
    public void genericPresetIsTheDefaultStubPool() {
        InputConfig cfg = BranchPresets.generic().build();
        assertEquals("STUB_KP", cfg.slotPolicy().name());
        assertEquals(16, cfg.slotPolicy().keycodes().length);
        assertNull(cfg.fallbackSink());
    }

    // ------------------------------------------------------------ 兜底

    @Test
    public void unavailableHostBuffersUntilExplicitFlush() {
        RecordingPort port = new RecordingPort();
        port.available = false;
        RecordingSink sink = new RecordingSink();
        input = WinlatorInput.create(port, InputConfig.builder()
                .fallbackSink(sink).fallbackLimit(64).build());

        assertEquals(CommitResult.ACCEPTED, input.commitText("你好"));
        assertEquals(2, input.pendingFallback());
        assertTrue(sink.delivered.isEmpty());

        input.flushFallback();
        assertEquals(1, sink.delivered.size());
        assertEquals("你好", sink.delivered.get(0));
        assertEquals(0, input.pendingFallback());
        assertEquals(2, input.diag().fallbackChars);
    }

    @Test
    public void fallbackDeliversWhenLimitReached() {
        RecordingPort port = new RecordingPort();
        port.available = false;
        RecordingSink sink = new RecordingSink();
        input = WinlatorInput.create(port, InputConfig.builder()
                .fallbackSink(sink).fallbackLimit(8).build());

        input.commitText("一二三四五六七八九十");
        assertEquals(1, sink.delivered.size());
        assertEquals("一二三四五六七八", sink.delivered.get(0));
        assertEquals(2, input.pendingFallback());
    }

    @Test
    public void queueFullGoesToFallbackInsteadOfDropping() throws Exception {
        RecordingPort port = new RecordingPort();
        port.gate = new CountDownLatch(1);
        port.entered = new CountDownLatch(1);
        RecordingSink sink = new RecordingSink();
        input = WinlatorInput.create(port, InputConfig.builder()
                .queueCapacity(1)
                .pressDurationMs(1)
                .fallbackSink(sink)
                .fallbackLimit(64)
                .build());

        input.commit(0x4E2D);                 // 派发线程取走并卡在 press
        assertTrue(port.entered.await(2, TimeUnit.SECONDS));
        input.commit(0x4E2E);                 // 占住队列唯一位置
        assertEquals(CommitResult.ACCEPTED, input.commit(0x4E2F)); // 队满，转兜底
        assertEquals(1, input.pendingFallback());

        port.gate.countDown();
        input.flushFallback();
        assertEquals(1, sink.delivered.size());
        assertEquals(new String(Character.toChars(0x4E2F)), sink.delivered.get(0));
    }

    // ------------------------------------------------------------ KeyEvent 桥接

    @Test
    public void multipleActionCommitsWholeString() throws Exception {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, BranchPresets.bionic().build());

        assertTrue(KeyEventBridge.handle(input, KeyEventBridge.ACTION_MULTIPLE, "中文输入", 0));
        awaitPresses(port, 4);
        assertEquals(90, port.presses.get(0)[0]);
        assertEquals(0x01004E2D, port.presses.get(0)[1]);
    }

    @Test
    public void keyDownWithPrintableCharIsCommitted() throws Exception {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, BranchPresets.bionic().build());

        assertTrue(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, 'a'));
        awaitPresses(port, 1);
        assertEquals(0x61, port.presses.get(0)[1]);
    }

    @Test
    public void controlCharAndKeyUpFallBackToPhysicalPath() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, BranchPresets.bionic().build());

        assertFalse(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, 0));
        assertFalse(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, '\n'));
        assertFalse(KeyEventBridge.handle(input, KeyEventBridge.ACTION_UP, null, 'a'));
        assertFalse(KeyEventBridge.handle(input, KeyEventBridge.ACTION_MULTIPLE, "", 0));
    }

    @Test
    public void multipleActionRepeatEnqueuesExtraChars() throws Exception {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, BranchPresets.bionic().build());

        assertTrue(KeyEventBridge.handle(input, KeyEventBridge.ACTION_MULTIPLE, "中", 'a', 2));
        awaitPresses(port, 3);
        assertEquals(0x01004E2D, port.presses.get(0)[1]);
        assertEquals(0x61, port.presses.get(1)[1]);
        assertEquals(0x61, port.presses.get(2)[1]);
    }

    @Test
    public void clipboardBridgeOnlySubmitsMultipleText() throws Exception {
        final List<String> pasted = Collections.synchronizedList(new ArrayList<>());
        final boolean[] available = {true};
        WinlatorClipboard clipboard = WinlatorClipboard.create(new ClipboardPort() {
            @Override public void setClipboardText(String text) { pasted.add(text); }
            @Override public void sendPasteShortcut() { }
            @Override public boolean isAvailable() { return available[0]; }
        }, 0);
        try {
            assertTrue(KeyEventBridge.handleClipboard(clipboard, KeyEventBridge.ACTION_MULTIPLE, "你好"));
            long deadline = System.currentTimeMillis() + 2000;
            while (pasted.isEmpty() && System.currentTimeMillis() < deadline) Thread.sleep(5);
            assertEquals(1, pasted.size());
            assertEquals("你好", pasted.get(0));

            assertFalse(KeyEventBridge.handleClipboard(clipboard, KeyEventBridge.ACTION_DOWN, null));
            assertFalse(KeyEventBridge.handleClipboard(clipboard, KeyEventBridge.ACTION_MULTIPLE, ""));
            assertFalse(KeyEventBridge.handleClipboard(null, KeyEventBridge.ACTION_MULTIPLE, "你好"));

            available[0] = false;
            assertFalse(KeyEventBridge.handleClipboard(clipboard, KeyEventBridge.ACTION_MULTIPLE, "不可用"));
        } finally {
            clipboard.shutdown();
        }
    }

    private static void awaitPresses(RecordingPort port, int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 2000;
        while (port.presses.size() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(5);
        }
        assertEquals(expected, port.presses.size());
    }
}

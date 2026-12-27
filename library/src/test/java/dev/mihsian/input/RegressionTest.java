package dev.mihsian.input;

import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.api.WinlatorInput;
import dev.mihsian.input.core.SlotPool;
import dev.mihsian.input.policy.SlotPolicies;
import dev.mihsian.input.spi.MutableKeymap;
import dev.mihsian.input.spi.ServerPort;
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
 * 回归用例：抬起保证、键符还原、键池重建、重复键码、C1 过滤。
 * 这些都对应真实会踩到的场景，不是补覆盖率。
 */
public class RegressionTest {

    static final class RecordingPort implements MutableKeymap {
        final List<Integer> releases = Collections.synchronizedList(new ArrayList<>());
        final List<int[]> presses = Collections.synchronizedList(new ArrayList<>());
        final List<int[]> keymapWrites = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, Integer> keymap = new ConcurrentHashMap<>();
        volatile boolean throwOnPress = false;
        volatile CountDownLatch pressed = new CountDownLatch(1);

        @Override public void press(int keycode, int keysym) {
            presses.add(new int[]{keycode, keysym});
            pressed.countDown();
            if (throwOnPress) throw new IllegalStateException("press boom");
        }

        @Override public void release(int keycode) {
            releases.add(keycode);
        }

        @Override public boolean isAvailable() { return true; }

        @Override public int getKeysym(int keycode) {
            Integer v = keymap.get(keycode);
            return v != null ? v : 0;
        }

        @Override public void setKeysym(int keycode, int keysym) {
            keymapWrites.add(new int[]{keycode, keysym});
            keymap.put(keycode, keysym);
        }
    }

    private static void waitFor(java.util.function.BooleanSupplier cond, long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) return;
            Thread.sleep(10);
        }
    }

    /** press 抛异常时也必须抬起，否则键留在按下态。 */
    @Test
    public void pressFailureStillReleases() throws Exception {
        RecordingPort port = new RecordingPort();
        port.throwOnPress = true;
        port.keymap.put(90, 0xFFB0);
        WinlatorInput input = WinlatorInput.create(port, InputConfig.builder()
                .slotPolicy(SlotPolicies.custom(new int[]{90}, true, "TEST"))
                .pressDurationMs(1)
                .build());
        input.commit('a');
        assertTrue(port.pressed.await(2, TimeUnit.SECONDS));
        waitFor(() -> !port.releases.isEmpty(), 2000);
        assertFalse("press 抛异常后必须补一次抬起", port.releases.isEmpty());
        assertEquals(Integer.valueOf(90), port.releases.get(0));
        input.shutdown();
    }

    /** 正常注入后键符要还原成原来的值。 */
    @Test
    public void keysymRestoredAfterDispatch() throws Exception {
        RecordingPort port = new RecordingPort();
        port.keymap.put(90, 0xFFB0);
        WinlatorInput input = WinlatorInput.create(port, InputConfig.builder()
                .slotPolicy(SlotPolicies.custom(new int[]{90}, true, "TEST"))
                .pressDurationMs(1)
                .build());
        input.commit('a');
        waitFor(() -> port.releases.size() >= 1, 2000);
        waitFor(() -> !port.keymapWrites.isEmpty()
                && port.keymapWrites.get(port.keymapWrites.size() - 1)[1] == 0xFFB0, 2000);
        int last = port.keymapWrites.get(port.keymapWrites.size() - 1)[1];
        assertEquals("注入结束后必须还原原 keysym", 0xFFB0, last);
        input.shutdown();
    }

    /** 槽位抛异常后要归还，否则池会越用越少。 */
    @Test
    public void slotReturnedAfterFailure() throws Exception {
        RecordingPort port = new RecordingPort();
        port.throwOnPress = true;
        WinlatorInput input = WinlatorInput.create(port, InputConfig.builder()
                .slotPolicy(SlotPolicies.custom(new int[]{90}, true, "TEST"))
                .pressDurationMs(1)
                .build());
        for (int i = 0; i < 3; i++) {
            final int expected = i + 1;
            input.commit('a');
            waitFor(() -> port.releases.size() >= expected, 2000);
        }
        assertEquals("失败三次后池仍应可用", 1, input.availableSlots());
        input.shutdown();
    }

    /** 池内重复键码在构造时去重，否则归还会清错槽位。 */
    @Test
    public void slotPoolDedupesKeycodes() {
        SlotPool pool = new SlotPool(new int[]{120, 120, 121});
        assertEquals(2, pool.size());
        assertEquals(120, pool.acquire());
        assertEquals(121, pool.acquire());
        assertEquals(SlotPool.NONE, pool.acquire());
        pool.release(120);
        pool.release(121);
        assertEquals(2, pool.available());
    }

    static final class PressRecorder implements com.winlator.input.XServerBridge {
        volatile int pressedKey = -1;
        final java.util.Map<Integer, Integer> keymap = new ConcurrentHashMap<>();

        @Override public void sendKeyEvent(int keyCode, int keysym, boolean pressed) {
            if (pressed) pressedKey = keyCode;
        }
        @Override public int getKeySym(int keyCode) {
            Integer v = keymap.get(keyCode);
            return v != null ? v : 0;
        }
        @Override public void setKeySym(int keyCode, int keysym) { keymap.put(keyCode, keysym); }
        @Override public boolean isAvailable() { return true; }
    }

    /** 换一个更长的键池不能崩，占用表要跟着重建。 */
    @Test
    public void largerKeyPoolDoesNotOverflow() throws Exception {
        PressRecorder bridge = new PressRecorder();
        com.winlator.input.ChineseInput input = new com.winlator.input.ChineseInput(bridge, 64);
        int[] pool = new int[20];
        for (int i = 0; i < pool.length; i++) pool[i] = 200 + i;
        input.setKeyPool(pool);
        input.enqueueString("a");
        waitFor(() -> bridge.pressedKey >= 0, 2000);
        assertTrue("换池后仍应能注入", bridge.pressedKey >= 200 && bridge.pressedKey < 220);
        input.release();
    }

    /** C1 控制字符不能当成可打印字符送进 X。 */
    @Test
    public void c1ControlsAreNotPrintable() {
        RecordingPort port = new RecordingPort();
        WinlatorInput input = WinlatorInput.create(port, InputConfig.builder()
                .slotPolicy(SlotPolicies.custom(new int[]{90}, false, "TEST"))
                .build());
        // 0x85(NEL) 与 0x9F 都是 C1 控制，不该被消费
        assertFalse(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, 0x85));
        assertFalse(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, 0x9F));
        // 0xA0 以上照旧放行
        assertTrue(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, 0xA0));
        assertTrue(KeyEventBridge.handle(input, KeyEventBridge.ACTION_DOWN, null, 0x4E2D));
        input.shutdown();
    }

    /** 需要改键符的策略没有 MutableKeymap 时必须报错，不能静默跳过还原。 */
    @Test
    public void keymapRewritePolicyWithoutMutableKeymapIsRejected() {
        ServerPort plain = new ServerPort() {
            @Override public void press(int keycode, int keysym) { }
            @Override public void release(int keycode) { }
            @Override public boolean isAvailable() { return true; }
        };
        try {
            WinlatorInput.create(plain, InputConfig.defaults());
            fail("stub 池需要 MutableKeymap，应抛 IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("MutableKeymap"));
        }
    }
}

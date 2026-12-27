package dev.mihsian.input;

import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.InputConfig;
import dev.mihsian.input.api.WinlatorInput;
import dev.mihsian.input.diag.DiagSnapshot;
import dev.mihsian.input.policy.KeysymPolicies;
import dev.mihsian.input.policy.SlotPolicies;
import dev.mihsian.input.spi.MutableKeymap;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.Assert.*;

/**
 * 端到端派发测试。用一个记录型假宿主验证：字符顺序、keysym 值、代理对展开、
 * 键符还原、队列满与宿主不可用的返回值。
 */
public class CharDispatcherTest {

    /** 记录每一次调用的假宿主。 */
    static final class RecordingPort implements MutableKeymap {
        final List<int[]> presses = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> releases = Collections.synchronizedList(new ArrayList<>());
        final List<int[]> keymapWrites = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, Integer> keymap = new ConcurrentHashMap<>();
        volatile boolean available = true;

        @Override public void press(int keycode, int keysym) {
            presses.add(new int[]{keycode, keysym});
        }
        @Override public void release(int keycode) {
            releases.add(keycode);
        }
        @Override public boolean isAvailable() { return available; }
        @Override public int getKeysym(int keycode) {
            Integer v = keymap.get(keycode);
            return v != null ? v : 0;
        }
        @Override public void setKeysym(int keycode, int keysym) {
            keymapWrites.add(new int[]{keycode, keysym});
            keymap.put(keycode, keysym);
        }
    }

    private WinlatorInput input;

    @After
    public void tearDown() {
        if (input != null) input.shutdown();
    }

    private static void await(List<?> list, int expected, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (list.size() >= expected) return;
            try { Thread.sleep(5); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    private void awaitQueueDrained(long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (input.pending() == 0) return;
            try { Thread.sleep(5); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
        }
    }

    @Test
    public void commitText_asciiAndCjk_keysymCorrect() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .keysymPolicy(KeysymPolicies.unicode())
                .slotPolicy(SlotPolicies.stub())
                .pressDurationMs(1)
                .build());

        assertEquals(CommitResult.ACCEPTED, input.commitText("a中"));
        await(port.presses, 2, 3000);

        assertEquals(2, port.presses.size());
        assertEquals(0x61, port.presses.get(0)[1]);
        assertEquals(0x01004E2D, port.presses.get(1)[1]);
        assertEquals(2, port.releases.size());
    }

    @Test
    public void commitText_surrogatePair_countsAsOneChar() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .build());

        String emoji = "\uD83D\uDE00"; // U+1F600
        assertEquals(CommitResult.ACCEPTED, input.commitText(emoji));
        await(port.presses, 1, 3000);

        // 代理对必须只发一次；旧实现按 char 迭代会发成两次，两个都无效
        assertEquals(1, port.presses.size());
        assertEquals(0x0101F600, port.presses.get(0)[1]);
    }

    @Test
    public void commitText_controlCharMapsToSpecialKeysym() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .build());

        input.commitText("\n");
        await(port.presses, 1, 3000);
        assertEquals(KeysymPolicies.XK_RETURN, port.presses.get(0)[1]);
    }

    @Test
    public void keymapRestoredAfterEachChar() {
        RecordingPort port = new RecordingPort();
        port.keymap.put(90, 0xFFB0); // KP_0 的原始 keysym
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .build());

        input.commit(0x4E2D);
        await(port.presses, 1, 3000);
        await(port.keymapWrites, 2, 3000);

        // 一次写入新键符，一次还原
        assertEquals(2, port.keymapWrites.size());
        assertEquals(0x01004E2D, port.keymapWrites.get(0)[1]);
        assertEquals(0xFFB0, port.keymapWrites.get(1)[1]);
        // 池归还后该键可再次借出
        assertEquals(16, input.availableSlots());
    }

    @Test
    public void unavailableHost_isRejectedImmediately() {
        RecordingPort port = new RecordingPort();
        port.available = false;
        input = WinlatorInput.create(port);

        assertEquals(CommitResult.DROPPED_UNAVAILABLE, input.commitText("中"));
        assertEquals(0, port.presses.size());
    }

    /**
     * 卡住型假宿主：press 会一直阻塞，用来把派发线程钉在第一个字符上，
     * 从而确定性地制造队列堆积。事件在阻塞前先记录，方便断言。
     */
    static final class BlockingPort implements MutableKeymap {
        final List<int[]> presses = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> releases = Collections.synchronizedList(new ArrayList<>());
        final Map<Integer, Integer> keymap = new ConcurrentHashMap<>();
        final java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
        volatile boolean available = true;

        @Override public void press(int keycode, int keysym) {
            presses.add(new int[]{keycode, keysym});
            try { gate.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        @Override public void release(int keycode) { releases.add(keycode); }
        @Override public boolean isAvailable() { return available; }
        @Override public int getKeysym(int keycode) {
            Integer v = keymap.get(keycode);
            return v != null ? v : 0;
        }
        @Override public void setKeysym(int keycode, int keysym) { keymap.put(keycode, keysym); }
    }

    @Test
    public void queueFull_isReported() throws InterruptedException {
        BlockingPort port = new BlockingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .queueCapacity(1)
                .pressDurationMs(1)
                .build());

        // 第一个字符会被派发线程取走并卡在 press 里，队列随之腾空
        assertEquals(CommitResult.ACCEPTED, input.commit('a'));
        await(port.presses, 1, 3000);
        awaitQueueDrained(3000);

        // 队列容量 1：'b' 占满
        assertEquals(CommitResult.ACCEPTED, input.commit('b'));
        // 'c' 应当被拒绝
        assertEquals(CommitResult.DROPPED_QUEUE_FULL, input.commit('c'));

        port.gate.countDown();
        await(port.releases, 2, 3000);
        awaitQueueDrained(3000);
    }

    @Test
    public void diag_countsAcceptedAndDispatched() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .build());

        input.commitText("a中");
        await(port.presses, 2, 3000);
        await(port.releases, 2, 3000);

        DiagSnapshot snap = input.diag();
        assertEquals(2, snap.accepted);
        assertEquals(2, snap.dispatched);
        assertEquals(0, snap.failed);
        assertTrue(snap.toString().contains("入队"));
    }

    @Test
    public void ordering_isFifo() {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .build());

        input.commitText("12345");
        await(port.presses, 5, 3000);

        for (int i = 0; i < 5; i++) {
            assertEquals('1' + i, port.presses.get(i)[1]);
        }
    }

    @Test
    public void cancelPending_dropsQueuedCharsWithoutBreakingCurrentOne() throws InterruptedException {
        BlockingPort port = new BlockingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(1)
                .build());

        assertEquals(CommitResult.ACCEPTED, input.commit('a'));
        await(port.presses, 1, 3000);
        assertEquals(CommitResult.ACCEPTED, input.commit('b'));
        assertEquals(CommitResult.ACCEPTED, input.commit('c'));
        assertEquals(2, input.pending());

        assertEquals(2, input.cancelPending());
        assertEquals(0, input.pending());

        port.gate.countDown();
        await(port.releases, 1, 3000);
        Thread.sleep(150);
        assertEquals("取消后只应打完当前正在发送的那个字符", 1, port.presses.size());
        assertEquals(1, port.releases.size());
    }

    @Test
    public void fastInjection_appliesToLongBatchOnly() throws InterruptedException {
        RecordingPort port = new RecordingPort();
        input = WinlatorInput.create(port, InputConfig.builder()
                .pressDurationMs(40)
                .gapDurationMs(20)
                .fastInjection(5, 1, 0)
                .build());

        long t0 = System.currentTimeMillis();
        input.commitText("0123456789"); // 10 个码位，超过阈值 5 → 快速时序
        await(port.releases, 10, 3000);
        long fastElapsed = System.currentTimeMillis() - t0;
        assertEquals(10, port.releases.size());
        assertTrue("超过阈值应走 1ms/0ms 快速时序，实际 " + fastElapsed + "ms", fastElapsed < 200);

        long t1 = System.currentTimeMillis();
        input.commitText("abcd"); // 4 个码位，未超过阈值 → 普通 40ms/20ms
        await(port.releases, 14, 3000);
        long normalElapsed = System.currentTimeMillis() - t1;
        assertEquals(14, port.releases.size());
        assertTrue("未超过阈值应走普通时序，实际 " + normalElapsed + "ms", normalElapsed >= 180);
    }
}

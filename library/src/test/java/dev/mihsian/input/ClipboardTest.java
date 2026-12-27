package dev.mihsian.input;

import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.WinlatorClipboard;
import dev.mihsian.input.clipboard.X11ClipboardSelection;
import dev.mihsian.input.spi.ClipboardPort;
import org.junit.After;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

/**
 * X11 剪贴板选区编码与「模拟 Ctrl+V」粘贴通道的测试。
 */
public class ClipboardTest {

    private static final int UTF8_ATOM = 201;
    private static final int STRING_ATOM = 202;
    private static final int TARGETS_ATOM = 203;
    private static final int TIMESTAMP_ATOM = 204;

    static final class RecordingClipboardPort implements ClipboardPort {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());
        final List<Long> pasteTimes = Collections.synchronizedList(new ArrayList<>());
        volatile boolean available = true;
        volatile CountDownLatch pasteGate = null;
        final CountDownLatch pasteEntered = new CountDownLatch(1);

        @Override public void setClipboardText(String text) {
            events.add("set:" + text);
        }

        @Override public void sendPasteShortcut() {
            events.add("paste");
            pasteTimes.add(System.currentTimeMillis());
            pasteEntered.countDown();
            CountDownLatch gate = pasteGate;
            if (gate != null) {
                try { gate.await(2, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
            }
        }

        @Override public boolean isAvailable() {
            return available;
        }
    }

    private WinlatorClipboard clipboard;

    @After
    public void tearDown() {
        if (clipboard != null) clipboard.shutdown();
    }

    private static void waitFor(java.util.function.BooleanSupplier cond, long ms) throws InterruptedException {
        long deadline = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < deadline) {
            if (cond.getAsBoolean()) return;
            Thread.sleep(5);
        }
    }

    // ------------------------------------------------------------ 选区编码

    private static X11ClipboardSelection newSelection() {
        return new X11ClipboardSelection(UTF8_ATOM, STRING_ATOM, TARGETS_ATOM, TIMESTAMP_ATOM);
    }

    @Test
    public void utf8StringTargetReturnsUtf8Bytes() {
        X11ClipboardSelection selection = newSelection();
        selection.setText("中文a");
        X11ClipboardSelection.Data data = selection.encode(UTF8_ATOM, 123);
        assertNotNull(data);
        assertEquals(UTF8_ATOM, data.type);
        assertEquals(X11ClipboardSelection.FORMAT_BYTE_ARRAY, data.format);
        assertArrayEquals("中文a".getBytes(StandardCharsets.UTF_8), data.bytes());
    }

    @Test
    public void stringTargetUsesLatin1Bytes() {
        X11ClipboardSelection selection = newSelection();
        selection.setText("abc");
        X11ClipboardSelection.Data data = selection.encode(STRING_ATOM, 0);
        assertNotNull(data);
        assertEquals(STRING_ATOM, data.type);
        assertEquals(X11ClipboardSelection.FORMAT_BYTE_ARRAY, data.format);
        assertArrayEquals("abc".getBytes(StandardCharsets.ISO_8859_1), data.bytes());
    }

    @Test
    public void targetsTargetListsFourAtomsLittleEndian() {
        X11ClipboardSelection selection = newSelection();
        X11ClipboardSelection.Data data = selection.encode(TARGETS_ATOM, 0);
        assertNotNull(data);
        assertEquals(TARGETS_ATOM, data.type);
        assertEquals(X11ClipboardSelection.FORMAT_INT_ARRAY, data.format);
        ByteBuffer buf = ByteBuffer.wrap(data.bytes()).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(UTF8_ATOM, buf.getInt());
        assertEquals(STRING_ATOM, buf.getInt());
        assertEquals(TARGETS_ATOM, buf.getInt());
        assertEquals(TIMESTAMP_ATOM, buf.getInt());
        assertEquals(16, data.bytes().length);
    }

    @Test
    public void timestampTargetEchoesRequestTime() {
        X11ClipboardSelection selection = newSelection();
        int time = 0x12345678;
        X11ClipboardSelection.Data data = selection.encode(TIMESTAMP_ATOM, time);
        assertNotNull(data);
        assertEquals(TIMESTAMP_ATOM, data.type);
        assertEquals(X11ClipboardSelection.FORMAT_INT_ARRAY, data.format);
        assertEquals(time, ByteBuffer.wrap(data.bytes()).order(ByteOrder.LITTLE_ENDIAN).getInt());
    }

    @Test
    public void emptyTextOrUnsupportedTargetReturnsNull() {
        X11ClipboardSelection selection = newSelection();
        assertNull("空选区不应答 UTF8_STRING", selection.encode(UTF8_ATOM, 0));
        assertNull("空选区不应答 STRING", selection.encode(STRING_ATOM, 0));
        assertNotNull("空选区仍要应答 TARGETS", selection.encode(TARGETS_ATOM, 0));
        selection.setText("x");
        assertNull("不支持的目标返回 null", selection.encode(999, 0));
    }

    // ------------------------------------------------------------ 粘贴通道

    @Test
    public void pasteSetsClipboardTextBeforeSendingShortcut() throws Exception {
        RecordingClipboardPort port = new RecordingClipboardPort();
        clipboard = WinlatorClipboard.create(port, 0);
        assertEquals(CommitResult.ACCEPTED, clipboard.submit("你好"));
        waitFor(() -> port.events.size() >= 2, 2000);
        assertEquals(Arrays.asList("set:你好", "paste"), port.events);
        clipboard.submit("");
        assertEquals("空文本不应触发粘贴", 1, port.pasteTimes.size());
    }

    @Test
    public void consecutivePastesRespectMinInterval() throws Exception {
        RecordingClipboardPort port = new RecordingClipboardPort();
        clipboard = WinlatorClipboard.create(port, 120);
        clipboard.submit("a");
        waitFor(() -> port.pasteTimes.size() == 1, 2000);
        clipboard.submit("b");
        waitFor(() -> port.pasteTimes.size() == 2, 2000);
        long gap = port.pasteTimes.get(1) - port.pasteTimes.get(0);
        assertTrue("两次粘贴间隔应接近 120ms，实际 " + gap, gap >= 80);
        assertEquals(Arrays.asList("set:a", "paste", "set:b", "paste"), port.events);
    }

    @Test
    public void cancelPendingDropsQueuedText() throws Exception {
        RecordingClipboardPort port = new RecordingClipboardPort();
        port.pasteGate = new CountDownLatch(1);
        clipboard = WinlatorClipboard.create(port, 0);
        clipboard.submit("a");
        assertTrue(port.pasteEntered.await(2, TimeUnit.SECONDS));
        clipboard.submit("b");
        assertEquals(1, clipboard.pending());
        clipboard.cancelPending();
        assertEquals(0, clipboard.pending());
        port.pasteGate.countDown();
        Thread.sleep(150);
        assertEquals("取消后排队中的文本不应再粘贴", 1, port.pasteTimes.size());
    }

    @Test
    public void cancelPendingSkipsThrottledText() throws Exception {
        RecordingClipboardPort port = new RecordingClipboardPort();
        clipboard = WinlatorClipboard.create(port, 200);
        clipboard.submit("a");
        waitFor(() -> port.pasteTimes.size() == 1, 2000);
        clipboard.submit("b");
        Thread.sleep(30);
        clipboard.cancelPending();
        Thread.sleep(280);
        assertEquals("节流等待中的文本取消后不应粘贴", 1, port.pasteTimes.size());
    }

    @Test
    public void unavailableHostRejectsSubmit() {
        RecordingClipboardPort port = new RecordingClipboardPort();
        port.available = false;
        clipboard = WinlatorClipboard.create(port, 0);
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, clipboard.submit("中文"));
        assertEquals(0, port.events.size());
    }
}

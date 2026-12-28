package dev.mihsian.input;

import dev.mihsian.input.android.KeyEventBridge;
import dev.mihsian.input.api.CommitResult;
import dev.mihsian.input.api.GamescopeTextRouter;
import dev.mihsian.input.api.TextInputRouter;
import dev.mihsian.input.spi.GamescopeTextPort;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Linux Steam 运行时（gamescope）文本路由的行为测试。
 */
public class GamescopeTextRouterTest {

    static final class RecordingGamescopePort implements GamescopeTextPort {
        final List<String> events = new ArrayList<>();
        boolean available = true;
        boolean throwOnCommit;
        boolean throwOnDelete;
        boolean throwOnAvailable;

        @Override public void commitText(String text) {
            if (throwOnCommit) throw new IllegalStateException("commit boom");
            events.add("commit:" + text);
        }

        @Override public void deleteSurroundingText(int beforeLength, int afterLength) {
            if (throwOnDelete) throw new IllegalStateException("delete boom");
            events.add("delete:" + beforeLength + "," + afterLength);
        }

        @Override public boolean isAvailable() {
            if (throwOnAvailable) throw new IllegalStateException("available boom");
            return available;
        }
    }

    @Test
    public void commitAndDeleteRouteToGamescopePort() {
        RecordingGamescopePort port = new RecordingGamescopePort();
        TextInputRouter router = new GamescopeTextRouter(port);

        assertEquals(CommitResult.ACCEPTED, router.commit("你好"));
        assertEquals(CommitResult.ACCEPTED, router.commit(0x1F600));
        assertEquals(CommitResult.DROPPED_INVALID, router.commit("\uD800"));
        assertEquals(CommitResult.DROPPED_INVALID, router.commit(0xD800));
        assertEquals(CommitResult.ACCEPTED, router.commit(""));
        assertEquals(CommitResult.ACCEPTED, router.commit((CharSequence) null));

        router.preedit("nihao");
        router.preedit("");
        router.preedit(null);
        router.preedit("\uD800");

        assertEquals(CommitResult.ACCEPTED, router.deleteBackward(2));
        assertEquals(CommitResult.ACCEPTED, router.deleteForward(1));
        assertEquals(CommitResult.ACCEPTED, router.deleteSurroundingText(3, 4));
        assertEquals(CommitResult.ACCEPTED, router.deleteSurroundingText(-1, 0));
        assertEquals(CommitResult.ACCEPTED, router.deleteBackward(0));

        assertEquals(Arrays.asList(
                "commit:你好",
                "commit:\uD83D\uDE00",
                "delete:2,0",
                "delete:0,1",
                "delete:3,4"
        ), port.events);
    }

    @Test
    public void actionMultipleUsesTextPortAndSingleKeysStayOnHostPath() {
        RecordingGamescopePort port = new RecordingGamescopePort();
        GamescopeTextRouter router = new GamescopeTextRouter(port);

        assertTrue(router.handleKeyEvent(KeyEventBridge.ACTION_MULTIPLE, "中文", 0));
        assertTrue(router.handleKeyEvent(KeyEventBridge.ACTION_MULTIPLE, "a", 'b', 2));
        assertFalse(router.handleKeyEvent(KeyEventBridge.ACTION_MULTIPLE, "", 0));
        assertFalse("单键按下交给宿主 evdev 按键路径",
                router.handleKeyEvent(KeyEventBridge.ACTION_DOWN, null, 'a'));
        assertFalse("抬键交给宿主 evdev 按键路径",
                router.handleKeyEvent(KeyEventBridge.ACTION_UP, null, 'a'));

        assertEquals(Arrays.asList("commit:中文", "commit:a", "commit:b", "commit:b"), port.events);
    }

    @Test
    public void unavailableAndFailuresReturnDroppedUnavailable() {
        RecordingGamescopePort port = new RecordingGamescopePort();
        GamescopeTextRouter router = new GamescopeTextRouter(port);

        port.available = false;
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.commit("中"));
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.deleteBackward(1));
        assertFalse(router.isAvailable());
        router.preedit("拼");
        assertEquals("不可用时 preedit 不发事件", 0, port.events.size());

        port.available = true;
        port.throwOnCommit = true;
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.commit("中"));
        port.throwOnCommit = false;
        port.throwOnDelete = true;
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.deleteForward(1));
        port.throwOnDelete = false;
        port.throwOnAvailable = true;
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.commit("文"));
        assertFalse(router.isAvailable());
    }

    @Test
    public void shutdownStopsFurtherInput() {
        RecordingGamescopePort port = new RecordingGamescopePort();
        GamescopeTextRouter router = new GamescopeTextRouter(port);

        router.shutdown();
        assertFalse(router.isAvailable());
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.commit("a"));
        assertEquals(CommitResult.DROPPED_UNAVAILABLE, router.deleteBackward(1));
        router.preedit("a");
        assertTrue(port.events.isEmpty());
    }
}

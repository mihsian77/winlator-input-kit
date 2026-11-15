package dev.mihsian.input;

import dev.mihsian.input.core.SlotPool;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * 键位池测试：租借、归还、全占、非法归还。
 */
public class SlotPoolTest {

    @Test
    public void acquireAll_thenNone() {
        SlotPool pool = new SlotPool(new int[]{10, 11, 12});
        assertEquals(3, pool.size());
        assertEquals(3, pool.available());

        int a = pool.acquire();
        int b = pool.acquire();
        int c = pool.acquire();
        assertNotEquals(SlotPool.NONE, a);
        assertNotEquals(SlotPool.NONE, b);
        assertNotEquals(SlotPool.NONE, c);
        assertNotEquals(a, b);
        assertNotEquals(b, c);
        assertEquals(0, pool.available());

        assertEquals(SlotPool.NONE, pool.acquire());
    }

    @Test
    public void release_makesSlotAvailableAgain() {
        SlotPool pool = new SlotPool(new int[]{10, 11});
        int first = pool.acquire();
        pool.acquire();
        assertEquals(0, pool.available());

        pool.release(first);
        assertEquals(1, pool.available());
        int again = pool.acquire();
        assertEquals(first, again);
    }

    @Test
    public void releaseUnknownKeycode_isIgnored() {
        SlotPool pool = new SlotPool(new int[]{10, 11});
        pool.acquire();
        int before = pool.available();

        pool.release(9999);
        assertEquals(before, pool.available());
    }

    @Test
    public void releaseTwice_doesNotDoubleFree() {
        SlotPool pool = new SlotPool(new int[]{10, 11});
        int k = pool.acquire();
        assertEquals(1, pool.available());

        pool.release(k);
        assertEquals(2, pool.available());
        pool.release(k);
        assertEquals(2, pool.available());
    }

    @Test(expected = IllegalArgumentException.class)
    public void emptyKeycodes_throws() {
        new SlotPool(new int[0]);
    }

    @Test
    public void all_returnsCopy() {
        SlotPool pool = new SlotPool(new int[]{10, 11});
        int[] copy = pool.all();
        copy[0] = 999;
        assertEquals(10, pool.acquire());
    }
}

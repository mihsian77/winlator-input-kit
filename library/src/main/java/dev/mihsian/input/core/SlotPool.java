package dev.mihsian.input.core;

import java.util.Arrays;

/**
 * 键位池：负责租借与归还。
 *
 * <p>按 keycode 值而不是下标归还，避免宿主传入重复键码时归还错位。
 * 全部被占用时返回 {@link #NONE}，由上层决定等待还是丢弃。</p>
 */
public final class SlotPool {

    /** 无可用键位。 */
    public static final int NONE = -1;

    private final int[] keycodes;
    private final boolean[] occupied;
    private final Object lock = new Object();

    public SlotPool(int[] keycodes) {
        if (keycodes == null || keycodes.length == 0) {
            throw new IllegalArgumentException("keycodes 不能为空");
        }
        // 重复键码会让按值归还清错槽位，构造时去重，保留首次出现的顺序
        this.keycodes = dedupe(keycodes);
        this.occupied = new boolean[this.keycodes.length];
    }

    private static int[] dedupe(int[] source) {
        int[] tmp = new int[source.length];
        int n = 0;
        outer:
        for (int code : source) {
            for (int i = 0; i < n; i++) if (tmp[i] == code) continue outer;
            tmp[n++] = code;
        }
        return n == source.length ? tmp : Arrays.copyOf(tmp, n);
    }

    /**
     * 租一个空闲键码。
     *
     * @return 键码；池空时返回 {@link #NONE}
     */
    public int acquire() {
        synchronized (lock) {
            for (int i = 0; i < occupied.length; i++) {
                if (!occupied[i]) {
                    occupied[i] = true;
                    return keycodes[i];
                }
            }
            return NONE;
        }
    }

    /**
     * 归还键码。未借出的键码传入时忽略。
     */
    public void release(int keycode) {
        synchronized (lock) {
            for (int i = 0; i < keycodes.length; i++) {
                if (keycodes[i] == keycode && occupied[i]) {
                    occupied[i] = false;
                    return;
                }
            }
        }
    }

    /** 当前空闲数量。 */
    public int available() {
        synchronized (lock) {
            int free = 0;
            for (boolean b : occupied) if (!b) free++;
            return free;
        }
    }

    /** 池容量。 */
    public int size() {
        return keycodes.length;
    }

    /** 池内全部键码（只读副本）。 */
    public int[] all() {
        return Arrays.copyOf(keycodes, keycodes.length);
    }
}

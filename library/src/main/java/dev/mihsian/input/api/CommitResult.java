package dev.mihsian.input.api;

/**
 * 入队结果。
 *
 * <p>不返回 void 是有意的：宿主可以据此决定是丢弃、重试，还是提示用户输入过快。
 */
public enum CommitResult {

    /** 已进入队列，稍后由后台线程派发。 */
    ACCEPTED,

    /** 队列已满，本次字符被丢弃。 */
    DROPPED_QUEUE_FULL,

    /** 宿主不可用（未初始化或已断开），本次字符被丢弃。 */
    DROPPED_UNAVAILABLE,

    /** 码位非法（越界或未配对的代理项），本次字符被丢弃。 */
    DROPPED_INVALID
}

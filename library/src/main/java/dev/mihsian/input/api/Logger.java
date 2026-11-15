package dev.mihsian.input.api;

/**
 * 日志出口。
 *
 * <p>核心层不引入任何 Android 依赖，所以日志走这个接口。宿主可以桥接到
 * {@code android.util.Log}，也可以在纯 JVM 测试里接到 {@code System.out}。</p>
 */
public interface Logger {

    void debug(String message);

    void warn(String message, Throwable cause);

    /** 什么都不做，默认使用。 */
    Logger NONE = new Logger() {
        @Override public void debug(String message) {}
        @Override public void warn(String message, Throwable cause) {}
    };
}

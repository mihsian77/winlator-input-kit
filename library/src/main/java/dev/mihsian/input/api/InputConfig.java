package dev.mihsian.input.api;

import dev.mihsian.input.policy.KeysymPolicies;
import dev.mihsian.input.policy.KeysymPolicy;
import dev.mihsian.input.policy.SlotPolicies;
import dev.mihsian.input.policy.SlotPolicy;
import dev.mihsian.input.spi.FallbackSink;

/**
 * 输入器配置。用 builder 构造，避免构造器参数爆炸。
 */
public final class InputConfig {

    /** 默认队列容量。 */
    public static final int DEFAULT_QUEUE_CAPACITY = 1024;

    /** 默认按键按下到抬起的间隔（毫秒）。 */
    public static final int DEFAULT_PRESS_DURATION_MS = 8;

    /** 默认兜底缓冲上限（字符数）。攒满后交付给 FallbackSink。 */
    public static final int DEFAULT_FALLBACK_LIMIT = 512;

    final KeysymPolicy keysymPolicy;
    final SlotPolicy slotPolicy;
    final int queueCapacity;
    final int pressDurationMs;
    final Logger logger;
    final FallbackSink fallbackSink;
    final int fallbackLimit;

    private InputConfig(Builder b) {
        this.keysymPolicy = b.keysymPolicy;
        this.slotPolicy = b.slotPolicy;
        this.queueCapacity = b.queueCapacity;
        this.pressDurationMs = b.pressDurationMs;
        this.logger = b.logger;
        this.fallbackSink = b.fallbackSink;
        this.fallbackLimit = b.fallbackLimit;
    }

    public KeysymPolicy keysymPolicy() { return keysymPolicy; }
    public SlotPolicy slotPolicy() { return slotPolicy; }
    public int queueCapacity() { return queueCapacity; }
    public int pressDurationMs() { return pressDurationMs; }
    public Logger logger() { return logger; }
    public FallbackSink fallbackSink() { return fallbackSink; }
    public int fallbackLimit() { return fallbackLimit; }

    public static Builder builder() { return new Builder(); }

    /** 默认配置：标准 Unicode keysym + 小键盘桩键池。 */
    public static InputConfig defaults() { return builder().build(); }

    public static final class Builder {
        private KeysymPolicy keysymPolicy = KeysymPolicies.unicode();
        private SlotPolicy slotPolicy = SlotPolicies.stub();
        private int queueCapacity = DEFAULT_QUEUE_CAPACITY;
        private int pressDurationMs = DEFAULT_PRESS_DURATION_MS;
        private Logger logger = Logger.NONE;
        private FallbackSink fallbackSink = null;
        private int fallbackLimit = DEFAULT_FALLBACK_LIMIT;

        public Builder keysymPolicy(KeysymPolicy p) {
            if (p == null) throw new IllegalArgumentException("keysymPolicy 不能为 null");
            this.keysymPolicy = p;
            return this;
        }

        public Builder slotPolicy(SlotPolicy p) {
            if (p == null) throw new IllegalArgumentException("slotPolicy 不能为 null");
            this.slotPolicy = p;
            return this;
        }

        public Builder queueCapacity(int capacity) {
            this.queueCapacity = capacity > 0 ? capacity : DEFAULT_QUEUE_CAPACITY;
            return this;
        }

        public Builder pressDurationMs(int ms) {
            if (ms < 1) ms = 1;
            if (ms > 50) ms = 50;
            this.pressDurationMs = ms;
            return this;
        }

        public Builder logger(Logger logger) {
            this.logger = logger != null ? logger : Logger.NONE;
            return this;
        }

        /**
         * 兜底通道。设为 null 时关闭兜底，队列满或宿主不可用时直接丢弃。
         */
        public Builder fallbackSink(FallbackSink sink) {
            this.fallbackSink = sink;
            return this;
        }

        /**
         * 兜底缓冲上限（字符数）。攒满后整段交付，最小 8，默认 512。
         */
        public Builder fallbackLimit(int limit) {
            this.fallbackLimit = limit < 8 ? 8 : limit;
            return this;
        }

        public InputConfig build() { return new InputConfig(this); }
    }
}

package dev.mihsian.input.spi;

/**
 * 可改写键符的宿主实现点（可选能力）。
 *
 * <p>只有"桩键复用"和"自定义键池"这类需要临时改写键盘映射的策略才需要实现本接口。
 * 使用专用键（例如某个固定的 IME 键码）或宿主本身就支持按次携带键符时，
 * 只实现 {@link ServerPort} 即可，本库会自动降级，不调用改写方法。</p>
 */
public interface MutableKeymap extends ServerPort {

    /**
     * 读取某个键码当前映射的键符。
     *
     * <p>用于借出键位前保存原值，注入完成后还原，避免污染用户正常键位。</p>
     */
    int getKeysym(int keycode);

    /**
     * 改写某个键码的键符映射。
     *
     * @param keycode 目标键码
     * @param keysym  新的键符
     */
    void setKeysym(int keycode, int keysym);
}

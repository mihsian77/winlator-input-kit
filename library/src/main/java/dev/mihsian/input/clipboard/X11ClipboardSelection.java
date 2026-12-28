package dev.mihsian.input.clipboard;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * X11 CLIPBOARD 选区里保存的文本，以及 ConvertSelection 请求的应答编码。
 *
 * <p>编码规则对应各分支的 {@code X11ClipboardManager.handleConvertSelection}：支持
 * {@code UTF8_STRING}、{@code STRING}（ISO-8859-1）、{@code TARGETS} 和
 * {@code TIMESTAMP} 四个目标，其余目标返回 {@code null}，宿主按失败回
 * {@code SelectionNotify(property=0)}。</p>
 *
 * <p>本类只负责编码，不碰 XServer：写请求方 property 和发 SelectionNotify 由宿主
 * 完成。atom 编号由宿主传入，不同分支的 Atom 表不一致。</p>
 */
public final class X11ClipboardSelection {

    /** X11 property format 的 8 位格式（BYTE_ARRAY）。 */
    public static final int FORMAT_BYTE_ARRAY = 8;

    /** X11 property format 的 32 位格式（INT_ARRAY）。 */
    public static final int FORMAT_INT_ARRAY = 32;

    /** 一次 ConvertSelection 应答需要的 property 内容。 */
    public static final class Data {
        /** 写入 property 的 type atom。 */
        public final int type;
        /** property format：{@link #FORMAT_BYTE_ARRAY} 或 {@link #FORMAT_INT_ARRAY}。 */
        public final int format;
        private final byte[] bytes;

        Data(int type, int format, byte[] bytes) {
            this.type = type;
            this.format = format;
            this.bytes = bytes;
        }

        /** property 数据副本。 */
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    private final int utf8StringAtom;
    private final int stringAtom;
    private final int targetsAtom;
    private final int timestampAtom;
    private String text = "";

    public X11ClipboardSelection(int utf8StringAtom, int stringAtom,
                                 int targetsAtom, int timestampAtom) {
        this.utf8StringAtom = utf8StringAtom;
        this.stringAtom = stringAtom;
        this.targetsAtom = targetsAtom;
        this.timestampAtom = timestampAtom;
    }

    /** 更新当前选区文本。 */
    public synchronized void setText(String text) {
        this.text = text != null ? text : "";
    }

    /** 当前选区文本。 */
    public synchronized String text() {
        return text;
    }

    /**
     * 按请求的 target atom 编码应答数据。
     *
     * @param target 客户端请求的 target atom
     * @param time   客户端请求里带的 time（{@code TIMESTAMP} 目标返回该值）
     * @return 应答数据；目标不支持或文本为空（UTF8_STRING / STRING）时返回 null
     */
    public synchronized Data encode(int target, int time) {
        if (target == utf8StringAtom && !text.isEmpty()) {
            return new Data(utf8StringAtom, FORMAT_BYTE_ARRAY,
                    text.getBytes(StandardCharsets.UTF_8));
        }
        if (target == stringAtom && !text.isEmpty()) {
            return new Data(stringAtom, FORMAT_BYTE_ARRAY,
                    text.getBytes(StandardCharsets.ISO_8859_1));
        }
        if (target == targetsAtom) {
            ByteBuffer buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(utf8StringAtom);
            buf.putInt(stringAtom);
            buf.putInt(targetsAtom);
            buf.putInt(timestampAtom);
            return new Data(targetsAtom, FORMAT_INT_ARRAY, buf.array());
        }
        if (target == timestampAtom) {
            byte[] b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(time).array();
            return new Data(timestampAtom, FORMAT_INT_ARRAY, b);
        }
        return null;
    }
}

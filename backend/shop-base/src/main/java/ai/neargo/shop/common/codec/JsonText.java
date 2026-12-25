package ai.neargo.shop.common.codec;

import tools.jackson.core.io.JsonStringEncoder;

/**
 * JSON 字符串内容的转义，给手拼请求体的地方用；能用 ObjectMapper 的地方直接序列化，不要用它。
 *
 * <p>只转义引号、反斜杠与控制字符（换行、制表等），中文、表情、斜杠原样输出，两侧引号由调用方写。
 */
public final class JsonText {

    private JsonText() {
    }

    /** 空值返回空串。 */
    public static String escape(String text) {
        return text == null ? "" : new String(JsonStringEncoder.getInstance().quoteAsCharArray(text));
    }
}

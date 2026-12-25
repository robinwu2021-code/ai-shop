package ai.neargo.shop.common.codec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class JsonTextTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"一\n二\r\n三", "引号\"", "反斜杠\\n", "制表\t", "表情🍜👨‍👩‍👧", "𠮷野家", "\u0000\u0001\b\f\u001f", "\u2028", ""})
    void readsBackUnchangedAfterOneOrTwoLayers(String text) {
        String inner = "{\"v\":\"" + JsonText.escape(text) + "\"}";
        assertThat(JSON.readTree(inner).path("v").asString()).isEqualTo(text);

        String outer = "{\"v\":\"" + JsonText.escape(inner) + "\"}";
        assertThat(JSON.readTree(outer).path("v").asString()).isEqualTo(inner);
    }

    /** 不含控制字符的文本，输出与原先各处手写的两次 replace 逐字节一致。 */
    @ParameterizedTest
    @ValueSource(strings = {"普通文本 abc 123", "/pages/order?no=1&a=<b>'", "\"a\\b\"", "🍜𠮷é\u007f\u2028\u2029"})
    void textWithoutControlCharactersKeepsPreviousOutput(String text) {
        assertThat(JsonText.escape(text)).isEqualTo(text.replace("\\", "\\\\").replace("\"", "\\\""));
    }

    @Test
    void nullBecomesEmpty() {
        assertThat(JsonText.escape(null)).isEmpty();
    }
}

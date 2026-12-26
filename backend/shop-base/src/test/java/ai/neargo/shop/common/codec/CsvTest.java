package ai.neargo.shop.common.codec;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CsvTest {

    @Test
    @DisplayName("每格加引号、引号翻倍、null 写成空格子、行尾 CRLF")
    void line() {
        StringBuilder out = new StringBuilder();
        Csv.line(out, Arrays.asList("a", "b,\"c\"", null, "x\r\ny\rz", ""));
        assertThat(out).hasToString("\"a\",\"b,\"\"c\"\"\",\"\",\"x\r\ny\rz\",\"\"\r\n");
    }

    @Test
    @DisplayName("公式开头前面加单引号，空白后面的也算；普通文字不动")
    void text() {
        assertThat(List.of("=1+1", "+886", "-5", "@x", " \t=1").stream().map(Csv::text))
                .containsExactly("'=1+1", "'+886", "'-5", "'@x", "' \t=1");
        assertThat(List.of("", " ", "'=1", "'abc", "a=1", "包").stream().map(Csv::text))
                .containsExactly("", " ", "'=1", "'abc", "a=1", "包");
        assertThat(Csv.text(null)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"=1+1", "+886912345678", "-5", "-", "@SUM(A1)", " =1", "\t-2", "'=1", "''=1", "' =1", "'",
            "'abc", "''", "O'Neil", "", " ", "a,b", "a\"b", "\"", "a\nb", "a\rb", "a\r\nb", "\r", "6901234567890",
            "[\"10斤装\"]", "\uFEFFx"})
    @DisplayName("写出再读回，一个字都不变，而且不会被当成公式")
    void roundTrip(String value) {
        StringBuilder out = new StringBuilder(Csv.BOM);
        Csv.line(out, List.of("k", Csv.reversibleText(value)));
        Csv.line(out, List.of(Csv.reversibleText(value), "k"));

        List<String[]> rows = Csv.parse(out.toString());
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)[1].stripLeading()).doesNotStartWith("=").doesNotStartWith("+")
                .doesNotStartWith("-").doesNotStartWith("@");
        assertThat(Csv.restore(rows.get(0)[1])).isEqualTo(value);
        assertThat(Csv.restore(rows.get(1)[0])).isEqualTo(value);
    }

    @Test
    @DisplayName("没加过单引号的格子还原时不动")
    void restoreLeavesOthers() {
        assertThat(List.of("-5", "+886", "'abc", "'", "").stream().map(Csv::restore))
                .containsExactly("-5", "+886", "'abc", "'", "");
        assertThat(Csv.restore(null)).isNull();
    }

    @Test
    @DisplayName("LF 与 CRLF、不带引号的旧文件、没有结尾换行都能读")
    void parse() {
        assertThat(Csv.parse(null)).isEmpty();
        assertThat(Csv.parse("")).isEmpty();
        assertThat(Csv.parse("\uFEFFa,b\n1,\r\n\n\"x,\"\"y\"\"\nz\",2"))
                .containsExactly(new String[]{"a", "b"}, new String[]{"1", ""}, new String[]{""},
                        new String[]{"x,\"y\"\nz", "2"});
        assertThat(Csv.parse("a,")).containsExactly(new String[]{"a", ""});
    }
}

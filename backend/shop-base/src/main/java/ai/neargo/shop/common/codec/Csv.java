package ai.neargo.shop.common.codec;

import java.util.ArrayList;
import java.util.List;

/**
 * CSV 读写的唯一实现。写出时每格都加引号、行尾 CRLF；文件开头要自己放 {@link #BOM}，
 * 没有它 Excel 按本地代码页读，中文表头是乱码。
 *
 * <p><b>防公式注入</b>：以 {@code = + - @} 开头的文字，表格软件会当公式执行，所以前面加一个 {@code '}。
 * 只写不读的文件用 {@link #text}；要能导回来的用 {@link #reversibleText}，读的时候配 {@link #restore}。
 * 数字列不要过这两个方法，否则负数会变成文字。
 */
public final class Csv {

    public static final String BOM = "\uFEFF";

    private static final String FORMULA_STARTS = "=+-@";

    private Csv() {
    }

    /** 追加一行。null 写成空格子。 */
    public static void line(StringBuilder out, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            String cell = cells.get(i);
            out.append('"').append(cell == null ? "" : cell.replace("\"", "\"\"")).append('"');
        }
        out.append("\r\n");
    }

    /** 防公式，不可还原：原文 {@code '=1} 与 {@code =1} 写出来一样。 */
    public static String text(String value) {
        return value != null && formula(value) ? "'" + value : value;
    }

    /** 防公式，可用 {@link #restore} 还原：本来就以 {@code '} 加公式开头的也多加一个，两者才分得开。 */
    public static String reversibleText(String value) {
        return value != null && formula(afterQuotes(value)) ? "'" + value : value;
    }

    /** 去掉 {@link #reversibleText} 加的那一个 {@code '}；没加过的原样返回，例如 {@code 'abc}、{@code -5}。 */
    public static String restore(String cell) {
        return cell != null && cell.startsWith("'") && formula(afterQuotes(cell)) ? cell.substring(1) : cell;
    }

    /**
     * 双引号包裹、引号内的逗号与换行、{@code ""} 转义；开头的 BOM 去掉，LF 与 CRLF 都收。
     *
     * <p>不引第三方库：要读的是几列纯文本，规则就这几条。
     */
    public static List<String[]> parse(String text) {
        List<String[]> rows = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return rows;
        }
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = text.startsWith(BOM) ? 1 : 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c != '"') {
                    cell.append(c);
                } else if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = false;
                }
                continue;
            }
            switch (c) {
                case '"' -> quoted = true;
                case ',' -> {
                    row.add(cell.toString());
                    cell.setLength(0);
                }
                case '\r' -> { /* CRLF 的前一半，跟着的 \n 才换行 */ }
                case '\n' -> {
                    row.add(cell.toString());
                    cell.setLength(0);
                    rows.add(row.toArray(new String[0]));
                    row = new ArrayList<>();
                }
                default -> cell.append(c);
            }
        }
        if (!cell.isEmpty() || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row.toArray(new String[0]));
        }
        return rows;
    }

    /** 前面的空白不算：表格软件会先去掉空白再判断是不是公式。 */
    private static boolean formula(String value) {
        String stripped = value.stripLeading();
        return !stripped.isEmpty() && FORMULA_STARTS.indexOf(stripped.charAt(0)) >= 0;
    }

    private static String afterQuotes(String value) {
        int i = 0;
        while (i < value.length() && value.charAt(i) == '\'') {
            i++;
        }
        return value.substring(i);
    }
}

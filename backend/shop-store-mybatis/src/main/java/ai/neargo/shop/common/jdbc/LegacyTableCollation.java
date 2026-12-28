package ai.neargo.shop.common.jdbc;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 已发布的建表语句只在执行时适配。默认沿用 MySQL 的 utf8mb4 排序规则。 */
public enum LegacyTableCollation {
    MYSQL_DEFAULT(""),
    UNICODE_520(" COLLATE=utf8mb4_unicode_520_ci");

    // 仅匹配表级字符集后面的 UCA 版本。跳过字符串、标识符、注释和列级 COLLATE。
    private static final Pattern COLLATION = Pattern.compile(
            "'(?:''|\\\\.|[^'\\\\])*'|\"(?:\"\"|\\\\.|[^\"\\\\])*\"|`(?:``|[^`])*`"
                    + "|/\\*[\\s\\S]*?\\*/|--[^\\r\\n]*|#[^\\r\\n]*"
                    + "|(\\bDEFAULT\\s+CHARSET\\s*=\\s*utf8mb4)\\s+COLLATE\\s*=\\s*utf8mb4_uca(\\d+)_ai_ci\\b",
            Pattern.CASE_INSENSITIVE);

    private final String tableOption;

    LegacyTableCollation(String tableOption) {
        this.tableOption = tableOption;
    }

    public String adapt(String sql) {
        return COLLATION.matcher(sql).replaceAll(match -> Matcher.quoteReplacement(
                "1400".equals(match.group(2)) ? match.group(1) + tableOption : match.group()));
    }
}

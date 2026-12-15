package ai.neargo.shop.arch;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * INSERT / REPLACE 语句只能写在 {@code @Insert} 里，不能写在 {@code @Update} / {@code @Delete} 里。
 *
 * <h2>为什么</h2>
 * MyBatis 按注解定语句类型。平台主库装配的拦截器链里有 MyBatis-Plus 的 {@code DataPermissionInterceptor}，
 * 它会解析每条 UPDATE / DELETE；解析出来是 INSERT 时走到 {@code JsqlParserSupport.processInsert} 的默认实现，
 * 抛 {@code UnsupportedOperationException}。各模块的单测多半自建 SqlSessionFactory、不带这个拦截器，
 * 所以<b>测试全绿、上线必炸</b>。
 *
 * <p>历史（IA10）：发票号段巡检记告警键的 {@code INSERT … ON DUPLICATE KEY UPDATE} 写在 {@code @Update} 里，
 * .81 上约 12-08 起每轮失败、连续 300 多次，排在后面的空白号上报一直跑不到。
 */
class UpsertAnnotationTest {

    private static final Path BACKEND = Paths.get(System.getProperty("user.dir")).getParent();

    /** {@code @Update(} 或 {@code @Delete(} 之后、到注解结束的那段字符串字面量拼起来以 INSERT / REPLACE 开头 */
    private static final Pattern WRITE_ANNOTATION = Pattern.compile("@(Update|Delete)\\s*\\(");
    private static final Pattern LITERAL = Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern INSERT_LIKE = Pattern.compile("^\\s*(<script>\\s*)?(INSERT|REPLACE)\\b",
            Pattern.CASE_INSENSITIVE);

    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n]*", "");
    }

    /** 从注解左括号起，取到配对的右括号为止的字符串字面量，拼成一条 SQL */
    static String sqlOf(String src, int openParen) {
        int depth = 0;
        int end = src.length();
        boolean inString = false;
        for (int i = openParen; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '"' && src.charAt(i - 1) != '\\') inString = !inString;
            if (inString) continue;
            if (c == '(') depth++;
            if (c == ')' && --depth == 0) { end = i; break; }
        }
        StringBuilder sql = new StringBuilder();
        Matcher m = LITERAL.matcher(src.substring(openParen, end));
        while (m.find()) sql.append(m.group(1));
        return sql.toString();
    }

    static List<String> violations(String src) {
        String code = stripComments(src);
        List<String> out = new ArrayList<>();
        Matcher m = WRITE_ANNOTATION.matcher(code);
        while (m.find()) {
            String sql = sqlOf(code, m.end() - 1);
            if (INSERT_LIKE.matcher(sql).find())
                out.add("@" + m.group(1) + " → " + sql.substring(0, Math.min(60, sql.length())));
        }
        return out;
    }

    @Test
    @DisplayName("★★★ 判据本身要能报警 —— 否则它会悄悄变成一条恒绿的断言")
    void theDetectorActuallyFires() {
        assertThat(violations("@Update(\"INSERT INTO t (a) VALUES (#{a})\"\n + \" ON DUPLICATE KEY UPDATE a=VALUES(a)\")"))
                .as("INSERT 写在 @Update 里没被判出 —— 判据坏了").hasSize(1);
        assertThat(violations("@Update({\"<script>\", \"REPLACE INTO t (a) VALUES (1)\", \"</script>\"})"))
                .as("<script> 包着的 REPLACE 没被判出").hasSize(1);
        assertThat(violations("@Insert(\"INSERT INTO t (a) VALUES (#{a})\")"))
                .as("写在 @Insert 里被误判").isEmpty();
        assertThat(violations("@Update(\"UPDATE t SET a=#{a} WHERE id IN (SELECT id FROM u)\")"))
                .as("正常 UPDATE 被误判").isEmpty();
    }

    @Test
    @DisplayName("生产代码里没有写在 @Update / @Delete 里的 INSERT / REPLACE")
    void insertsAreDeclaredAsInsert() throws IOException {
        List<String> found = new ArrayList<>();
        try (Stream<Path> files = Files.walk(BACKEND)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java"))
                    .filter(p -> p.toString().contains("/src/main/java/")).toList()) {
                for (String v : violations(Files.readString(f, StandardCharsets.UTF_8)))
                    found.add(BACKEND.relativize(f) + " " + v);
            }
        }
        assertThat(found)
                .as("这些 INSERT / REPLACE 写在了 @Update / @Delete 里，运行时数据权限拦截器会抛 UnsupportedOperationException；改成 @Insert")
                .isEmpty();
    }
}

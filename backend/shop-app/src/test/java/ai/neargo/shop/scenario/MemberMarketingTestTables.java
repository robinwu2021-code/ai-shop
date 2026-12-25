package ai.neargo.shop.scenario;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/** 会员营销库单独一个 H2 时建表：先按 schema-test.sql，再补 schema-test-extra.sql 里这张表的改动。 */
final class MemberMarketingTestTables {

    private MemberMarketingTestTables() {
    }

    static void create(JdbcTemplate db, String... tables) throws IOException {
        String base = read("schema-test.sql");
        String[] extras = read("schema-test-extra.sql").replaceAll("(?m)--.*$", "").split(";\\s*(\\n|$)");
        for (String table : tables) {
            int from = base.indexOf("CREATE TABLE IF NOT EXISTS " + table + "\n");
            if (from >= 0) {
                // 每个用例都会重新建：改列名的语句不能在改过的表上再跑一遍
                db.execute("DROP TABLE IF EXISTS " + table);
                db.execute(base.substring(from, base.indexOf("\n)", from) + 2));
            }
            Pattern target = Pattern.compile("^(ALTER TABLE|UPDATE|DROP TABLE IF EXISTS|CREATE TABLE( IF NOT EXISTS)?) "
                    + table + "\\b");
            for (String sql : extras) {
                if (target.matcher(sql.strip()).find()) {
                    db.execute(sql);
                }
            }
        }
    }

    private static String read(String name) throws IOException {
        return new String(new ClassPathResource(name).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }
}

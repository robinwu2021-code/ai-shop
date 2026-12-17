package ai.neargo.shop.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;

/** Installs the current role contract in disposable MySQL fixtures that still load legacy account DDL. */
public final class MysqlStoreRoleFixture {
    private MysqlStoreRoleFixture() {
    }

    public static void install(JdbcTemplate jdbc) throws IOException {
        for (String table : List.of("mch_grant", "mch_group", "mch_role_point", "mch_role_local")) {
            create(jdbc, ddl(), table);
        }
        jdbc.execute("ALTER TABLE mch_entity ADD COLUMN management_no VARCHAR(64)");
    }

    /**
     * 按新库设计（平台测试建表脚本，即 n_base V1 + V2）建这些平台表；旧迁移建过的同名表先删掉。
     * 平台基础库换表第 2 步之后，平台代码只读写新结构，按旧迁移建库的 MySQL 用例用它把涉及的表换成新结构。
     */
    public static void installTables(JdbcTemplate jdbc, String... tables) throws IOException {
        String ddl = ddl();
        for (String table : tables) {
            jdbc.execute("DROP TABLE IF EXISTS " + table);
            create(jdbc, ddl, table);
        }
    }

    private static String ddl() throws IOException {
        return new ClassPathResource("schema-platform-test.sql").getContentAsString(StandardCharsets.UTF_8);
    }

    private static void create(JdbcTemplate jdbc, String ddl, String table) {
        var match = Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS " + table + "\\s*\\(.*?\n\\);").matcher(ddl);
        if (!match.find()) {
            throw new IllegalStateException("Missing platform test DDL " + table);
        }
        jdbc.execute(match.group());
    }
}

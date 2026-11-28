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
        String ddl = new ClassPathResource("schema-platform-test.sql").getContentAsString(StandardCharsets.UTF_8);
        for (String table : List.of("mch_grant", "mch_group", "mch_role_point")) {
            var match = Pattern.compile("(?s)CREATE TABLE IF NOT EXISTS " + table + "\\s*\\(.*?\n\\);")
                    .matcher(ddl);
            if (!match.find()) {
                throw new IllegalStateException("Missing platform test DDL " + table);
            }
            jdbc.execute(match.group());
        }
        jdbc.execute("ALTER TABLE mch_entity ADD COLUMN management_no VARCHAR(64)");
    }
}

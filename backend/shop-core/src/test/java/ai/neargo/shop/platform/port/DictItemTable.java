package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 测试用的 {@code sys_dict_item}：表结构取单库迁移 V726（= 设计 DDL），不在测试里另写一份。
 *
 * <p>默认 H2；给了 {@code -Dsystem.mysql.url}（本机 MySQL 9 的隔离库）就在原生库上跑。
 * H2 不认 {@code json} 列的字符串参数（会存成带引号的 JSON 字符串），所以在 H2 上换成 {@code text}。
 */
public final class DictItemTable {

    public static final String NATIVE_URL = System.getProperty("system.mysql.url");

    private DictItemTable() {
    }

    public static DriverManagerDataSource dataSource() {
        if (NATIVE_URL == null) {
            return new DriverManagerDataSource("jdbc:h2:mem:dict-" + UUID.randomUUID()
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        }
        if (!NATIVE_URL.matches("jdbc:mysql://127\\.0\\.0\\.1:3308/sys_maint_[a-z0-9_]+\\?.*")) {
            throw new IllegalArgumentException("isolated MySQL 9 schema required");
        }
        return new DriverManagerDataSource(NATIVE_URL, System.getenv("SYSTEM_MAINTENANCE_MYSQL_USER"),
                System.getenv("SYSTEM_MAINTENANCE_MYSQL_PASSWORD"));
    }

    public static void create(JdbcTemplate jdbc) throws Exception {
        String migration = Files.readString(Path.of(
                "../shop-app/src/main/resources/db/migration/V726__sys_dict_item_business_type.sql"));
        String ddl = migration.replaceAll("(?m)^--.*$", "").split(";")[0].trim();
        if (NATIVE_URL != null) {
            assertThat(jdbc.queryForObject("SELECT VERSION()", String.class)).startsWith("9.");
            jdbc.execute("DROP TABLE IF EXISTS sys_dict_item");
            jdbc.execute(ddl);
            return;
        }
        jdbc.execute(ddl.substring(0, ddl.lastIndexOf(')') + 1)
                .replaceAll("COMMENT '[^']*'", "")
                .replace("bigint unsigned", "bigint")
                .replace(" json ", " text "));
    }

    /** 插一条经营类型树的条目；{@code parent} 为空即顶层 */
    public static void insert(JdbcTemplate jdbc, String tenant, String code, String parent, String nameZh,
            String namesJson, int sort, boolean enabled) {
        jdbc.update("INSERT INTO sys_dict_item(tenant_no,dict_type,item_code,parent_code,item_level,name,name_i18n,"
                        + "sort_no,status,source,deleted,version) VALUES(?,'BUSINESS_TYPE',?,?,?,?,?,?,?,'OFFICIAL',0,0)",
                tenant, code, parent, parent == null ? "TYPE" : "SUB", nameZh, namesJson, sort,
                enabled ? "ENABLED" : "DISABLED");
    }
}

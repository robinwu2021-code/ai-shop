package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * 每条 Mapper SQL 都让 MySQL 预编译一次（28 号 AS3）：表名、列名写错的语句平时要走到那条路径才报 1054 / 1146，
 * 这里不执行就能查出来。交易句柄绑按设计 DDL 建的独立库，各语句在自己所属的库上编译。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "shop.test.trade-db=separate")
@DisplayName("Mapper SQL 在新结构上都能编译")
class MapperSqlPrepareMysqlTest {

    /** 列名写错（1054）、列有歧义（1052）、列数不符（1136）；拼不全的动态 SQL（1064）与本库没有的表（1146）只打印 */
    private static final Set<Integer> BROKEN = Set.of(1052, 1054, 1136);

    /**
     * 表结构还没跟上实体的列，不是改名漏改（2026-12-15 首跑记下）：前三列在平台库 / 商品库，旧主库测试脚本没有；
     * 后两列在设计交易库没有，交易库也没有脚本补（见 TDD-刷卡链路统一门店订单号 §3）。补上一列就从这里删一列。
     */
    private static final Set<String> KNOWN_MISSING_COLUMNS = Set.of("source_system", "sku_no", "topic_type",
            "source_request_key", "coupon_share_minor", "i.coupon_share_minor");

    private static final int NO_TABLE = 1146;

    @Autowired
    Map<String, SqlSessionFactory> factories;

    @BeforeAll
    static void mysqlOnly() {
        assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")), "只在 SHOP_TEST_DB=mysql 时跑");
    }

    @Test
    void everyMapperStatementCompiles() throws SQLException {
        var broken = new TreeSet<String>();
        var missingTables = new TreeSet<String>();
        int compiled = 0;
        for (var f : factories.entrySet()) {
            var cfg = f.getValue().getConfiguration();
            try (Connection c = cfg.getEnvironment().getDataSource().getConnection()) {
                for (Object o : new ArrayList<Object>(cfg.getMappedStatements())) {
                    if (!(o instanceof MappedStatement ms) || ms.getId().endsWith("!selectKey")) continue;
                    for (String sql : variants(ms)) {
                        SQLException error = prepare(c, sql);
                        if (error == null) compiled++;
                        else if (error.getErrorCode() == NO_TABLE) missingTables.add(f.getKey() + " " + error.getMessage());
                        else if (BROKEN.contains(error.getErrorCode()) && !known(error.getMessage()))
                            broken.add(f.getKey() + " " + ms.getId() + " -> " + error.getMessage());
                    }
                }
            }
        }
        System.out.println("[mapper-sql] compiled=" + compiled + " missingTables=" + missingTables.size());
        missingTables.forEach(x -> System.out.println("[mapper-sql] " + x));
        assertThat(compiled).isGreaterThan(500);
        assertThat(broken).isEmpty();
    }

    /** 动态 SQL 按「参数都有值」「都为空」「都是集合」各拼一次 */
    private static Set<String> variants(MappedStatement ms) {
        var out = new LinkedHashSet<String>();
        for (Object value : new Object[] {"1", null, List.of("1")}) {
            try {
                out.add(ms.getBoundSql(new AnyParams(value)).getSql());
            } catch (RuntimeException cannotBuild) {
                // 这种取值拼不出来（例如对字符串做 foreach），换下一种
            }
        }
        return out;
    }

    private static boolean known(String message) {
        return KNOWN_MISSING_COLUMNS.stream().anyMatch(c -> message.contains("'" + c + "'"));
    }

    private static SQLException prepare(Connection c, String sql) throws SQLException {
        try (var set = c.prepareStatement("SET @mapper_sql = ?"); var st = c.createStatement()) {
            set.setString(1, sql);
            set.execute();
            st.execute("PREPARE mapper_sql FROM @mapper_sql");
            st.execute("DEALLOCATE PREPARE mapper_sql");
            return null;
        } catch (SQLException e) {
            return e;
        }
    }

    private static final class AnyParams extends HashMap<String, Object> {
        private final transient Object value;

        AnyParams(Object value) {
            this.value = value;
        }

        @Override
        public Object get(Object key) {
            return value;
        }

        @Override
        public boolean containsKey(Object key) {
            return true;
        }
    }
}

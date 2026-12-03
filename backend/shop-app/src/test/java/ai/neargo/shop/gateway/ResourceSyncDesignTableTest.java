package ai.neargo.shop.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.gateway.core.end.Access;
import ai.neargo.shop.gateway.core.end.GatewayEndRuntimes;
import ai.neargo.shop.gateway.core.resource.ApiResource;
import ai.neargo.shop.gateway.iam.resource.JdbcResourceStore;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.env.MockEnvironment;

/**
 * n_base 的 {@code sys_api_resource} 里 {@code status}、{@code stale} 没有默认值（旧库 V679 有）。
 * 81 启动时接口资源同步插入报 1364，三端都没同步上。H2 按 n_base 实库列建表。
 */
class ResourceSyncDesignTableTest {

    @Test
    void newScannedResourceIsInsertedEnabledAndFreshOnTheDesignTable() {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:res_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE sys_api_resource (
                  id BIGINT AUTO_INCREMENT PRIMARY KEY, end_code VARCHAR(16) NOT NULL, method VARCHAR(8) NOT NULL,
                  pattern VARCHAR(255) NOT NULL, source VARCHAR(16) NOT NULL, location VARCHAR(64) NOT NULL,
                  target_path VARCHAR(255), access VARCHAR(16) NOT NULL, rule_text VARCHAR(1000), handler VARCHAR(500),
                  status VARCHAR(10) NOT NULL, stale TINYINT NOT NULL, app_version VARCHAR(32),
                  adjusted_access VARCHAR(16), adjusted_rule VARCHAR(1000), adjusted_by VARCHAR(32), adjusted_at DATETIME,
                  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP, created_by VARCHAR(32),
                  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_by VARCHAR(32),
                  UNIQUE (end_code, method, pattern))""");
        jdbc.execute("CREATE TABLE sys_api_resource_point (resource_id BIGINT NOT NULL, perm_code VARCHAR(64) NOT NULL)");
        var store = new JdbcResourceStore(source, new GatewayEndRuntimes(new MockEnvironment()));

        var result = store.syncScanned("ops",
                List.of(ApiResource.local("GET", "/ops/ping", Access.LOGIN, "Ping#get", null)), "test");

        assertThat(result.inserted()).isEqualTo(1);
        Map<String, Object> row = jdbc.queryForMap("SELECT status, stale FROM sys_api_resource WHERE pattern='/ops/ping'");
        assertThat(row.get("status")).isEqualTo("ENABLED");
        assertThat(((Number) row.get("stale")).intValue()).isZero();
    }
}

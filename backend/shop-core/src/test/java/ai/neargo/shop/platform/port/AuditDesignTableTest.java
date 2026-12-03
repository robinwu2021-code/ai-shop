package ai.neargo.shop.platform.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.platform.impl.AuditLogServiceImpl;
import ai.neargo.shop.platform.mapper.PlatformMappers;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** TDD-审计按设计表读写：n_base 的 sys_audit_log 是与支付共用的设计表，真跑 MyBatis-Plus 生成的 SQL（H2 MySQL 模式）。 */
class AuditDesignTableTest {

    /** n_base 实库列（12-03 核对）；JSON 列在 H2 里用 VARCHAR 代替 */
    private static final String DESIGN = """
            CREATE TABLE sys_audit_log (
              id BIGINT AUTO_INCREMENT PRIMARY KEY, tenant_no VARCHAR(32), audit_no VARCHAR(32), source_system VARCHAR(32),
              record_type VARCHAR(16), request_id VARCHAR(64), operator_ref VARCHAR(128), operator_name VARCHAR(64),
              role_snapshot VARCHAR(2000), face VARCHAR(16), client_type VARCHAR(16), client_ip VARCHAR(64),
              resource_type VARCHAR(32), resource_no VARCHAR(64), action VARCHAR(64), critical TINYINT,
              from_status VARCHAR(24), to_status VARCHAR(24), before_version BIGINT, after_version BIGINT,
              before_masked VARCHAR(2000), after_masked VARCHAR(2000), subject_hash CHAR(64), result VARCHAR(24),
              reason VARCHAR(255), approval_ref VARCHAR(64), evidence_ref VARCHAR(255), occurred_at TIMESTAMP(3),
              version INT NOT NULL DEFAULT 0, created_at DATETIME DEFAULT CURRENT_TIMESTAMP, created_by VARCHAR(128),
              updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, updated_by VARCHAR(128), execution_environment VARCHAR(16))""";

    private record Db(JdbcTemplate jdbc, AuditLogPortImpl port, AuditLogServiceImpl service) { }

    private static Db db() throws Exception {
        var source = new DriverManagerDataSource(
                "jdbc:h2:mem:audit_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        var jdbc = new JdbcTemplate(source);
        jdbc.execute(DESIGN);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(PlatformMappers.AuditLogMapper.class);
        config.addMapper(PlatformMappers.AuditRecordMapper.class);
        var global = new GlobalConfig();
        global.setBanner(false);
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new PaginationInnerInterceptor());
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(config);
        factory.setGlobalConfig(global);
        factory.setPlugins(interceptor);
        var session = new SqlSessionTemplate(factory.getObject());
        var legacy = session.getMapper(PlatformMappers.AuditLogMapper.class);
        var records = session.getMapper(PlatformMappers.AuditRecordMapper.class);
        return new Db(jdbc, new AuditLogPortImpl(legacy, records, "design", true),
                new AuditLogServiceImpl(legacy, records, "design"));
    }

    // AC1：写进设计列，标 SHOP；非 JSON 的快照存成 JSON 字符串；超长对象号截到列宽
    @Test
    void recordWritesTheDesignColumns() throws Exception {
        var db = db();
        db.port().record("BIZ_PAY_VIEW", "S1/PAY001", "查看支付单", true, "{\"a\":1}", "not json");
        Map<String, Object> row = db.jdbc().queryForMap("SELECT * FROM sys_audit_log");
        assertThat(row).containsEntry("source_system", "SHOP").containsEntry("record_type", "OPERATION")
                .containsEntry("result", "SUCCEEDED").containsEntry("tenant_no", "MAIN")
                .containsEntry("operator_ref", "SYSTEM").containsEntry("operator_name", "系统")
                .containsEntry("action", "BIZ_PAY_VIEW").containsEntry("resource_type", "SHOP_TARGET")
                .containsEntry("resource_no", "S1/PAY001").containsEntry("reason", "查看支付单")
                .containsEntry("before_masked", "{\"a\":1}").containsEntry("after_masked", "\"not json\"");
        assertThat(row.get("occurred_at")).isNotNull();

        db.port().record("LONG", "x".repeat(80), "d".repeat(300));
        Map<String, Object> cut = db.jdbc().queryForMap("SELECT resource_no, reason FROM sys_audit_log WHERE action='LONG'");
        assertThat((String) cut.get("resource_no")).hasSize(64);
        assertThat((String) cut.get("reason")).hasSize(255);
    }

    // AC2：按对象查历史、计数、运营审计列表都只读本仓库写的行，出参与旧结构一致
    @Test
    void readsSeeOnlyShopRowsInTheLegacyShape() throws Exception {
        var db = db();
        long before = System.currentTimeMillis() - 1;
        db.jdbc().update("INSERT INTO sys_audit_log(source_system,action,resource_type,resource_no,operator_ref,occurred_at)"
                + " VALUES ('PAY','GOODS_AUDIT','SHOP_TARGET','S1','pay-op',CURRENT_TIMESTAMP)");
        db.port().record("GOODS_AUDIT", "S1", "审核商品");
        db.port().record("GOODS_AUDIT", "S2", "审核商品", true);

        var history = db.port().byTarget("S1", Long.MAX_VALUE, 10);
        assertThat(history).hasSize(1);
        assertThat(history.get(0).action()).isEqualTo("GOODS_AUDIT");
        assertThat(history.get(0).detail()).isEqualTo("审核商品");
        assertThat(history.get(0).at()).isGreaterThanOrEqualTo(before);

        assertThat(db.port().countSince("GOODS_AUDIT", before)).isEqualTo(2);
        assertThat(db.port().countSince("GOODS_AUDIT", System.currentTimeMillis() + 60_000)).isZero();

        var page = db.service().page(null, "审核", null, 1, 10);
        assertThat(page.total()).isEqualTo(2);
        assertThat(page.records()).extracting(v -> v.target()).containsExactly("S2", "S1");
        assertThat(db.service().page("S2", null, true, 1, 10).records()).singleElement()
                .satisfies(v -> assertThat(v.staffNo()).isEqualTo("SYSTEM"));
    }

    // AC3：配置值只认 legacy / design
    @Test
    void unknownShapeIsRejected() {
        assertThat(AuditLogPortImpl.design("legacy")).isFalse();
        assertThat(AuditLogPortImpl.design("design")).isTrue();
        assertThatThrownBy(() -> AuditLogPortImpl.design("v2")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("shop.audit.table-shape");
    }
}

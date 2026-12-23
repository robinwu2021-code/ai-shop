package ai.neargo.shop.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.sql.Connection;
import java.util.List;
import java.util.UUID;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** TDD-订单售后与收款商户读对库 AC3–AC5：没建的可选表读作空表，写入仍失败，建了就一个字不改。 */
class AbsentTablesTest {

    interface Probe {
        @Select("SELECT COUNT(*) FROM ord_points_refund_execution")
        int plain();

        @Select("SELECT a.no FROM probe_after_sale a LEFT JOIN ord_points_refund_binding b ON b.after_sale_no=a.no "
                + "WHERE b.phase IS NULL ORDER BY a.no")
        List<String> joined();

        @Update("UPDATE probe_after_sale SET done=1 WHERE no='AS1' AND NOT EXISTS "
                + "(SELECT 1 FROM ord_points_refund_execution e WHERE e.after_sale_no=probe_after_sale.no)")
        int guarded();

        /** 美业送审判断「启用试算没有」的那条查询，见 PricingRuntimeConfigServiceImpl#activeHeads */
        @Select("SELECT id,config_no,entity_no,store_no,industry_code,template_no,status,active_revision_no,"
                + "draft_template_revision_no,draft_override,draft_schema_version,draft_version,tenant_no,created_at,"
                + "created_by,updated_at,updated_by,version,deleted FROM ord_store_pricing_config "
                + "WHERE (tenant_no='MAIN' AND store_no='S1' AND industry_code='BEAUTY_SERVICE' AND deleted=0)")
        List<java.util.Map<String, Object>> pricingConfigs();

        @Insert("INSERT INTO ord_points_refund_execution(after_sale_no) VALUES('AS1')")
        int write();

        @Select("SELECT COUNT(*) FROM some_other_missing_table")
        int unlisted();
    }

    private DriverManagerDataSource db;
    private JdbcTemplate jdbc;
    private SqlSession session;
    private Probe probe;

    @BeforeEach
    void open() {
        db = new DriverManagerDataSource("jdbc:h2:mem:absent-" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(db);
        jdbc.execute("CREATE TABLE probe_after_sale(no VARCHAR(32), done INT DEFAULT 0)");
        jdbc.update("INSERT INTO probe_after_sale(no) VALUES('AS1'),('AS2')");
        var configuration = new MybatisConfiguration(new Environment("t", new JdbcTransactionFactory(), db));
        var interceptor = new MybatisPlusInterceptor();
        interceptor.addInnerInterceptor(new AbsentTables());
        configuration.addInterceptor(interceptor);
        configuration.addMapper(Probe.class);
        session = new SqlSessionFactoryBuilder().build(configuration).openSession(true);
        probe = session.getMapper(Probe.class);
    }

    @AfterEach
    void close() {
        session.close();
    }

    @Test
    @DisplayName("AC3 表不存在：查询得到空，NOT EXISTS 条件成立，更新照常生效")
    void missingTableReadsAsEmpty() {
        assertThat(probe.plain()).isZero();
        assertThat(probe.joined()).containsExactly("AS1", "AS2");
        assertThat(probe.guarded()).isEqualTo(1);
        assertThat(probe.pricingConfigs()).isEmpty();
        assertThat(AbsentTables.present(jdbc, "ord_points_refund_execution")).isFalse();
    }

    @Test
    @DisplayName("AC4 表存在：按真实数据回答，SQL 不改")
    void existingTableIsUntouched() throws Exception {
        jdbc.execute("CREATE TABLE ord_points_refund_execution(after_sale_no VARCHAR(32))");
        jdbc.update("INSERT INTO ord_points_refund_execution VALUES('AS1')");
        assertThat(probe.plain()).isEqualTo(1);
        assertThat(probe.guarded()).isZero();
        String sql = "SELECT 1 FROM ord_points_refund_execution e FOR UPDATE";
        try (Connection c = db.getConnection()) {
            assertThat(AbsentTables.rewrite(sql, c)).isEqualTo(sql);
        }
    }

    @Test
    @DisplayName("AC5 写入没建的表仍报错；名单外的缺表也报错")
    void writesAndUnlistedTablesStillFail() {
        assertThatThrownBy(probe::write).hasMessageContaining("ord_points_refund_execution");
        assertThatThrownBy(probe::unlisted).hasMessageContaining("some_other_missing_table");
    }

    @Test
    @DisplayName("别名：有别名沿用，没有时用表名，后面的关键字不当别名")
    void aliasIsKept() throws Exception {
        try (Connection c = db.getConnection()) {
            assertThat(AbsentTables.rewrite("SELECT * FROM lgs_kd100_sub_attempt WHERE id=1", c))
                    .endsWith("WHERE 1=0) lgs_kd100_sub_attempt WHERE id=1");
            assertThat(AbsentTables.rewrite("SELECT * FROM ord_invoice_request AS r WHERE r.id=1", c))
                    .endsWith("WHERE 1=0) r WHERE r.id=1");
            assertThat(AbsentTables.rewrite("SELECT 1 FROM ord_invoice_request)", c)).endsWith("ord_invoice_request)");
        }
    }
}

package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.store.entity.OrdVisit;
import ai.neargo.shop.store.mapper.VisitMappers;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * 测试里交易库可按设计结构单独建（TDD-交易域旧库配置清理 R5-2 / C4）：设了 {@code shop.test.trade-db=separate}，
 * 交易句柄绑到由 05-n_trade.sql 建的独立库，生成的交易组 Mapper 装配上并读写设计表；主库不受影响。
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "shop.test.trade-db=separate")
class TradeDesignDatabaseTest {
    @Autowired VisitMappers.VisitMapper visits;
    @Autowired JdbcTemplate main;
    @Value("${shop.test.trade-db.schema}") String tradeSchema;

    @BeforeAll
    static void mysqlOnly() {
        assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")), "交易库单独建只在 SHOP_TEST_DB=mysql 时可用");
    }

    @Test
    void generatedTradeMapperWritesTheDesignTableInTheSeparateDatabase() {
        String checkNo = "CK" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        var visit = new OrdVisit();
        visit.setTenantNo("MAIN");
        visit.setEntityNo("E1");
        visit.setStoreNo("S1");
        visit.setCheckNo(checkNo);
        visit.setStatus("OPEN");
        visit.setServiceState("TO_CLEAN");
        visit.setVisitKind("DINE");
        assertThat(visits.insert(visit)).isEqualTo(1);

        assertThat(visits.selectOne(Wrappers.<OrdVisit>query().eq("check_no", checkNo)).getServiceState())
                .isEqualTo("TO_CLEAN");
        assertThat(main.queryForObject("SELECT COUNT(*) FROM `" + tradeSchema + "`.ord_visit WHERE check_no=?",
                Integer.class, checkNo)).isEqualTo(1);
        assertThat(main.queryForObject("SELECT DATABASE()", String.class)).isNotEqualTo(tradeSchema);
    }
}

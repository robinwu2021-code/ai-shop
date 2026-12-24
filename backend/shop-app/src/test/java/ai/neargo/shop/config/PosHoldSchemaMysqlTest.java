package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.trade.mapper.PosHoldMapper;
import ai.neargo.shop.trade.mapper.PosHoldMapper.Row;
import ai.neargo.shop.trade.service.PosHoldService.Counter;
import ai.neargo.shop.trade.service.PosHoldStatus;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * 零售 T1.4：模块迁移 {@code db/n_trade} 从零建出的库上，云端挂单的每条 SQL 都能跑（表、列、唯一键都在），
 * 状态按 待取 → 已认领 → 放回 → 再认领（含租约到期被别人领走）→ 已收款 走一遍。
 */
class PosHoldSchemaMysqlTest {

    @Test
    void holdMapperRunsOnTheDatabaseBuiltByModuleMigrations() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        JdbcTemplate root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        String schema = "trade_fw_hold_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + schema);
        try {
            var ds = new DriverManagerDataSource(url.replace("/?", "/" + schema + "?"), user, password);
            TradeSchemaConfig.migrate(ds, "classpath:db/n_trade");
            var configuration = new MybatisConfiguration();
            configuration.setMapUnderscoreToCamelCase(true);
            configuration.addMapper(PosHoldMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(ds);
            factory.setConfiguration(configuration);
            var holds = new SqlSessionTemplate(factory.getObject()).getMapper(PosHoldMapper.class);
            var db = new JdbcTemplate(ds);
            var clerk = new Counter("E1", "S1", "clerk");
            var cashier = new Counter("E1", "S1", "cashier");
            var other = new Counter("E1", "S1", "other");
            String digest = "a".repeat(64), first = "b".repeat(64), second = "c".repeat(64), third = "d".repeat(64);

            // 挂单：同一张单重发不多出一行
            holds.insert(clerk, "H1", digest, "TWD", 100, "[]");
            holds.insert(clerk, "H1", digest, "TWD", 100, "[]");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_pos_hold", Integer.class)).isEqualTo(1);
            Row parked = holds.find(cashier, "H1");
            assertThat(parked).isEqualTo(new Row("H1", digest, "TWD", 100, "[]", PosHoldStatus.OPEN, null, null, null,
                    null, 1, 0, parked.expiresAtMs(), null, "clerk", parked.createdAtMs()));
            assertThat(System.currentTimeMillis() - parked.createdAtMs()).isBetween(-5_000L, 60_000L);
            // 到期时间由库换算成时间戳：会话时区不管是什么，都是 15 分钟后
            assertThat(parked.expiresAtMs() - System.currentTimeMillis()).isBetween(14 * 60_000L, 15 * 60_000L + 5_000);
            assertThat(holds.find(new Counter("E1", "S2", "cashier"), "H1")).as("别的门店看不到").isNull();
            assertThat(holds.list(cashier)).extracting(Row::holdNo).containsExactly("H1");

            // 认领：领走后别人看不到、领不走，只有本人能放回
            assertThat(holds.claim(cashier, "H1", first)).isEqualTo(1);
            assertThat(holds.lock(cashier, "H1")).extracting(Row::status, Row::cashierNo, Row::claimHash, Row::leased)
                    .containsExactly(PosHoldStatus.CLAIMED, "cashier", first, 1);
            assertThat(holds.find(cashier, "H1").leaseEndMs() - System.currentTimeMillis()).isBetween(2 * 60_000L, 3 * 60_000L + 5_000);
            assertThat(holds.list(other)).isEmpty();
            assertThat(holds.list(cashier)).hasSize(1);
            assertThat(holds.claim(other, "H1", second)).isZero();
            assertThat(holds.release(other, "H1", first)).isZero();
            assertThat(holds.release(cashier, "H1", first)).isEqualTo(1);
            assertThat(holds.find(cashier, "H1")).extracting(Row::status, Row::cashierNo, Row::claimHash)
                    .containsExactly(PosHoldStatus.OPEN, null, null);

            // 租约到期：库里还是已认领，读出来按待取算，别人可以领走；原来的人不能再收款
            assertThat(holds.claim(other, "H1", second)).isEqualTo(1);
            db.update("UPDATE ord_pos_hold SET lease_end = NOW(3) - INTERVAL 1 SECOND");
            assertThat(db.queryForObject("SELECT status FROM ord_pos_hold", String.class)).isEqualTo(PosHoldStatus.CLAIMED);
            assertThat(holds.find(cashier, "H1")).extracting(Row::status, Row::leaseEndMs).containsExactly(PosHoldStatus.OPEN, null);
            assertThat(holds.list(cashier)).hasSize(1);
            assertThat(holds.finish(other, "H1", second, "SO0", "R0")).isZero();
            assertThat(holds.claim(cashier, "H1", third)).isEqualTo(1);

            // 收款：回写门店订单号和收款记录号；之后不在待取列表里
            assertThat(holds.finish(cashier, "H1", third, "SO1", "R1")).isEqualTo(1);
            assertThat(holds.find(cashier, "H1")).extracting(Row::status, Row::storeOrderNo, Row::recordNo)
                    .containsExactly(PosHoldStatus.PAID, "SO1", "R1");
            assertThat(holds.list(cashier)).isEmpty();
            assertThat(holds.release(cashier, "H1", third)).as("已收款的不能放回").isZero();
        } finally {
            root.execute("DROP DATABASE IF EXISTS " + schema);
        }
    }
}

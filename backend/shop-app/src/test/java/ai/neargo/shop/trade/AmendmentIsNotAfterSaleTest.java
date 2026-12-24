package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.trade.OpenOrderPort;
import ai.neargo.shop.spi.trade.TradeStatsPort;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.service.AfterSaleService;
import ai.neargo.shop.trade.service.MerchantOrderService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * 退菜和改费用也写在 {@code ord_after_sale}，但不是顾客提的售后（零售-行业履约改用现有表-对照方案）：
 * 商家待办、平台工单、超时自动处理、「有没有进行中的售后」都不能算上它。
 */
@SpringBootTest
@ActiveProfiles("test")
class AmendmentIsNotAfterSaleTest {
    @Autowired private AfterSaleService afterSales;
    @Autowired private MerchantOrderService orders;
    @Autowired private TradeStatsPort stats;
    @Autowired private OpenOrderPort open;
    @Autowired private StatusCasMapper locks;
    @Autowired private JdbcTemplate jdbc;

    private final String id = UUID.randomUUID().toString().replace("-", "").substring(0, 10).toUpperCase();
    private final String entity = "E" + id, store = "S" + id, order = "SO" + id;

    @BeforeEach
    void order() {
        jdbc.update("INSERT INTO ord_store_order (store_order_no, pay_group_no, tenant_no, entity_no, store_no, user_no,"
                + " status, fulfillment, pay_amount, goods_amount, freight_amount, admission_kind, customer_kind, caller,"
                + " order_kind, identity_revision, inventory_lifecycle_version, order_channel, currency, created_at,"
                + " updated_at) VALUES (?, ?, 'MAIN', ?, ?, 'U-AM', 'FULFILLING', 'DINE_IN', 100, 100, 0,"
                + " 'LEGACY_FUNDED', 'USER', 'FOOD', 'NORMAL', 1, 3, 'ONLINE', 'CNY', CURRENT_TIMESTAMP,"
                + " CURRENT_TIMESTAMP)", order, "PG" + id, entity, store);
    }

    @Test
    @DisplayName("没办完的退菜单：哪里都看不到，也不会被超时处理或被当成售后审批")
    void anUnfinishedReturnIsNobodysAfterSale() {
        long before = count();
        insert("AM" + id, "RETURN_DISH");

        assertThat(afterSales.merchantList(entity, null)).isEmpty();
        assertThat(afterSales.merchantPage(entity, store, false, 1, 20).total()).isZero();
        assertThat(afterSales.merchantPage(entity, store, true, 1, 20).total()).isZero();
        assertThat(afterSales.merchantPendingCount(entity, store)).isZero();
        assertThat(afterSales.merchantPendingNos(entity, store, List.of("AM" + id))).isEmpty();
        assertThat(afterSales.merchantActiveForOrder(entity, store, order)).isNull();
        assertThat(afterSales.ofSubOrder(order)).isEmpty();
        assertThat(DataScopeContext.executeWithoutScope(() -> afterSales.opsList(null, entity))).isEmpty();
        assertThat(afterSales.idlePendingNos(Long.MAX_VALUE / 1_000_000, 200)).doesNotContain("AM" + id);
        assertThat(orders.worklist(entity, List.of(store), true, 1, 20).total()).isZero();
        assertThat(count()).isEqualTo(before);
        assertThat(open.countOpenAfterSalesByStore(store)).isZero();
        assertThat(locks.countOpenAfterSales(order)).isZero();
        assertThatThrownBy(() -> afterSales.reject(entity, "AM" + id, "no")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        assertThat(jdbc.queryForObject("SELECT status FROM ord_after_sale WHERE after_sale_no=?", String.class,
                "AM" + id)).isEqualTo("APPLIED");
    }

    @Test
    @DisplayName("顾客自己提的售后照旧：同一张单上有退菜单也不挡住它")
    void aCustomersAfterSaleOnTheSameOrderIsStillSeen() {
        long before = count();
        insert("AS" + id, "REFUND_ONLY");
        insert("AM" + id, "AMEND");

        assertThat(afterSales.merchantList(entity, null)).extracting("afterSaleNo").containsExactly("AS" + id);
        assertThat(afterSales.merchantPendingCount(entity, store)).isEqualTo(1);
        assertThat(afterSales.merchantPendingNos(entity, store, List.of("AS" + id, "AM" + id)))
                .containsExactly("AS" + id);
        assertThat(afterSales.ofSubOrder(order)).get().extracting("afterSaleNo").isEqualTo("AS" + id);
        assertThat(orders.worklist(entity, List.of(store), true, 1, 20).total()).isEqualTo(1);
        assertThat(count()).isEqualTo(before + 1);
        assertThat(open.countOpenAfterSalesByStore(store)).isEqualTo(1);
        assertThat(locks.countOpenAfterSales(order)).isEqualTo(1);
    }

    private long count() {
        return DataScopeContext.executeWithoutScope(() -> stats.openAfterSaleCount());
    }

    private void insert(String no, String type) {
        jdbc.update("INSERT INTO ord_after_sale (tenant_no, after_sale_no, store_order_no, pay_group_no, entity_no,"
                + " user_no, type, reason, status, refund_minor, currency, created_at, updated_at) VALUES ('MAIN', ?, ?, ?, ?,"
                + " ?, ?, 'OTHER', 'APPLIED', 0, 'CNY', '2020-01-01 00:00:00', '2020-01-01 00:00:00')", no, order, "PG" + id,
                entity, "REFUND_ONLY".equals(type) ? "U-AM" : null, type);
    }
}

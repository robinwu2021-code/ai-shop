package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.trade.entity.OrdAfterSale;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.mapper.AfterSaleMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.service.AfterSaleService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * 零售门店单（柜台单）开不了售后单，只走统一退款（TDD-退款后归还补全 §1.3）。
 *
 * <p>统一退款退完时的整单归还只减「按行退已经还过的件数」，不减售后还过的，靠的就是这一条。
 * 以后让零售门店单能走售后，这里会先红：那时 {@code StoreOrderSettlementServiceImpl#restoreStock}
 * 要一并减掉售后还过的件数，否则同一件货会还两次。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:shop_counter_aftersale;MODE=MySQL;DATABASE_TO_LOWER=TRUE;"
        + "DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@DisplayName("柜台单不走售后，只走统一退款")
class CounterOrderAfterSaleFlowTest {

    @Autowired private AfterSaleService afterSales;
    @Autowired private AfterSaleMapper afterSaleRows;
    @Autowired private StoreOrderMapper orders;
    @Autowired private OrderItemMapper items;
    @Autowired private MchEntityMapper entities;
    @Autowired private JdbcTemplate jdbc;

    /** 旧迁移链留下的约束不许柜台单带会员号；正式交易库没有这一条（同 {@code StoreOrderMysqlTest} 建表时的处理），所以用自己的内存库 */
    @BeforeEach
    void allowMembersOnCounterOrders() {
        jdbc.execute("ALTER TABLE ord_store_order DROP CONSTRAINT IF EXISTS ck_counter_sub_party");
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("会员买的柜台单申请退货退款：拒，一张售后单都不建")
    void counterOrderCannotOpenAnAfterSale() {
        String order = paidOrder(StoreOrderValues.Admission.STORE_SALE);

        assertThatThrownBy(() -> apply(order)).isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.CONFLICT);

        assertThat(afterSaleCount(order)).isZero();
    }

    @Test
    @DisplayName("对照：同样的单，受理方式换成顾客自助下单就能申请")
    void selfServiceOrderCan() {
        String order = paidOrder(StoreOrderValues.Admission.LEGACY_FUNDED);

        apply(order);

        assertThat(afterSaleCount(order)).isEqualTo(1);
    }

    private void apply(String order) {
        afterSales.apply(order, new AfterSaleService.ApplyCommand(OrdAfterSale.RETURN_REFUND, "不想要了", List.of(), 5_000L));
    }

    private long afterSaleCount(String order) {
        return DataScopeContext.executeWithoutScope(() -> afterSaleRows.selectCount(Wrappers.<OrdAfterSale>lambdaQuery()
                .eq(OrdAfterSale::getStoreOrderNo, order)));
    }

    /** 会员买的、已完成的单；两种受理方式除了这一项和它决定的顾客类型，别的都一样 */
    private String paidOrder(String admission) {
        boolean counter = StoreOrderValues.Admission.STORE_SALE.equals(admission);
        String buyer = "UCAS" + System.nanoTime() % 100_000_000L;
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new LoginUser(Realm.CONSUMER, SubjectKind.USR, buyer, "会员", List.of(), List.of(), null, null), null,
                List.of()));
        var order = new OrdSubOrder();
        order.setStoreOrderNo("SOCAS" + System.nanoTime() % 100_000_000L);
        order.setUserNo(buyer);
        order.setEntityNo(entity());
        order.setStoreNo("S1");
        order.setCustomerKind(counter ? "WALK_IN" : "USER");
        order.setIdentityRevision(counter ? null : 1L);
        order.setAdmissionKind(admission);
        order.setCaller(StoreOrderValues.Caller.RETAIL);
        order.setStatus(OrdSubOrder.COMPLETED);
        order.setPayAmount(5_000L);
        order.setCompletedAt(System.currentTimeMillis());
        orders.insert(order);
        var item = new OrdItem();
        item.setStoreOrderNo(order.getStoreOrderNo());
        item.setGoodsNo("G-CAS");
        item.setSkuNo("S-CAS");
        item.setTitle("柜台卖的商品");
        item.setPrice(2_500L);
        item.setQty(2);
        item.setAmount(5_000L);
        item.setPaidShareMinor(5_000L);
        items.insert(item);
        return order.getStoreOrderNo();
    }

    private String entity() {
        var row = new MchEntity();
        row.setEntityNo("CAS" + System.nanoTime() % 100_000_000L);
        row.setName("柜台单售后测试主体");
        row.setLegalForm("ENTERPRISE");
        row.setStatus("ACTIVE");
        row.setFundsMode(MerchantQueryPort.FUNDS_DIRECT);
        entities.insert(row);
        return row.getEntityNo();
    }
}

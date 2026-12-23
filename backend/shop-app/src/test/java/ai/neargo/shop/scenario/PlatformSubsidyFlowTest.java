package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.Filter;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.MerchantScope;
import ai.neargo.shop.promotion.dto.PlatformSubsidyModels.SubsidyVO;
import ai.neargo.shop.promotion.service.PlatformSubsidyService;
import ai.neargo.shop.spi.settle.PlatformSubsidySettlementPort;
import ai.neargo.shop.spi.trade.PlatformSubsidyOrderPort;
import ai.neargo.shop.spi.trade.PlatformSubsidyOrderPort.OrderFact;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * 平台补贴明细（TDD-平台补贴随结算单补给商家）。订单现状与支付服务用替身，明细落真库；
 * 真订单接得上由 {@link PlatformActivityFlowTest} 盯。
 *
 * <p>基准单：平台活动出 1000、平台券 333，商品实付 9000。
 */
@SpringBootTest
@ActiveProfiles("test")
class PlatformSubsidyFlowTest {

    private static final long PAID_AT = 1_790_000_000_000L;
    private static final long GOODS_PAID = 9_000L;
    private static int seq;

    @Autowired private PlatformSubsidyService service;
    @MockitoBean private PlatformSubsidyOrderPort orders;
    @MockitoBean private PlatformSubsidySettlementPort settlement;
    private JdbcTemplate jdbc;
    private String no;
    private String entity;

    @Autowired
    void memberMarketingData(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource data) {
        jdbc = new JdbcTemplate(data);
    }

    @BeforeEach
    void usage() {
        jdbc.update("delete from pmt_platform_subsidy");
        no = "PSB-SO-" + (++seq);
        entity = "PSB-E-" + seq;
        usageRow("PLATFORM", 1_000L);
        usageRow("MERCHANT", 1_000L);
    }

    // ---------------------------------------------------------------- 付清

    @Test
    @DisplayName("★★★ 付清：活动一行、平台券一行，合计等于子单的平台出资；事件重复只记一次")
    void paidOnceEvenIfDeliveredTwice() {
        order(0L, false);
        service.reconcile(no, null);
        service.reconcile(no, null);

        List<SubsidyVO> rows = service.ofOrder(no);
        assertThat(rows).extracting(SubsidyVO::sourceType).containsExactly("ACTIVITY", "COUPON");
        assertThat(rows).extracting(SubsidyVO::subsidyAmount).containsExactly(1_000L, 333L);
        assertThat(rows).extracting(SubsidyVO::entryKind).containsOnly("ACCRUAL");
        assertThat(rows).extracting(SubsidyVO::status).containsOnly("PENDING");
        assertThat(rows.get(0).sourceNo()).isEqualTo("PT-" + no);
    }

    @Test
    @DisplayName("★★ 没付清、平台没出钱、查不到的单：什么都不记")
    void nothingToSubsidise() {
        service.reconcile(no, null);
        when(orders.find(no)).thenReturn(fact(1_333L, 0L, false, false, 0L));
        service.reconcile(no, null);
        when(orders.find(no)).thenReturn(fact(0L, 0L, false, false, PAID_AT));
        service.reconcile(no, null);
        assertThat(service.ofOrder(no)).isEmpty();
    }

    // ---------------------------------------------------------------- 退款

    @Test
    @DisplayName("★★★ 分三次退完：每次按累计比例取整，重复事件不多冲，退完正好归零")
    void partialRefundsAddUpToZero() {
        order(0L, false);
        service.reconcile(no, null);

        order(3_000L, false);
        service.reconcile(no, "RF1");
        service.reconcile(no, "RF1");
        assertThat(reversals()).as("1000 与 333 各冲三分之一").containsExactly(-333L, -111L);

        order(6_000L, false);
        service.reconcile(no, "RF2");
        assertThat(reversals()).as("累计 666 与 222，减去已冲的").containsExactly(-333L, -111L, -333L, -111L);

        order(9_000L, true);
        service.reconcile(no, "RF3");
        assertThat(net()).as("★ 分次取整不能给商家多留或少留一分").isZero();
        assertThat(service.ofOrder(no)).extracting(SubsidyVO::refundNo).contains("RF1", "RF2", "RF3");
    }

    @Test
    @DisplayName("★★★ 整单退完（或付清后取消）：全部冲回，只冲一次")
    void fullRefundReversesEverything() {
        order(0L, false);
        service.reconcile(no, null);
        order(0L, true);
        service.reconcile(no, "RF1");
        service.reconcile(no, "RF1");
        assertThat(reversals()).containsExactly(-1_000L, -333L);
    }

    @Test
    @DisplayName("★★★ 先收到退款、后收到付清：应补和冲回都在，结果一样")
    void refundBeforePaid() {
        order(9_000L, true);
        service.reconcile(no, "RF1");
        service.reconcile(no, null);
        assertThat(service.ofOrder(no)).hasSize(4);
        assertThat(net()).isZero();
    }

    @Test
    @DisplayName("★★★ 已送去结算的再退：已送那行不动，另记一行待送的负数")
    void refundAfterSettled() {
        order(0L, false);
        service.reconcile(no, null);
        assertThat(service.dispatch(10).sent()).isEqualTo(2);

        order(4_500L, false);
        service.reconcile(no, "RF1");
        List<SubsidyVO> rows = service.ofOrder(no);
        assertThat(rows.subList(0, 2)).allSatisfy(row -> {
            assertThat(row.status()).isEqualTo("SENT");
            assertThat(row.sentAt()).isNotNull();
        });
        assertThat(rows.subList(0, 2)).extracting(SubsidyVO::subsidyAmount).containsExactly(1_000L, 333L);
        assertThat(rows.subList(2, 4)).extracting(SubsidyVO::status).containsOnly("PENDING");
        assertThat(reversals()).containsExactly(-500L, -166L);
    }

    // ---------------------------------------------------------------- 现金单、送账、查询

    @Test
    @DisplayName("★★★ 线下收款的单：留账但标「不随结算单」，送账时跳过")
    void offlineOrderIsHeld() {
        when(orders.find(no)).thenReturn(fact(1_333L, 0L, false, true, PAID_AT));
        service.reconcile(no, null);
        assertThat(service.ofOrder(no)).hasSize(2).extracting(SubsidyVO::status).containsOnly("HELD");
        assertThat(service.dispatch(10).sent()).isZero();
    }

    @Test
    @DisplayName("★★★ 支付服务没收下：不标已送，同一单后面的先不送；恢复后补送")
    void failedDispatchStaysPending() {
        order(0L, false);
        service.reconcile(no, null);
        doThrow(new IllegalStateException("没接通")).when(settlement).submit(any());
        var first = service.dispatch(10);
        assertThat(first.sent()).isZero();
        assertThat(first.failed()).as("第一条没成，第二条不试").isEqualTo(1);
        assertThat(service.ofOrder(no)).extracting(SubsidyVO::status).containsOnly("PENDING");

        reset(settlement);
        assertThat(service.dispatch(10).sent()).isEqualTo(2);
        assertThat(service.dispatch(10).sent()).as("送过的不再送").isZero();
        assertThat(service.ofOrder(no)).extracting(SubsidyVO::status).containsOnly("SENT");
    }

    @Test
    @DisplayName("★★ 商家只看得到自己的、自己有权限的门店；运营按活动筛")
    void visibility() {
        order(0L, false);
        service.reconcile(no, null);
        assertThat(service.listForMerchant(new MerchantScope(entity, null), null, 1, 20).total()).isEqualTo(2);
        assertThat(service.listForMerchant(new MerchantScope(entity, List.of("S1")), no, 1, 20).total()).isEqualTo(2);
        assertThat(service.listForMerchant(new MerchantScope(entity, List.of("S2")), null, 1, 20).total()).isZero();
        assertThat(service.listForMerchant(new MerchantScope(entity, List.of()), null, 1, 20).total()).isZero();
        assertThat(service.listForMerchant(new MerchantScope("OTHER", null), null, 1, 20).total()).isZero();
        assertThat(service.list(new Filter(null, null, "PT-" + no, "PENDING"), 1, 20).records())
                .singleElement().satisfies(row -> assertThat(row.subsidyAmount()).isEqualTo(1_000L));
    }

    @Test
    @DisplayName("★★ 送给支付服务的内容：明细号、合并支付单号、金额、币种都对")
    void submittedContent() {
        order(0L, false);
        service.reconcile(no, null);
        String entryNo = service.ofOrder(no).get(0).entryNo();
        service.dispatch(10);
        verify(settlement).submit(argThat(entry -> entryNo.equals(entry.entryNo())
                && ("PG-" + no).equals(entry.payGroupNo()) && entry.amount() == 1_000L
                && "TWD".equals(entry.currency()) && entity.equals(entry.entityNo())));
    }

    // ---------------------------------------------------------------- 夹具

    private void order(long refundedGoods, boolean closed) {
        when(orders.find(no)).thenReturn(fact(1_333L, refundedGoods, closed, false, PAID_AT));
    }

    private OrderFact fact(long platform, long refundedGoods, boolean closed, boolean offline, long paidAt) {
        return new OrderFact("MAIN", no, "PG-" + no, entity, "S1", "TWD", platform, GOODS_PAID, refundedGoods,
                paidAt > 0, closed, offline, paidAt);
    }

    private List<Long> reversals() {
        return service.ofOrder(no).stream().filter(row -> "REVERSAL".equals(row.entryKind()))
                .map(SubsidyVO::subsidyAmount).toList();
    }

    private long net() {
        return service.ofOrder(no).stream().mapToLong(SubsidyVO::subsidyAmount).sum();
    }

    /** 状态故意写成已回补：整单退会先改它，补贴照样要认得出是哪个活动 */
    private void usageRow(String funder, long amount) {
        jdbc.update("insert into ent_usage (tenant_no, usage_no, usage_type, promo_type, activity_no, user_no, entity_no,"
                        + " store_no, title, amount_minor, currency, funder, source_order_no, status, occurred_at, created_at, updated_at, version)"
                        + " values ('MAIN', ?, 'USE', 'ACTIVITY', ?, 'U1', ?, 'S1', '平台满减', ?, 'TWD', ?, ?, 'REVERTED',"
                        + " now(), now(), now(), 0)",
                no + "-" + funder, "PT-" + no, entity, amount, funder, "PG-" + no);
    }
}

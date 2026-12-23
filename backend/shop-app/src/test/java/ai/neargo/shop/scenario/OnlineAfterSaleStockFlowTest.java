package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;

import ai.neargo.shop.spi.settle.RefundDispatchResult;
import ai.neargo.shop.spi.settle.RefundDispatchResult.DispatchStatus;
import ai.neargo.shop.spi.settle.RefundRequest;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.support.OrderJourneyFixture;
import ai.neargo.shop.support.OrderJourneyFixture.Purchase;
import ai.neargo.shop.trade.order.refund.service.BasicRefundExecutionService;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionStore;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.web.context.WebApplicationContext;

/**
 * 普通线上单售后后的库存归还（TDD-退款后归还补全 §2.8）：从下单到退款到账走真实接口，看库存落在哪。
 *
 * <p>独占一个内存库，并删掉旧登记表 {@code prd_stock_restore}：门店交易库里没有它，归还不能依赖它。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:online-after-sale-stock;MODE=MySQL;"
        + "DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@ActiveProfiles("test")
@DisplayName("线上单售后：库存从哪扣的还到哪")
class OnlineAfterSaleStockFlowTest {

    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BasicRefundExecutionService refunds;
    @MockitoSpyBean private RefundExecutionStore store;
    @MockitoSpyBean private SettlePort settle;

    private String sku;

    @BeforeEach
    void targetSchema() {
        jdbc.execute("DROP TABLE IF EXISTS prd_stock_restore");
        // 收款方在测试里没有接：原支付、分账撤回、退款到账直接给成功，这里只看之后的库存
        doAnswer(call -> receipt(call.getArgument(0))).when(settle).refundOrigin(anyString(), any(), any());
        doReturn(true).when(settle).prepareRefundReversal(any(), anyBoolean());
        doAnswer(call -> refunded(call.getArgument(0))).when(settle).requestRefund(any());
        doAnswer(call -> refunded(call.getArgument(0))).when(settle).queryRefundExecution(any(RefundRequest.class));
    }

    @Test
    @DisplayName("未发货退款：还到门店那一行；再跑一遍恢复任务也只还一次")
    void unshippedRefundGivesBackOnce() throws Exception {
        try (var journey = journey(1)) {
            var order = journey.purchase(2, this::remember);
            assertThat(storeStock()).isEqualTo(8);

            String afterSale = journey.applyRefund(order);
            assertRefunded(afterSale, "DONE");
            assertThat(storeStock()).isEqualTo(10);

            refunds.recover("RF-" + afterSale);
            assertThat(storeStock()).as("重复恢复不多还").isEqualTo(10);
        }
    }

    @Test
    @DisplayName("占预售额度的单退货：退回额度，不凭空多出现货")
    void presaleReturnGivesBackTheQuota() throws Exception {
        try (var journey = journey(2)) {
            var order = journey.purchase(2, no -> {
                remember(no);
                jdbc.update("UPDATE prd_store_sku SET sellable_qty=0 WHERE sku_no=?", no);
                jdbc.update("UPDATE prd_sku SET presale_quota=5,sold_count=0 WHERE sku_no=?", no);
            });
            assertThat(soldCount()).as("现货不够，占的是预售额度").isEqualTo(2);

            assertRefunded(receiveAndReturn(journey, order), "DONE");
            assertThat(soldCount()).isZero();
            assertThat(storeStock()).as("现货不变").isZero();
        }
    }

    @Test
    @DisplayName("卖出后才启用分店库存：退货还回当初扣的主体池，门店那一行不动")
    void returnGoesBackToThePoolItCameFrom() throws Exception {
        try (var journey = journey(3)) {
            var order = journey.purchase(2, no -> {
                remember(no);
                jdbc.update("UPDATE prd_store_sku SET store_no='' WHERE sku_no=?", no);
            });
            assertThat(poolStock()).isEqualTo(8);
            jdbc.update("INSERT INTO prd_store_sku(tenant_no,store_no,entity_no,sku_no,market,sellable_qty,locked_qty)"
                    + " SELECT tenant_no,(SELECT store_no FROM ord_store_order WHERE store_order_no=?),entity_no,sku_no,"
                    + "market,5,0 FROM prd_store_sku WHERE sku_no=?", order.subNo(), sku);

            assertRefunded(receiveAndReturn(journey, order), "DONE");
            assertThat(poolStock()).isEqualTo(10);
            assertThat(storeStock()).as("门店没卖过这几件").isEqualTo(5);
        }
    }

    @Test
    @DisplayName("库存行没了：退款照样到账，退款单上留「待恢复」；补回那一行后恢复任务只还一次")
    void missingRowKeepsTheRefundAndStaysVisibleUntilRepaired() throws Exception {
        try (var journey = journey(4)) {
            var order = journey.purchase(2, this::remember);
            jdbc.update("UPDATE prd_store_sku SET deleted=1 WHERE sku_no=?", sku);

            String afterSale = receiveAndReturn(journey, order);
            assertRefunded(afterSale, "PENDING");
            assertThat(storeStock()).isEqualTo(8);
            refunds.recover("RF-" + afterSale);
            assertRefunded(afterSale, "PENDING");

            jdbc.update("UPDATE prd_store_sku SET deleted=0 WHERE sku_no=?", sku);
            // 归还做完、标记没记上（别的线程先收尾了）：这次归还一起撤回
            RefundExecutionStore marker = AopTestUtils.getUltimateTargetObject(store);
            doReturn(false).when(marker).settleResources(anyString(), anyString(), any());
            refunds.recover("RF-" + afterSale);
            assertThat(storeStock()).isEqualTo(8);
            doCallRealMethod().when(marker).settleResources(anyString(), anyString(), any());

            var together = List.of(CompletableFuture.runAsync(() -> refunds.recover("RF-" + afterSale)),
                    CompletableFuture.runAsync(() -> refunds.recover("RF-" + afterSale)));
            together.forEach(CompletableFuture::join);
            assertRefunded(afterSale, "DONE");
            assertThat(storeStock()).as("两个恢复同时跑也只还一次").isEqualTo(10);
        }
    }

    private SettlePort.PaymentReceipt receipt(String payGroup) {
        return jdbc.queryForObject("SELECT * FROM ord_pay_group WHERE pay_group_no=?", (row, i) ->
                new SettlePort.PaymentReceipt("P-" + payGroup, payGroup, row.getString("user_no"),
                        row.getString("pay_channel"), row.getString("pay_trade_no"), row.getLong("pay_amount"),
                        row.getString("currency"), "SUCCESS", null), payGroup);
    }

    private static RefundDispatchResult refunded(RefundRequest request) {
        return new RefundDispatchResult(request.executionNo(), "PR-" + request.executionNo(), DispatchStatus.SUCCEEDED,
                null, false, System.currentTimeMillis());
    }

    private OrderJourneyFixture journey(int no) throws Exception {
        return new OrderJourneyFixture(context, "1320808200" + no, "1320808210" + no);
    }

    private String receiveAndReturn(OrderJourneyFixture journey, Purchase order) throws Exception {
        journey.ship(order);
        journey.receive(order);
        return journey.returnGoods(order);
    }

    private void assertRefunded(String afterSale, String resourceStatus) {
        assertThat(jdbc.queryForObject("SELECT status FROM ord_after_sale WHERE after_sale_no=?", String.class, afterSale))
                .isEqualTo("REFUNDED");
        assertThat(refunds.find(afterSale).getResourceStatus()).isEqualTo(resourceStatus);
    }

    private void remember(String skuNo) {
        sku = skuNo;
    }

    private int storeStock() {
        return jdbc.queryForObject("SELECT sellable_qty FROM prd_store_sku WHERE store_no<>'' AND sku_no=?", Integer.class, sku);
    }

    private int poolStock() {
        return jdbc.queryForObject("SELECT sellable_qty FROM prd_store_sku WHERE store_no='' AND sku_no=?", Integer.class, sku);
    }

    private int soldCount() {
        return jdbc.queryForObject("SELECT sold_count FROM prd_sku WHERE sku_no=?", Integer.class, sku);
    }
}

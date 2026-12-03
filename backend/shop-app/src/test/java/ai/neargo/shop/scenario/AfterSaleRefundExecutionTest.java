package ai.neargo.shop.scenario;

import ai.neargo.shop.trade.service.AfterSaleService;
import ai.neargo.shop.trade.order.refund.service.RefundExecutionService;
import ai.neargo.shop.pay.channel.TestPayGateway;
import static org.mockito.Mockito.doReturn;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import ai.neargo.shop.spi.points.*;
import ai.neargo.shop.spi.settle.SettlePort.PaymentStore;
import ai.neargo.shop.spi.user.MerchantQueryPort.PaymentRoute;
import ai.neargo.shop.trade.order.points.*;
import java.time.Instant;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyList;

/** Exercises the real merchant entry and durable recovery, with the seeded merchant/store subjects and a test bank. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:refund-entry;"
        + "MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "shop.refund.closure.enabled=true"})
@ActiveProfiles("test")
class AfterSaleRefundExecutionTest {
    @Autowired private AfterSaleService afterSales;
    @Autowired private RefundExecutionService executions;
    @Autowired private OrderPointsRecoveryService pointsRecovery;
    @Autowired private OrderPointsRefundCoordinator pointsRefundSource;
    @Autowired private ai.neargo.shop.trade.order.refund.service.PointsRefundResourceService resourceRecovery;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ai.neargo.shop.trade.order.refund.service.RefundCouponScopeService couponScopes;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactions;
    @MockitoSpyBean private ai.neargo.shop.trade.order.refund.service.RefundObligationService obligations;
    @MockitoSpyBean private ai.neargo.shop.spi.product.StockPort stock;
    @MockitoSpyBean private TestPayGateway channel;
    @MockitoBean private PointsPaymentSnapshotPort pointsPayments;
    @MockitoBean private PointsRefundPort pointsRefunds;
    @MockitoBean private OrderPointsBindingService pointsBindings;
    @MockitoBean private OrderPointsOutboxConsumer pointsDelivery;
    @MockitoBean private OrderPointsClosureFlowService pointsClosure;

    private String earningRuleSnapshot() {
        return new ObjectMapper().writeValueAsString(
                new PointsOrderPlacementCoordinator.EarningSnapshot(2, 1, List.of()));
    }

    private void freezeEmptyScope(String order) {
        new org.springframework.transaction.support.TransactionTemplate(transactions)
                .executeWithoutResult(tx -> couponScopes.freeze(order,null,ai.neargo.shop.spi.marketing.CouponPort.Allocation.none()));
    }

    @Test void detached_child_of_points_root_keeps_original_refund_route() {
        var f=fixture();
        jdbc.update("UPDATE ord_order SET points_integrated=1,currency='CNY' WHERE order_no=?",f.sub());
        jdbc.update("UPDATE ord_after_sale SET status='REFUNDING' WHERE after_sale_no=?",f.as());
        afterSales.resumeRefund(f.as(),"SYSTEM");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_points_refund_binding WHERE after_sale_no=?",
                Long.class,f.as())).isZero();
        assertThat(status(f.as())).isEqualTo("REFUNDING");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"NORMAL","AFTER_COMMIT","STOCK_ERROR","LIFECYCLE2_RETURN","LIFECYCLE2_UNSHIPPED"})
    void integrated_refund_waits_for_verified_net_cash_and_points_confirmation(String scenario) {
        boolean interrupted="AFTER_COMMIT".equals(scenario);
        boolean stockFailure="STOCK_ERROR".equals(scenario);
        boolean lifecycleReturn="LIFECYCLE2_RETURN".equals(scenario);
        boolean lifecycleUnshipped="LIFECYCLE2_UNSHIPPED".equals(scenario);
        var f=fixture();
        if(lifecycleReturn || lifecycleUnshipped) {
            jdbc.update("UPDATE ord_sub_order SET inventory_lifecycle_version=2 WHERE sub_order_no=?",f.sub());
        }
        if(lifecycleUnshipped) {
            jdbc.update("UPDATE ord_sub_order SET status='WAIT_FULFILL' WHERE sub_order_no=?",f.sub());
            jdbc.update("UPDATE ord_item SET qty=1,price=100 WHERE sub_order_no=?",f.sub());
            // This points/refund fixture models the stock owner's exact terminal response.
            org.mockito.Mockito.doNothing().when(stock).releaseAllocated(f.sub(), f.sub());
        }
        freezeEmptyScope(f.sub());
        markPoints(f);
        var route=new PaymentRoute("M0001","ST-M0001","PM-TEST","TEST","SM","PM:1","DIRECT");
        var proof=new PointsPaymentSnapshotPort.VerifiedPayment(f.sub(),"USER","CNY",110,"TEST",
                "OUT:"+f.sub(),"TRADE",Instant.ofEpochMilli(1000),List.of(new PaymentStore(f.sub(),route)));
        doReturn(java.util.Optional.of(proof)).when(pointsPayments).verified(f.sub());
        var payment=new PointsRefundPort.PaymentSnapshot("DIRECT","TEST","M0001","ST-M0001",
                "PM:1","SM","TRADE","OUT:"+f.sub(),110);
        var snapshot=new OrderPointsBindingService.Snapshot(100,0,0,1,1,earningRuleSnapshot(),"{}",payment,
                List.of(new PointsRedeemPort.Item(String.valueOf(f.item()),100)));
        var admission=new OrderPointsBindingService.Admission("REQ",f.sub(),f.sub(),"USER","M0001",
                "ST-M0001","TYPE","CNY","ONLINE",0,true,true,snapshot);
        doReturn(new OrderPointsBindingService.Binding("B",admission,
                OrderPointsBindingService.Phase.BOUND,0,"H")).when(pointsBindings).find(f.sub());
        var prep=new PointsRefundPort.RefundPreparation("PREP:"+f.as(),"TYPE",1,"HASH",0,0,0,0,
                10,50,0,null,"PREPARED");
        doReturn(prep).when(pointsRefunds).prepare(any());
        doReturn(new PointsRefundPort.CashDecision(prep.preparationNo(),prep.inputHash(),1,f.as(),
                f.sub(),"USER","CNY","TEST",50,10,null,payment))
                .when(pointsRefunds).authorizeCash(prep.preparationNo(),prep.inputHash(),1);
        doReturn(new PointsRefundPort.RefundOutcome(prep.preparationNo(),"CONFIRMED",0,0,0,0,0,
                null,false)).when(pointsRefunds).confirm(any());
        afterSales.approve("M0001",f.as(),"approved",null,"CASH");
        // Approval's real after-commit recovery already prepares and dispatches the original cash attempt.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stl_payment WHERE after_sale_no=?",
                Long.class, f.as())).isEqualTo(1L);
        doReturn(new PointsRefundPort.RefundRecoveryStatus(prep.preparationNo(), f.as(), f.sub(),
                "CONFIRMED", 50, jdbc.queryForObject(
                        "SELECT payment_no FROM stl_payment WHERE after_sale_no=?", String.class, f.as()), false, false))
                .when(pointsRefunds).recoveryStatus(prep.preparationNo(), prep.inputHash());
        assertThat(refunded(f.sub())).isZero();
        assertThat(jdbc.queryForObject("SELECT amount_minor FROM stl_payment WHERE after_sale_no=?",
                Long.class,f.as())).isEqualTo(50);
        if(lifecycleReturn) {
            jdbc.update("UPDATE ord_after_sale SET type='RETURN_REFUND',return_received_at=1,restock_approved=1 WHERE after_sale_no=?",f.as());
        }
        if(stockFailure) {
            jdbc.update("UPDATE ord_after_sale SET type='RETURN_REFUND',return_received_at=1,restock_approved=1 WHERE after_sale_no=?",f.as());
            org.mockito.Mockito.doThrow(new IllegalStateException("STOCK_RESTORE_FAILED")).when(stock).restore(eq(f.as()),anyList());
            org.mockito.Mockito.doThrow(new IllegalStateException("STOCK_RESTORE_FAILED")).when(stock).restoreOriginal(eq("PRF-"+f.as()),eq(f.sub()),anyList());
        }
        if(interrupted) {
            org.mockito.Mockito.doThrow(new IllegalStateException("AFTER_FINANCIAL_COMMIT"))
                    .doCallRealMethod().when(obligations).recover("PRF-"+f.as());
            assertThatThrownBy(() -> afterSales.resumeRefund(f.as(),"SYSTEM"))
                    .hasMessageContaining("AFTER_FINANCIAL_COMMIT");
            assertThat(status(f.as())).isEqualTo("REFUNDING");
            assertThat(jdbc.queryForObject("SELECT state FROM ord_points_refund_execution WHERE after_sale_no=?",String.class,f.as()))
                    .isEqualTo("COMMITTED");
        }
        afterSales.resumeRefund(f.as(),"SYSTEM");
        assertThat(jdbc.queryForObject("SELECT closure_version FROM ord_points_refund_execution WHERE after_sale_no=?",Integer.class,f.as()))
                .isEqualTo(2);
        assertThat(status(f.as())).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT status FROM stl_points_refund_hold WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("CONFIRMED");
        assertThat(refunded(f.sub())).isEqualTo(60);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_refund_obligation WHERE execution_no=? AND kind='STOCK'",Long.class,"PRF-"+f.as())).isEqualTo(1);
        if(stockFailure) {
            assertThat(jdbc.queryForObject("SELECT state FROM ord_refund_obligation WHERE execution_no=? AND kind='STOCK'",String.class,"PRF-"+f.as())).isEqualTo("UNKNOWN");
            assertThat(resourceRecovery.recover(f.as())).isFalse();
            org.mockito.Mockito.doReturn(ai.neargo.shop.spi.product.StockPort.RestoreResult.COMPLETED)
                    .when(stock).restoreOriginal(eq("PRF-"+f.as()),eq(f.sub()),anyList());
            assertThat(resourceRecovery.recover(f.as())).isTrue();
            assertThat(resourceRecovery.recover(f.as())).isTrue();
            assertThat(jdbc.queryForObject("SELECT state FROM ord_refund_obligation WHERE execution_no=? AND kind='STOCK'",String.class,"PRF-"+f.as())).isEqualTo("SUCCEEDED");
            verify(stock,times(3)).restoreOriginal(eq("PRF-"+f.as()),eq(f.sub()),anyList());
            verify(stock,never()).restore(eq(f.as()),anyList());
        }
        if(lifecycleReturn) {
            assertThat(jdbc.queryForObject("SELECT state FROM ord_refund_obligation WHERE execution_no=? AND kind='STOCK'",String.class,"PRF-"+f.as())).isEqualTo("SKIPPED");
            verify(stock,never()).restoreOriginal(eq("PRF-"+f.as()),anyString(),anyList());
            verify(stock,never()).restore(eq(f.as()),anyList());
            verify(stock,never()).releaseAllocated(anyString(),anyString());
        }
        if(lifecycleUnshipped) {
            verify(stock).releaseAllocated(f.sub(),f.sub());
            assertThat(jdbc.queryForObject("SELECT state FROM ord_refund_obligation WHERE execution_no=? AND kind='STOCK'",String.class,"PRF-"+f.as())).isEqualTo("SUCCEEDED");
            verify(stock,never()).restoreOriginal(eq("PRF-"+f.as()),anyString(),anyList());
        }
        verify(pointsRefunds,times(1)).confirm(any());
        verify(pointsClosure).finalizeSubOrder(f.sub());
    }

    @Test void integrated_zero_cash_refund_uses_source_completion_fact_without_payment() {
        var f=fixture();
        freezeEmptyScope(f.sub());
        markPoints(f);
        var route=new PaymentRoute("M0001","ST-M0001","PM-TEST","TEST","SM","PM:1","DIRECT");
        var proof=new PointsPaymentSnapshotPort.VerifiedPayment(f.sub(),"USER","CNY",110,"TEST",
                "OUT:"+f.sub(),"TRADE",Instant.ofEpochMilli(1000),List.of(new PaymentStore(f.sub(),route)));
        doReturn(java.util.Optional.of(proof)).when(pointsPayments).verified(f.sub());
        var payment=new PointsRefundPort.PaymentSnapshot("DIRECT","TEST","M0001","ST-M0001",
                "PM:1","SM","TRADE","OUT:"+f.sub(),110);
        var snapshot=new OrderPointsBindingService.Snapshot(100,0,0,1,1,earningRuleSnapshot(),"{}",payment,
                List.of(new PointsRedeemPort.Item(String.valueOf(f.item()),100)));
        var admission=new OrderPointsBindingService.Admission("REQ",f.sub(),f.sub(),"USER","M0001",
                "ST-M0001","TYPE","CNY","ONLINE",0,true,true,snapshot);
        doReturn(new OrderPointsBindingService.Binding("B",admission,
                OrderPointsBindingService.Phase.BOUND,0,"H")).when(pointsBindings).find(f.sub());
        var prep=new PointsRefundPort.RefundPreparation("ZERO:"+f.as(),"TYPE",1,"HASH",0,0,0,0,
                60,0,0,"COLLECT:"+f.as(),"COLLECTED");
        doReturn(prep).when(pointsRefunds).prepare(any());
        doReturn(new PointsRefundPort.RefundOutcome(prep.preparationNo(),"CONFIRMED",0,0,60,0,0,
                null,false)).when(pointsRefunds).confirm(any());
        doReturn(new PointsRefundPort.RefundRecoveryStatus(prep.preparationNo(), f.as(), f.sub(),
                "CONFIRMED", 0, null, false))
                .when(pointsRefunds).recoveryStatus(prep.preparationNo(), prep.inputHash());
        afterSales.approve("M0001",f.as(),"approved",null,"CASH");
        assertThat(jdbc.queryForObject("SELECT tenant_no FROM ord_points_refund_execution WHERE after_sale_no=?", String.class, f.as()))
                .isEqualTo("MAIN");
        jdbc.update("UPDATE ord_points_refund_execution SET tenant_no=NULL WHERE after_sale_no=?", f.as());
        afterSales.resumeRefund(f.as(),"SYSTEM");
        assertThat(jdbc.queryForObject("SELECT closure_version FROM ord_points_refund_execution WHERE after_sale_no=?",Integer.class,f.as())).isEqualTo(2);
        assertThat(status(f.as())).isEqualTo("REFUNDED");
        assertThat(jdbc.queryForObject("SELECT status FROM stl_points_refund_hold WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("CONFIRMED");
        assertThat(refunded(f.sub())).isEqualTo(60);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stl_payment WHERE after_sale_no=?",
                Long.class,f.as())).isZero();
        verify(pointsDelivery).deliver("ORDER:ZERO_CASH:"+f.as(),f.sub());
        verify(channel,never()).refund(any(),anyLong(),anyString(),anyString());
        jdbc.update("UPDATE ord_points_refund_execution SET tenant_no='OTHER' WHERE after_sale_no=?", f.as());
        assertThatThrownBy(() -> resourceRecovery.recover(f.as()))
                .isInstanceOfSatisfying(ai.neargo.shop.common.BizException.class, error ->
                        assertThat(error.errorCode()).isEqualTo(ai.neargo.shop.common.ErrorCode.CHECKOUT_PAYMENT_CONFLICT));
    }

    @Test void failed_source_delivery_retries_original_cash_refund_without_repaying() {
        var f = fixture();
        markPoints(f);
        var route = new PaymentRoute("M0001", "ST-M0001", "PM-TEST", "TEST", "SM", "PM:1", "DIRECT");
        var proof = new PointsPaymentSnapshotPort.VerifiedPayment(f.sub(), "USER", "CNY", 110, "TEST",
                "OUT:" + f.sub(), "TRADE", Instant.ofEpochMilli(1000), List.of(new PaymentStore(f.sub(), route)));
        doReturn(java.util.Optional.of(proof)).when(pointsPayments).verified(f.sub());
        var payment = new PointsRefundPort.PaymentSnapshot("DIRECT", "TEST", "M0001", "ST-M0001",
                "PM:1", "SM", "TRADE", "OUT:" + f.sub(), 110);
        var snapshot = new OrderPointsBindingService.Snapshot(100, 0, 0, 1, 1, earningRuleSnapshot(), "{}", payment,
                List.of(new PointsRedeemPort.Item(String.valueOf(f.item()), 100)));
        var admission = new OrderPointsBindingService.Admission("REQ", f.sub(), f.sub(), "USER", "M0001",
                "ST-M0001", "TYPE", "CNY", "ONLINE", 0, true, true, snapshot);
        doReturn(new OrderPointsBindingService.Binding("B", admission,
                OrderPointsBindingService.Phase.BOUND, 0, "H")).when(pointsBindings).find(f.sub());
        var prep = new PointsRefundPort.RefundPreparation("PREP:" + f.as(), "TYPE", 1, "HASH",
                0, 0, 0, 0, 10, 50, 0, null, "PREPARED");
        doReturn(prep).when(pointsRefunds).prepare(any());
        doReturn(new PointsRefundPort.CashDecision(prep.preparationNo(), prep.inputHash(), 1,
                f.as(), f.sub(), "USER", "CNY", "TEST", 50, 10, null, payment))
                .when(pointsRefunds).authorizeCash(prep.preparationNo(), prep.inputHash(), 1);
        doReturn(new PointsRefundPort.RefundOutcome(prep.preparationNo(), "CONFIRMED", 0, 0, 0, 0, 0,
                null, false)).when(pointsRefunds).confirm(any());
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call -> {
            if (attempts.getAndIncrement() == 0) throw new IllegalStateException("POINTS_EVENT_DELIVERY_FAILED");
            return null;
        }).when(pointsDelivery).deliver("ORDER:REFUND_CONFIRM:" + f.as(), f.sub());
        afterSales.approve("M0001", f.as(), "approved", null, "CASH");
        // Approval's real after-commit recovery already prepares and dispatches the original cash attempt.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stl_payment WHERE after_sale_no=?",
                Long.class, f.as())).isEqualTo(1L);
        doReturn(new PointsRefundPort.RefundRecoveryStatus(prep.preparationNo(), f.as(), f.sub(),
                "CONFIRMED", 50, jdbc.queryForObject(
                        "SELECT payment_no FROM stl_payment WHERE after_sale_no=?", String.class, f.as()), false, false))
                .when(pointsRefunds).recoveryStatus(prep.preparationNo(), prep.inputHash());
        assertThatThrownBy(() -> afterSales.resumeRefund(f.as(), "SYSTEM"))
                .hasMessage("POINTS_EVENT_DELIVERY_FAILED");
        assertThat(status(f.as())).isEqualTo("REFUNDING");
        assertThat(refunded(f.sub())).isZero();
        afterSales.resumeRefund(f.as(), "SYSTEM");
        assertThat(status(f.as())).isEqualTo("REFUNDED");
        assertThat(refunded(f.sub())).isEqualTo(60);
        assertThat(attempts.get()).isEqualTo(2);
        verify(channel, times(1)).refund(any(), anyLong(), anyString(), anyString());
    }

    @Test void definitive_cash_failure_after_collection_requests_original_compensation() {
        var f=compensatedFixture();
        assertThat(status(f.as())).isEqualTo("REFUNDING");
        assertThat(refunded(f.sub())).isZero();
        assertThat(jdbc.queryForObject("SELECT phase FROM ord_points_refund_binding WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("COMPENSATED_PENDING_OPERATOR");
        assertThat(jdbc.queryForObject("SELECT status FROM stl_points_refund_hold WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("CANCELLED");
        assertThat(afterSales.stuckRefundNos(System.currentTimeMillis() + 1000, 20))
                .doesNotContain(f.as());
        assertThat(pointsRefundSource.pending(20)).doesNotContain(f.as());
        assertThat(pointsRefundSource.manualForStore("ST-M0001", "", 20).rows())
                .extracting(ai.neargo.shop.trade.order.points.OrderPointsRefundCoordinator.ManualRefund::afterSaleNo)
                .contains(f.as());
        assertThat(pointsRecovery.inspect(f.sub()).differences())
                .contains("REFUND_OPERATOR_ACTION_REQUIRED");
        afterSales.resumeRefund(f.as(), "SYSTEM");
        verify(pointsRefunds,times(1)).requestCompensation(any(),eq(1L));
        verify(channel,times(1)).refund(any(),anyLong(),anyString(),anyString());
        assertThatThrownBy(() -> afterSales.closeCompensatedRefund(f.as(), "OPS-1", " "))
                .hasMessageContaining("BAD_REQUEST");
        afterSales.closeCompensatedRefund(f.as(), "OPS-1", "补收已回退，现金退款失败，关闭原售后");
        afterSales.closeCompensatedRefund(f.as(), "OPS-1", "补收已回退，现金退款失败，关闭原售后");
        assertThat(status(f.as())).isEqualTo("CLOSED");
        assertThat(jdbc.queryForObject("SELECT state FROM ord_points_refund_execution WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("ABORTED");
        assertThat(jdbc.queryForObject("SELECT phase FROM ord_points_refund_binding WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("ABORTED");
        assertThat(pointsRefundSource.manualForStore("ST-M0001", "", 20).rows())
                .extracting(ai.neargo.shop.trade.order.points.OrderPointsRefundCoordinator.ManualRefund::afterSaleNo)
                .doesNotContain(f.as());
        assertThat(refunded(f.sub())).isZero();
        assertThatThrownBy(() -> afterSales.retryCompensatedRefund(f.as(), "OPS-1", "重新发起原退款"))
                .hasMessageContaining("ORDER_STATE_ILLEGAL");
    }

    @Test void operator_retry_closes_original_and_creates_one_new_attempt_atomically() {
        var f=compensatedFixture();
        var retry = afterSales.retryCompensatedRefund(f.as(), "OPS-1", "重新发起原退款");
        assertThat(status(f.as())).isEqualTo("CLOSED");
        assertThat(retry.afterSaleNo()).isNotEqualTo(f.as());
        assertThat(retry.status()).isEqualTo("REFUNDING");
        assertThat(executions.inspect(retry.afterSaleNo()).plan())
                .isEqualTo(executions.inspect(f.as()).plan());
        assertThat(afterSales.retryCompensatedRefund(f.as(), "OPS-1", "重新发起原退款")
                .afterSaleNo()).isEqualTo(retry.afterSaleNo());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_points_refund_retry WHERE old_after_sale_no=?",
                Long.class, f.as())).isEqualTo(1);
    }

    @Test void cash_failure_without_collection_reaches_operator_queue_after_pay_abort() {
        var f = cashFailureFixture(false);
        assertThat(status(f.as())).isEqualTo("REFUNDING");
        assertThat(jdbc.queryForObject("SELECT phase FROM ord_points_refund_binding WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("CASH_FAILED_PENDING_OPERATOR");
        assertThat(pointsRefundSource.manualForStore("ST-M0001", "", 20).rows())
                .extracting(ai.neargo.shop.trade.order.points.OrderPointsRefundCoordinator.ManualRefund::afterSaleNo)
                .contains(f.as());
        assertThat(pointsRecovery.inspect(f.sub()).differences())
                .contains("REFUND_OPERATOR_ACTION_REQUIRED");
        assertThat(afterSales.stuckRefundNos(System.currentTimeMillis() + 1000, 20))
                .doesNotContain(f.as());
        assertThat(pointsRefundSource.pending(20)).doesNotContain(f.as());
        afterSales.closeCompensatedRefund(f.as(), "OPS-1", "现金退款失败且没有补收，关闭原售后");
        assertThat(status(f.as())).isEqualTo("CLOSED");
        assertThat(refunded(f.sub())).isZero();
    }

    @Test void cash_failure_without_collection_can_retry_with_a_new_frozen_attempt() {
        var f = cashFailureFixture(false);
        var retried = afterSales.retryCompensatedRefund(f.as(), "OPS-1", "重新发起未补收退款");
        assertThat(status(f.as())).isEqualTo("CLOSED");
        assertThat(retried.status()).isEqualTo("REFUNDING");
        assertThat(retried.afterSaleNo()).isNotEqualTo(f.as());
        assertThat(executions.inspect(retried.afterSaleNo()).plan())
                .isEqualTo(executions.inspect(f.as()).plan());
    }

    @Test void unknown_cash_refund_keeps_original_ticket_and_waits_for_verified_result() {
        var f = cashFailureFixture(true, true);
        String paymentNo = jdbc.queryForObject(
                "SELECT payment_no FROM stl_payment WHERE after_sale_no=?", String.class, f.as());
        assertThat(jdbc.queryForObject("SELECT status FROM stl_payment WHERE payment_no=?",
                String.class, paymentNo)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT phase FROM ord_points_refund_binding WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("CASH_AUTHORIZED");
        assertThat(jdbc.queryForObject("SELECT status FROM stl_points_refund_hold WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo("PENDING");
        afterSales.resumeRefund(f.as(), "SYSTEM");
        assertThat(status(f.as())).isEqualTo("REFUNDING");
        assertThat(jdbc.queryForObject("SELECT payment_no FROM stl_payment WHERE after_sale_no=?",
                String.class, f.as())).isEqualTo(paymentNo);
        verify(channel,times(1)).refund(any(),anyLong(),anyString(),anyString());
        verify(pointsRefunds,never()).abort(any());
        verify(pointsRefunds,never()).requestCompensation(any(),anyLong());
        verify(pointsRefunds,never()).confirm(any());
        assertThat(pointsRefundSource.manualForStore("ST-M0001", "", 20).rows())
                .extracting(ai.neargo.shop.trade.order.points.OrderPointsRefundCoordinator.ManualRefund::afterSaleNo)
                .doesNotContain(f.as());
    }

    @Test void lateCashSuccessNeverStartsCompensationOrAbort() {
        for(boolean collected : new boolean[]{true,false}) {
            var f=cashFailureFixture(collected,true);
            jdbc.update("update stl_payment set status='FAILED',refund_query_state='LATE_SUCCESS',err_code='REFUND_LATE_SUCCESS_FROZEN' where after_sale_no=?",f.as());
            jdbc.update("update stl_payment set refund_capacity_state='FROZEN' where payment_no=?","ORIG:"+f.sub());
            org.mockito.Mockito.clearInvocations(pointsRefunds,channel);
            afterSales.resumeRefund(f.as(),"SYSTEM");
            verify(pointsRefunds,never()).requestCompensation(any(),anyLong());
            verify(pointsRefunds,never()).abort(any());
            verify(channel,never()).refund(any(),anyLong(),anyString(),anyString());
            assertThat(status(f.as())).isEqualTo("REFUNDING");
        }
    }

    private Fixture compensatedFixture() {
        return cashFailureFixture(true);
    }

    private Fixture cashFailureFixture(boolean collected) {
        return cashFailureFixture(collected, false);
    }

    private Fixture cashFailureFixture(boolean collected, boolean unknown) {
        var f=fixture();
        markPoints(f);
        var route=new PaymentRoute("M0001","ST-M0001","PM-TEST","TEST","SM","PM:1","DIRECT");
        var proof=new PointsPaymentSnapshotPort.VerifiedPayment(f.sub(),"USER","CNY",110,"TEST",
                "OUT:"+f.sub(),"TRADE",Instant.ofEpochMilli(1000),List.of(new PaymentStore(f.sub(),route)));
        doReturn(java.util.Optional.of(proof)).when(pointsPayments).verified(f.sub());
        var payment=new PointsRefundPort.PaymentSnapshot("DIRECT","TEST","M0001","ST-M0001",
                "PM:1","SM","TRADE","OUT:"+f.sub(),110);
        var snapshot=new OrderPointsBindingService.Snapshot(100,0,0,1,1,earningRuleSnapshot(),"{}",payment,
                List.of(new PointsRedeemPort.Item(String.valueOf(f.item()),100)));
        var admission=new OrderPointsBindingService.Admission("REQ",f.sub(),f.sub(),"USER","M0001",
                "ST-M0001","TYPE","CNY","ONLINE",0,true,true,snapshot);
        doReturn(new OrderPointsBindingService.Binding("B",admission,
                OrderPointsBindingService.Phase.BOUND,0,"H")).when(pointsBindings).find(f.sub());
        var prep=new PointsRefundPort.RefundPreparation("PREP:"+f.as(),"TYPE",1,"HASH",0,0,0,0,
                10,50,0,collected ? "COLLECT:"+f.as() : null,collected ? "COLLECTED" : "PREPARED");
        doReturn(prep).when(pointsRefunds).prepare(any());
        doReturn(new PointsRefundPort.CashDecision(prep.preparationNo(),prep.inputHash(),1,f.as(),
                f.sub(),"USER","CNY","TEST",50,10,prep.collectionTicket(),payment))
                .when(pointsRefunds).authorizeCash(prep.preparationNo(),prep.inputHash(),1);
        doReturn(unknown ? ai.neargo.shop.pay.channel.PayGateway.Result.retry("uncertain")
                : ai.neargo.shop.pay.channel.PayGateway.Result.rejected("rejected"))
                .when(channel).refund(any(),anyLong(),anyString(),anyString());
        afterSales.approve("M0001",f.as(),"approved",null,"CASH");
        // Approval's real after-commit recovery already prepares and dispatches the original cash attempt.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stl_payment WHERE after_sale_no=?",
                Long.class, f.as())).isEqualTo(1L);
        if (unknown) return f;
        if (!collected) doReturn(new PointsRefundPort.RefundRecoveryStatus(prep.preparationNo(), f.as(), f.sub(),
                "ABORTED", 50, jdbc.queryForObject(
                        "SELECT payment_no FROM stl_payment WHERE after_sale_no=?", String.class, f.as()), false, false))
                .when(pointsRefunds).recoveryStatus(prep.preparationNo(), prep.inputHash());
        afterSales.resumeRefund(f.as(),"SYSTEM");
        assertThat(status(f.as())).isEqualTo("REFUNDING");
        assertThat(refunded(f.sub())).isZero();
        assertThat(jdbc.queryForObject("SELECT phase FROM ord_points_refund_binding WHERE after_sale_no=?",
                String.class,f.as())).isEqualTo(collected ? "COMPENSATING" : "CASH_FAILED_PENDING_OPERATOR");
        if (collected) verify(pointsRefunds).requestCompensation(any(),eq(1L));
        else verify(pointsRefunds, never()).requestCompensation(any(), anyLong());
        verify(pointsRefunds,never()).confirm(any());
        if (!collected) {
            verify(pointsRefunds).abort(any());
            return f;
        }
        assertThatThrownBy(() -> afterSales.closeCompensatedRefund(f.as(), "OPS-1", "too early"))
                .hasMessageContaining("ORDER_STATE_ILLEGAL");
        doReturn(new PointsRefundPort.RefundRecoveryStatus(prep.preparationNo(), f.as(), f.sub(),
                "ABORTED", 50, jdbc.queryForObject(
                        "SELECT payment_no FROM stl_payment WHERE after_sale_no=?", String.class, f.as()), collected, collected))
                .when(pointsRefunds).recoveryStatus(prep.preparationNo(), prep.inputHash());
        afterSales.resumeRefund(f.as(),"SYSTEM");
        return f;
    }

    private Fixture fixture() {
        String sub="S"+UUID.randomUUID().toString().replace("-", "").substring(0, 31);
        jdbc.update("INSERT INTO ord_sub_order(sub_order_no,order_no,user_no,entity_no,store_no,status,fulfillment,"
                + "pay_amount,goods_amount,freight_amount,created_at,updated_at)"
                + " VALUES(?,?,'USER','M0001','ST-M0001','FULFILLING','STORE_PICKUP',110,100,10,NOW(),NOW())",sub,sub);
        jdbc.update("INSERT INTO ord_item(sub_order_no,order_no,goods_no,sku_no,title,price,qty,amount,"
                + "paid_share_minor,created_at,updated_at) VALUES(?,?,'G','SKU','ITEM',50,2,100,100,NOW(),NOW())",sub,sub);
        long item=jdbc.queryForObject("SELECT id FROM ord_item WHERE sub_order_no=?",Long.class,sub);
        jdbc.update("INSERT INTO stl_payment(payment_no,direction,order_no,user_no,amount_minor,currency,status,"
                + "pay_channel,created_at,updated_at) VALUES(?,'PAY',?,'USER',110,'CNY','SUCCESS','TEST',NOW(),NOW())",
                "ORIG:"+sub,sub);
        jdbc.update("INSERT INTO ord_create_intent(pay_no,user_no,endpoint,request_hash,stock_authority,stock_needs_json,status,next_attempt_at,created_at,updated_at) "
                + "VALUES(?,'USER','TEST','HASH','PLATFORM','[]','COMMITTED',0,NOW(),NOW())", sub);
        String as=afterSale(sub,60);
        jdbc.update("UPDATE ord_sub_order SET open_after_sale_no=? WHERE sub_order_no=?",as,sub);
        jdbc.update("INSERT INTO ord_order(order_no,user_no,pay_amount,status,pay_channel,created_at,updated_at)"
                + " VALUES(?,'USER',110,'PAID','TEST',NOW(),NOW())",sub);
        jdbc.update("INSERT INTO ord_after_sale_item(after_sale_no,sub_order_no,item_id,qty,refund_minor,"
                + "created_at,updated_at) VALUES(?,?,?,1,50,NOW(),NOW())",as,sub,item);
        String trade=channel.placeOrder("OUT:"+sub,110);
        channel.markPaid("OUT:"+sub);
        jdbc.update("UPDATE stl_payment SET out_trade_no=?,trade_no=? WHERE payment_no=?",
                "OUT:"+sub,trade,"ORIG:"+sub);
        jdbc.update("INSERT INTO stl_bill(settle_no,sub_order_no,order_no,entity_no,store_no,pay_merchant_no,"
                + "gross_minor,commission_minor,service_fee_minor,net_minor,status,funds_mode,created_at,updated_at)"
                + " VALUES(?,?,?,'M0001','ST-M0001','PM-TEST',110,0,0,110,'PENDING','DIRECT',NOW(),NOW())",sub,sub,sub);
        return new Fixture(sub,as,item);
    }
    private void markPoints(Fixture f) {
        jdbc.update("UPDATE ord_order SET points_integrated=1,currency='CNY' WHERE order_no=?",f.sub());
        jdbc.update("INSERT INTO ord_points_binding(binding_no,request_id,order_no,sub_order_no,"
                        + "store_no,phase,payload_json) VALUES(?,?,?,?,?,'BOUND','{}')",
                "B:"+f.sub(),"R:"+f.sub(),f.sub(),f.sub(),"ST-M0001");
    }
    private String afterSale(String sub,long amount) {
        String as="A"+UUID.randomUUID().toString().replace("-", "").substring(0, 31);
        jdbc.update("INSERT INTO ord_after_sale(after_sale_no,sub_order_no,order_no,user_no,entity_no,type,status,"
                + "refund_minor,approved_minor,reason,created_at,updated_at)"
                + " VALUES(?,?,?,'USER','M0001','REFUND_ONLY','APPLIED',?,?,'OTHER',NOW(),NOW())",as,sub,sub,amount,amount);
        return as;
    }
    private long refunded(String sub) {
        return jdbc.queryForObject("SELECT refunded_minor FROM ord_sub_order WHERE sub_order_no=?",Long.class,sub);
    }
    private String status(String afterSaleNo) {
        return jdbc.queryForObject("SELECT status FROM ord_after_sale WHERE after_sale_no=?", String.class, afterSaleNo);
    }
    private record Fixture(String sub,String as,long item) { }
}

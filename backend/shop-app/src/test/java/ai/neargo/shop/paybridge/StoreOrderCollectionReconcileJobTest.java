package ai.neargo.shop.paybridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** 订单改造 C2：MQ / 推送停掉时，对帐任务把门店订单的收款补进来（幂等，回查后才挂单）。 */
class StoreOrderCollectionReconcileJobTest {

    private final TradeMappers.SubOrderMapper subOrders = mock(TradeMappers.SubOrderMapper.class);
    private final OfflinePaymentMapper payments = mock(OfflinePaymentMapper.class);
    private final StoreOrderSettlementService settlements = mock(StoreOrderSettlementService.class);
    private final StoreOrderCollectionLookup lookup = mock(StoreOrderCollectionLookup.class);
    private final StoreOrderCollectionReconcileJob job =
            new StoreOrderCollectionReconcileJob(subOrders, payments, settlements, lookup, Clock.systemUTC());

    private static OrdSubOrder waiting(String no) {
        var s = new OrdSubOrder();
        s.setStoreOrderNo(no);
        s.setStoreNo("ST1");
        s.setStatus(OrdSubOrder.WAIT_PAY);
        return s;
    }

    private static PaidCollection paid(String payOrderNo, String bizNo) {
        return new PaidCollection(payOrderNo, "ST1", bizNo, "TWD", 1000, "TWQR");
    }

    @Test
    void attachesPaidCollectionsMissingLocallyAfterQueryingEachOne() {
        when(subOrders.selectList(any())).thenReturn(List.of(waiting("OS1"), waiting("OS2")), List.of());
        when(lookup.paidCollectionsOf("ST1", "OS1")).thenReturn(List.of("PYO-DONE", "PYO-NEW"));
        when(lookup.paidCollectionsOf("ST1", "OS2")).thenReturn(List.of());
        when(payments.countCollection("PYO-DONE")).thenReturn(1L);
        when(payments.countCollection("PYO-NEW")).thenReturn(0L);
        when(lookup.paidAsAnyOf("ST1", "PYO-NEW", StoreOrderCollectionReconcileJob.KINDS)).thenReturn(Optional.of(paid("PYO-NEW", "OS1")));
        when(settlements.attachCollection(paid("PYO-NEW", "OS1"))).thenReturn(true);

        var result = job.run(null);

        verify(settlements).attachCollection(paid("PYO-NEW", "OS1"));
        verify(lookup, never()).paidAsAnyOf("ST1", "PYO-DONE", StoreOrderCollectionReconcileJob.KINDS);
        assertThat(result.toString()).contains("补入收款 1 笔").contains("失败 0 张");
    }

    /** 订单领域 N8：业务订单与快捷支付各查一次、各有名额 */
    @Test
    @SuppressWarnings("unchecked")
    void quickPayOrdersDoNotTakeTheQuotaOfBusinessOrders() {
        when(subOrders.selectList(any())).thenReturn(List.of());
        job.run(null);
        var q = org.mockito.ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.query.QueryWrapper.class);
        verify(subOrders, org.mockito.Mockito.times(2)).selectList(q.capture());
        assertThat(q.getAllValues().get(0).getSqlSegment()).contains("order_kind <>");
        assertThat(q.getAllValues().get(1).getSqlSegment()).contains("order_kind =");
    }

    /** 回查说是别的单的钱：不挂 */
    @Test
    void collectionOfAnotherOrderIsNotAttached() {
        when(subOrders.selectList(any())).thenReturn(List.of(waiting("OS1")), List.of());
        when(lookup.paidCollectionsOf("ST1", "OS1")).thenReturn(List.of("PYO-X"));
        when(lookup.paidAsAnyOf("ST1", "PYO-X", StoreOrderCollectionReconcileJob.KINDS)).thenReturn(Optional.of(paid("PYO-X", "OS9")));

        job.run(null);

        verify(settlements, never()).attachCollection(any());
    }

    /** near-pay 不可达：这一张记失败，其余照扫，任务报失败等下一轮 */
    @Test
    void unreachablePayFailsOneOrderAndKeepsGoing() {
        when(subOrders.selectList(any())).thenReturn(List.of(waiting("OS1"), waiting("OS2")), List.of());
        when(lookup.paidCollectionsOf("ST1", "OS1")).thenThrow(new IllegalStateException("pay down"));
        when(lookup.paidCollectionsOf("ST1", "OS2")).thenReturn(List.of("PYO-2"));
        when(lookup.paidAsAnyOf("ST1", "PYO-2", StoreOrderCollectionReconcileJob.KINDS)).thenReturn(Optional.of(paid("PYO-2", "OS2")));
        when(settlements.attachCollection(any())).thenReturn(true);

        var result = job.run(null);

        verify(settlements).attachCollection(paid("PYO-2", "OS2"));
        assertThat(result.toString()).contains("补入收款 1 笔").contains("失败 1 张");
    }

    @Test
    void withoutStandalonePayTheJobSkips() {
        var skipped = new StoreOrderCollectionReconcileJob(subOrders, payments, settlements, null, Clock.systemUTC());
        assertThat(skipped.run(null).toString()).contains("跳过");
        verify(subOrders, never()).selectList(any());
    }
}

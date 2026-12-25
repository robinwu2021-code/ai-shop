package ai.neargo.shop.trade;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import ai.neargo.shop.spi.report.ReportContracts.DayEvidence;
import ai.neargo.shop.spi.report.ReportContracts.MetricValue;
import ai.neargo.shop.spi.report.ReportContracts.Partition;
import ai.neargo.shop.spi.report.ReportContracts.Scope;
import ai.neargo.shop.spi.report.ReportContracts.SourceQuery;
import ai.neargo.shop.spi.report.ReportContracts.SourceSnapshot;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Batch;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Share;
import ai.neargo.shop.spi.trade.IndustryBatchCollectionPort.Status;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.projection.DineBatchCollections;
import ai.neargo.shop.trade.port.IndustryReportFactsPortAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class IndustryReportFactsServiceTest {
    private final IndustryOrderSourceMapper bindings=mock(IndustryOrderSourceMapper.class);
    private final PaymentMapper orders=mock(PaymentMapper.class);
    private final StoreOrderMapper subs=mock(StoreOrderMapper.class);
    private final IndustryOrderAmendmentMapper amendments=mock(IndustryOrderAmendmentMapper.class);
    private final MerchantScopeFactsPort scopes=mock(MerchantScopeFactsPort.class);
    private final PlatformTransactionManager tx=mock(PlatformTransactionManager.class);
    private IndustryReportFactsPortAdapter service;
    private OrdOrder order;
    private OrdSubOrder sub;
    private final DineBatchMapper dineBatches=mock(DineBatchMapper.class);
    private final IndustryBatchCollectionPort food=mock(IndustryBatchCollectionPort.class);
    private IndustryBatchCollectionPort installed=food;
    @BeforeEach void setup() {
        when(tx.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        when(scopes.entityActive(anyString(),anyString())).thenReturn(true);
        when(scopes.storesOwned(anyString(),anyString(),any())).thenReturn(true);
        var binding=new OrdIndustryOrderSource(); binding.setOrderNo("O1"); binding.setSubOrderNo("SO1");
        binding.setStatus("ACCEPTED"); binding.setSourceVersion(1L);
        when(bindings.selectOne(any())).thenReturn(binding);
        order=new OrdOrder(); order.setPayGroupNo("O1"); order.setStatus(OrdOrder.WAIT_PAY);
        order.setPayAmount(1000L); order.setCurrency("AED");
        when(orders.selectOne(any())).thenReturn(order);
        sub=new OrdSubOrder(); sub.setStatus(OrdSubOrder.WAIT_FULFILL);
        when(subs.selectOne(any())).thenReturn(sub);
        service=new IndustryReportFactsPortAdapter(bindings,orders,subs,amendments,scopes,dineBatches,
                new DineBatchCollections(provider(),dineBatches),tx);
    }
    private ObjectProvider<IndustryBatchCollectionPort> provider() {
        return new ObjectProvider<>() {
            @Override public IndustryBatchCollectionPort getObject() { return installed; }
            @Override public IndustryBatchCollectionPort getIfAvailable() { return installed; }
        };
    }
    @Test void unpaidPostpayAcceptanceIsNotATrade() {
        var snapshot=service.readSnapshot(query());
        assertThat(snapshot.facts().stream().filter(f->f.metricCode().equals("ORDER_TRANSACTED_COUNT")).findFirst().orElseThrow().value().integerValue()).isZero();
        assertThat(snapshot.facts().stream().filter(f->f.metricCode().equals("ORDER_TRANSACTED_AMOUNT")).findFirst().orElseThrow().value().amountMinor()).isZero();
    }
    @Test void paidOrderUsesOriginalAndEffectiveReceivables() {
        order.setStatus(OrdOrder.PAID); order.setPaidAt(1L);
        when(amendments.receivableAdjustment("MAIN","E1","O1")).thenReturn(-200L);
        var snapshot=service.readSnapshot(query());
        assertThat(snapshot.facts().stream().filter(f->f.metricCode().equals("ORDER_TRANSACTED_AMOUNT")).findFirst().orElseThrow().value().amountMinor()).isEqualTo(800L);
        assertThat(snapshot.facts().stream().filter(f->f.metricCode().equals("ORDER_ORIGINAL_DUE_AMOUNT")).findFirst().orElseThrow().value().amountMinor()).isEqualTo(1000L);
    }
    /** 点菜单应收 1000，菜现在归这几桌 */
    private void dineBatch(Share... shares) {
        sub.setOrderKind(OrdSubOrder.DINE_BATCH); sub.setStatus(OrdSubOrder.COMPLETED);
        when(dineBatches.unpaidBatches("E1","S1",List.of("O1"))).thenReturn(List.of(new DineBatchMapper.BatchRef("O1","B1")));
        when(food.collections("E1","S1",List.of("B1"))).thenReturn(List.of(new Batch("B1",List.of(shares))));
    }
    private static Share share(String check,Status status,String bill,long amount) {
        return new Share(check,status,bill,amount,"AED");
    }
    private void expect(long amount,long count,long completed) {
        var snapshot=service.readSnapshot(query());
        assertThat(fact(snapshot,"ORDER_TRANSACTED_AMOUNT").amountMinor()).isEqualTo(amount);
        assertThat(fact(snapshot,"ORDER_TRANSACTED_COUNT").integerValue()).isEqualTo(count);
        assertThat(fact(snapshot,"ORDER_COMPLETED_COUNT").integerValue()).isEqualTo(completed);
        assertThat(fact(snapshot,"ORDER_EFFECTIVE_DUE_AMOUNT").amountMinor()).as("应收不变").isEqualTo(1000);
    }
    private static MetricValue fact(SourceSnapshot snapshot,String code) {
        return snapshot.facts().stream().filter(f->f.metricCode().equals(code)).findFirst().orElseThrow().value();
    }
    @Test void dineBatchTradesWhatItsBillsCollected() {
        dineBatch(share("C1",Status.OPEN,null,0));
        expect(0,0,0);
        String before=service.readSnapshot(query()).sourceVersion();
        dineBatch(share("C1",Status.SETTLED,"BILL1",900));
        expect(900,1,1);
        assertThat(service.readSnapshot(query()).sourceVersion()).as("付清后重算不能当成没变").isNotEqualTo(before);
    }
    @Test void splitBatchCountsOnlyThePaidTableAndIsNotComplete() {
        dineBatch(share("C1",Status.SETTLED,"BILL1",400),share("C2",Status.OPEN,null,0));
        expect(400,1,0);
        dineBatch(share("C1",Status.SETTLED,"BILL1",400),share("C2",Status.SETTLED,"BILL2",600));
        expect(1000,1,1);
    }
    @Test void retailKnowsTheBillIsPaidBeforeFoodDoes() {
        dineBatch(share("C1",Status.COLLECTING,"BILL1",1000));
        expect(0,0,0);
        when(dineBatches.paidOrders(List.of("BILL1"))).thenReturn(List.of("BILL1"));
        expect(1000,1,1);
    }
    @Test void returnedAndWrittenOffDishesAreNotTrades() {
        dineBatch(share("C1",Status.NOTHING_DUE,null,0),share("C2",Status.WRITTEN_OFF,null,0));
        expect(0,0,0);
    }
    private static List<Long> tableFees(SourceSnapshot snapshot) {
        return snapshot.facts().stream().filter(f->f.metricCode().equals("ORDER_TABLE_FEE_AMOUNT"))
                .map(f->f.value().amountMinor()).toList();
    }
    /** 菜 270、附加费 27、实收 297 */
    @Test void tableFeeIsListedNextToTheTradedAmount() {
        dineBatch(share("C1",Status.SETTLED,"BILL1",270));
        var without=service.readSnapshot(query());
        assertThat(tableFees(without)).as("没有附加费就没有这一项").isEmpty();
        when(dineBatches.tableFees(List.of("BILL1"))).thenReturn(List.of(new DineBatchMapper.TableFee("BILL1","B1","AED",27)));
        expect(270,1,1);
        var with=service.readSnapshot(query());
        assertThat(tableFees(with)).containsExactly(27L);
        assertThat(with.sourceVersion()).isNotEqualTo(without.sourceVersion());
    }
    @Test void tableFeeOfAnotherBatchOrAnUnpaidBillIsNotListed() {
        dineBatch(share("C1",Status.SETTLED,"BILL1",270));
        when(dineBatches.tableFees(List.of("BILL1"))).thenReturn(List.of(new DineBatchMapper.TableFee("BILL1","B0","AED",27)));
        assertThat(tableFees(service.readSnapshot(query()))).as("归结帐单第一批的那一天").isEmpty();
        when(dineBatches.tableFees(List.of("BILL1"))).thenReturn(List.of(new DineBatchMapper.TableFee("BILL1","B1","AED",27)));
        dineBatch(share("C1",Status.COLLECTING,"BILL1",270));
        assertThat(tableFees(service.readSnapshot(query()))).isEmpty();
        when(dineBatches.paidOrders(List.of("BILL1"))).thenReturn(List.of("BILL1"));
        assertThat(tableFees(service.readSnapshot(query()))).containsExactly(27L);
    }
    @Test void batchFoodDoesNotKnowKeepsTheOldRule() {
        dineBatch();
        when(food.collections("E1","S1",List.of("B1"))).thenReturn(List.of());
        expect(0,0,0);
    }
    @Test void missingFoodSourceIsAnErrorNotZero() {
        dineBatch(share("C1",Status.SETTLED,"BILL1",1000));
        installed=null;
        assertThatThrownBy(()->service.readSnapshot(query())).hasMessage("REPORT_CORE_ORDER_EVIDENCE_UNAVAILABLE");
    }
    @Test void foodIsAskedOutsideTheSnapshotAndOnlyAboutDineBatches() {
        order.setStatus(OrdOrder.PAID); order.setPaidAt(1L);
        service.readSnapshot(query());
        verifyNoInteractions(food);
        order.setPaidAt(null);
        dineBatch(share("C1",Status.SETTLED,"BILL1",1000));
        service.readSnapshot(query());
        var sequence=inOrder(food,tx);
        sequence.verify(food).collections("E1","S1",List.of("B1"));
        sequence.verify(tx).getTransaction(any());
    }
    @Test void foreignStoreOrInvalidReceivableCannotProduceFacts() {
        when(scopes.storesOwned(anyString(),anyString(),any())).thenReturn(false);
        assertThatThrownBy(()->service.readSnapshot(query())).hasMessage("REPORT_STORE_NOT_OWNED");
        when(scopes.storesOwned(anyString(),anyString(),any())).thenReturn(true);
        when(amendments.receivableAdjustment("MAIN","E1","O1")).thenReturn(-1001L);
        assertThatThrownBy(()->service.readSnapshot(query())).hasMessage("REPORT_CORE_ORDER_EVIDENCE_UNAVAILABLE");
    }
    private SourceQuery query() {
        var start=Instant.parse("2026-10-20T00:00:00Z");
        return new SourceQuery(new Partition(new Scope("MAIN","E1","S1"),LocalDate.of(2026,10,20),1),
                new DayEvidence("D1","P1",0,"UTC",0,start,start.plusSeconds(86400)),"ACTOR",List.of("O1"),100);
    }
}

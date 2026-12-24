package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingFacts;
import ai.neargo.shop.common.pricing.PricingFeeEngine;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort.Reduction;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Allocation;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Release;
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeScopePort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.trade.delivery.IndustryLineProgress;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.impl.IndustryOrderAmendmentServiceImpl;
import ai.neargo.shop.trade.stock.IndustryStockHolds;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** 未付改单按来源系统找证据；两个行业各登记一份时互不影响（TDD-零售行业端口放开）。 */
class IndustryOrderAmendmentServiceTest {
    @BeforeAll
    static void metadata() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "industry-test"),
                OrdSubOrder.class);
    }

    private static final String REF = "f".repeat(64);
    private static final String RETURN_HASH = "b".repeat(64);

    @Test
    void eachIndustryAmendsWithItsOwnEvidenceWhileBothAreRegistered() {
        for (var source : List.of(IndustrySourceFixture.DEMO_SOURCE,
                new PricingSourceRef("FOOD", "CART", "C", 1, null, null))) {
            var f = new Fixture(source);
            var receipt = f.service.amend(f.command(), "KEY");
            assertThat(receipt.status()).as(source.sourceSystem()).isEqualTo("CONFIRMED");
            assertThat(receipt.receivableAdjustmentMinor()).isEqualTo(-100);
            verify(f.evidence(source.sourceSystem())).get(f.ref, "RETURN");
            verify(f.evidence("FOOD".equals(source.sourceSystem()) ? "BEAUTY" : "FOOD"), never()).get(any(), any());
            verify(f.persistence).confirm(1L, "actor");
        }
    }

    /** 整单都不记库存的后付单没有计划也能退菜，不问库存；有整件占用却没有计划的照旧不开放 */
    @Test
    void anUntrackedOrderIsReducedWithoutTheInventory() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        f.bound.setDemandPlanNo(null);
        f.bound.setDemandPlanHash(null);
        f.bound.setDemandPlanSnapshot(null);
        assertCode(f, ErrorCode.ENTITLEMENT_FEATURE_UNAVAILABLE);

        when(f.holds.nothing(f.bound)).thenReturn(true);
        assertThat(f.service.amend(f.command(), "KEY").status()).isEqualTo("CONFIRMED");
        verify(f.persistence).confirm(1L, "actor");
        verifyNoInteractions(f.inventory);
    }

    /**
     * 台湾的单整张只算一次税，行上的税是摊来的，可能是 0。商品 NT$1、服务费 NT$11，这一行没分到税；
     * 费用单独再算一次税是 NT$1，商品的未税额会变成 NT$2，比商品本身还多，退菜就退不了。
     */
    @Test
    void taiwanFeeTaxFollowsTheFrozenLineSoGoodsCanStillBeReturned() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE, 1_200);
        f.quoteWithFee(1_100);
        assertThat(f.service.amend(f.command(), "KEY").receivableAdjustmentMinor()).isEqualTo(-50);
    }

    /** 库存放回没结果：改单停在未完成，不改应收；再查一次就从售后单还原命令接着办，不用版本号对得上 */
    @Test
    void anUnresolvedReturnIsResumedFromTheAfterSaleRow() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        doThrow(new IllegalStateException("inventory")).when(f.inventory)
                .releaseTo(any(), anyString(), anyString(), any());
        assertThatThrownBy(() -> f.service.amend(f.command(), "KEY")).isInstanceOf(IllegalStateException.class);
        verify(f.persistence).unknown(1L);
        verify(f.persistence, never()).confirm(anyLong(), anyString());
        assertThat(f.released).isZero();

        doReturn(f.receipt("1")).when(f.inventory).releaseTo(any(), anyString(), anyString(), any());
        var resumed = f.service.query(f.ref, "actor", "KEY");
        assertThat(resumed.status()).isEqualTo("CONFIRMED");
        assertThat(resumed.receivableAdjustmentMinor()).isEqualTo(-100);
        assertThat(resumed.lines()).singleElement().satisfies(l -> {
            assertThat(l.reducedQty()).isEqualByComparingTo("1");
            assertThat(l.physicalReductionQty()).isEqualByComparingTo("1");
            assertThat(l.sourceComponentRef()).isEqualTo(REF);
        });
        assertThat(f.released).isEqualByComparingTo("1");
    }

    /** 同一个审批键并发两次：后到的等到锁时先到的已经办完，只拿回结果，不能再减一遍 */
    @Test
    void theLoserOfAConcurrentConfirmReleasesNothing() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        doAnswer(call -> {
            f.whileWaitingForTheLock = () -> {
                f.released = f.released.add(BigDecimal.ONE);
                f.persistence.confirm(1L, "actor");
            };
            return f.receipt("1");
        }).when(f.inventory).releaseTo(any(), anyString(), anyString(), any());
        assertThat(f.service.amend(f.command(), "KEY").status()).isEqualTo("CONFIRMED");
        assertThat(f.released).isEqualByComparingTo("1");
    }

    /** 两份里上了一份：撤掉没上的一份就都了结；报损的是上过的那份，不能再免一份；顾客留着的一份都不免 */
    @Test
    void onlyPortionsNotYetServedAreReleased() {
        for (var c : List.of(Map.entry("CANCEL", "1"), Map.entry("LOSS", "1"), Map.entry("KEEP", "0"))) {
            var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
            f.disposition = c.getKey();
            f.delivered = BigDecimal.ONE;
            var line = f.service.amend(f.command(), "KEY").lines().getFirst();
            assertThat(line.physicalReductionQty()).as(c.getKey()).isEqualByComparingTo(c.getValue());
        }
        var served = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        served.disposition = "LOSS";
        served.delivered = new BigDecimal("2");
        assertThat(served.service.amend(served.command(), "KEY").lines().getFirst().physicalReductionQty()).isZero();
        var cancelled = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        cancelled.delivered = new BigDecimal("2");
        assertCode(cancelled, ErrorCode.CONFLICT);
    }

    @Test
    void undeclaredSourcesAndMissingEvidenceAreRejectedBeforeAnyWrite() {
        for (var source : List.of(new PricingSourceRef("OTHER", "WORK_ORDER", "W1", 1, null, null),
                new PricingSourceRef("BEAUTY", "CART", "W1", 1, null, null),
                new PricingSourceRef("FOOD", "CHECK", "C", 1, null, null))) {
            var f = new Fixture(source);
            assertCode(f, ErrorCode.BAD_REQUEST);
        }
        var absent = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        absent.registered = List.of(absent.food);
        assertCode(absent, ErrorCode.PRICING_OWNER_UNSUPPORTED);
        var twice = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        twice.registered = List.of(twice.demo, twice.demo);
        assertCode(twice, ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 能带活动、券、折扣的只有先付单，而先付单不能改单：付之前要改就撤掉重下，付了走退款；不会有优惠按旧金额留着的单 */
    @Test
    void aPrepaidOrderIsNeverAmended() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        f.bound.setOrderMode("PREPAY");
        assertCode(f, ErrorCode.CONFLICT);
        verifyNoInteractions(f.inventory);
    }

    /** 收清后退掉没交的一份：剩下的已经交过就收尾，完成事件只发一次；同一个累计数再报不会多免 */
    @Test
    void aPortionReturnedAfterCollectingNoLongerHoldsTheOrderOpen() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        f.delivered = BigDecimal.ONE;
        doAnswer(call -> {
            f.sub.setStatus(OrdSubOrder.COMPLETED);
            return null;
        }).when(f.writer).order(eq(f.sub), eq(OrderEvent.VERIFIED), any(), eq("actor"), any(StatusNote.class), any());
        for (int i = 0; i < 2; i++) f.waive("1");
        assertThat(f.released).isEqualByComparingTo("1");
        verify(f.writer).order(any(), any(), any(), any(), any(StatusNote.class), any());
        verify(f.events).publish(any());
        verifyNoInteractions(f.inventory);
    }

    /** 剩下的还没交：只记下来，不收尾；收款前改单免掉的已经在累计数里，乱序到的旧数也不倒退 */
    @Test
    void waivingIsCumulativeAndNeverTouchesWhatWasDelivered() {
        var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        f.waive("1");
        f.waive("0");
        assertThat(f.released).isEqualByComparingTo("1");
        assertThat(f.sub.getVersion()).as("只记一次").isEqualTo(1L);
        verifyNoInteractions(f.writer);

        var amended = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        amended.released = BigDecimal.ONE;
        amended.waive("1");
        assertThat(amended.released).isEqualByComparingTo("1");

        var served = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        served.delivered = BigDecimal.ONE;
        served.waive("2");
        assertThat(served.released).as("交过的一份免不掉").isEqualByComparingTo("1");

        var all = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        all.waive("2");
        verify(all.writer).order(eq(all.sub), eq(OrderEvent.VERIFIED), any(), eq("actor"), any(StatusNote.class), any());
    }

    /** 已了结的单直接返回；正在交餐的让调用方稍后再报；先付单、外送、认不出的组件不收 */
    @Test
    void waivingLeavesFinishedOrdersAloneAndWaitsForAHandoverInProgress() {
        for (var status : List.of(OrdSubOrder.COMPLETED, OrdSubOrder.CANCELLED, OrdSubOrder.REFUNDED)) {
            var f = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
            f.sub.setStatus(status);
            f.waive("1");
            assertThat(f.released).as(status).isZero();
        }
        var busy = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        when(busy.persistence.pendingFulfillments("MAIN", "SUB")).thenReturn(1L);
        assertWaiveRefused(busy, REF, ErrorCode.CONFLICT);
        var prepaid = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        prepaid.bound.setOrderMode("PREPAY");
        assertWaiveRefused(prepaid, REF, ErrorCode.BAD_REQUEST);
        var delivery = new Fixture(IndustrySourceFixture.DEMO_SOURCE);
        delivery.sub.setFulfillment(Fulfillments.MERCHANT_DELIVERY);
        assertWaiveRefused(delivery, REF, ErrorCode.BAD_REQUEST);
        assertWaiveRefused(new Fixture(IndustrySourceFixture.DEMO_SOURCE), "x", ErrorCode.BAD_REQUEST);
    }

    private static void assertWaiveRefused(Fixture f, String component, ErrorCode code) {
        assertThatThrownBy(() -> f.service.waive("E", "S", "O", "actor", List.of(new Release(component, BigDecimal.ONE))))
                .isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
        assertThat(f.released).isZero();
    }

    private static void assertCode(Fixture f, ErrorCode code) {
        assertThatThrownBy(() -> f.service.amend(f.command(), "KEY")).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
        verify(f.persistence, never()).insert(any());
    }

    /** 一张后付、已接单、买了 2 份单价 100 的单；退 1 份 */
    private static final class Fixture {
        final ObjectMapper json = new ObjectMapper();
        final IndustryOrderAmendmentMapper persistence = mock(IndustryOrderAmendmentMapper.class);
        final IndustryAmendmentSourcePort food = mock(IndustryAmendmentSourcePort.class);
        final IndustryAmendmentSourcePort demo = mock(IndustryAmendmentSourcePort.class);
        final InventoryDemandPlanPort inventory = mock(InventoryDemandPlanPort.class);
        final IndustryStockHolds holds = mock(IndustryStockHolds.class);
        final IndustryLineProgress progress = mock(IndustryLineProgress.class);
        final List<IndustryOrderAmendmentRows.Line> lines = new ArrayList<>();
        final TradeStatusWriter writer = mock(TradeStatusWriter.class);
        final OutboxEventBus events = mock(OutboxEventBus.class);
        BigDecimal delivered = BigDecimal.ZERO;
        BigDecimal released = BigDecimal.ZERO;
        String disposition = "CANCEL";
        Runnable whileWaitingForTheLock = () -> { };
        final Reference ref;
        OrdIndustryOrderSource bound;
        final OrdSubOrder sub = new OrdSubOrder();
        List<IndustryAmendmentSourcePort> registered = List.of(food, demo);
        final IndustryOrderAmendmentServiceImpl service;

        final long receivable;

        Fixture(PricingSourceRef source) {
            this(source, 200);
        }

        Fixture(PricingSourceRef source, long receivable) {
            this.receivable = receivable;
            ref = new Reference(new Scope("MAIN", "E", "S"), source, "O", "SUB");
            evidence();
            journal();
            var sources = mock(IndustryOrderSourceMapper.class);
            var orders = mock(PaymentMapper.class);
            var subs = mock(StoreOrderMapper.class);
            var items = mock(OrderItemMapper.class);
            bound = binding(source);
            when(sources.selectOne(any())).thenReturn(bound);
            var order = new OrdOrder();
            order.setPayGroupNo("O");
            order.setPayAmount(receivable);
            order.setCurrency("TWD");
            order.setStatus(OrdOrder.WAIT_PAY);
            when(orders.selectOne(any())).thenAnswer(call -> {
                var other = whileWaitingForTheLock;
                whileWaitingForTheLock = () -> { };
                other.run();
                return order;
            });
            sub.setId(1L);
            sub.setStoreOrderNo("SUB");
            sub.setStatus(OrdSubOrder.WAIT_FULFILL);
            sub.setVersion(0L);
            when(subs.selectOne(any())).thenReturn(sub);
            when(subs.update(any(), any())).thenReturn(1);
            var item = new OrdItem();
            item.setId(10L);
            item.setSourceComponentRef(REF);
            item.setSaleQuantity(new BigDecimal("2"));
            item.setQuantityUnit("EA");
            when(items.selectList(any())).thenReturn(List.of(item));
            var owners = mock(MerchantScopeFactsPort.class);
            when(owners.entityActive("MAIN", "E")).thenReturn(true);
            when(owners.storesOwned(eq("MAIN"), eq("E"), any())).thenReturn(true);
            var manager = mock(PlatformTransactionManager.class);
            when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
            ObjectProvider<InventoryDemandPlanPort> stock = provider(List.of(inventory));
            ObjectProvider<PricingFeeScopePort> fees = provider(List.of(mock(PricingFeeScopePort.class)));
            service = new IndustryOrderAmendmentServiceImpl(persistence, writer, events, manager, json, sources, orders,
                    subs, items, owners, stock, evidenceProvider(), fees,
                    IndustrySourceFixture.registry(IndustrySourceFixture.DEMO), holds, progress);
        }

        Command command() {
            return new Command(ref, "actor", 0, "RETURN", RETURN_HASH, List.of(reduction()), "guest changed", null);
        }

        void waive(String cumulative) {
            service.waive("E", "S", "O", "actor", List.of(new Release(REF, new BigDecimal(cumulative))));
        }

        IndustryAmendmentSourcePort evidence(String system) {
            return "FOOD".equals(system) ? food : demo;
        }

        private void evidence() {
            when(food.sourceSystem()).thenReturn("FOOD");
            when(food.get(ref, "RETURN")).thenAnswer(call -> found());
            when(demo.sourceSystem()).thenReturn("BEAUTY");
            when(demo.get(ref, "RETURN")).thenAnswer(call -> found());
        }

        private IndustryAmendmentSourcePort.Evidence found() {
            return new IndustryAmendmentSourcePort.Evidence(ref, "RETURN", RETURN_HASH, "HANDLED", "actor",
                    List.of(reduction()), null);
        }

        private OrdIndustryOrderSource binding(PricingSourceRef source) {
            var scope = new InventoryReservationPort.Scope("MAIN", "E", "O");
            var branches = List.of(new InventoryDemandPlanPort.Branch(REF, "SUB", "S", "FINISHED_SKU",
                    new BigDecimal("2"), "EA", List.of(new InventoryDemandPlanPort.Leaf("LEAF", "SKU",
                            new BigDecimal("2"), "EA", "e".repeat(64)))));
            var hash = InventoryDemandPlanFacts.hash(new InventoryDemandPlanPort.Plan(scope, "DPLAN", null, branches));
            var plan = new InventoryDemandPlanPort.Plan(scope, "DPLAN", hash, branches);
            doReturn(receipt(plan, "0")).when(inventory).query(scope);
            doReturn(receipt(plan, "1")).when(inventory).releaseTo(eq(scope), anyString(), eq(hash), any());
            var row = new OrdIndustryOrderSource();
            row.setTenantNo("MAIN");
            row.setEntityNo("E");
            row.setStoreNo("S");
            row.setOrderNo("O");
            row.setSubOrderNo("SUB");
            row.setSourceSystem(source.sourceSystem());
            row.setSourceType(source.sourceType());
            row.setSourceNo(source.sourceNo());
            row.setSourceVersion(source.sourceVersion());
            row.setSourceHash("a".repeat(64));
            row.setQuoteNo("PQ");
            row.setOrderMode("POSTPAY");
            row.setStatus("ACCEPTED");
            row.setDemandPlanNo("DPLAN");
            row.setDemandPlanHash(hash);
            row.setDemandPlanSnapshot(json.writeValueAsString(plan));
            row.setAllocationsJson(json.writeValueAsString(Map.of("allocations", List.of(new Allocation("LINE", REF,
                    10, 2, receivable, "TWD", "c".repeat(64), new BigDecimal("2"), "EA")), "evidence", List.of())));
            return row;
        }

        InventoryDemandPlanPort.Receipt receipt(String released) {
            return receipt(json.readValue(bound.getDemandPlanSnapshot(), InventoryDemandPlanPort.Plan.class), released);
        }

        private static InventoryDemandPlanPort.Receipt receipt(InventoryDemandPlanPort.Plan plan, String released) {
            return new InventoryDemandPlanPort.Receipt(plan.scope(), plan.planNo(), plan.planHash(), "ACCEPTED_UNPAID",
                    3, Instant.now(), List.of(new InventoryDemandPlanPort.Progress("LEAF", REF, "SUB", "FINISHED_SKU",
                            "SKU", new BigDecimal("2"), BigDecimal.ZERO, new BigDecimal(released), "EA",
                            "e".repeat(64), null, null, null, null, "UNKNOWN")));
        }

        /** 改单日志只留在内存；试算单只有一行、两份合计 200 */
        private void journal() {
            var row = new AtomicReference<IndustryOrderAmendmentRows.Journal>();
            when(persistence.byKey(any(), anyString())).thenAnswer(call -> row.get());
            doAnswer(call -> {
                IndustryOrderAmendmentRows.Draft d = call.getArgument(0);
                row.set(journal(d, false));
                doAnswer(confirm -> {
                    row.set(journal(d, true));
                    return null;
                }).when(persistence).confirm(anyLong(), anyString());
                return null;
            }).when(persistence).insert(any());
            doAnswer(call -> {
                lines.add(call.getArgument(1));
                return null;
            }).when(persistence).insertLine(any(), any());
            when(persistence.lines(any())).thenAnswer(call -> List.copyOf(lines));
            when(persistence.reduced(any(), anyLong())).thenReturn(BigDecimal.ZERO);
            when(persistence.cancelled(any(), anyLong())).thenReturn(BigDecimal.ZERO);
            when(persistence.releasableBefore(any(), anyLong(), anyLong())).thenReturn(BigDecimal.ZERO);
            when(progress.of(any())).thenAnswer(call -> new IndustryLineProgress.Progress(delivered, released));
            doAnswer(call -> {
                released = released.add(call.getArgument(2));
                return null;
            }).when(progress).release(any(), any(), any(), anyString());
            var unit = unit(100);
            when(persistence.quoteResult(any(), eq("PQ"))).thenReturn(json.writeValueAsString(Map.of("lines",
                    List.of(Map.of("source", unit, "amounts", Map.of("receivableMinor", 200, "netMinor", 200))))));
        }

        private static PricingUnit unit(long price) {
            return new PricingUnit("LINE", REF, "G", "SKU", "V", "I", BigDecimal.ZERO, new BigDecimal("2"),
                    new MoneyMinor("TWD", price), new MoneyMinor("TWD", price * 2));
        }

        /** 按整张单算税的试算单：一行里有商品也有费用，这一行没分到税 */
        void quoteWithFee(long fee) {
            var unit = unit((receivable - fee) / 2);
            var resolved = new PricingFeeEngine().calculate(
                    new PricingFacts("TWD", "a".repeat(64), 1, List.of(unit)),
                    new PricingFeeFacts.Source("RULE", "REV", "CART", PricingFeeFacts.Kind.SERVICE, BigDecimal.ONE,
                            "ORDER", List.of("LINE"), null),
                    new PricingFeeFacts.Rule(ref.scope(), "RULE", "REV", 0, "ACTIVE", new PricingFeeFacts.Definition(
                            PricingFeeFacts.Kind.SERVICE, PricingFeeFacts.Method.FIXED, "ORDER", "TWD", fee, null,
                            TaxClass.STANDARD)),
                    new PricingFeeFacts.ScopeBasis("CART", "RULE", "TWD", 0, 0, -1), List.of());
            var definition = new TaxSettingDefinition(true, 500, PriceTaxMode.INCLUSIVE);
            var tax = new MerchantTaxSnapshot("MAIN", "E", "S", 1, MerchantTaxSnapshot.Source.MERCHANT_CUSTOM, "E", 1,
                    500, PriceTaxMode.INCLUSIVE, definition.snapshotHash("MERCHANT_CUSTOM:E", 1)).forTaiwan();
            var plan = new PricingFeeFacts.Plan(List.of(resolved), PricingSnapshotHash.of(List.of(resolved)));
            when(persistence.quoteResult(any(), eq("PQ"))).thenReturn(json.writeValueAsString(Map.of("tax", tax,
                    "feePlan", plan, "lines", List.of(Map.of("source", unit, "amounts",
                            Map.of("receivableMinor", receivable, "netMinor", receivable, "taxMinor", 0))))));
        }

        private static IndustryOrderAmendmentRows.Journal journal(IndustryOrderAmendmentRows.Draft d,
                boolean confirmed) {
            return new IndustryOrderAmendmentRows.Journal(1L, "MAIN", "E", "S", "O", "SUB", d.amendmentNo(),
                    d.operationKey(), d.requestHash(), d.type(), d.sourceReturnNo(), confirmed, d.actorNo(), d.reason(),
                    d.currency(), d.receivableDeltaMinor());
        }

        private Reduction reduction() {
            return new Reduction(10L, REF, BigDecimal.ONE, "EA", disposition);
        }

        @SuppressWarnings("unchecked")
        private static <T> ObjectProvider<T> provider(List<T> beans) {
            ObjectProvider<T> provider = mock(ObjectProvider.class);
            when(provider.orderedStream()).thenAnswer(call -> beans.stream());
            return provider;
        }

        @SuppressWarnings("unchecked")
        private ObjectProvider<IndustryAmendmentSourcePort> evidenceProvider() {
            ObjectProvider<IndustryAmendmentSourcePort> provider = mock(ObjectProvider.class);
            when(provider.orderedStream()).thenAnswer(call -> registered.stream());
            return provider;
        }
    }
}

package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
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
import ai.neargo.shop.spi.trade.PricingFeeFacts;
import ai.neargo.shop.spi.trade.PricingFeeScopePort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentMapper;
import ai.neargo.shop.trade.mapper.IndustryOrderAmendmentRows;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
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
            verify(f.persistence).appendDebt(any());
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
        verify(f.persistence).appendDebt(any());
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
        final Reference ref;
        OrdIndustryOrderSource bound;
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
            when(orders.selectOne(any())).thenReturn(order);
            var sub = new OrdSubOrder();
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
            service = new IndustryOrderAmendmentServiceImpl(persistence, null, null, manager, json, sources, orders,
                    subs, items, owners, stock, evidenceProvider(), fees,
                    IndustrySourceFixture.registry(IndustrySourceFixture.DEMO), holds);
        }

        Command command() {
            return new Command(ref, "actor", 0, "RETURN", RETURN_HASH, List.of(reduction()), "guest changed", null);
        }

        IndustryAmendmentSourcePort evidence(String system) {
            return "FOOD".equals(system) ? food : demo;
        }

        private void evidence() {
            var found = new IndustryAmendmentSourcePort.Evidence(ref, "RETURN", RETURN_HASH, "HANDLED", "actor",
                    List.of(reduction()), null);
            when(food.sourceSystem()).thenReturn("FOOD");
            when(food.get(ref, "RETURN")).thenReturn(found);
            when(demo.sourceSystem()).thenReturn("BEAUTY");
            when(demo.get(ref, "RETURN")).thenReturn(found);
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
                IndustryOrderAmendmentRows.ReturnDraft d = call.getArgument(0);
                row.set(journal(d, "PREPARED"));
                doAnswer(confirm -> {
                    row.set(journal(d, "CONFIRMED"));
                    return null;
                }).when(persistence).confirm(anyLong(), any(), anyString());
                return null;
            }).when(persistence).insert(any());
            when(persistence.reduced(any(), anyLong(), any())).thenReturn(BigDecimal.ZERO);
            when(persistence.fulfilled(any(), anyLong(), anyString())).thenReturn(BigDecimal.ZERO);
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

        private static IndustryOrderAmendmentRows.Journal journal(IndustryOrderAmendmentRows.ReturnDraft d,
                String status) {
            return new IndustryOrderAmendmentRows.Journal(1L, d.tenantNo(), d.entityNo(), d.storeNo(), d.orderNo(),
                    d.subOrderNo(), d.amendmentNo(), d.operationKey(), d.requestHash(), d.kind(), d.sourceReturnNo(),
                    d.sourceHash(), d.commandSnapshot(), d.evidenceSnapshot(), null, status, d.actorNo(),
                    d.expectedSubVersion(), d.currency(), d.receivableDeltaMinor(), d.replacementCartNo(), 0L, 0L);
        }

        private static Reduction reduction() {
            return new Reduction(10L, REF, BigDecimal.ONE, "EA", "CANCEL");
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

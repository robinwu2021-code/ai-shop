package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.event.EventPublisher;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.ReservedDocumentNumber;
import ai.neargo.shop.numbering.store.DocumentNumberCoordinator;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.spi.member.PosSaleMemberPort;
import ai.neargo.shop.spi.pay.PaidCollectionPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.GoodsQueryPort.SkuSnapshot;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.SaleRestrictionPort.Sale;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.OrderEvents;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.store.mapper.FulfillmentMappers.FulfillmentUnitMapper;
import ai.neargo.shop.trade.delivery.OrderLineDelivery;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.OfflinePaymentMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.InvoiceDataFillMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderItemMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.OrderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.order.StoreOrderIndustryPolicy;
import ai.neargo.shop.trade.order.StoreOrderValues;
import ai.neargo.shop.trade.order.machine.order.OrderContext;
import ai.neargo.shop.trade.order.machine.order.OrderEvent;
import ai.neargo.shop.trade.order.machine.order.OrderStatus;
import ai.neargo.shop.trade.order.statemachine.Actor;
import ai.neargo.shop.trade.order.statemachine.Fired;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.StoreOrderService;
import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.LineCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.Source;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

/**
 * 门店订单的行业策略表（TDD-美业结账改走零售门店订单 S1、R2、R5、R14）：美业按门店现价、付清即完成、照发付款事件；
 * H5 买家 userNo 直接记为订单买家；餐饮行为不变。
 */
class StoreOrderServiceImplIndustryCallerTest {

    static final Scope SCOPE = new Scope("E1", "S1", "U1", false, false);
    static final String BEAUTY = StoreOrderValues.Caller.BEAUTY, FOOD = StoreOrderValues.Caller.FOOD;

    private final OrderMapper orders = mock(OrderMapper.class);
    private final SubOrderMapper subOrders = mock(SubOrderMapper.class);
    private final OrderItemMapper items = mock(OrderItemMapper.class);
    private final GoodsQueryPort goods = mock(GoodsQueryPort.class);
    private final GoodsPricingPolicyPort pricing = mock(GoodsPricingPolicyPort.class);
    private final StoreOwnershipWritePort ownership = mock(StoreOwnershipWritePort.class);
    private final DocumentNumberCoordinator numbers = mock(DocumentNumberCoordinator.class);
    private final PlatformTransactionManager tx = mock(PlatformTransactionManager.class);
    private final StoreOrderSettlementService settlements = mock(StoreOrderSettlementService.class);
    private final PosSaleMemberPort members = mock(PosSaleMemberPort.class);
    private final StockPort stock = mock(StockPort.class);
    private final SaleRestrictionPort restrictions = mock(SaleRestrictionPort.class);
    private StoreOrderServiceImpl service;
    private OrdSubOrder inserted;
    private final List<OrdItem> insertedItems = new ArrayList<>();

    @BeforeEach
    void wire() {
        service = new StoreOrderServiceImpl(orders, subOrders, items, mock(InvoiceDataFillMapper.class), goods, pricing,
                ownership, numbers, none(InvoicePort.class), tx, settlements);
        ReflectionTestUtils.setField(service, "posMembers", members);
        ReflectionTestUtils.setField(service, "stock", stock);
        ReflectionTestUtils.setField(service, "cashSteps", ai.neargo.shop.CashStepsFixture.taiwan());
        ReflectionTestUtils.setField(service, "saleRestrictions", restrictions);
        ReflectionTestUtils.setField(service, "lineDelivery", mock(OrderLineDelivery.class));
        ReflectionTestUtils.setField(service, "benefits", mock(OrderBenefitPort.class));
        ReflectionTestUtils.setField(service, "posFacts", mock(PosActivitySaleMapper.class));
        when(numbers.withReservation(any(), any())).thenAnswer(a -> ((Supplier<?>) a.getArgument(1)).get());
        var today = LocalDate.now();
        var reserved = new ReservedDocumentNumber(DocumentType.TRADE_SUBORDER, today,
                ai.neargo.shop.numbering.DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER, today, 1));
        when(numbers.takeReserved(DocumentType.TRADE_SUBORDER)).thenReturn(reserved);
        when(ownership.withStoreLock(any(), any(), any(), any())).thenAnswer(a -> ((Supplier<?>) a.getArgument(3)).get());
        when(tx.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(pricing.taxClasses(any(), any())).thenReturn(Map.of());
        when(subOrders.insert(any(OrdSubOrder.class))).thenAnswer(a -> {
            inserted = a.getArgument(0);
            return 1;
        });
        when(items.insert(any(OrdItem.class))).thenAnswer(a -> {
            insertedItems.add(a.getArgument(0));
            return 1;
        });
        // 建单前查重回空（还没插），建好后按号读回刚插的那张
        when(subOrders.selectOne(any())).thenAnswer(a -> inserted);
        when(items.selectList(any())).thenAnswer(a -> insertedItems);
    }

    private static <T> ObjectProvider<T> none(Class<T> type) {
        return new StaticListableBeanFactory().getBeanProvider(type);
    }

    private static SkuSnapshot cream() {
        return new SkuSnapshot("SKU-CREAM", "G-CREAM", "E1", "修護霜", null, null, GoodsTypes.NORMAL, null, 30000, 10, true,
                List.of(), null, null, null, null, null, "S1");
    }

    private static SkuSnapshot service(String sku, long price) {
        return new SkuSnapshot(sku, "G-" + sku, "E1", "剪髮", null, null, "SERVICE", null, price, 0, true,
                List.of(Fulfillments.STORE_VERIFY), null, null, null, null, null, "S1");
    }

    private static CreateCmd industry(String key, String caller, String fulfillment, String memberNo, String buyerUserNo,
            LineCmd... lines) {
        return new CreateCmd(key, key, null, "TWD", List.of(lines), List.of(), null, null, null, memberNo, null,
                new Source(caller, fulfillment, null, null, buyerUserNo), null);
    }

    private static LineCmd line(String batch, String sku, int qty, long amount) {
        return new LineCmd(OrdItem.LINE_SKU, sku, qty, amount / qty, null, null, null, batch, amount);
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class, e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    @Test
    void beautyLineMustMatchStorePrice() {
        when(goods.bookingSnapshot("E1", "S1", "SKU-CUT")).thenReturn(service("SKU-CUT", 80000));
        assertCode(() -> service.create(SCOPE, industry("BTSU-1", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-1", "SKU-CUT", 1, 70000))), ErrorCode.PRICE_CHANGED);
        assertCode(() -> service.create(SCOPE, industry("BTSU-1", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-1", "SKU-CUT", 2, 80000))), ErrorCode.PRICE_CHANGED);
        assertThat(inserted).as("价不符不落单").isNull();

        var view = service.create(SCOPE, industry("BTSU-2", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-2", "SKU-CUT", 2, 160000)));
        assertThat(view.status()).isEqualTo("AWAITING_PAYMENT");
        assertThat(view.totalMinor()).isEqualTo(160000);
        assertThat(List.of(inserted.getCaller(), inserted.getFulfillment(), inserted.getAdmissionKind()))
                .containsExactly(BEAUTY, Fulfillments.STORE_VERIFY, StoreOrderValues.Admission.STORE_SALE);
        assertThat(insertedItems).singleElement().satisfies(i -> {
            assertThat(List.of(i.getSkuNo(), i.getGoodsNo(), i.getTitle(), i.getSourceBatchNo()))
                    .containsExactly("SKU-CUT", "G-SKU-CUT", "剪髮", "BTSL-2");
            assertThat(i.getAmount()).isEqualTo(160000L);
        });
        // 比价与美业取价同源（预约报价），不走零售快照；行业单不锁核心库存
        verify(goods, never()).snapshot(anyList(), anyMap());
        verify(stock, never()).lock(anyString(), anyList());
    }

    @Test
    void beautyMissingSkuRejected() {
        assertCode(() -> service.create(SCOPE, industry("BTSU-3", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                new LineCmd(OrdItem.LINE_SKU, "SKU-GONE", 1, 50000, "已下架的護理", null, null, "BTSL-3", 50000L))),
                ErrorCode.NOT_FOUND);
        // 不自定价：手输金额行也不收
        assertCode(() -> service.create(SCOPE, industry("BTSU-3", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                new LineCmd(OrdItem.LINE_CUSTOM, null, 1, 50000, "加價", null, null, "BTSL-3", 50000L))),
                ErrorCode.BAD_REQUEST);
        assertThat(inserted).isNull();
    }

    @Test
    void buyerUserNoWritten() {
        when(goods.bookingSnapshot("E1", "S1", "SKU-CUT")).thenReturn(service("SKU-CUT", 80000));
        service.create(SCOPE, industry("BTSU-4", BEAUTY, Fulfillments.STORE_VERIFY, null, "U-BUYER",
                line("BTAP-1", "SKU-CUT", 1, 80000)));
        assertThat(inserted.getUserNo()).isEqualTo("U-BUYER");
        verify(members, never()).userOf(any(), any(), any(), any());

        // 柜台会员：照零售会员号换买家 userNo
        inserted = null;
        when(members.userOf("MAIN", "E1", "S1", "M-9")).thenReturn("U-M9");
        service.create(SCOPE, industry("BTSU-5", BEAUTY, Fulfillments.STORE_VERIFY, "M-9", null,
                line("BTSL-5", "SKU-CUT", 1, 80000)));
        assertThat(inserted.getUserNo()).isEqualTo("U-M9");

        inserted = null;
        assertCode(() -> service.create(SCOPE, industry("BTSU-6", BEAUTY, Fulfillments.STORE_VERIFY, "M-9", "U-BUYER",
                line("BTSL-6", "SKU-CUT", 1, 80000))), ErrorCode.BAD_REQUEST);
        assertCode(() -> service.create(SCOPE, new CreateCmd("K-R", "POS-R", "POS", "TWD",
                List.of(new LineCmd(OrdItem.LINE_CUSTOM, null, 1, 100, "x", "TAXABLE", null)), List.of(), null, null, null,
                null, null, new Source(null, null, null, null, "U-BUYER"), null)), ErrorCode.BAD_REQUEST);
        assertThat(inserted).as("零售单不收买家 userNo；会员号与买家二选一").isNull();
    }

    /** 会员没有顾客账号：美业照样结得了，订单不写买家，会员号记进报价事实，付清时据此计数 */
    @Test
    void memberWithoutAccountIsKeptInTheQuoteFacts() {
        var facts = mock(PosActivitySaleMapper.class);
        when(facts.linkLine(any(), any(), org.mockito.ArgumentMatchers.anyLong(), any())).thenReturn(1);
        when(facts.linkQuote(any(), any(), any(), any())).thenReturn(1);
        ReflectionTestUtils.setField(service, "posFacts", facts);
        when(items.insert(any(OrdItem.class))).thenAnswer(a -> {
            OrdItem item = a.getArgument(0);
            item.setId(1L);
            insertedItems.add(item);
            return 1;
        });
        when(goods.bookingSnapshot("E1", "S1", "SKU-CUT")).thenReturn(service("SKU-CUT", 80000));
        service.create(SCOPE, industry("BTSU-L", BEAUTY, Fulfillments.STORE_VERIFY, "M-LEAD", null,
                line("BTSL-L", "SKU-CUT", 1, 80000)));
        assertThat(inserted.getUserNo()).isNull();
        var quote = ArgumentCaptor.forClass(PosActivitySaleMapper.Quote.class);
        verify(facts).insertQuote(quote.capture());
        assertThat(quote.getValue().memberNo()).isEqualTo("M-LEAD");
    }

    @Test
    void foodUnchanged() {
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-A", new SkuSnapshot("SKU-A", "G-A", "E1",
                "Test Tissue", null, null, GoodsTypes.NORMAL, null, 2500, 10, true, List.of(), null, null, null, null, null, "S1")));
        var view = service.create(SCOPE, industry("FSET-1", FOOD, Fulfillments.DINE_IN, null, null,
                line("B1", "SKU-A", 2, 1800), new LineCmd(OrdItem.LINE_SKU, "SKU-GONE", 1, 500, "牛肉麵", null, null, "B2", 500L)));
        // 行业报价照收（不按商品现价比）、查不到的货号按行业品名收
        assertThat(view.totalMinor()).isEqualTo(2300);
        assertThat(insertedItems).extracting(OrdItem::getTitle).containsExactly("Test Tissue", "牛肉麵");
        assertThat(inserted.getUserNo()).isNull();
        verify(goods, never()).bookingSnapshot(any(), any(), any());
        verify(stock, never()).lock(anyString(), anyList());

        inserted = null;
        assertCode(() -> service.create(SCOPE, industry("FSET-2", FOOD, Fulfillments.STORE_VERIFY, null, null,
                line("B1", "SKU-A", 1, 900))), ErrorCode.BAD_REQUEST);
        assertCode(() -> service.create(SCOPE, industry("BTSU-7", BEAUTY, Fulfillments.DINE_IN, null, null,
                line("B1", "SKU-A", 1, 900))), ErrorCode.BAD_REQUEST);
        assertThat(inserted).isNull();
    }

    private static CreateCmd counter(String key) {
        return new CreateCmd(key, "C-" + key, "POS", "TWD", List.of(new LineCmd(OrdItem.LINE_SKU, "SKU-A", 2, 2500, null, null,
                null)), List.of(), null, null, null, null, null, new Source(null, null, null, null, null), null);
    }

    private static SkuSnapshot tissue() {
        return new SkuSnapshot("SKU-A", "G-A", "E1", "Test Tissue", null, null, GoodsTypes.NORMAL, null, 2500, 10, true,
                List.of(), null, null, null, null, null, "S1");
    }

    private Sale sold() {
        var sale = ArgumentCaptor.forClass(Sale.class);
        verify(restrictions).sell(sale.capture());
        org.mockito.Mockito.clearInvocations(restrictions);
        return sale.getValue();
    }

    /** 停售与限量（TDD-限量与临时停售 §2.4）：柜台单拦；离线只计；按门店现价的行业单实物拦、服务只计；行业自己报价的不再计 */
    /** 后付外带另建一张收款单：自取的收，外送的不收 */
    @Test
    void foodTakesPickupBillsButNoDeliveries() {
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of());
        assertCode(() -> service.create(SCOPE, industry("FSET-D", FOOD, Fulfillments.MERCHANT_DELIVERY, null, null,
                new LineCmd(OrdItem.LINE_SKU, "SKU-GONE", 1, 500, "牛肉麵", null, null, "B1", 500L))),
                ErrorCode.BAD_REQUEST);
        var view = service.create(SCOPE, industry("FSET-P", FOOD, Fulfillments.STORE_PICKUP, null, null,
                new LineCmd(OrdItem.LINE_SKU, "SKU-GONE", 1, 500, "牛肉麵", null, null, "B1", 500L)));
        assertThat(view.totalMinor()).isEqualTo(500);
        assertThat(inserted.getFulfillment()).isEqualTo(Fulfillments.STORE_PICKUP);
    }

    @Test
    void saleRestrictionsFollowWhoStillCanRefuse() {
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-A", tissue()));
        when(stock.lock(anyString(), anyList())).thenReturn(List.of());
        service.create(SCOPE, counter("K-1"));
        var sale = sold();
        assertThat(List.of(sale.entityNo(), sale.storeNo(), sale.storeOrderNo()))
                .containsExactly("E1", "S1", inserted.getStoreOrderNo());
        assertThat(sale.lines()).containsExactly(new SaleRestrictionPort.Line("SKU-A", "Test Tissue", 2));

        inserted = null;
        insertedItems.clear();
        Instant then = Instant.now().minusSeconds(3600);
        service.importOffline(SCOPE, new StoreOrderService.OfflineImportCmd("K-O", "OFF-1", "L-1", "DEV-1", "STAFF-9", then,
                "TWD", 2500, null, false, null,
                List.of(new StoreOrderService.OfflineLine("SKU-A", "Test Tissue", 1, 2500, 0, false, null))));
        sale = sold();
        assertThat(sale.lines()).as("货已经拿走").containsExactly(new SaleRestrictionPort.Line("SKU-A", "Test Tissue", 1, false));
        assertThat(sale.soldAt()).as("按成交时刻").isEqualTo(then);

        inserted = null;
        insertedItems.clear();
        when(goods.bookingSnapshot("E1", "S1", "SKU-CUT")).thenReturn(service("SKU-CUT", 80000));
        when(goods.bookingSnapshot("E1", "S1", "SKU-CREAM")).thenReturn(cream());
        service.create(SCOPE, industry("BTSU-9", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-9", "SKU-CUT", 1, 80000), line("BTGL-9", "SKU-CREAM", 2, 60000)));
        assertThat(sold().lines()).as("服务可能已经做完，商品还没交出去").containsExactly(
                new SaleRestrictionPort.Line("SKU-CUT", "剪髮", 1, false),
                new SaleRestrictionPort.Line("SKU-CREAM", "修護霜", 2, true));

        inserted = null;
        insertedItems.clear();
        service.create(SCOPE, industry("FSET-9", FOOD, Fulfillments.DINE_IN, null, null, line("B1", "SKU-A", 1, 900)));
        verify(restrictions, never()).sell(any());
    }

    @Test
    void refusedSaleNeverReachesStock() {
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-A", tissue()));
        org.mockito.Mockito.doThrow(BizException.of(ErrorCode.GOODS_SALE_PAUSED, "Test Tissue")).when(restrictions).sell(any());
        assertCode(() -> service.create(SCOPE, counter("K-2")), ErrorCode.GOODS_SALE_PAUSED);
        verify(stock, never()).lock(anyString(), anyList());
    }

    /** 虚拟商品没人能发：柜台收银、行业门店单、离线补传建单时就拒绝，不落单 */
    @Test
    void virtualGoodsAreRefusedBeforeAnyOrderIsWritten() {
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-V", virtual("SKU-V", 2500)));
        when(goods.bookingSnapshot("E1", "S1", "SKU-V")).thenReturn(virtual("SKU-V", 2500));
        assertCode(() -> service.create(SCOPE, new CreateCmd("K-V", "POS-V", "POS", "TWD",
                List.of(new LineCmd(OrdItem.LINE_SKU, "SKU-V", 1, 2500, null, null, null)), List.of(), null, null, null,
                null, null, new Source(null, null, null, null, null), null)), ErrorCode.GOODS_KIND_NOT_SELLABLE);
        assertCode(() -> service.create(SCOPE, industry("FSET-V", FOOD, Fulfillments.DINE_IN, null, null,
                line("B1", "SKU-V", 1, 2500))), ErrorCode.GOODS_KIND_NOT_SELLABLE);
        assertCode(() -> service.create(SCOPE, industry("BTSU-V", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-V", "SKU-V", 1, 2500))), ErrorCode.GOODS_KIND_NOT_SELLABLE);
        assertThatThrownBy(() -> service.importOffline(SCOPE, new StoreOrderService.OfflineImportCmd("K-OV", "OFF-V",
                "L-V", "DEV-1", "STAFF-9", Instant.now(), "TWD", 2500, null, false, null,
                List.of(new StoreOrderService.OfflineLine("SKU-V", "話費", 1, 2500, 0, false, null)))))
                .isInstanceOfSatisfying(BizDetailedException.class,
                        e -> assertThat(e.details()).containsEntry("reason", "OFFLINE_ORDER_LINE_UNSUPPORTED"));
        assertThat(inserted).isNull();
    }

    private static SkuSnapshot virtual(String sku, long price) {
        return new SkuSnapshot(sku, "G-" + sku, "E1", "話費", null, null, GoodsTypes.VIRTUAL, null, price, 10, true,
                List.of(), null, null, null, null, null, "S1");
    }

    @Test
    void policyTableDecidesDeliveryAtCheckout() {
        assertThat(StoreOrderIndustryPolicy.deliveredAtCheckout(StoreOrderValues.Caller.RETAIL, null)).isTrue();
        assertThat(StoreOrderIndustryPolicy.deliveredAtCheckout(FOOD, Fulfillments.DINE_IN)).isTrue();
        // 后付外带的收款单：付清只代表钱收了，取餐看原单
        assertThat(StoreOrderIndustryPolicy.deliveredAtCheckout(FOOD, Fulfillments.STORE_PICKUP)).isTrue();
        assertThat(StoreOrderIndustryPolicy.deliveredAtCheckout(BEAUTY, Fulfillments.STORE_VERIFY)).isTrue();
        assertThat(StoreOrderIndustryPolicy.deliveredAtCheckout(StoreOrderValues.Caller.RETAIL, Fulfillments.STORE_VERIFY))
                .isFalse();
        assertThat(StoreOrderIndustryPolicy.deliveredAtCheckout(BEAUTY, Fulfillments.DINE_IN)).isFalse();
        // 退完还核心库存：零售，与会随单卖零售商品的行业；还哪几行再按行判
        var sub = new OrdSubOrder();
        sub.setAdmissionKind(StoreOrderValues.Admission.STORE_SALE);
        for (var caller : List.of(StoreOrderValues.Caller.RETAIL, FOOD, BEAUTY)) {
            sub.setCaller(caller);
            assertThat(StoreOrderGate.restoresCoreStock(sub)).as(caller).isEqualTo(!FOOD.equals(caller));
        }
        for (var type : List.of(GoodsTypes.NORMAL, GoodsTypes.FRESH, GoodsTypes.SERVICE)) {
            var line = new OrdItem();
            line.setLineKind(OrdItem.LINE_SKU);
            line.setCategoryType(type);
            assertThat(StoreOrderIndustryPolicy.coreStock(StoreOrderValues.Caller.RETAIL, line)).as(type)
                    .isEqualTo(!GoodsTypes.SERVICE.equals(type));
            assertThat(StoreOrderIndustryPolicy.coreStock(FOOD, line)).as(type).isFalse();
            assertThat(StoreOrderIndustryPolicy.coreStock(BEAUTY, line)).as(type).isEqualTo(!GoodsTypes.SERVICE.equals(type));
        }
    }

    /** 5.46：零售单里的服务不占库存；实物、种类为空的旧商品照占。停售与限量仍拦每一行（TDD-限量与临时停售 AC1） */
    @Test
    void retailServiceLinesLeaveStockAlone() {
        var untyped = new SkuSnapshot("SKU-OLD", "G-OLD", "E1", "舊商品", null, null, null, null, 500, 10, true, List.of(),
                null, null, null, null, null, "S1");
        when(goods.snapshot(anyList(), anyMap())).thenReturn(Map.of("SKU-CUT", service("SKU-CUT", 80000),
                "SKU-A", tissue(), "SKU-OLD", untyped));
        when(stock.lock(anyString(), anyList())).thenReturn(List.of());
        service.create(SCOPE, retail("K-MIX", retailLine("SKU-CUT", 1, 80000), retailLine("SKU-A", 2, 2500),
                retailLine("SKU-OLD", 1, 500)));
        verify(stock).lock(eq(inserted.getStoreOrderNo()), org.mockito.ArgumentMatchers.argThat(needs -> needs.stream()
                .map(StockPort.SkuQty::skuNo).toList().equals(List.of("SKU-A", "SKU-OLD"))));
        assertThat(sold().lines()).extracting(SaleRestrictionPort.Line::enforce).containsExactly(true, true, true);

        org.mockito.Mockito.clearInvocations(stock);
        inserted = null;
        insertedItems.clear();
        service.create(SCOPE, retail("K-CUT", retailLine("SKU-CUT", 1, 80000)));
        verify(stock, never()).lock(anyString(), anyList());
    }

    /** 5.46：零售单退完只还当初占过的行，服务行不多还 */
    @Test
    void refundRestoresOnlyLinesThatHeldStock() {
        var offline = mock(OfflinePaymentMapper.class);
        var settlement = new StoreOrderSettlementServiceImpl(orders, subOrders, offline, mock(EventPublisher.class),
                none(PaidCollectionPort.class), none(InvoicePort.class), tx);
        ReflectionTestUtils.setField(settlement, "itemLines", items);
        ReflectionTestUtils.setField(settlement, "stock", stock);
        ReflectionTestUtils.setField(settlement, "serviceRefunds", mock(ServiceLineRefunds.class));
        var sub = unpaid("OS9");
        for (var type : new String[] {GoodsTypes.SERVICE, GoodsTypes.NORMAL, null}) {
            var line = new OrdItem();
            line.setId((long) insertedItems.size() + 1);
            line.setLineKind(OrdItem.LINE_SKU);
            line.setSkuNo("SKU-" + type);
            line.setQty(1);
            line.setCategoryType(type);
            insertedItems.add(line);
        }
        ReflectionTestUtils.invokeMethod(settlement, "restoreStock", sub);
        verify(stock).restoreSale(anyString(), eq("OS9"), eq(List.of(new StockPort.SkuQty("SKU-NORMAL", 1, "S1"),
                new StockPort.SkuQty("SKU-null", 1, "S1"))));
    }

    /** 5.45：收款单确认没有了才取消并放回库存；支付服务拒绝、没应答、还有开着的，都不取消 */
    @Test
    void cancelWaitsForAClearAnswerAboutOpenCollections() {
        var collections = mock(ai.neargo.shop.spi.pay.OpenCollectionPort.class);
        var writer = mock(TradeStatusWriter.class);
        var benefits = mock(OrderBenefitPort.class);
        ReflectionTestUtils.setField(service, "openCollections", new StaticListableBeanFactory(Map.of("c", collections))
                .getBeanProvider(ai.neargo.shop.spi.pay.OpenCollectionPort.class));
        ReflectionTestUtils.setField(service, "terminalPayments",
                none(ai.neargo.shop.trade.service.StoreTerminalPaymentService.class));
        ReflectionTestUtils.setField(service, "statusWriter", writer);
        ReflectionTestUtils.setField(service, "events", mock(EventPublisher.class));
        ReflectionTestUtils.setField(service, "counterQuotes",
                mock(ai.neargo.shop.trade.mapper.TradeMappers.PriceQuoteMapper.class));
        ReflectionTestUtils.setField(service, "benefits", benefits);
        inserted = unpaid("OS8");
        when(collections.voidOpen("S1", "OS8", "U1"))
                .thenThrow(new IllegalStateException("controlled pay timeout"))
                .thenThrow(BizException.of(ErrorCode.PAY_FORBIDDEN))
                .thenReturn(false, true);
        assertThatThrownBy(() -> service.cancel(SCOPE, "OS8", "x")).isInstanceOf(IllegalStateException.class);
        assertCode(() -> service.cancel(SCOPE, "OS8", "x"), ErrorCode.PAY_FORBIDDEN);
        assertCode(() -> service.cancel(SCOPE, "OS8", "x"), ErrorCode.STORE_ORDER_COLLECTION_PENDING);
        org.mockito.Mockito.verifyNoInteractions(writer, stock);

        when(writer.order(eq(inserted), eq(OrderEvent.CANCEL), any(), any(), any(), any())).thenReturn(new Fired<>(
                OrderStatus.WAIT_PAY, OrderStatus.CANCELLED, OrderEvent.CANCEL, Actor.MERCHANT, List.of()));
        service.cancel(SCOPE, "OS8", "x");
        verify(stock).release("OS8");
    }

    private static OrdSubOrder unpaid(String no) {
        var sub = new OrdSubOrder();
        sub.setId(8L);
        sub.setTenantNo("MAIN");
        sub.setStoreOrderNo(no);
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setCaller(StoreOrderValues.Caller.RETAIL);
        sub.setAdmissionKind(StoreOrderValues.Admission.STORE_SALE);
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setCurrency("TWD");
        sub.setPayAmount(3000L);
        return sub;
    }

    private static LineCmd retailLine(String sku, int qty, long price) {
        return new LineCmd(OrdItem.LINE_SKU, sku, qty, price, null, null, null);
    }

    private static CreateCmd retail(String key, LineCmd... lines) {
        return new CreateCmd(key, "C-" + key, "POS", "TWD", List.of(lines), List.of(), null, null, null, null, null,
                new Source(null, null, null, null, null), null);
    }

    /** 服务单里随单卖的实物：建单只锁实物行，服务行不碰库存；缺货整张不建（TDD-美业随单买商品） */
    @Test
    void goodsSoldWithServicesLockCoreStock() {
        when(goods.bookingSnapshot("E1", "S1", "SKU-CUT")).thenReturn(service("SKU-CUT", 80000));
        when(goods.bookingSnapshot("E1", "S1", "SKU-CREAM")).thenReturn(cream());
        when(stock.lock(anyString(), anyList())).thenReturn(List.of());
        var view = service.create(SCOPE, industry("BTSU-G1", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-1", "SKU-CUT", 1, 80000), line("BTGL-1", "SKU-CREAM", 2, 60000)));
        assertThat(view.totalMinor()).isEqualTo(140000);
        verify(stock).lock(anyString(), org.mockito.ArgumentMatchers.argThat(items -> items.size() == 1
                && items.getFirst().skuNo().equals("SKU-CREAM") && items.getFirst().qty() == 2));

        // 只有服务的单照旧不碰库存
        org.mockito.Mockito.clearInvocations(stock);
        inserted = null;
        insertedItems.clear();
        service.create(SCOPE, industry("BTSU-G2", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-2", "SKU-CUT", 1, 80000)));
        verify(stock, never()).lock(anyString(), anyList());

        inserted = null;
        insertedItems.clear();
        when(stock.lock(anyString(), anyList()))
                .thenThrow(new ai.neargo.shop.product.port.StockPortImpl.PartialLockException(List.of("SKU-CREAM")));
        assertCode(() -> service.create(SCOPE, industry("BTSU-G3", BEAUTY, Fulfillments.STORE_VERIFY, null, null,
                line("BTSL-3", "SKU-CUT", 1, 80000), line("BTGL-3", "SKU-CREAM", 2, 60000))),
                ErrorCode.STOCK_SHORT_ITEMS);
    }

    /** R14：新美业单是 STORE_SALE（不是旧的柜台 MANUAL_OFFLINE），付清落 COMPLETED，ORDER_PAID / SUB_ORDER_PAID 照发 */
    @Test
    void beautyPaidInFullCompletesAndStillPublishesPaidEvents() {
        var offline = mock(OfflinePaymentMapper.class);
        var events = mock(EventPublisher.class);
        var writer = mock(TradeStatusWriter.class);
        var settlement = new StoreOrderSettlementServiceImpl(orders, subOrders, offline, events,
                none(PaidCollectionPort.class), none(InvoicePort.class), tx);
        settlement.setStatusWriter(writer);
        var units = mock(FulfillmentUnitMapper.class);
        settlement.setDeliveries(new OrderLineDelivery(
                mock(ai.neargo.shop.trade.order.mapper.OrderItemMapper.class), units));
        ReflectionTestUtils.setField(settlement, "posMembers", members);
        ReflectionTestUtils.setField(settlement, "posFacts", mock(PosActivitySaleMapper.class));
        ReflectionTestUtils.setField(settlement, "stock", stock);
        var sub = new OrdSubOrder();
        sub.setId(7L);
        sub.setTenantNo("MAIN");
        sub.setStoreOrderNo("OS9");
        sub.setEntityNo("E1");
        sub.setStoreNo("S1");
        sub.setCaller(BEAUTY);
        sub.setAdmissionKind(StoreOrderValues.Admission.STORE_SALE);
        sub.setFulfillment(Fulfillments.STORE_VERIFY);
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        sub.setCurrency("TWD");
        sub.setPayAmount(80000L);
        inserted = sub;
        when(offline.sumRecordedOfOrder("MAIN", "E1", "S1", "OS9", "TWD")).thenReturn(80000L);
        var context = ArgumentCaptor.forClass(OrderContext.class);
        when(writer.order(eq(sub), eq(OrderEvent.PAID), eq(Actor.SYSTEM), any(), any(), context.capture()))
                .thenReturn(new Fired<>(OrderStatus.WAIT_PAY, OrderStatus.COMPLETED, OrderEvent.PAID, Actor.SYSTEM, List.of()));

        var record = new ai.neargo.shop.trade.payment.OfflineReceipt();
        record.setEntityNo("E1");
        record.setStoreNo("S1");
        record.setOrderNo("OS9");
        record.setCurrency("TWD");
        record.setAmountMinor(80000L);
        settlement.afterOfflineRecorded(record, null, Instant.now());

        assertThat(context.getValue().deliveredAtCheckout()).as("付清即交付 → COMPLETED").isTrue();
        var published = ArgumentCaptor.forClass(ai.neargo.shop.event.DomainEvent.class);
        verify(events, org.mockito.Mockito.atLeastOnce()).publish(published.capture());
        assertThat(published.getAllValues()).extracting(Object::getClass).contains(OrderEvents.OrderPaid.class,
                OrderEvents.SubOrderPaid.class, OrderEvents.StoreOrderPaid.class);
        assertThat(published.getAllValues()).filteredOn(OrderEvents.StoreOrderPaid.class::isInstance)
                .singleElement().extracting(e -> ((OrderEvents.StoreOrderPaid) e).caller()).isEqualTo(BEAUTY);
        org.mockito.Mockito.verifyNoInteractions(units); // 行业的单由行业库记交付
    }
}

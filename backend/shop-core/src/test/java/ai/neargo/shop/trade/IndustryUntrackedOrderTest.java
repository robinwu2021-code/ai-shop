package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.numbering.DocumentNumberFormatter;
import ai.neargo.shop.numbering.DocumentType;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Branch;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Leaf;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Progress;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.WithdrawalReceipt;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.WithdrawalStatus;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort.State;
import ai.neargo.shop.spi.marketing.AttributionPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Component;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Kind;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.AdmissionPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.spi.user.UserQueryPort;
import ai.neargo.shop.spi.user.UserScopeFactsPort;
import ai.neargo.shop.trade.dto.PricingPreparation.Prepared;
import ai.neargo.shop.trade.dto.PricingQuoteCommands;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.entity.OrdCreateIntent;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import ai.neargo.shop.trade.order.mapper.OrderItemMapper;
import ai.neargo.shop.trade.order.mapper.OrderStatusLogMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.service.CloseRuleService;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.service.PricingCheckoutService;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.PricingSourceService;
import ai.neargo.shop.trade.service.impl.IndustryOrderServiceImpl;
import ai.neargo.shop.trade.service.impl.PurchaseLimitGuard;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 不记库存的菜不占库存、库存 0 也能下单；记库存的照旧占、照旧拦（交接清单 X15）。 */
class IndustryUntrackedOrderTest {
    private static final PricingSourceRef CART = new PricingSourceRef("FOOD", "CART", "C", 1, null, null);
    private static final Identity STAFF = new Identity("MAIN", "E", "S", "U", "STAFF");
    private static final Identity GUEST = new Identity("MAIN", "E", "S", "U", "U");

    @ParameterizedTest
    @EnumSource(Mode.class)
    void anUntrackedOrderIsPlacedWithoutAskingTheInventory(Mode mode) {
        var f = new Fixture(mode, dish("NOODLE"));

        var result = f.service.placeForDiningRoom(f.command, "K");

        assertThat(result.status()).isEqualTo("WAIT_PAY");
        assertThat(f.binding.get().getStatus()).isEqualTo(mode == Mode.POSTPAY ? "ACCEPTED" : "BOUND");
        assertThat(f.intent.get().getStockNeedsJson()).isEqualTo("[]");
        verifyNoInteractions(f.pieces, f.plans);
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    void onlyTheTrackedDishOfAMixedOrderIsReserved(Mode mode) {
        var f = new Fixture(mode, dish("NOODLE"), drink("BEER"));

        f.service.placeForDiningRoom(f.command, "K");

        verify(f.pieces).reserve(f.stock, List.of(new InventoryReservationPort.Line("BEER", "S", 1, f.subNo)), 900,
                mode == Mode.POSTPAY ? 3 : 2);
        assertThat(f.intent.get().getStockNeedsJson()).contains("BEER").doesNotContain("NOODLE");
    }

    /** 意图与来源绑定是交易表，由交易库的事务管理器一起回滚；主库分开时不能留下只有意图的半张单 */
    @Test
    void aFailedPlacementRollsTheTradeTransactionBack() {
        var f = new Fixture(Mode.POSTPAY, dish("NOODLE"));
        when(f.bindings.insert(any(OrdIndustryOrderSource.class))).thenThrow(new IllegalStateException("写不进去"));

        assertThatThrownBy(() -> f.service.placeForDiningRoom(f.command, "K")).hasMessage("写不进去");

        assertThat(f.intent.get()).isNotNull();
        verify(f.manager).rollback(any());
    }

    /** 清单里可以没有不记库存的菜；记库存的少了一道照旧拒绝 */
    @Test
    void aPlanMayLeaveOutOnlyUntrackedDishes() {
        var f = new Fixture(Mode.POSTPAY, dish("NOODLE"), drink("BEER"));
        var plan = f.plan("BEER");

        var result = f.service.placeForDiningRoom(f.command, "K");

        assertThat(result.inventoryPlan()).isEqualTo(plan);
        verify(f.plans).reserve(plan, 900, 3);
        verify(f.plans).acceptUnpaid(f.stock);
        verifyNoInteractions(f.pieces);

        var missing = new Fixture(Mode.POSTPAY, drink("COLA"), drink("BEER"));
        missing.plan("BEER");
        assertCode(() -> missing.service.placeForDiningRoom(missing.command, "K"), ErrorCode.PRICING_OWNER_UNSUPPORTED);
        verifyNoInteractions(missing.plans);
    }

    /** 后付的优惠在结帐时一次算：点菜单的报价带了优惠就拒，否则会折两次 */
    @Test
    void aPostpayBatchCannotCarryBenefits() {
        var f = new Fixture(Mode.POSTPAY, dish("NOODLE"));
        var plain = f.quote;
        when(f.checkout.revalidateStaff(any(Prepared.class), any(), any(), any())).thenReturn(
                new PricingCheckoutPort.QuoteVO(plain.quoteNo(), plain.status(), plain.expiresAt(),
                        plain.sourceVersion(), plain.sourceHash(),
                        plain.currency(), plain.lines(), plain.totals(), plain.confirmationDigest(), List.of(), null));
        when(f.quotes.get(any(), any())).thenReturn(new PricingQuoteCommands.QuoteVO("PQ", "READY", plain.expiresAt(),
                "a".repeat(64), "b".repeat(64), "c".repeat(64), "{}", "{}", "{}", "{\"benefits\":{}}", null));

        assertCode(() -> f.service.placeForDiningRoom(f.command, "K"), ErrorCode.PRICING_OWNER_UNSUPPORTED);
        verifyNoInteractions(f.pieces, f.plans);
        assertThat(f.binding.get()).isNull();
    }

    /** 套餐、按重量卖的菜本来一定要有清单；整单都不记库存时没有清单也能下 */
    @Test
    void anUntrackedSetNeedsNoPlanButATrackedOneStillDoes() {
        var set = new Fixture(Mode.POSTPAY, dish("SET"), included("SOUP", false), included("BREAD", false));
        set.service.placeForDiningRoom(set.command, "K");
        assertThat(set.binding.get().getStatus()).isEqualTo("ACCEPTED");
        verifyNoInteractions(set.pieces, set.plans);

        var tracked = new Fixture(Mode.POSTPAY, dish("SET"), included("SOUP", false), included("COLA", true));
        assertCode(() -> tracked.service.placeForDiningRoom(tracked.command, "K"),
                ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 库存服务说不够，等于没占到：撤回清单要能成，不能因为「没有这张单」停在恢复中 */
    @ParameterizedTest
    @EnumSource(Mode.class)
    void aRefusedPlanIsWithdrawnAndTheIntentReleased(Mode mode) {
        var f = new Fixture(mode, drink("BEER"));
        var plan = f.plan("BEER");
        when(f.plans.reserve(any(), anyLong(), anyInt())).thenThrow(BizException.of(ErrorCode.STOCK_SHORT_ITEMS));
        when(f.plans.releaseTo(any(), any(), any(), any())).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
        assertCode(() -> f.service.placeForDiningRoom(f.command, "K"), ErrorCode.STOCK_SHORT_ITEMS);

        var cancelled = f.service.cancelForStore(f.command, "K", Fulfillments.DINE_IN);

        assertThat(cancelled.status()).isEqualTo("RELEASED");
        assertThat(f.intent.get().getStatus()).isEqualTo(OrdCreateIntent.RELEASED);
        verify(f.plans).withdraw(plan, "INTENT_CANCEL:" + f.orderNo, mode == Mode.POSTPAY ? 3 : 2);
        assertCode(() -> f.service.placeForDiningRoom(f.command, "K"), ErrorCode.CONFLICT);
    }

    /** 一次下单只备两次：开头一次，占完库存再现查一次，两次各核对一遍报价 */
    @ParameterizedTest
    @EnumSource(Mode.class)
    void thePricesAreReadAgainOnlyAfterTheStockIsHeld(Mode mode) {
        var f = new Fixture(mode, drink("BEER"));
        f.service.placeForDiningRoom(f.command, "K");

        var order = inOrder(f.preparations, f.checkout, f.pieces);
        order.verify(f.preparations).staff(any(), any());
        order.verify(f.checkout).revalidateStaff(f.before, "STAFF", "PQ", "a".repeat(64));
        order.verify(f.pieces).reserve(any(), any(), anyLong(), anyInt());
        order.verify(f.preparations).confirmStaff(any(), any(), eq("c".repeat(64)));
        order.verify(f.checkout).revalidateStaff(f.after, "STAFF", "PQ", "a".repeat(64));
        verifyNoMoreInteractions(f.preparations, f.checkout);
    }

    /** 顾客自己下的也一样：现查那次仍要带着他的凭据 */
    @Test
    void aGuestsPricesAreReadAgainOnlyAfterTheStockIsHeld() {
        var f = new Fixture(Mode.PREPAY, GUEST, drink("BEER"));
        f.service.placeForService(f.command, "K", Fulfillments.DINE_IN, false);

        var guest = f.command.credentials();
        var order = inOrder(f.preparations, f.checkout, f.pieces);
        order.verify(f.preparations).customer(CART, guest);
        order.verify(f.checkout).revalidateCustomer(f.before, guest, "PQ", "a".repeat(64));
        order.verify(f.pieces).reserve(any(), any(), anyLong(), anyInt());
        order.verify(f.preparations).confirmCustomer(CART, guest, "c".repeat(64));
        order.verify(f.checkout).revalidateCustomer(f.after, guest, "PQ", "a".repeat(64));
        verifyNoMoreInteractions(f.preparations, f.checkout);
    }

    /** 占完库存才发现价变了：不落单，取消后占到的整件、按清单占的料都放回；不记库存的没占过，也不去问库存 */
    @ParameterizedTest
    @CsvSource({"POSTPAY,PIECE", "PREPAY,PIECE", "POSTPAY,PLAN", "PREPAY,PLAN", "POSTPAY,NONE", "PREPAY,NONE"})
    void aPriceChangeFoundAfterTheStockIsHeldGivesItBack(Mode mode, String held) {
        var f = new Fixture(mode, "NONE".equals(held) ? dish("NOODLE") : drink("BEER"));
        var plan = "PLAN".equals(held) ? f.plan("BEER") : null;
        when(f.preparations.confirmStaff(any(), any(), any())).thenThrow(BizException.of(ErrorCode.CONFLICT));

        assertCode(() -> f.service.placeForDiningRoom(f.command, "K"), ErrorCode.CONFLICT);
        assertThat(f.binding.get().getStatus()).isEqualTo("PREPARED");
        verify(f.quotes, never()).retain(any(), any(), any());

        assertThat(f.service.cancelForStore(f.command, "K", Fulfillments.DINE_IN).status()).isEqualTo("RELEASED");
        if (plan != null) {
            verify(f.plans).reserve(eq(plan), anyLong(), anyInt());
            verify(f.plans).withdraw(plan, "INTENT_CANCEL:" + f.orderNo, mode == Mode.POSTPAY ? 3 : 2);
        } else if ("PIECE".equals(held)) {
            verify(f.pieces).reserve(any(), any(), anyLong(), anyInt());
            verify(f.pieces).cancelAll(f.stock);
        } else {
            verifyNoInteractions(f.pieces, f.plans);
        }
    }

    /** 没向库存要过东西的单，取消时也不去问库存 */
    @Test
    void anUntrackedIntentIsReleasedWithoutTheInventory() {
        var f = new Fixture(Mode.PREPAY, dish("NOODLE"));
        when(f.quotes.retain(any(), any(), any())).thenThrow(new IllegalStateException("database"));
        assertThatThrownBy(() -> f.service.placeForDiningRoom(f.command, "K"))
                .isInstanceOf(IllegalStateException.class);

        assertThat(f.service.cancelForStore(f.command, "K", Fulfillments.DINE_IN).status()).isEqualTo("RELEASED");
        verifyNoInteractions(f.pieces, f.plans);
    }

    /** 顾客自己下的堂食单，被拒后也能取消；换一份请求照旧认不出来 */
    @Test
    void aGuestCancelsTheirOwnDineInIntent() {
        var f = new Fixture(Mode.PREPAY, GUEST, drink("BEER"));
        doThrow(BizException.of(ErrorCode.STOCK_SHORT_ITEMS)).when(f.pieces)
                .reserve(any(), any(), anyLong(), anyInt());
        assertCode(() -> f.service.placeForService(f.command, "K", Fulfillments.DINE_IN, false),
                ErrorCode.STOCK_SHORT_ITEMS);
        var other = new Command(GUEST, CART, f.command.credentials(), "OTHER", "a".repeat(64), Mode.PREPAY, "H5");
        assertCode(() -> f.service.cancel(other, "K"), ErrorCode.CONFLICT);

        assertThat(f.service.cancel(f.command, "K").status()).isEqualTo("RELEASED");
        verify(f.pieces).cancelAll(f.stock);
        verify(f.pieces, never()).acceptUnpaid(any());
    }

    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private record Dish(String sku, Kind kind, boolean tracked) {
        String component() { return String.format("%64s", Integer.toHexString(sku.hashCode())).replace(' ', '0'); }
        String line() { return kind == Kind.MAIN && !"SET".equals(sku) ? "LINE_" + sku : "LINE_SET"; }
    }

    private static Dish dish(String sku) { return new Dish(sku, Kind.MAIN, false); }

    private static Dish drink(String sku) { return new Dish(sku, Kind.MAIN, true); }

    private static Dish included(String sku, boolean tracked) { return new Dish(sku, Kind.BUNDLE_INCLUDED, tracked); }

    /** 一张堂食单，每道菜一份 100；库存服务的替身照要求回执 */
    private static final class Fixture {
        final InventoryReservationPort pieces = mock(InventoryReservationPort.class);
        final InventoryDemandPlanPort plans = mock(InventoryDemandPlanPort.class);
        final PricingSourceService sources = mock(PricingSourceService.class);
        final PriceQuoteService quotes = mock(PriceQuoteService.class);
        final PricingCheckoutService checkout = mock(PricingCheckoutService.class);
        final PricingPreparationService preparations = mock(PricingPreparationService.class);
        /** 占库存前备好的，与占完之后重新读出来的：内容相同，但不是同一份 */
        Prepared before, after;
        PricingCheckoutPort.QuoteVO quote;
        final AtomicReference<OrdCreateIntent> intent = new AtomicReference<>();
        final IndustryOrderSourceMapper bindings = mock(IndustryOrderSourceMapper.class);
        final PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        final AtomicReference<OrdIndustryOrderSource> binding = new AtomicReference<>();
        final List<Dish> dishes;
        final Command command;
        final String orderNo = DocumentNumberFormatter.format(DocumentType.TRADE_ORDER, DAY, 1);
        final String subNo = DocumentNumberFormatter.format(DocumentType.TRADE_SUBORDER, DAY, 1);
        final InventoryReservationPort.Scope stock = new InventoryReservationPort.Scope("MAIN", "E", orderNo);
        final IndustryOrderServiceImpl service;
        private static final LocalDate DAY = LocalDate.of(2026, 12, 23);

        Fixture(Mode mode, Dish... dishes) {
            this(mode, STAFF, dishes);
        }

        Fixture(Mode mode, Identity identity, Dish... dishes) {
            this.dishes = List.of(dishes);
            boolean staff = identity == STAFF;
            command = new Command(identity, CART, staff ? null : new Credentials("SESSION", "secret", "U"), "PQ",
                    "a".repeat(64), mode, staff ? "B_APP" : "H5");
            service = service(staff);
            ReflectionTestUtils.setField(service, "stockAuthority", "INVENTORY");
            service.demandPlanProviders(provider(plans));
            pieces();
        }

        /** 来源给的清单只有这几道菜 */
        Plan plan(String... skus) {
            var branches = Arrays.stream(skus).map(sku -> new Branch(drink(sku).component(), subNo, "S",
                    "FINISHED_SKU", BigDecimal.ONE, "EA",
                    List.of(new Leaf("LEAF_" + sku, sku, BigDecimal.ONE, "EA", "e".repeat(64))))).toList();
            var plan = new Plan(stock, "DPLAN", InventoryDemandPlanFacts.hash(new Plan(stock, "DPLAN", null, branches)),
                    branches);
            when(sources.demandPlan(command, orderNo, subNo)).thenReturn(plan);
            when(plans.reserve(eq(plan), anyLong(), anyInt()))
                    .thenAnswer(call -> receipt(plan, "HELD", call.getArgument(2)));
            when(plans.acceptUnpaid(stock)).thenReturn(receipt(plan, "ACCEPTED_UNPAID", 3));
            when(plans.withdraw(eq(plan), anyString(), anyInt())).thenAnswer(call -> new WithdrawalReceipt(stock,
                    "DPLAN", plan.planHash(), call.getArgument(1), WithdrawalStatus.WITHDRAWN_ABSENT, "R"));
            return plan;
        }

        private InventoryDemandPlanPort.Receipt receipt(Plan plan, String status, int lifecycle) {
            return new InventoryDemandPlanPort.Receipt(stock, plan.planNo(), plan.planHash(), status, lifecycle, null,
                    plan.branches().stream().flatMap(b -> b.leaves().stream().map(l -> new Progress(l.leafRef(),
                            b.sourceComponentRef(), subNo, b.kind(), l.itemRef(), l.quantity(), BigDecimal.ZERO,
                            BigDecimal.ZERO, l.unit(), l.definitionHash(), null, null, null, null, "UNKNOWN")))
                            .toList());
        }

        private void pieces() {
            var held = new ArrayList<InventoryReservationPort.ReservedLine>();
            when(pieces.reserve(any(), any(), anyLong(), anyInt())).thenAnswer(call -> {
                List<InventoryReservationPort.Line> lines = call.getArgument(1);
                lines.forEach(l -> held.add(
                        new InventoryReservationPort.ReservedLine(l.skuNo(), l.qty(), l.fulfillmentRef())));
                return new InventoryReservationPort.Snapshot(stock, "R", State.HELD, call.getArgument(3), false, held);
            });
            when(pieces.acceptUnpaid(stock)).thenAnswer(call -> new InventoryReservationPort.Snapshot(stock, "R",
                    State.ACCEPTED_UNPAID, 3, false, held));
            when(pieces.cancelAll(stock)).thenReturn(
                    new InventoryReservationPort.Snapshot(stock, "R", State.RELEASED, 2, false, List.of()));
        }

        private IndustryOrderServiceImpl service(boolean staff) {
            var scope = new Scope("MAIN", "E", "S");
            var units = dishes.stream().collect(Collectors.toMap(d -> d, Fixture::unit));
            var snapshot = PricingSourceFacts.freeze(scope, staff ? null : "H5_SESSION", CART, staff ? "POS" : "H5",
                    "b".repeat(64), dishes.stream().map(d -> new Component(d.kind(), units.get(d))).toList());
            before = new Prepared(snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64));
            after = new Prepared(snapshot, null, null, null, Instant.now().plusSeconds(240), "c".repeat(64));
            when(preparations.staff(scope, CART)).thenReturn(before);
            when(preparations.confirmStaff(any(), any(), any())).thenReturn(after);
            when(preparations.customer(any(), any())).thenReturn(before);
            when(preparations.confirmCustomer(any(), any(), any())).thenReturn(after);
            var priced = dishes.stream().filter(d -> d.kind() == Kind.MAIN).toList();
            long total = priced.size() * 100L;
            quote = new PricingCheckoutPort.QuoteVO("PQ", "READY", Instant.now().plusSeconds(120).toString(), 1,
                    "b".repeat(64), "CNY", priced.stream().map(d -> new PricingCheckoutPort.LineVO(d.line(),
                            d.component(), "INVOICE", "GOODS", "G_" + d.sku(), d.sku(), BigDecimal.ZERO,
                            BigDecimal.ONE, 100, 100, 0, 100)).toList(),
                    new PricingCheckoutPort.TotalsVO(total, 0, total, 0, total, total), "a".repeat(64));
            when(checkout.revalidateStaff(any(Prepared.class), any(), any(), any())).thenReturn(quote);
            when(checkout.revalidateCustomer(any(Prepared.class), any(), any(), any())).thenReturn(quote);
            when(quotes.retain(any(), any(), any())).thenReturn(new PricingQuoteCommands.QuoteVO("PQ", "READY",
                    quote.expiresAt(), "a".repeat(64), "b".repeat(64), "c".repeat(64), "{}", "{}", "{}", "{}",
                    orderNo));
            var intents = mock(CreateIntentMapper.class);
            when(intents.insert(any(OrdCreateIntent.class))).thenAnswer(call -> keep(intent, call.getArgument(0)));
            when(intents.lock(orderNo)).thenAnswer(call -> intent.get());
            when(intents.selectOne(any())).thenAnswer(call -> intent.get());
            when(intents.updateById(any(OrdCreateIntent.class))).thenReturn(1);
            when(bindings.insert(any(OrdIndustryOrderSource.class)))
                    .thenAnswer(call -> keep(binding, call.getArgument(0)));
            when(bindings.selectOne(any())).thenAnswer(call -> binding.get());
            when(bindings.updateById(any(OrdIndustryOrderSource.class))).thenReturn(1);
            var order = new AtomicReference<OrdOrder>();
            var payments = mock(PaymentMapper.class);
            when(payments.insert(any(OrdOrder.class))).thenAnswer(call -> keep(order, call.getArgument(0)));
            when(payments.selectOne(any())).thenAnswer(call -> order.get());
            var sub = new AtomicReference<OrdSubOrder>();
            var subs = mock(StoreOrderMapper.class);
            when(subs.insert(any(OrdSubOrder.class))).thenAnswer(call -> keep(sub, call.getArgument(0)));
            when(subs.selectOne(any())).thenAnswer(call -> sub.get());
            when(subs.updateById(any(OrdSubOrder.class))).thenReturn(1);
            var ids = new AtomicReference<>(10L);
            var items = mock(OrderItemMapper.class);
            when(items.insert(any(OrdItem.class))).thenAnswer(call -> {
                ((OrdItem) call.getArgument(0)).setId(ids.getAndUpdate(id -> id + 1));
                return 1;
            });
            when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
            var managed = mock(InvManagedPort.class);
            when(managed.managedSkus(any())).thenAnswer(call -> {
                Collection<String> asked = call.getArgument(0);
                return dishes.stream().filter(Dish::tracked).map(Dish::sku).filter(asked::contains)
                        .collect(Collectors.toSet());
            });
            var logs = mock(OrderStatusLogMapper.class);
            var result = new IndustryOrderServiceImpl(intents, bindings, payments, subs, items, logs, preparations,
                    checkout, quotes, sources, mock(OutboxEventBus.class), provider(pieces), numbers(), goods(),
                    owners(), stores(), merchants(), users(), mock(UserQueryPort.class), mock(AdmissionPort.class),
                    attribution(), mock(PurchaseLimitGuard.class), closeRules(), manager,
                    IndustrySourceFixture.registry(IndustrySourceFixture.DEMO), managed);
            var ownership = mock(StoreOwnershipWritePort.class);
            when(ownership.withStoreLock(any(), any(), any(), any()))
                    .thenAnswer(call -> ((Supplier<?>) call.getArgument(3)).get());
            result.setOwnershipWrites(ownership);
            var cas = mock(StatusCasMapper.class);
            when(cas.orderStatus(any())).thenReturn("WAIT_PAY");
            when(cas.casOrder(any(), any(), any(), any())).thenReturn(1);
            result.setStatusWriter(new TradeStatusWriter(cas, logs));
            return result;
        }

        private static PricingUnit unit(Dish d) {
            long price = d.kind() == Kind.MAIN ? 100 : 0;
            return new PricingUnit(d.line(), d.component(), "G_" + d.sku(), d.sku(), "PRICE_V1", "INVOICE",
                    BigDecimal.ZERO, BigDecimal.ONE, new MoneyMinor("CNY", price), new MoneyMinor("CNY", price));
        }

        private GoodsQueryPort goods() {
            var goods = mock(GoodsQueryPort.class);
            var facts = new HashMap<String, GoodsQueryPort.SkuSnapshot>();
            // 库存一律是 0：能不能卖只看记不记库存
            for (var d : dishes)
                facts.put(d.sku(), new GoodsQueryPort.SkuSnapshot(d.sku(), "G_" + d.sku(), "E", d.sku(), null,
                        "regular", "NORMAL", "CATEGORY", 100, 0, true, List.of(Fulfillments.DINE_IN), null, null,
                        "NORMAL", null, null, "S"));
            when(goods.snapshot(any(), any())).thenReturn(facts);
            return goods;
        }

        private SequenceNumbers numbers() {
            var numbers = mock(SequenceNumbers.class);
            when(numbers.next("OD")).thenReturn(orderNo);
            when(numbers.next("OS")).thenReturn(subNo);
            return numbers;
        }

        private static MerchantScopeFactsPort owners() {
            var owners = mock(MerchantScopeFactsPort.class);
            when(owners.entityActive("MAIN", "E")).thenReturn(true);
            when(owners.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
            return owners;
        }

        private static StoreDirectoryPort stores() {
            var stores = mock(StoreDirectoryPort.class);
            when(stores.cards(any())).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard("S", "Store", "E", null,
                    "ACTIVE", true, null, null, null, null, 0, 0)));
            return stores;
        }

        private static MerchantQueryPort merchants() {
            var merchants = mock(MerchantQueryPort.class, RETURNS_DEFAULTS);
            when(merchants.find("E")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E", "Merchant", true,
                    true, null, 0, 0, true, 0, false)));
            when(merchants.payCapabilityOf("E", "S"))
                    .thenReturn(new MerchantQueryPort.PayCapability(Set.of("CASH"), false, 100000, 0));
            return merchants;
        }

        private static UserScopeFactsPort users() {
            var users = mock(UserScopeFactsPort.class);
            when(users.findActive("MAIN", "U"))
                    .thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
            return users;
        }

        private static AttributionPort attribution() {
            var attribution = mock(AttributionPort.class);
            when(attribution.resolveTrafficSource("U", "E")).thenReturn(AttributionPort.MERCHANT_OWNED);
            return attribution;
        }

        private static CloseRuleService closeRules() {
            var rules = mock(CloseRuleService.class);
            when(rules.unpaidMinutes()).thenReturn(15);
            return rules;
        }

        private static <T> int keep(AtomicReference<T> holder, T written) {
            holder.set(written);
            return 1;
        }

        @SuppressWarnings("unchecked")
        private static <T> ObjectProvider<T> provider(T bean) {
            ObjectProvider<T> provider = mock(ObjectProvider.class);
            when(provider.orderedStream()).thenAnswer(call -> Stream.of(bean));
            return provider;
        }
    }
}

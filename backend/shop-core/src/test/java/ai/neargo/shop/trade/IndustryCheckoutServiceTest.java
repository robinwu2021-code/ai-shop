package ai.neargo.shop.trade;

import static org.mockito.Mockito.inOrder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.doAnswer;

import ai.neargo.shop.spi.pay.PaymentPort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.dict.DictType;
import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.pay.PayChannelMasterPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentInitiationPort;
import ai.neargo.shop.spi.settle.OrdinaryPaymentPort;
import ai.neargo.shop.spi.settle.SettlePort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort.PayCommand;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.user.UserScopeFactsPort;
import ai.neargo.shop.trade.dto.PricingQuoteCommands;
import ai.neargo.shop.trade.entity.OrdIndustryOrderSource;
import ai.neargo.shop.trade.entity.OrdOrder;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.TradeMappers.IndustryOrderSourceMapper;
import ai.neargo.shop.trade.order.mapper.PaymentMapper;
import ai.neargo.shop.trade.order.mapper.StoreOrderMapper;
import ai.neargo.shop.trade.order.service.lifecycle.PaymentResolutionService;
import ai.neargo.shop.trade.payment.impl.OnlinePaymentServiceImpl;
import ai.neargo.shop.trade.service.OrderService;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.service.impl.IndustryCheckoutServiceImpl;
import ai.neargo.shop.trade.stock.IndustryStockHolds;
import ai.neargo.shop.trade.stock.IndustryStockOwnerRouter;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.Set;
import java.util.Optional;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
class IndustryCheckoutServiceTest {
    private final Identity identity = new Identity("MAIN", "E", "S", "U", "U");
    private final PricingSourceRef source = new PricingSourceRef("FOOD", "CART", "C", 1, null, null);
    private final JsonMapper json = JsonMapper.builder().build();
    @Mock IndustryOrderSourceMapper bindings;
    @Mock PaymentMapper payments;
    @Mock StoreOrderMapper subs;
    @Mock PriceQuoteService quotes;
    @Mock MerchantQueryPort merchants;
    @Mock MerchantScopeFactsPort ownerScopes;
    @Mock StoreDirectoryPort stores;
    @Mock UserScopeFactsPort users;
    @Mock PayChannelMasterPort channels;
    @Mock ObjectProvider<OrdinaryPaymentPort> paymentProviders;
    @Mock ObjectProvider<OrdinaryPaymentInitiationPort> initiationProviders;
    @Mock ObjectProvider<InventoryReservationPort> inventoryProviders;
    @Mock SettlePort settlement;
    @Mock OrderService orders;
    @Mock PaymentResolutionService resolutions;
    @Mock IndustryStockHolds holds;
    @Mock PlatformTransactionManager manager;
    IndustryCheckoutServiceImpl service;
    @BeforeEach void authority() {
        // Constructor injection in Mockito erases the three ObjectProvider generic parameters. Bind each
        // authority explicitly so inventory/initiation stubs cannot replace the payment owner fixture.
        service = new IndustryCheckoutServiceImpl(bindings, payments, subs, quotes, merchants, ownerScopes,
                stores, users, channels, paymentProviders, initiationProviders, inventoryProviders, orders,
                resolutions, holds, manager);
        ReflectionTestUtils.setField(service, "stockAuthority", "INVENTORY");
        lenient().when(bindings.updateById(any(OrdIndustryOrderSource.class))).thenReturn(1);
        lenient().when(holds.pieces(any(OrdIndustryOrderSource.class)))
                .thenReturn(List.of(new StockPort.SkuQty("SKU", 2, "S", "OS", 2)));
    }
    private record Fixture(OrdIndustryOrderSource binding, OrdOrder order, OrdSubOrder sub, SettlePort.PaymentOpen request) { }
    private PayCommand command(String channel) { return new PayCommand(identity, "O", "PQ", source, "d".repeat(64), channel); }
    private Fixture ready(String state) {
        var binding = new OrdIndustryOrderSource(); binding.setTenantNo("MAIN"); binding.setOrderNo("O");
        binding.setSubOrderNo("OS"); binding.setEntityNo("E"); binding.setStoreNo("S"); binding.setBuyerNo("U"); binding.setActorNo("U");
        binding.setSourceSubjectNo("H5_SESSION");
        binding.setStatus("BOUND"); binding.setOrderMode("PREPAY"); binding.setQuoteNo("PQ"); binding.setSourceVersion(1L);
        binding.setSourceSystem("FOOD"); binding.setSourceType("CART"); binding.setSourceNo("C");
        binding.setSourceHash("a".repeat(64)); binding.setEconomicsHash("b".repeat(64)); binding.setConfirmationDigest("d".repeat(64));
        binding.setAllocationsJson("{\"allocations\":[{\"orderItemId\":10}],\"evidence\":[{\"source\":{\"skuNo\":\"SKU\"},\"allocation\":{\"qty\":2}}]}");
        var order = new OrdOrder(); order.setTenantNo("MAIN"); order.setPayGroupNo("O"); order.setUserNo("U");
        order.setCurrency("CNY"); order.setPayAmount(210L); order.setStatus(OrdOrder.WAIT_PAY); order.setPayDeadlineAt(System.currentTimeMillis() + 900_000);
        var sub = new OrdSubOrder(); sub.setStoreOrderNo("OS"); sub.setPayAmount(210L); sub.setInventoryLifecycleVersion(2);
        sub.setStatus(OrdSubOrder.WAIT_PAY);
        var route = new MerchantQueryPort.PaymentRoute("E", "S", "PM", "WECHAT", "SUB_MCH", "ACCOUNT:2", "DIRECT");
        var request = new SettlePort.PaymentOpen("O", "U", "E", "WECHAT", 210, "订单 O", "CNY", List.of(new SettlePort.PaymentStore("OS", route)));
        if (state != null) {
            binding.setPaymentState(state); binding.setPaymentChannel("WECHAT"); binding.setPaymentOutTradeNo("OUT");
            binding.setPaymentRequestJson(json.writeValueAsString(request));
        }
        when(bindings.selectOne(any())).thenReturn(binding); when(payments.selectOne(any())).thenReturn(order);
        when(subs.selectOne(any())).thenReturn(sub);
        when(quotes.get(any(), eq("PQ"))).thenReturn(new PricingQuoteCommands.QuoteVO("PQ", "EXPIRED", "2026-10-23T01:00:00Z",
                "f".repeat(64), "e".repeat(64), "b".repeat(64), "{}", "{}", "{}", "{}", "O"));
        return new Fixture(binding, order, sub, request);
    }
    private OrdinaryPaymentPort ledger() {
        var ledger = mock(OrdinaryPaymentPort.class);
        when(paymentProviders.orderedStream()).thenAnswer(invocation -> Stream.of(ledger)); return ledger;
    }
    private OrdinaryPaymentPort.Attempt attempt(String state, long amount, String currency) {
        return new OrdinaryPaymentPort.Attempt("P", "OUT", "O", "U", "E", "WECHAT", "TRADE", amount, currency, state, "DOC");
    }
    @Test void planOrderIsReadyOnlyAfterItsDemandPlanIsAllocated() {
        var fixture = ready("UNKNOWN"); var ledger = ledger();
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("SUCCESS", 210, "CNY")));
        doAnswer(invocation -> { fixture.order().setStatus(OrdOrder.PAID); fixture.sub().setStatus(OrdSubOrder.WAIT_FULFILL); return null; })
                .when(orders).markPaid("O", "WECHAT", "TRADE");
        var scope = new InventoryReservationPort.Scope("MAIN", "E", "O");
        var plan = plan(fixture, scope);
        var router = mock(IndustryStockOwnerRouter.class); var owner = mock(InventoryDemandPlanPort.class);
        when(router.exact("LEGACY_INVENTORY", plan, 2)).thenReturn(owner); service.stockOwnerRouter(router);
        when(owner.query(scope)).thenReturn(
                new InventoryDemandPlanPort.Receipt(scope, "O", plan.planHash(), "HELD", 2, null, List.of()),
                new InventoryDemandPlanPort.Receipt(scope, "O", plan.planHash(), "ALLOCATED", 2, null, List.of()));
        assertThat(service.finalizeCheckout(identity, "O").readyToAccept()).isFalse();
        assertThat(service.finalizeCheckout(identity, "O").readyToAccept()).isTrue();
        verifyNoInteractions(inventoryProviders);
    }
    private InventoryDemandPlanPort.Plan plan(Fixture fixture, InventoryReservationPort.Scope scope) {
        var one = java.math.BigDecimal.ONE;
        var branches = List.of(new InventoryDemandPlanPort.Branch("C", "OS", "S", "RECIPE_MATERIAL", one, "EA",
                List.of(new InventoryDemandPlanPort.Leaf("L", "MAT", one, "EA", "a".repeat(64))), "REV"));
        var plan = new InventoryDemandPlanPort.Plan(scope, "O",
                InventoryDemandPlanFacts.hash(new InventoryDemandPlanPort.Plan(scope, "O", null, branches)), branches);
        fixture.binding().setInventoryOwner("LEGACY_INVENTORY"); fixture.binding().setDemandPlanHash(plan.planHash());
        fixture.binding().setDemandPlanSnapshot(json.writeValueAsString(plan));
        return plan;
    }
    @Test void staffIdentityNeverBecomesBuyerPaymentConsent() {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        assertThatThrownBy(() -> service.get(staff, "O")).isInstanceOf(BizException.class);
        verifyNoInteractions(bindings, payments, paymentProviders, initiationProviders);
    }
    @Test void closedCartDoesNotNeedToBeReadAgainForFrozenRetainedOrderEconomics() {
        var fixture = ready(null);
        var view = service.get(identity, "O");
        assertThat(view.amountMinor()).isEqualTo(210); assertThat(view.economicsHash()).isEqualTo("b".repeat(64));
        assertThat(view.payment().status()).isEqualTo("NOT_STARTED"); assertThat(view.readyToAccept()).isFalse();
        verifyNoInteractions(paymentProviders, initiationProviders, inventoryProviders);
    }
    @Test void unknownOriginalAttemptCannotSwitchChannelOrDispatchAgain() {
        ready("UNKNOWN");
        assertThatThrownBy(() -> service.pay(command("ALIPAY"))).isInstanceOf(BizException.class);
        verifyNoInteractions(paymentProviders, initiationProviders);
    }
    @Test void pendingOwnerReceiptRemainsUnknownAndNeverProjectsPaid() {
        var fixture = ready("UNKNOWN"); var ledger = ledger();
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("PENDING", 210, "CNY")));
        var result = service.queryPayment(identity, "O");
        assertThat(result.payment().status()).isEqualTo("UNKNOWN"); assertThat(result.readyToAccept()).isFalse();
        verifyNoInteractions(orders, settlement, initiationProviders, inventoryProviders);
    }
    @Test void mismatchedRealPaymentAmountCannotProjectOrAcceptOrder() {
        ready("UNKNOWN"); var ledger = ledger();
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("SUCCESS", 211, "CNY")));
        assertThatThrownBy(() -> service.finalizeCheckout(identity, "O")).isInstanceOf(BizException.class);
        verifyNoInteractions(orders, settlement, inventoryProviders);
    }
    @Test void successfulCashReceiptStillWaitsForActualInventoryPaymentAllocation() {
        var fixture = ready("UNKNOWN"); var ledger = ledger();
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("SUCCESS", 210, "CNY")));
        doAnswer(invocation -> { fixture.order().setStatus(OrdOrder.PAID); fixture.sub().setStatus(OrdSubOrder.WAIT_FULFILL); return null; })
                .when(orders).markPaid("O", "WECHAT", "TRADE");
        var inventory = mock(InventoryReservationPort.class);
        when(inventoryProviders.orderedStream()).thenAnswer(invocation -> Stream.of(inventory));
        var scope = new InventoryReservationPort.Scope("MAIN", "E", "O");
        when(inventory.query(scope)).thenReturn(new InventoryReservationPort.Snapshot(scope, "R", InventoryReservationPort.State.HELD,
                2, false, List.of(new InventoryReservationPort.ReservedLine("SKU", 2, "OS"))));
        var pending = service.finalizeCheckout(identity, "O");
        assertThat(pending.orderStatus()).isEqualTo("PAID"); assertThat(pending.readyToAccept()).isFalse();
        when(inventory.query(scope)).thenReturn(new InventoryReservationPort.Snapshot(scope, "R", InventoryReservationPort.State.ALLOCATED,
                2, true, List.of(new InventoryReservationPort.ReservedLine("SKU", 2, "OS"))));
        assertThat(service.finalizeCheckout(identity, "O").readyToAccept()).isTrue();
    }
    @Test void gatewayUncertaintyKeepsKnownOriginalAttemptWithoutInventingRetryParameters() {
        var fixture = ready("OPEN"); var ledger = ledger();
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var initiation = mock(OrdinaryPaymentInitiationPort.class);
        when(initiationProviders.orderedStream()).thenAnswer(invocation -> Stream.of(initiation));
        when(initiation.initiateIndustry(fixture.request())).thenThrow(new IllegalStateException("timeout after dispatch"));
        var result = service.pay(command("WECHAT"));
        assertThat(result.payment().outTradeNo()).isEqualTo("OUT"); assertThat(result.payment().status()).isEqualTo("UNKNOWN");
        assertThat(result.payment().payParams()).isEmpty(); assertThat(result.payment().paramsExpiresAt()).isNull();
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("PENDING", 210, "CNY")));
        service.pay(command("WECHAT")); verify(initiation).initiateIndustry(fixture.request());
    }

    private OrdinaryPaymentInitiationPort replaySafe(SettlePort.PaymentOpen request) {
        lenient().when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var initiation = mock(OrdinaryPaymentInitiationPort.class);
        lenient().when(initiationProviders.orderedStream()).thenAnswer(invocation -> Stream.of(initiation));
        lenient().when(initiation.replaySafe()).thenReturn(true);
        lenient().when(initiation.initiateIndustry(request)).thenReturn(new SettlePort.PayInitResult(true, "OUT", "WECHAT",
                Map.of("url", "same-attempt"), null));
        return initiation;
    }
    /** 收单 v2：查单不回主体，未发起时也没有渠道码 */
    private OrdinaryPaymentPort.Attempt v2Attempt(String state, String channel) {
        return new OrdinaryPaymentPort.Attempt("P", "OUT", "O", "U", null, channel, "TRADE", 210L, "CNY", state, null);
    }
    @Test void unknownResultIsQueriedFirstThenTheSameAttemptGivesItsParametersAgain() {
        var fixture = ready("UNKNOWN"); var ledger = ledger(); var initiation = replaySafe(fixture.request());
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, v2Attempt("PENDING", null)));
        var result = service.pay(command("WECHAT"));
        assertThat(result.payment().status()).isEqualTo("READY");
        assertThat(result.payment().payParams()).containsEntry("url", "same-attempt");
        assertThat(result.payment().outTradeNo()).isEqualTo("OUT");
        var order = inOrder(ledger, initiation);
        order.verify(ledger).refresh(any()); order.verify(initiation).initiateIndustry(fixture.request());
        verify(ledger, never()).open(any());
    }
    @Test void unknownResultThatTurnsOutPaidOrClosedIsNeverStartedAgain() {
        var fixture = ready("UNKNOWN"); var ledger = ledger(); var initiation = replaySafe(fixture.request());
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, v2Attempt("CLOSED", "WECHAT")));
        assertThat(service.pay(command("WECHAT")).payment().status()).isEqualTo("CLOSED");
        fixture.binding().setPaymentState("UNKNOWN");
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, v2Attempt("SUCCESS", "WECHAT")));
        doAnswer(call -> { fixture.order().setStatus(OrdOrder.PAID); return null; }).when(orders).markPaid("O", "WECHAT", "TRADE");
        assertThat(service.pay(command("WECHAT")).payment().status()).isEqualTo("SUCCESS");
        verify(initiation, never()).initiateIndustry(any());
    }
    @Test void orderPaidAtTheCounterOrCancelledIsNotStartedEvenIfThePaymentIsStillOpen() {
        var fixture = ready("READY"); var ledger = ledger(); var initiation = replaySafe(fixture.request());
        lenient().when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, v2Attempt("PENDING", "WECHAT")));
        for (String state : List.of("READY", "OPEN")) for (String status : List.of(OrdOrder.PAID, OrdOrder.CANCELLED)) {
            fixture.binding().setPaymentState(state); fixture.order().setStatus(status);
            service.pay(command("WECHAT"));
        }
        verify(initiation, never()).initiateIndustry(any());
    }
    @Test void paidReceiptWithoutChannelIsStillRefused() {
        ready("UNKNOWN"); var ledger = ledger();
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, v2Attempt("SUCCESS", null)));
        assertThatThrownBy(() -> service.queryPayment(identity, "O")).isInstanceOf(BizException.class);
        verifyNoInteractions(orders);
    }

    @Test void zeroFrozenAmountUsesOriginalCurrencyAndActualFreeOwnerReceiptWithoutGatewayDispatch() {
        var fixture = ready(null); fixture.order().setPayAmount(0L); fixture.sub().setPayAmount(0L);
        var ledger = ledger();
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.success(any())).thenReturn(new OrdinaryPaymentPort.Lookup(false, null));
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(users.findActive("MAIN", "U")).thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(stores.cards(List.of("S"))).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard("S", "Store", "E",
                null, "ACTIVE", true, null, null, null, null, 0, 0)));
        when(merchants.find("E")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E", "Merchant", true,
                true, null, 0, 0, true, 0, false)));
        when(merchants.payCapabilityOf("E", "S")).thenReturn(new MerchantQueryPort.PayCapability(Set.of("JSAPI"), false, 100000, 0));
        when(merchants.marketOf("E")).thenReturn("CN");
        when(channels.payableChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.currencyOf("WECHAT")).thenReturn("CNY");
        when(merchants.paymentRouteOf("E", "S", "WECHAT")).thenReturn(Optional.of(fixture.request().stores().getFirst().route()));
        var free = new OrdinaryPaymentPort.Attempt("P", "OUT", "O", "U", "E", "FREE", "FREE_RECEIPT", 0L, "CNY", "SUCCESS", "DOC");
        when(ledger.open(any())).thenReturn(free);
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, free));
        org.mockito.Mockito.doAnswer(call -> { fixture.order().setStatus(OrdOrder.PAID); return null; })
                .when(orders).markPaid("O", "FREE", "FREE_RECEIPT");
        var result = service.pay(command("WECHAT"));
        var opened = ArgumentCaptor.forClass(SettlePort.PaymentOpen.class); verify(ledger).open(opened.capture());
        assertThat(opened.getValue().amountMinor()).isZero(); assertThat(opened.getValue().currency()).isEqualTo("CNY");
        assertThat(opened.getValue().payChannel()).isEqualTo("FREE");
        assertThat(result.orderStatus()).isEqualTo("PAID"); assertThat(result.payment().status()).isEqualTo("SUCCESS");
        verifyNoInteractions(initiationProviders);
    }

    @Test void firstPaymentFreezesActualStoreRouteCurrencyAndReturnedArgumentsBeforeClientUse() {
        var fixture = ready(null); var ledger = ledger();
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.success(any())).thenReturn(new OrdinaryPaymentPort.Lookup(false, null));
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(users.findActive("MAIN", "U")).thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(stores.cards(List.of("S"))).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard("S", "Store", "E",
                null, "ACTIVE", true, null, null, null, null, 0, 0)));
        when(merchants.find("E")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E", "Merchant", true,
                true, null, 0, 0, true, 0, false)));
        when(merchants.payCapabilityOf("E", "S")).thenReturn(new MerchantQueryPort.PayCapability(Set.of("JSAPI"), false, 100000, 0));
        when(merchants.marketOf("E")).thenReturn("CN");
        when(channels.payableChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.enabledChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.currencyOf("WECHAT")).thenReturn("CNY");
        when(merchants.paymentRouteOf("E", "S", "WECHAT")).thenReturn(Optional.of(fixture.request().stores().getFirst().route()));
        when(ledger.open(any())).thenReturn(attempt("PENDING", 210, "CNY"));
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("PENDING", 210, "CNY")));
        var initiation = mock(OrdinaryPaymentInitiationPort.class);
        when(initiationProviders.orderedStream()).thenAnswer(invocation -> Stream.of(initiation));
        when(initiation.initiateIndustry(any())).thenReturn(new SettlePort.PayInitResult(true, "OUT", "WECHAT",
                Map.of("package", "prepay_id=actual-owner-token", "nonceStr", "actual-owner-nonce"), null));
        var result = service.pay(command("WECHAT"));
        var opened = ArgumentCaptor.forClass(SettlePort.PaymentOpen.class); verify(ledger).open(opened.capture());
        assertThat(opened.getValue().currency()).isEqualTo("CNY"); assertThat(opened.getValue().amountMinor()).isEqualTo(210);
        assertThat(opened.getValue().stores()).singleElement().satisfies(store -> {
            assertThat(store.subOrderNo()).isEqualTo("OS"); assertThat(store.route().storeNo()).isEqualTo("S");
            assertThat(store.route().payMerchantNo()).isEqualTo("PM"); assertThat(store.route().accountVersion()).isEqualTo("ACCOUNT:2");
        });
        assertThat(result.payment().status()).isEqualTo("READY");
        assertThat(result.payment().payParams()).containsEntry("nonceStr", "actual-owner-nonce");
        assertThat(fixture.binding().getPayParamsJson()).contains("actual-owner-token");
        assertThat(result.payment().paramsExpiresAt()).isNull(); assertThat(result.readyToAccept()).isFalse();
        assertThat(json.writeValueAsString(result)).doesNotContain("SUB_MCH", "ACCOUNT:2", "payMerchantNo", "paymentRequestJson");
    }
    /** 支付服务 I3 S3：餐饮结账先建支付单（FOOD_CHECK、这张账单的门店 id），再开通道尝试 */
    @Test void firstPaymentCreatesFoodPayOrderBeforeOpeningTheAttempt() {
        var fixture = ready(null); var ledger = ledger();
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.success(any())).thenReturn(new OrdinaryPaymentPort.Lookup(false, null));
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(users.findActive("MAIN", "U")).thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(stores.cards(List.of("S"))).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard("S", "Store", "E",
                null, "ACTIVE", true, null, null, null, null, 0, 0)));
        when(merchants.find("E")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E", "Merchant", true,
                true, null, 0, 0, true, 0, false)));
        when(merchants.payCapabilityOf("E", "S")).thenReturn(new MerchantQueryPort.PayCapability(Set.of("JSAPI"), false, 100000, 0));
        when(merchants.marketOf("E")).thenReturn("CN");
        when(channels.payableChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.enabledChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.currencyOf("WECHAT")).thenReturn("CNY");
        when(merchants.paymentRouteOf("E", "S", "WECHAT")).thenReturn(Optional.of(fixture.request().stores().getFirst().route()));
        when(ledger.open(any())).thenReturn(attempt("PENDING", 210, "CNY"));
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("PENDING", 210, "CNY")));
        var initiation = mock(OrdinaryPaymentInitiationPort.class);
        when(initiationProviders.orderedStream()).thenAnswer(invocation -> Stream.of(initiation));
        when(initiation.initiateIndustry(any())).thenReturn(new SettlePort.PayInitResult(true, "OUT", "WECHAT",
                Map.of("package", "prepay_id=actual-owner-token", "nonceStr", "actual-owner-nonce"), null));
        var port = mock(PaymentPort.class);
        @SuppressWarnings("unchecked") ObjectProvider<PaymentPort> ports = mock(ObjectProvider.class);
        when(ports.getIfAvailable()).thenReturn(port);
        ReflectionTestUtils.setField(service, "paymentPorts", ports);
        when(merchants.payStoreOf("S")).thenReturn(Optional.of(new MerchantQueryPort.PayStore(42L, "S", "Store", "E",
                "Merchant", "CN", "DIRECT")));
        service.pay(command("WECHAT"));
        var cmd = ArgumentCaptor.forClass(PaymentPort.InternalCreatePaymentCmd.class);
        var order = inOrder(port, ledger);
        order.verify(port).createPayment(cmd.capture());
        order.verify(ledger).open(any());
        assertThat(cmd.getValue().bizType()).isEqualTo(PaymentPort.FOOD_CHECK);
        assertThat(cmd.getValue().storeId()).isEqualTo(42L);
        assertThat(cmd.getValue().outOrderNo()).isEqualTo("O");
        assertThat(cmd.getValue().amountMinor()).isEqualTo(210L);
        assertThat(cmd.getValue().currency()).isEqualTo("CNY");
    }

    /**
     * 非餐饮来源（美业工单、到店服务）走行业线上付款：建支付单 → 发起 → 到账 → 付清就绪，这一段不认来源。
     * 现状线上收款统一开关关着时，支付单业务类型仍记 FOOD_CHECK（零售任务 T4.6）；改口径时改这里。
     */
    @Test void nonFoodSourcePaysThroughTheSameChainButItsPayOrderIsStillTypedFoodCheck() {
        var fixture = ready(null); var ledger = ledger();
        fixture.binding().setSourceSystem("BEAUTY"); fixture.binding().setSourceType("WORK_ORDER");
        fixture.sub().setFulfillment("STORE_VERIFY");
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.success(any())).thenReturn(new OrdinaryPaymentPort.Lookup(false, null));
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(users.findActive("MAIN", "U")).thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(stores.cards(List.of("S"))).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard("S", "Store", "E",
                null, "ACTIVE", true, null, null, null, null, 0, 0)));
        when(merchants.find("E")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E", "Merchant", true,
                true, null, 0, 0, true, 0, false)));
        when(merchants.payCapabilityOf("E", "S")).thenReturn(new MerchantQueryPort.PayCapability(Set.of("JSAPI"), false, 100000, 0));
        when(merchants.marketOf("E")).thenReturn("CN");
        when(channels.payableChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.enabledChannels("CN")).thenReturn(List.of("WECHAT"));
        when(channels.currencyOf("WECHAT")).thenReturn("CNY");
        when(merchants.paymentRouteOf("E", "S", "WECHAT")).thenReturn(Optional.of(fixture.request().stores().getFirst().route()));
        when(merchants.payStoreOf("S")).thenReturn(Optional.of(new MerchantQueryPort.PayStore(42L, "S", "Store", "E",
                "Merchant", "CN", "DIRECT")));
        var port = mock(PaymentPort.class);
        @SuppressWarnings("unchecked") ObjectProvider<PaymentPort> ports = mock(ObjectProvider.class);
        when(ports.getIfAvailable()).thenReturn(port);
        @SuppressWarnings("unchecked") ObjectProvider<MerchantQueryPort> merchantProvider = mock(ObjectProvider.class);
        when(merchantProvider.getIfAvailable()).thenReturn(merchants);
        ReflectionTestUtils.setField(service, "paymentPorts", ports);
        ReflectionTestUtils.setField(service, "onlinePayments", new OnlinePaymentServiceImpl(ports, merchantProvider, false));
        when(ledger.open(any())).thenReturn(attempt("PENDING", 210, "CNY"));
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("PENDING", 210, "CNY")));
        var initiation = mock(OrdinaryPaymentInitiationPort.class);
        when(initiationProviders.orderedStream()).thenAnswer(invocation -> Stream.of(initiation));
        when(initiation.initiateIndustry(any())).thenReturn(new SettlePort.PayInitResult(true, "OUT", "WECHAT",
                Map.of("url", "pay-url"), null));

        var beauty = new PayCommand(identity, "O", "PQ", new PricingSourceRef("BEAUTY", "WORK_ORDER", "C", 1, null, null),
                "d".repeat(64), "WECHAT");
        assertThat(service.pay(beauty).payment().status()).isEqualTo("READY");
        var cmd = ArgumentCaptor.forClass(PaymentPort.InternalCreatePaymentCmd.class);
        verify(port).createPayment(cmd.capture());
        assertThat(cmd.getValue().bizType()).isEqualTo(PaymentPort.FOOD_CHECK);

        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("SUCCESS", 210, "CNY")));
        doAnswer(invocation -> { fixture.order().setStatus(OrdOrder.PAID); fixture.sub().setStatus(OrdSubOrder.FULFILLING); return null; })
                .when(orders).markPaid("O", "WECHAT", "TRADE");
        assertThat(service.finalizeCheckout(identity, "O").readyToAccept()).isTrue();
        verifyNoInteractions(inventoryProviders);
    }

    /** 到店服务单不占库存：付清即就绪，不去查库存回执 */
    @Test void paidStoreServiceIsReadyWithoutAnyStockReceipt() {
        var fixture = ready("UNKNOWN"); var ledger = ledger();
        fixture.sub().setFulfillment("STORE_VERIFY");
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, attempt("SUCCESS", 210, "CNY")));
        doAnswer(invocation -> { fixture.order().setStatus(OrdOrder.PAID); fixture.sub().setStatus(OrdSubOrder.FULFILLING); return null; })
                .when(orders).markPaid("O", "WECHAT", "TRADE");
        assertThat(service.finalizeCheckout(identity, "O").readyToAccept()).isTrue();
        verifyNoInteractions(inventoryProviders);
    }

    private void counterPaid(Fixture fixture) {
        fixture.order().setStatus(OrdOrder.PAID); fixture.order().setPayTradeNo("COUNTER:OS");
        fixture.sub().setStatus(OrdSubOrder.WAIT_FULFILL);
    }
    private InventoryReservationPort stock(InventoryReservationPort.State... states) {
        var inventory = mock(InventoryReservationPort.class);
        when(inventoryProviders.orderedStream()).thenAnswer(invocation -> Stream.of(inventory));
        var scope = new InventoryReservationPort.Scope("MAIN", "E", "O");
        var seen = Stream.of(states).map(state -> new InventoryReservationPort.Snapshot(scope, "R", state, 2,
                state != InventoryReservationPort.State.HELD,
                List.of(new InventoryReservationPort.ReservedLine("SKU", 2, "OS")))).toList();
        var next = seen.iterator();
        when(inventory.query(scope)).thenAnswer(call -> next.next());
        return inventory;
    }
    /** 顾客自己下的先付单由店员当面收清：库存还没确认就补确认，确认到了才算能受理 */
    @Test void counterPaidOrderIsReadyOnceItsOwnReservationIsConfirmed() {
        counterPaid(ready(null));
        var inventory = stock(InventoryReservationPort.State.HELD, InventoryReservationPort.State.ALLOCATED);
        assertThat(service.counterPaidReady(identity, "O")).isTrue();
        verify(inventory).allocatePaid(new InventoryReservationPort.Scope("MAIN", "E", "O"));
    }
    /** 库存不归库存服务管：建单时没扣库存的照样线上付，扣了的不发起 */
    @Test void platformStockOnlyOpensPaymentForAnOrderThatHoldsNothing() {
        ReflectionTestUtils.setField(service, "stockAuthority", "PLATFORM");
        var fixture = ready(null);
        assertThatThrownBy(() -> service.pay(command("WECHAT"))).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        verifyNoInteractions(paymentProviders, initiationProviders);

        when(holds.nothing(fixture.binding())).thenReturn(true);
        var ledger = ledger();
        when(ledger.success(any())).thenReturn(null);
        assertThatThrownBy(() -> service.pay(command("WECHAT"))).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).as("过了库存这一关，往下问支付").isEqualTo(ErrorCode.CONFLICT));
    }
    /** 不记库存的没有占用可等：收清就能进厨房；一单里只等记库存的那几件 */
    @Test void counterPaidOrderWaitsOnlyForWhatItReserved() {
        var fixture = ready(null); counterPaid(fixture);
        fixture.binding().setAllocationsJson("{\"allocations\":[{\"orderItemId\":10}],\"evidence\":["
                + "{\"source\":{\"skuNo\":\"SKU\"},\"allocation\":{\"qty\":2}},"
                + "{\"source\":{\"skuNo\":\"NOODLE\"},\"allocation\":{\"qty\":1}}]}");
        var inventory = stock(InventoryReservationPort.State.ALLOCATED);
        assertThat(service.counterPaidReady(identity, "O")).isTrue();
        verify(inventory).query(any());

        when(holds.pieces(any(OrdIndustryOrderSource.class))).thenReturn(List.of());
        assertThat(service.counterPaidReady(identity, "O")).isTrue();
        verifyNoMoreInteractions(inventory);
    }
    /** 配方菜按需求计划占料：当面收清补确认的是计划，不按单号去确认成品件数 */
    @Test void counterPaidPlanOrderConfirmsItsDemandPlan() {
        var fixture = ready(null); counterPaid(fixture);
        var scope = new InventoryReservationPort.Scope("MAIN", "E", "O"); var plan = plan(fixture, scope);
        var router = mock(IndustryStockOwnerRouter.class); var owner = mock(InventoryDemandPlanPort.class);
        when(router.exact("LEGACY_INVENTORY", plan, 2)).thenReturn(owner); service.stockOwnerRouter(router);
        when(owner.query(scope)).thenReturn(
                new InventoryDemandPlanPort.Receipt(scope, "O", plan.planHash(), "HELD", 2, null, List.of()),
                new InventoryDemandPlanPort.Receipt(scope, "O", plan.planHash(), "ALLOCATED", 2, null, List.of()));
        assertThat(service.counterPaidReady(identity, "O")).isTrue();
        verify(owner).allocatePaid(scope);
        verifyNoInteractions(inventoryProviders);
    }
    @Test void counterPaidOrderAlreadyConfirmedIsNotConfirmedAgain() {
        counterPaid(ready(null));
        var inventory = stock(InventoryReservationPort.State.ALLOCATED);
        assertThat(service.counterPaidReady(identity, "O")).isTrue();
        verify(inventory, never()).allocatePaid(any());
    }
    @Test void counterPaidOrderWaitsWhileInventoryIsNotConfirmed() {
        counterPaid(ready(null));
        var inventory = stock(InventoryReservationPort.State.HELD);
        when(inventory.allocatePaid(any())).thenThrow(new IllegalStateException("inventory down"));
        assertThat(service.counterPaidReady(identity, "O")).isFalse();
    }
    @Test void onlinePaidOrUnpaidOrderIsNeverCounterReady() {
        var fixture = ready(null);
        assertThat(service.counterPaidReady(identity, "O")).isFalse();
        counterPaid(fixture); fixture.order().setPayTradeNo("TRADE");
        assertThat(service.counterPaidReady(identity, "O")).isFalse();
        verifyNoInteractions(inventoryProviders);
    }
    @Test void channelsCarryTheirCatalogNamesAndACatalogFailureLeavesTheOrderReadable() {
        var fixture = ready(null);
        var dictionary = mock(DictionaryPort.class);
        ReflectionTestUtils.setField(service, "dictionary", dictionary);
        when(dictionary.nameOf(DictType.PAY_CHANNEL, "WECHAT")).thenReturn("微信支付");
        when(merchants.marketOf("E")).thenReturn("CN");
        when(channels.enabledChannels("CN")).thenReturn(List.of("WECHAT", "ALIPAY"));
        when(channels.payableChannels("CN")).thenReturn(List.of("WECHAT", "ALIPAY"));
        when(channels.currencyOf(any())).thenReturn("CNY");
        when(merchants.paymentRouteOf("E", "S", "WECHAT")).thenReturn(Optional.of(fixture.request().stores().getFirst().route()));
        when(merchants.paymentRouteOf("E", "S", "ALIPAY")).thenReturn(Optional.empty());
        var seen = service.get(identity, "O").channels();
        assertThat(seen).extracting("payChannel").containsExactly("WECHAT", "ALIPAY");
        assertThat(seen).extracting("available").containsExactly(true, false);
        assertThat(seen.getFirst().name()).isEqualTo("微信支付");
        when(channels.enabledChannels("CN")).thenThrow(new IllegalStateException("catalog down"));
        assertThat(service.get(identity, "O").channels()).isEmpty();
    }
    /** 跳回地址只跟着这次发起走，不进冻结的支付内容；重放换了地址仍是同一笔 */
    @Test void returnUrlTravelsWithTheDispatchAndNeverChangesTheFrozenPayment() {
        var fixture = ready("OPEN"); var ledger = ledger(); var initiation = replaySafe(fixture.request());
        when(ledger.refresh(any())).thenReturn(new OrdinaryPaymentPort.Lookup(true, v2Attempt("PENDING", null)));
        when(initiation.initiateIndustry(eq(fixture.request()), any())).thenReturn(new SettlePort.PayInitResult(true, "OUT",
                "WECHAT", Map.of("url", "same-attempt"), null));
        String before = fixture.binding().getPaymentRequestJson();
        for (String url : List.of("https://h5.example.com/a", "https://h5.example.com/b")) {
            var paid = service.pay(new PayCommand(identity, "O", "PQ", source, "d".repeat(64), "WECHAT", url));
            assertThat(paid.payment().outTradeNo()).isEqualTo("OUT");
            verify(initiation).initiateIndustry(fixture.request(), url);
        }
        assertThat(fixture.binding().getPaymentRequestJson()).isEqualTo(before);
        verify(ledger, never()).open(any());
    }
}

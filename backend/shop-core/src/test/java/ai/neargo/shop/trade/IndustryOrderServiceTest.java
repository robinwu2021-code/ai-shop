package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import ai.neargo.shop.numbering.BizNumber;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Fulfillments;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.event.OutboxEventBus;
import ai.neargo.shop.numbering.SequenceNumbers;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanFacts;
import ai.neargo.shop.spi.inventory.InventoryDemandPlanPort;
import ai.neargo.shop.spi.inventory.InventoryReservationPort;
import ai.neargo.shop.spi.invoice.InvoicePort;
import ai.neargo.shop.spi.marketing.AttributionPort;
import ai.neargo.shop.spi.product.SaleRestrictionPort;
import ai.neargo.shop.spi.product.GoodsPricingPolicyPort;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ai.neargo.shop.spi.product.InvManagedPort;
import ai.neargo.shop.spi.product.StockPort;
import ai.neargo.shop.spi.trade.IndustrySourceDeclaration;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Allocation;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Identity;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Mode;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Result;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Credentials;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.AdmissionPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.MerchantScopeFactsPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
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
import ai.neargo.shop.trade.order.projection.StoreOrderProjection;
import ai.neargo.shop.trade.order.transition.TradeStatusWriter;
import ai.neargo.shop.trade.policy.IndustrySourceRegistry;
import ai.neargo.shop.trade.service.CloseRuleService;
import ai.neargo.shop.trade.service.PricingCheckoutService;
import ai.neargo.shop.trade.service.PricingPreparationService;
import ai.neargo.shop.trade.service.PriceQuoteService;
import ai.neargo.shop.trade.service.PricingSourceService;
import ai.neargo.shop.trade.service.impl.IndustryOrderServiceImpl;
import ai.neargo.shop.trade.service.impl.PurchaseLimitGuard;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.apache.ibatis.builder.MapperBuilderAssistant;

@ExtendWith(MockitoExtension.class)
class IndustryOrderServiceTest {
    private static final String NEEDS = "[{\"skuNo\":\"SKU\",\"qty\":1,\"storeNo\":\"S\","
            + "\"fulfillmentRef\":\"OS\",\"lifecycleVersion\":2}]";
    private final Identity identity = new Identity("MAIN", "E", "S", "U", "U");
    private final PricingSourceRef source =
            new PricingSourceRef("FOOD", "CART", "C", 1, null, null);
    @Mock CreateIntentMapper intents;
    @Mock IndustryOrderSourceMapper bindings;
    @Mock PaymentMapper payments;
    @Mock StoreOrderMapper subOrders;
    @Mock OrderItemMapper items;
    @Mock OrderStatusLogMapper logs;
    @Mock PricingPreparationService preparations;
    @Mock PricingCheckoutService checkout;
    @Mock PriceQuoteService quotes;
    @Mock PricingSourceService sources;
    @Mock OutboxEventBus events;
    @Mock ObjectProvider<InventoryReservationPort> inventoryProviders;
    @Mock SequenceNumbers numbers;
    @Mock GoodsQueryPort goods;
    @Mock MerchantScopeFactsPort ownerScopes;
    @Mock StoreDirectoryPort stores;
    @Mock MerchantQueryPort merchants;
    @Mock UserScopeFactsPort users;
    @Mock UserQueryPort userDetails;
    @Mock AdmissionPort admission;
    @Mock AttributionPort attribution;
    @Mock PurchaseLimitGuard limits;
    @Mock CloseRuleService closeRules;
    @Mock PlatformTransactionManager manager;
    @Mock StoreOwnershipWritePort ownershipWrites;
    @Mock StatusCasMapper statusCas;
    @Mock InvManagedPort managed;
    @Mock SaleRestrictionPort saleRestrictions;
    @Spy IndustrySourceRegistry industries = IndustrySourceFixture.registry(IndustrySourceFixture.DEMO);
    @InjectMocks IndustryOrderServiceImpl service;

    @BeforeEach
    void authority() {
        service.setOwnershipWrites(ownershipWrites);
        service.setSaleRestrictions(saleRestrictions);
        // 不用 @Mock：再多一个 ObjectProvider，@InjectMocks 会把它当成库存的那个注入构造器
        GoodsPricingPolicyPort goodsPolicies = mock();
        ObjectProvider<InvoicePort> invoices = mock();
        service.setInvoiceFacts(goodsPolicies, invoices);
        lenient().when(goodsPolicies.taxClasses(new GoodsPricingPolicyPort.Scope("MAIN", "E", "S"), Set.of("SKU")))
                .thenReturn(Map.of("SKU", TaxClass.ZERO_RATED));
        service.setStatusWriter(new TradeStatusWriter(statusCas, logs));
        lenient().when(statusCas.orderStatus(any())).thenReturn("WAIT_PAY");
        lenient().when(statusCas.casOrder(any(), any(), any(), any())).thenReturn(1);
        ReflectionTestUtils.setField(service, "stockAuthority", "INVENTORY");
        lenient().when(managed.managedSkus(any()))
                .thenAnswer(call -> Set.copyOf((Collection<String>) call.getArgument(0)));
        lenient().when(intents.updateById(any(OrdCreateIntent.class))).thenReturn(1);
        lenient().when(bindings.updateById(any(OrdIndustryOrderSource.class))).thenReturn(1);
    }

    private Command command(Identity actor, Credentials credentials, Mode mode) {
        return new Command(actor, source, credentials, "PQ", "a".repeat(64), mode, "H5");
    }

    @Test
    void staffCannotTurnBuyerIdentityIntoPlacementOrCancellationConsent() {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        var command = command(staff, new Credentials(null, null, "U"), Mode.PREPAY);
        assertThatThrownBy(() -> service.place(command, "K")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.cancel(command, "K")).isInstanceOf(BizException.class);
        verifyNoInteractions(intents, preparations, sources, inventoryProviders, payments, quotes);
    }

    @Test
    void staffPlacementRejectsCustomerCredentialsBeforeAnyIntent() {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        assertThatThrownBy(
                        () ->
                                service.placeForStore(
                                        command(
                                                staff,
                                                new Credentials(null, null, "U"),
                                                Mode.POSTPAY),
                                        "K"))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(intents, preparations, checkout, inventoryProviders, payments, quotes);
    }

    @Test
    void staffCancellationRejectsConsumerCredentialsAndUnknownFulfillmentBeforeAnyOwnerCall() {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        assertThatThrownBy(
                        () ->
                                service.cancelForStore(
                                        command(
                                                staff,
                                                new Credentials(null, null, "U"),
                                                Mode.POSTPAY),
                                        "K",
                                        Fulfillments.STORE_PICKUP))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(
                        () ->
                                service.cancelForStore(
                                        command(staff, null, Mode.POSTPAY), "K", "DELIVERY"))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(intents, preparations, sources, inventoryProviders, payments, quotes);
    }

    @Test
    void sessionPlacementRequiresItsRealContractsBeforeAnyIntentOrStockMutation() {
        var session = command(identity, new Credentials("SESSION", "secret", "U"), Mode.PREPAY);
        assertThatThrownBy(() -> service.place(session, "K")).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.placeForService(session, "K", Fulfillments.MERCHANT_DELIVERY, false))
                .isInstanceOf(BizException.class);
        // 自提与员工代下同样不收会话；只有顾客的先付堂食收（桌车凭会话才读得到，成功路径见下面的参数化用例）
        assertThatThrownBy(() -> service.placeForService(session, "K", Fulfillments.STORE_PICKUP, false))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.placeForService(session, "K", Fulfillments.DINE_IN, true))
                .isInstanceOf(BizException.class);
        var someoneElse = command(identity, new Credentials("SESSION", "secret", "OTHER"), Mode.PREPAY);
        assertThatThrownBy(() -> service.placeForService(someoneElse, "K", Fulfillments.DINE_IN, false))
                .isInstanceOf(BizException.class);
        var guest = command(new Identity("MAIN", "E", "S", null, "SESSION", "SESSION"),
                new Credentials("SESSION", "secret", null), Mode.PREPAY);
        assertThatThrownBy(() -> service.placeForService(guest, "K", Fulfillments.DINE_IN, false))
                .isInstanceOf(BizException.class);
        verifyNoInteractions(intents, preparations, sources, inventoryProviders, payments, quotes);
    }

    /** 库存不归库存服务管：记库存的、有配方的都不收，说得出是哪道菜，而且在写意图之前就拒，什么都不留 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void platformStockRefusesADishThatWouldBeDeductedBeforeLeavingAnything(boolean recipe) {
        ReflectionTestUtils.setField(service, "stockAuthority", "PLATFORM");
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        var command = command(staff, null, Mode.POSTPAY);
        var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var rice = bundleUnit("1".repeat(64), "G_RICE", "SKU_RICE", "1", 500);
        var cola = bundleUnit("2".repeat(64), "G_COLA", "SKU_COLA", "1", 300);
        var snapshot = PricingSourceFacts.freeze(scope, null, source, "POS", "b".repeat(64), List.of(
                new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN, rice),
                new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.ADDON, cola)));
        when(preparations.staff(scope, source)).thenReturn(
                new Prepared(snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64)));
        doReturn(recipe ? Set.of() : Set.of("SKU_COLA")).when(managed).managedSkus(any());
        if (recipe) when(sources.demandPlan(eq(command), any(), any())).thenAnswer(call ->
                new InventoryDemandPlanPort.Plan(
                        new InventoryReservationPort.Scope("MAIN", "E", call.getArgument(1)), "DPLAN", null,
                        List.of(new InventoryDemandPlanPort.Branch(cola.componentRef(), call.getArgument(2), "S",
                                "RECIPE_MATERIAL", cola.quantity(), "EA", List.of(new InventoryDemandPlanPort.Leaf(
                                        "SYRUP", "MATERIAL", BigDecimal.ONE, "EA", "d".repeat(64))), "RECIPE_V1"))));
        when(goods.snapshot(List.of("SKU_COLA"), Map.of("E", "S"))).thenReturn(Map.of("SKU_COLA",
                new GoodsQueryPort.SkuSnapshot("SKU_COLA", "G_COLA", "E", "可乐", null, "regular", "NORMAL", "CATEGORY",
                        300, 0, true, List.of(Fulfillments.DINE_IN), null, null, "NORMAL", null, null, "S")));

        assertThatThrownBy(() -> service.placeForService(command, "K", Fulfillments.DINE_IN, true))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.FOOD_DISH_STOCK_UNSUPPORTED);
                    assertThat(e.args()).containsExactly("可乐");
                });
        verify(intents, never()).insert(any(OrdCreateIntent.class));
        verifyNoInteractions(numbers, inventoryProviders, payments, items, quotes, saleRestrictions);
    }

    /** 店员送扫码建的车只限后付、且车上没有顾客身份；先付的、带顾客身份的、别的来源都拒，什么都不写。撤单同一条规则 */
    @ParameterizedTest
    @CsvSource({"PREPAY,QR,", "POSTPAY,QR,H5_SESSION", "PREPAY,QR,H5_SESSION", "POSTPAY,H5,", "POSTPAY,POS,H5_SESSION"})
    void staffCannotSendACartThatIsNotShared(Mode mode, String channel, String customer) {
        var command = command(new Identity("MAIN", "E", "S", "U", "STAFF"), null, mode);
        var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var snapshot = PricingSourceFacts.freeze(scope, customer, source, channel, "b".repeat(64),
                List.of(new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN,
                        bundleUnit("1".repeat(64), "G", "SKU", "1", 500))));
        when(preparations.staff(scope, source)).thenReturn(
                new Prepared(snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64)));
        when(sources.cancellationForStore(command, "K", Fulfillments.DINE_IN)).thenReturn(snapshot);

        assertUnsupported(() -> service.placeForService(command, "K", Fulfillments.DINE_IN, true));
        assertUnsupported(() -> service.cancelForStore(command, "K", Fulfillments.DINE_IN));
        verify(intents, never()).insert(any(OrdCreateIntent.class));
        verifyNoInteractions(numbers, inventoryProviders, payments, items, quotes);
    }

    /** 到店服务单本来就不占库存，库存归谁管都照收 */
    @Test
    void platformStockStillTakesStoreServices() {
        ReflectionTestUtils.setField(service, "stockAuthority", "PLATFORM");
        markets("TWD");
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        assertThat(service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true).status())
                .isEqualTo("WAIT_PAY");
        verifyNoInteractions(inventoryProviders);
        verify(sources, never()).demandPlan(any(), any(), any());
    }

    /** 餐饮点餐 M9 步骤 7b：先付待付款的单走零售关单；后付不收；已不是待付款的原样回覆、不再关。 */
    @Test
    @SuppressWarnings("unchecked")
    void cancelUnpaidClosesOnlyWaitingPrepaidOrdersThroughRetailClose() {
        var closer = mock(ai.neargo.shop.trade.service.OrderService.class);
        ObjectProvider<ai.neargo.shop.trade.service.OrderService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(closer);
        var subject = spy(service);
        subject.unpaidCloser(provider);
        var waiting = unpaid("O1", "PREPAY", "WAIT_PAY");
        var closed = unpaid("O1", "PREPAY", "CLOSED");
        doReturn(waiting, closed).when(subject).get(identity, "O1");
        assertThat(subject.cancelUnpaid(identity, "O1", "顾客取消").status()).isEqualTo("CLOSED");
        verify(closer).closeUnpaid("O1", "顾客取消");

        doReturn(closed).when(subject).get(identity, "O2");
        assertThat(subject.cancelUnpaid(identity, "O2", "顾客取消").status()).isEqualTo("CLOSED");
        verify(closer, never()).closeUnpaid(eq("O2"), any());

        doReturn(unpaid("O3", "POSTPAY", "WAIT_PAY")).when(subject).get(identity, "O3");
        assertThatThrownBy(() -> subject.cancelUnpaid(identity, "O3", "顾客取消"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        verify(closer, never()).closeUnpaid(eq("O3"), any());
    }

    /** 店员撤未付：按门店口径核对，操作人不是顾客也行；顾客口径仍要求本人。 */
    @Test
    @SuppressWarnings("unchecked")
    void staffCancelsUnpaidPrepaidOrdersThroughStoreOwnership() {
        var closer = mock(ai.neargo.shop.trade.service.OrderService.class);
        ObjectProvider<ai.neargo.shop.trade.service.OrderService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(closer);
        var subject = spy(service);
        subject.unpaidCloser(provider);
        var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        doReturn(unpaid("O1", "PREPAY", "WAIT_PAY"), unpaid("O1", "PREPAY", "CLOSED"))
                .when(subject).getForStore(scope, "STAFF", "O1");
        assertThat(subject.cancelUnpaidForStore(scope, "STAFF", "O1", "店员取消").status()).isEqualTo("CLOSED");
        verify(closer).cancelUnpaid("O1", "店员取消", "STAFF");
        verify(closer, never()).closeUnpaid(any(), any());

        assertThatThrownBy(() -> service.cancelUnpaid(new Identity("MAIN", "E", "S", "U", "STAFF"), "O1", "店员取消"))
                .isInstanceOf(BizException.class);
    }

    private static Result unpaid(String orderNo, String mode, String status) {
        return new Result(orderNo, "SUB", "PQ", status, "CNY", 100L, 1, 2, List.of(), mode, null, false, null,
                null, null);
    }

    @Test
    void releasedIntentCannotBeReopenedEvenWhenSourceAndQuoteOwnersAreAvailableAgain() {
        var command = command(identity, new Credentials(null, null, "U"), Mode.PREPAY);
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setUserNo("U");
        intent.setRequestHash(PricingSnapshotHash.of(command));
        intent.setStockAuthority("INDUSTRY_INVENTORY_V2");
        intent.setStatus(OrdCreateIntent.RELEASED);
        var binding = new OrdIndustryOrderSource();
        binding.setOrderNo("O");
        binding.setStatus("RELEASED");
        when(intents.selectOne(any())).thenReturn(intent);
        when(bindings.selectOne(any())).thenReturn(binding);
        assertThatThrownBy(() -> service.place(command, "K"))
                .isInstanceOfSatisfying(
                        BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(preparations, inventoryProviders, payments, quotes);
    }

    /** 顾客列表一次取多张的状态：条件必须带买家，别人的单号混进来也查不到。 */
    @Test
    void orderStatusesAreLimitedToTheBuyer() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), OrdOrder.class);
        var paid = new OrdOrder();
        paid.setPayGroupNo("O1");
        paid.setStatus("PAID");
        var sql = new ArrayList<String>();
        when(payments.selectList(any())).thenAnswer(call -> {
            sql.add(((Wrapper<?>) call.getArgument(0)).getSqlSegment());
            return List.of(paid);
        });
        assertThat(service.statuses("MAIN", "U", List.of("O1", "O2"))).containsOnly(Map.entry("O1", "PAID"));
        assertThat(sql).singleElement().asString().contains("tenant_no =", "user_no =", "pay_group_no IN");
        assertThat(service.statuses("MAIN", "U", List.of())).isEmpty();
        assertThatThrownBy(() -> service.statuses("MAIN", "U", Collections.nCopies(101, "O")))
                .isInstanceOf(BizException.class);
    }

    /** 来源表自己的列叫 order_no；改名只动了支付组与门店订单表（TDD-订单改名D1a）。 */
    @Test
    void originalSourceIsLookedUpByItsOwnColumnName() {
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        var columns = new ArrayList<String>();
        when(bindings.selectOne(any())).thenAnswer(call -> {
            columns.add(((Wrapper<?>) call.getArgument(0)).getSqlSegment());
            return null;
        });
        assertThatThrownBy(() -> service.getForStore(new PricingSourceFactsPort.Scope("MAIN", "E", "S"), "A", "O"))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> service.get(identity, "O")).isInstanceOf(BizException.class);
        assertThat(columns).hasSize(2).allSatisfy(sql ->
                assertThat(sql).contains("order_no =").doesNotContain("pay_group_no"));
    }

    @Test
    void sameKeyWithDifferentQuoteNeverLoadsCurrentOwnersOrStock() {
        var command = command(identity, new Credentials(null, null, "U"), Mode.PREPAY);
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setUserNo("U");
        intent.setRequestHash("b".repeat(64));
        intent.setStockAuthority("INDUSTRY_INVENTORY_V2");
        intent.setStockNeedsJson(NEEDS);
        intent.setStatus(OrdCreateIntent.PREPARED);
        when(intents.selectOne(any())).thenReturn(intent);
        assertThatThrownBy(() -> service.place(command, "K"))
                .isInstanceOfSatisfying(
                        BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(bindings, preparations, inventoryProviders, payments, quotes);
    }

    @Test
    void unresolvedIntentExposesOriginalDocumentsWithoutInventedMoneyOrCommittedAllocations() {
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setStatus(OrdCreateIntent.PREPARED);
        intent.setNextAttemptAt(System.currentTimeMillis() + 120_000);
        var binding = new OrdIndustryOrderSource();
        binding.setOrderNo("O");
        binding.setSubOrderNo("OS");
        binding.setQuoteNo("PQ");
        binding.setSourceVersion(1L);
        binding.setStatus("PREPARED");
        when(intents.selectOne(any())).thenReturn(intent);
        when(bindings.selectOne(any())).thenReturn(binding);
        var result = service.query(identity, "K");
        assertThat(result.orderNo()).isEqualTo("O");
        assertThat(result.subOrderNo()).isEqualTo("OS");
        assertThat(result.payAmountMinor()).isNull();
        assertThat(result.currency()).isNull();
        assertThat(result.allocations()).isEmpty();
        verifyNoInteractions(inventoryProviders, preparations, payments);
    }

    @ParameterizedTest
    @CsvSource({
        "100,PREPAY,false,0,STORE_PICKUP,CNY,H5",
        "0,PREPAY,false,0,STORE_PICKUP,CNY,H5",
        "100,POSTPAY,false,0,STORE_PICKUP,CNY,H5",
        "0,POSTPAY,false,0,STORE_PICKUP,CNY,H5",
        "100,POSTPAY,true,0,STORE_PICKUP,CNY,POS",
        "0,POSTPAY,true,0,STORE_PICKUP,CNY,POS",
        "100,POSTPAY,true,20,STORE_PICKUP,CNY,POS",
        "100,POSTPAY,true,20,DINE_IN,CNY,POS",
        "0,POSTPAY,true,0,DINE_IN,CNY,POS",
        // 餐饮点餐 M9 步骤 7a：登录顾客先付堂食（M11）；员工代下先付堂食（当面收，步骤 7c）
        "100,PREPAY,false,0,DINE_IN,CNY,H5",
        "100,PREPAY,true,0,DINE_IN,CNY,POS",
        // 台湾门店的两条主线：桌边后付、柜台先付
        "100,POSTPAY,true,0,DINE_IN,TWD,POS",
        "100,PREPAY,true,0,DINE_IN,TWD,POS",
        // 后付桌的共用购物车：顾客扫码建的，由店员整车送出
        "100,POSTPAY,true,0,DINE_IN,TWD,QR",
        // 先付店的外带：店员代下，当面收款
        "100,PREPAY,true,0,STORE_PICKUP,CNY,POS"
    })
    void frozenMenuPriceWritesOriginalOrderItemsAndRealTaxSharesThenRetainsQuote(
            long price, Mode mode, boolean staff, long discount, String fulfillment, String currency,
            String channel) {
        var refresh = mock(StoreOrderProjection.class);
        service.setProjection(refresh);
        markets(currency);
        long goodsAmount = price * 2;
        long tax = price == 0 ? 0 : 10;
        long net = goodsAmount - discount;
        long due = net + tax;
        var originalIdentity = staff ? new Identity("MAIN", "E", "S", "U", "STAFF") : identity;
        var command =
                command(
                        originalIdentity,
                        staff
                                ? null
                                // 先付堂食：扫桌码的登录顾客带着会话凭证下单
                                : Fulfillments.DINE_IN.equals(fulfillment)
                                        ? new Credentials("SESSION", "secret", "U")
                                        : new Credentials(null, null, "U"),
                        mode);
        var unit =
                new PricingUnit(
                        "LINE",
                        "f".repeat(64),
                        "G",
                        "SKU",
                        "PRICE_V1",
                        "INVOICE",
                        BigDecimal.ZERO,
                        new BigDecimal("2"),
                        new MoneyMinor(currency, price),
                        new MoneyMinor(currency, goodsAmount));
        var snapshot =
                PricingSourceFacts.freeze(
                        new PricingSourceFactsPort.Scope("MAIN", "E", "S"),
                        staff ? null : "H5_SESSION",
                        source,
                        channel,
                        "b".repeat(64),
                        List.of(
                                new PricingSourceFactsPort.Component(
                                        PricingSourceFactsPort.Kind.MAIN, unit)));
        var prepared =
                new Prepared(
                        snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64));
        var line =
                new PricingCheckoutPort.LineVO(
                        "LINE",
                        "f".repeat(64),
                        "INVOICE",
                        "GOODS",
                        "G",
                        "SKU",
                        BigDecimal.ZERO,
                        new BigDecimal("2"),
                        goodsAmount,
                        net,
                        tax,
                        due);
        var quote =
                new PricingCheckoutPort.QuoteVO(
                        "PQ",
                        "READY",
                        Instant.now().plusSeconds(120).toString(),
                        1,
                        "b".repeat(64),
                        currency,
                        List.of(line),
                        new PricingCheckoutPort.TotalsVO(goodsAmount, discount, net, tax, due, due),
                        "a".repeat(64));
        var staffScope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        if (staff) {
            when(preparations.staff(staffScope, source)).thenReturn(prepared);
            when(preparations.confirmStaff(staffScope, source, prepared.preparationHash()))
                    .thenReturn(prepared);
            when(checkout.revalidateStaff(prepared, "STAFF", "PQ", command.confirmationDigest()))
                    .thenReturn(quote);
        } else {
            when(preparations.customer(source, command.credentials())).thenReturn(prepared);
            when(preparations.confirmCustomer(
                            source, command.credentials(), prepared.preparationHash()))
                    .thenReturn(prepared);
            when(checkout.revalidateCustomer(prepared, command.credentials(), "PQ", command.confirmationDigest()))
                    .thenReturn(quote);
        }
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(stores.cards(List.of("S")))
                .thenReturn(
                        Map.of(
                                "S",
                                new StoreDirectoryPort.StoreCard(
                                        "S", "Store", "E", null, "ACTIVE", true, null, null, null,
                                        null, 0, 0)));
        when(users.findActive("MAIN", "U"))
                .thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(merchants.find("E"))
                .thenReturn(
                        Optional.of(
                                new MerchantQueryPort.MerchantBrief(
                                        "E", "Merchant", true, true, null, 0, 0, true, 0, false)));
        // Current retail price is deliberately unrelated: only non-price owner admission facts are
        // used.
        var sku =
                new GoodsQueryPort.SkuSnapshot(
                        "SKU",
                        "G",
                        "E",
                        "Dish",
                        null,
                        "regular",
                        "NORMAL",
                        "CATEGORY",
                        99999,
                        50,
                        true,
                        List.of(fulfillment),
                        null,
                        null,
                        "NORMAL",
                        10,
                        null,
                        "S");
        when(goods.snapshot(List.of("SKU"), Map.of("E", "S"))).thenReturn(Map.of("SKU", sku));
        if (mode == Mode.PREPAY && !staff)
            when(merchants.payCapabilityOf("E", "S"))
                    .thenReturn(
                            new MerchantQueryPort.PayCapability(
                                    Set.of("WECHAT"), false, 100000, 0));
        when(closeRules.unpaidMinutes()).thenReturn(15);
        when(attribution.resolveTrafficSource("U", "E")).thenReturn(AttributionPort.MERCHANT_OWNED);
        when(userDetails.communityOf("U")).thenReturn(Optional.of("COMM"));
        var date = LocalDate.of(2026, 10, 23);
        String orderNo = BizNumber.ORDER.format(date, 1);
        String subNo = BizNumber.SUB_ORDER.format(date, 1);
        when(numbers.next(BizNumber.ORDER))
                .thenReturn(orderNo);
        when(numbers.next(BizNumber.SUB_ORDER))
                .thenReturn(subNo);
        when(ownershipWrites.withStoreLock(any(), any(), any(), any()))
                .thenAnswer(invocation -> ((Supplier<?>) invocation.getArgument(3)).get());
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var intent = new AtomicReference<OrdCreateIntent>();
        var binding = new AtomicReference<OrdIndustryOrderSource>();
        when(intents.insert(any(OrdCreateIntent.class)))
                .thenAnswer(
                        invocation -> {
                            intent.set(invocation.getArgument(0));
                            return 1;
                        });
        when(intents.lock(orderNo)).thenAnswer(invocation -> intent.get());
        when(intents.selectOne(any())).thenAnswer(invocation -> intent.get());
        when(bindings.insert(any(OrdIndustryOrderSource.class)))
                .thenAnswer(
                        invocation -> {
                            binding.set(invocation.getArgument(0));
                            return 1;
                        });
        when(bindings.selectOne(any())).thenAnswer(invocation -> binding.get());
        var inventory = mock(InventoryReservationPort.class);
        when(inventoryProviders.orderedStream()).thenAnswer(invocation -> Stream.of(inventory));
        var stockScope = new InventoryReservationPort.Scope("MAIN", "E", orderNo);
        int lifecycle = mode == Mode.POSTPAY ? 3 : 2;
        when(inventory.reserve(eq(stockScope), any(), eq(900L), eq(lifecycle)))
                .thenReturn(
                        new InventoryReservationPort.Snapshot(
                                stockScope,
                                "RESERVATION",
                                InventoryReservationPort.State.HELD,
                                lifecycle,
                                false,
                                List.of(
                                        new InventoryReservationPort.ReservedLine(
                                                "SKU", 2, subNo))));
        var writtenItem = new AtomicReference<OrdItem>();
        var writtenOrder = new AtomicReference<OrdOrder>();
        when(items.insert(any(OrdItem.class)))
                .thenAnswer(
                        invocation -> {
                            var item = (OrdItem) invocation.getArgument(0);
                            item.setId(10L);
                            writtenItem.set(item);
                            return 1;
                        });
        when(payments.insert(any(OrdOrder.class)))
                .thenAnswer(
                        invocation -> {
                            writtenOrder.set(invocation.getArgument(0));
                            return 1;
                        });
        when(quotes.retain(any(), eq("PQ"), eq(orderNo)))
                .thenReturn(
                        new PricingQuoteCommands.QuoteVO(
                                "PQ",
                                "READY",
                                quote.expiresAt(),
                                "a".repeat(64),
                                "b".repeat(64),
                                "c".repeat(64),
                                "{}",
                                "{}",
                                "{}",
                                "{}",
                                orderNo));
        var writtenSub = new AtomicReference<OrdSubOrder>();
        when(subOrders.insert(any(OrdSubOrder.class)))
                .thenAnswer(
                        call -> {
                            writtenSub.set(call.getArgument(0));
                            return 1;
                        });
        if (mode == Mode.POSTPAY) {
            when(inventory.acceptUnpaid(stockScope))
                    .thenReturn(
                            new InventoryReservationPort.Snapshot(
                                    stockScope,
                                    "RESERVATION",
                                    InventoryReservationPort.State.ACCEPTED_UNPAID,
                                    3,
                                    false,
                                    List.of(
                                            new InventoryReservationPort.ReservedLine(
                                                    "SKU", 2, subNo))));
            when(payments.selectOne(any())).thenAnswer(call -> writtenOrder.get());
            when(subOrders.selectOne(any())).thenAnswer(call -> writtenSub.get());
            when(subOrders.updateById(any(OrdSubOrder.class))).thenReturn(1);
        }
        var result =
                Fulfillments.DINE_IN.equals(fulfillment) && !staff
                        ? service.placeForService(command, "KEY", fulfillment, false)
                        : Fulfillments.DINE_IN.equals(fulfillment)
                        ? service.placeForDiningRoom(command, "KEY")
                        : staff
                                ? service.placeForStore(command, "KEY")
                                : service.place(command, "KEY");
        assertThat(result.status()).isEqualTo("WAIT_PAY");
        assertThat(result.payAmountMinor()).isEqualTo(due);
        assertThat(result.currency()).isEqualTo(currency);
        assertThat(writtenOrder.get().getCurrency()).isEqualTo(currency);
        assertThat(writtenSub.get().getFulfillment()).isEqualTo(fulfillment);
        // 店员代下的自取是门店订单；顾客自己下的自取仍是线上（X45）
        assertThat(writtenSub.get().getOrderChannel()).isEqualTo(
                staff || Fulfillments.DINE_IN.equals(fulfillment) ? "STORE" : "ONLINE");
        // 餐饮单记行业：主单、子单 caller=FOOD，列表「零售」不再把它算进去（订单页完整方案 S03）
        assertThat(writtenOrder.get().getCaller()).isEqualTo("FOOD");
        assertThat(writtenSub.get().getCaller()).isEqualTo("FOOD");
        assertThat(intent.get().getRequestHash())
                .isEqualTo(
                        Fulfillments.DINE_IN.equals(fulfillment)
                                ? PricingSnapshotHash.of(
                                        List.of("INDUSTRY_DINE_IN_PLACEMENT_V1", command))
                                : PricingSnapshotHash.of(command));
        verify(admission).requireFulfillmentAllowed("E", fulfillment, null);
        if (Fulfillments.DINE_IN.equals(fulfillment) && staff) {
            // 堂食的单拿去自取入口重放：同一个键、不同的请求，冲突
            assertThatThrownBy(() -> service.placeForStore(command, "KEY"))
                    .isInstanceOfSatisfying(
                            BizException.class,
                            failure ->
                                    assertThat(failure.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            // 先付单的重放回查合并支付单，这里的替身没有模拟，只验后付
            if (mode == Mode.POSTPAY)
                assertThat(service.placeForDiningRoom(command, "KEY").orderNo())
                        .isEqualTo(result.orderNo());
        }
        assertThat(writtenOrder.get().getGoodsAmount()).isEqualTo(goodsAmount);
        assertThat(writtenOrder.get().getDiscountAmount()).isEqualTo(discount);
        if (mode == Mode.POSTPAY) {
            verifyNoInteractions(refresh);
            assertThat(writtenSub.get().getPayState()).isEqualTo("UNPAID");
            assertThat(writtenSub.get().getPayStage()).isEqualTo("NONE");
            assertThat(writtenSub.get().getProgress()).isEqualTo("STORE".equals(writtenSub.get().getOrderChannel())
                    ? "NONE" : "NEW");
            assertThat(writtenSub.get().getPointsIntegrated()).isZero();
            assertThat(writtenSub.get().getPayScene()).isEqualTo(writtenOrder.get().getPayScene());
        } else {
            verify(refresh).storeOrder(subNo);
        }
        assertThat(writtenSub.get().getDineIdemKey())
                .isEqualTo(mode == Mode.POSTPAY ? intent.get().getIdemKey() : null);
        assertThat(writtenSub.get().getDiscountAmount()).isEqualTo(discount);
        assertThat(writtenSub.get().getDiscountMerchant()).isEqualTo(discount);
        assertThat(writtenItem.get().getPrice()).isEqualTo(price);
        assertThat(writtenItem.get().getQty()).isEqualTo(2);
        assertThat(writtenItem.get().getAmount()).isEqualTo(goodsAmount);
        assertThat(writtenItem.get().getPaidShareMinor()).isEqualTo(due);
        // 先付单自己开票，建单时冻结开票资料；后付的点菜单不开票（开的是结帐单），留空
        boolean invoiced = mode == Mode.PREPAY;
        assertThat(writtenItem.get()).extracting(OrdItem::getLineKind, OrdItem::getInvoiceName, OrdItem::getTaxClass,
                OrdItem::getInvoiceDataSource).containsExactly(invoiced ? "SKU" : null, invoiced ? "Dish" : null,
                invoiced ? "ZERO_RATED" : null, invoiced ? "GOODS" : null);
        assertThat(result.allocations())
                .singleElement()
                .satisfies(
                        allocation -> {
                            assertThat(allocation.orderItemId()).isEqualTo(10L);
                            assertThat(allocation.sourceLineNo()).isEqualTo("LINE");
                            assertThat(allocation.componentRef()).isEqualTo("f".repeat(64));
                            assertThat(allocation.amountMinor()).isEqualTo(due);
                            assertThat(allocation.hash()).hasSize(64);
                        });
        assertThat(binding.get().getStatus())
                .isEqualTo(mode == Mode.POSTPAY ? "ACCEPTED" : "BOUND");
        assertThat(result.orderMode()).isEqualTo(mode.name());
        assertThat(result.inventoryLifecycleVersion()).isEqualTo(lifecycle);
        assertThat(result.acceptedUnpaid()).isEqualTo(mode == Mode.POSTPAY);
        assertThat(writtenOrder.get().getStatus()).isEqualTo("WAIT_PAY");
        assertThat(writtenOrder.get().getPaidAt()).isNull();
        if (mode == Mode.POSTPAY) {
            assertThat(writtenOrder.get().getPayDeadlineAt()).isNull();
            assertThat(writtenSub.get().getStatus()).isEqualTo("WAIT_FULFILL");
            assertThat(
                            (staff
                                            ? service.queryForStore(originalIdentity, "KEY")
                                            : service.query(identity, "KEY"))
                                    .orderNo())
                    .isEqualTo(orderNo);
            verify(inventory, times(1)).acceptUnpaid(stockScope);
            verify(inventory, never()).allocatePaid(any());
            verify(inventory, never()).issue(any(), any());
        }
        assertThat(binding.get().getSourceSubjectNo()).isEqualTo(staff ? null : "H5_SESSION");
        assertThat(writtenOrder.get().getUserNo()).isEqualTo("U");
        assertThat(binding.get().getActorNo()).isEqualTo(staff ? "STAFF" : "U");
        assertThat(binding.get().getAllocationsJson())
                .contains("INVOICE", "taxMinor", "orderItemId");
        assertThat(intent.get().getStatus()).isEqualTo(OrdCreateIntent.COMMITTED);
        verify(quotes).retain(any(), eq("PQ"), eq(orderNo));
        verify(limits).requireMeasured("U", Map.of("G", new BigDecimal("2")), Map.of("G", 10));
        // 餐饮送单时已按批次占过限量、判过停售，建单不再来一次
        verifyNoInteractions(saleRestrictions);
        verify(events).publish(any());
    }

    /** 门店在台湾就只认台币，在大陆就只认人民币。 */
    private void markets(String currency) {
        if ("CNY".equals(currency)) return;
        var markets = mock(MarketPort.class);
        when(merchants.marketOf("E")).thenReturn("TW");
        when(markets.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "Taiwan", currency, 2, "Asia/Taipei", 4.4, true)));
        service.setMarkets(markets);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @SuppressWarnings("unchecked")
    void diningBundlePersistsUnpricedPhysicalChildrenAndReservesOnlyTheirExactDemand(
            boolean withAddon) {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        var command = command(staff, null, Mode.POSTPAY);
        var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var main = bundleUnit("1".repeat(64), "G_SET", "SKU_SET", "1", 1200);
        var soup = bundleUnit("2".repeat(64), "G_SOUP", "SKU_SOUP", "0.250", 0);
        var bread = bundleUnit("3".repeat(64), "G_BREAD", "SKU_BREAD", "2", 0);
        var addon = bundleUnit("4".repeat(64), "G_ADDON", "SKU_ADDON", "0.125", 0);
        var composition = new ArrayList<PricingSourceFactsPort.Component>();
        composition.add(
                new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN, main));
        composition.add(
                new PricingSourceFactsPort.Component(
                        PricingSourceFactsPort.Kind.BUNDLE_INCLUDED, soup));
        composition.add(
                new PricingSourceFactsPort.Component(
                        PricingSourceFactsPort.Kind.BUNDLE_INCLUDED, bread));
        if (withAddon)
            composition.add(
                    new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.ADDON, addon));
        var snapshot =
                PricingSourceFacts.freeze(scope, null, source, "POS", "b".repeat(64), composition);
        var prepared =
                new Prepared(
                        snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64));
        // Included children deliberately have no priced quote line. A selected zero-price addon
        // does.
        var quoteLines = new ArrayList<PricingCheckoutPort.LineVO>();
        quoteLines.add(bundleQuoteLine(main, 1200));
        // 同一来源行的不同组件，故意让报价顺序与写入顺序不同。
        if (withAddon) quoteLines.addFirst(bundleQuoteLine(addon, 0));
        var quote =
                new PricingCheckoutPort.QuoteVO(
                        "PQ",
                        "READY",
                        Instant.now().plusSeconds(120).toString(),
                        1,
                        "b".repeat(64),
                        "CNY",
                        quoteLines,
                        new PricingCheckoutPort.TotalsVO(1200, 0, 1200, 0, 1200, 1200),
                        "a".repeat(64));
        when(preparations.staff(scope, source)).thenReturn(prepared);
        when(preparations.confirmStaff(scope, source, prepared.preparationHash()))
                .thenReturn(prepared);
        when(checkout.revalidateStaff(prepared, "STAFF", "PQ", command.confirmationDigest()))
                .thenReturn(quote);
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(stores.cards(List.of("S")))
                .thenReturn(
                        Map.of(
                                "S",
                                new StoreDirectoryPort.StoreCard(
                                        "S", "Store", "E", null, "ACTIVE", true, null, null, null,
                                        null, 0, 0)));
        when(users.findActive("MAIN", "U"))
                .thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(merchants.find("E"))
                .thenReturn(
                        Optional.of(
                                new MerchantQueryPort.MerchantBrief(
                                        "E", "Merchant", true, true, null, 0, 0, true, 0, false)));
        var skuFacts = new LinkedHashMap<String, GoodsQueryPort.SkuSnapshot>();
        for (var component : composition) {
            var unit = component.unit();
            skuFacts.put(
                    unit.skuNo(),
                    new GoodsQueryPort.SkuSnapshot(
                            unit.skuNo(),
                            unit.goodsNo(),
                            "E",
                            "Dish",
                            null,
                            "regular",
                            unit.quantity().stripTrailingZeros().scale() > 0 ? "FRESH" : "NORMAL",
                            "CATEGORY",
                            99999,
                            50,
                            true,
                            List.of(Fulfillments.DINE_IN),
                            null,
                            null,
                            "NORMAL",
                            10,
                            null,
                            "S"));
        }
        when(goods.snapshot(
                        composition.stream().map(c -> c.unit().skuNo()).distinct().toList(),
                        Map.of("E", "S")))
                .thenReturn(skuFacts);
        when(closeRules.unpaidMinutes()).thenReturn(15);
        when(attribution.resolveTrafficSource("U", "E")).thenReturn(AttributionPort.MERCHANT_OWNED);
        when(userDetails.communityOf("U")).thenReturn(Optional.of("COMM"));
        var date = LocalDate.of(2026, 10, 23);
        String orderNo = BizNumber.ORDER.format(date, 21);
        String subNo = BizNumber.SUB_ORDER.format(date, 21);
        when(numbers.next(BizNumber.ORDER))
                .thenReturn(orderNo);
        when(numbers.next(BizNumber.SUB_ORDER))
                .thenReturn(subNo);
        when(ownershipWrites.withStoreLock(any(), any(), any(), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(3)).get());
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        var intent = new AtomicReference<OrdCreateIntent>();
        var binding = new AtomicReference<OrdIndustryOrderSource>();
        when(intents.insert(any(OrdCreateIntent.class)))
                .thenAnswer(
                        call -> {
                            intent.set(call.getArgument(0));
                            return 1;
                        });
        when(intents.lock(orderNo)).thenAnswer(call -> intent.get());
        when(intents.selectOne(any())).thenAnswer(call -> intent.get());
        when(bindings.insert(any(OrdIndustryOrderSource.class)))
                .thenAnswer(
                        call -> {
                            binding.set(call.getArgument(0));
                            return 1;
                        });
        when(bindings.selectOne(any())).thenAnswer(call -> binding.get());
        var stockScope = new InventoryReservationPort.Scope("MAIN", "E", orderNo);
        var branches = new ArrayList<InventoryDemandPlanPort.Branch>();
        branches.add(
                new InventoryDemandPlanPort.Branch(
                        soup.componentRef(),
                        subNo,
                        "S",
                        "RECIPE_MATERIAL",
                        soup.quantity(),
                        "KG",
                        List.of(
                                new InventoryDemandPlanPort.Leaf(
                                        "SOUP_MATERIAL",
                                        "MATERIAL_SOUP",
                                        new BigDecimal("0.100"),
                                        "KG",
                                        "d".repeat(64))),
                        "RECIPE_SOUP_V1"));
        branches.add(
                new InventoryDemandPlanPort.Branch(
                        bread.componentRef(),
                        subNo,
                        "S",
                        "FINISHED_SKU",
                        bread.quantity(),
                        "EA",
                        List.of(
                                new InventoryDemandPlanPort.Leaf(
                                        "BREAD_SKU",
                                        bread.skuNo(),
                                        bread.quantity(),
                                        "EA",
                                        "e".repeat(64)))));
        if (withAddon)
            branches.add(
                    new InventoryDemandPlanPort.Branch(
                            addon.componentRef(),
                            subNo,
                            "S",
                            "RECIPE_MATERIAL",
                            addon.quantity(),
                            "KG",
                            List.of(
                                    new InventoryDemandPlanPort.Leaf(
                                            "ADDON_MATERIAL",
                                            "MATERIAL_ADDON",
                                            new BigDecimal("0.025"),
                                            "KG",
                                            "f".repeat(64))),
                            "RECIPE_ADDON_V1"));
        var unsigned = new InventoryDemandPlanPort.Plan(stockScope, "DPLAN", null, branches);
        var plan =
                new InventoryDemandPlanPort.Plan(
                        stockScope, "DPLAN", InventoryDemandPlanFacts.hash(unsigned), branches);
        InventoryDemandPlanFacts.validate(plan);
        when(sources.demandPlan(command, orderNo, subNo)).thenReturn(plan);
        var nativeInventory = mock(InventoryDemandPlanPort.class);
        ObjectProvider<InventoryDemandPlanPort> nativeProviders = mock(ObjectProvider.class);
        when(nativeProviders.orderedStream()).thenAnswer(call -> Stream.of(nativeInventory));
        service.demandPlanProviders(nativeProviders);
        var progress =
                branches.stream()
                        .flatMap(
                                branch ->
                                        branch.leaves().stream()
                                                .map(
                                                        leaf ->
                                                                new InventoryDemandPlanPort
                                                                        .Progress(
                                                                        leaf.leafRef(),
                                                                        branch.sourceComponentRef(),
                                                                        subNo,
                                                                        branch.kind(),
                                                                        leaf.itemRef(),
                                                                        leaf.quantity(),
                                                                        BigDecimal.ZERO,
                                                                        BigDecimal.ZERO,
                                                                        leaf.unit(),
                                                                        leaf.definitionHash(),
                                                                        null,
                                                                        null,
                                                                        null,
                                                                        null,
                                                                        "UNKNOWN")))
                        .toList();
        when(nativeInventory.reserve(plan, 900L, 3))
                .thenReturn(
                        new InventoryDemandPlanPort.Receipt(
                                stockScope,
                                "DPLAN",
                                plan.planHash(),
                                "HELD",
                                3,
                                Instant.now().plusSeconds(900),
                                progress));
        when(nativeInventory.acceptUnpaid(stockScope))
                .thenReturn(
                        new InventoryDemandPlanPort.Receipt(
                                stockScope,
                                "DPLAN",
                                plan.planHash(),
                                "ACCEPTED_UNPAID",
                                3,
                                Instant.now().plusSeconds(900),
                                progress));
        var writtenItems = new ArrayList<OrdItem>();
        var writtenOrder = new AtomicReference<OrdOrder>();
        var writtenSub = new AtomicReference<OrdSubOrder>();
        when(items.insert(any(OrdItem.class)))
                .thenAnswer(
                        call -> {
                            var item = (OrdItem) call.getArgument(0);
                            item.setId(100L + writtenItems.size());
                            writtenItems.add(item);
                            return 1;
                        });
        when(payments.insert(any(OrdOrder.class)))
                .thenAnswer(
                        call -> {
                            writtenOrder.set(call.getArgument(0));
                            return 1;
                        });
        when(payments.selectOne(any())).thenAnswer(call -> writtenOrder.get());
        when(subOrders.insert(any(OrdSubOrder.class)))
                .thenAnswer(
                        call -> {
                            writtenSub.set(call.getArgument(0));
                            return 1;
                        });
        when(subOrders.selectOne(any())).thenAnswer(call -> writtenSub.get());
        when(subOrders.updateById(any(OrdSubOrder.class))).thenReturn(1);
        when(quotes.retain(any(), eq("PQ"), eq(orderNo)))
                .thenReturn(
                        new PricingQuoteCommands.QuoteVO(
                                "PQ",
                                "READY",
                                quote.expiresAt(),
                                "a".repeat(64),
                                "b".repeat(64),
                                "c".repeat(64),
                                "{}",
                                "{}",
                                "{}",
                                "{}",
                                orderNo));

        var result = service.placeForDiningRoom(command, "BUNDLE-CREATION");

        assertThat(result.acceptedUnpaid()).isTrue();
        assertThat(result.payAmountMinor()).isEqualTo(1200);
        assertThat(writtenOrder.get().getPayAmount()).isEqualTo(1200);
        assertThat(writtenOrder.get().getPaidAt()).isNull();
        assertThat(writtenSub.get().getFulfillment()).isEqualTo(Fulfillments.DINE_IN);
        assertThat(writtenItems).hasSize(composition.size());
        assertThat(result.allocations()).hasSize(composition.size());
        for (var component : composition) {
            var unit = component.unit();
            String physicalUnit = unit == soup || unit == addon ? "KG" : "EA";
            var item =
                    writtenItems.stream()
                            .filter(i -> unit.componentRef().equals(i.getSourceComponentRef()))
                            .findFirst()
                            .orElseThrow();
            assertThat(item.getSkuNo()).isEqualTo(unit.skuNo());
            assertThat(item.getSaleQuantity()).isEqualByComparingTo(unit.quantity());
            assertThat(item.getQuantityUnit()).isEqualTo(physicalUnit);
            assertThat(item.getPaidShareMinor()).isEqualTo(unit == main ? 1200 : 0);
            assertThat(item.getAmount()).isEqualTo(unit == main ? 1200 : 0);
            assertThat(result.allocations())
                    .filteredOn(a -> a.componentRef().equals(unit.componentRef()))
                    .singleElement()
                    .satisfies(
                            a -> {
                                assertThat(a.orderItemId()).isEqualTo(item.getId());
                                assertThat(a.saleQuantity()).isEqualByComparingTo(unit.quantity());
                                assertThat(a.quantityUnit()).isEqualTo(physicalUnit);
                                assertThat(a.amountMinor()).isEqualTo(unit == main ? 1200 : 0);
                            });
        }
        assertThat(result.allocations().stream().mapToLong(Allocation::amountMinor).sum())
                .isEqualTo(1200);
        assertThat(result.inventoryPlan()).isEqualTo(plan);
        assertThat(binding.get().getDemandPlanHash()).isEqualTo(plan.planHash());
        assertThat(binding.get().getDemandPlanSnapshot()).doesNotContain(main.componentRef());
        assertThat(intent.get().getStockNeedsJson()).isEqualTo("[]");
        assertThat(plan.branches())
                .extracting(InventoryDemandPlanPort.Branch::sourceComponentRef)
                .doesNotContain(main.componentRef())
                .contains(soup.componentRef(), bread.componentRef());
        assertThat(
                        plan.branches().stream()
                                .flatMap(b -> b.leaves().stream())
                                .map(InventoryDemandPlanPort.Leaf::itemRef))
                .doesNotContain(main.skuNo(), soup.skuNo(), addon.skuNo());
        verify(nativeInventory, times(1)).reserve(plan, 900L, 3);
        verify(nativeInventory, times(1)).acceptUnpaid(stockScope);
        verify(nativeInventory, never()).allocatePaid(any());
        verify(nativeInventory, never()).issueTo(any(), any(), any(), any(), any());
        verify(nativeInventory, never()).issue(any(), any(), any(), any(), any());
        verifyNoInteractions(inventoryProviders);
        verify(quotes).retain(any(), eq("PQ"), eq(orderNo));
    }

    private static PricingUnit bundleUnit(
            String component, String goods, String sku, String quantity, long price) {
        var qty = new BigDecimal(quantity);
        return new PricingUnit(
                "BUNDLE_LINE",
                component,
                goods,
                sku,
                "PRICE_V1",
                "BUNDLE_INVOICE",
                BigDecimal.ZERO,
                qty,
                new MoneyMinor("CNY", price),
                new MoneyMinor("CNY", qty.multiply(BigDecimal.valueOf(price)).longValueExact()));
    }

    private static PricingCheckoutPort.LineVO bundleQuoteLine(PricingUnit unit, long amount) {
        return new PricingCheckoutPort.LineVO(
                unit.sourceLineNo(),
                unit.componentRef(),
                unit.taxInvoiceLineRef(),
                "GOODS",
                unit.goodsNo(),
                unit.skuNo(),
                BigDecimal.ZERO,
                unit.quantity(),
                amount,
                amount,
                0,
                amount);
    }

    @Test
    void diningRoomRequiresExplicitProductSupportBeforeAnyOriginalIntentOrStockReserve() {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        var command = command(staff, null, Mode.POSTPAY);
        var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var unit =
                new PricingUnit(
                        "LINE",
                        "f".repeat(64),
                        "G",
                        "SKU",
                        "PRICE",
                        "INVOICE",
                        BigDecimal.ZERO,
                        new BigDecimal("2"),
                        new MoneyMinor("CNY", 100),
                        new MoneyMinor("CNY", 200));
        var snapshot =
                PricingSourceFacts.freeze(
                        scope,
                        null,
                        source,
                        "POS",
                        "b".repeat(64),
                        List.of(
                                new PricingSourceFactsPort.Component(
                                        PricingSourceFactsPort.Kind.MAIN, unit)));
        var prepared =
                new Prepared(
                        snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64));
        when(preparations.staff(scope, source)).thenReturn(prepared);
        when(checkout.revalidateStaff(prepared, "STAFF", "PQ", command.confirmationDigest()))
                .thenReturn(
                        new PricingCheckoutPort.QuoteVO(
                                "PQ",
                                "READY",
                                Instant.now().plusSeconds(120).toString(),
                                1,
                                "b".repeat(64),
                                "CNY",
                                List.of(
                                        new PricingCheckoutPort.LineVO(
                                                "LINE",
                                                "f".repeat(64),
                                                "INVOICE",
                                                "GOODS",
                                                "G",
                                                "SKU",
                                                BigDecimal.ZERO,
                                                new BigDecimal("2"),
                                                200,
                                                200,
                                                0,
                                                200)),
                                new PricingCheckoutPort.TotalsVO(200, 0, 200, 0, 200, 200),
                                "a".repeat(64)));
        when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
        when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
        when(stores.cards(List.of("S")))
                .thenReturn(
                        Map.of(
                                "S",
                                new StoreDirectoryPort.StoreCard(
                                        "S", "Store", "E", null, "ACTIVE", true, null, null, null,
                                        null, 0, 0)));
        when(users.findActive("MAIN", "U"))
                .thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
        when(merchants.find("E"))
                .thenReturn(
                        Optional.of(
                                new MerchantQueryPort.MerchantBrief(
                                        "E", "Merchant", true, true, null, 0, 0, true, 0, false)));
        when(goods.snapshot(List.of("SKU"), Map.of("E", "S")))
                .thenReturn(
                        Map.of(
                                "SKU",
                                new GoodsQueryPort.SkuSnapshot(
                                        "SKU",
                                        "G",
                                        "E",
                                        "Dish",
                                        null,
                                        "regular",
                                        "NORMAL",
                                        "CATEGORY",
                                        99999,
                                        50,
                                        true,
                                        List.of(Fulfillments.STORE_PICKUP),
                                        null,
                                        null,
                                        "NORMAL",
                                        10,
                                        null,
                                        "S")));
        assertThatThrownBy(() -> service.placeForDiningRoom(command, "DINE-IN"))
                .isInstanceOfSatisfying(
                        BizException.class,
                        f ->
                                assertThat(f.errorCode())
                                        .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
        verify(goods).snapshot(List.of("SKU"), Map.of("E", "S"));
        verify(intents, never()).insert(any(OrdCreateIntent.class));
        verifyNoInteractions(payments, subOrders, admission);
    }

    private record AcceptedFixture(
            OrdIndustryOrderSource binding,
            OrdOrder parent,
            OrdSubOrder child,
            InventoryReservationPort inventory,
            InventoryReservationPort.Scope scope) {}

    private AcceptedFixture boundPostpaid() {
        var command = command(identity, new Credentials(null, null, "U"), Mode.POSTPAY);
        String hash = PricingSnapshotHash.of(command);
        var bound = new OrdIndustryOrderSource();
        bound.setTenantNo("MAIN");
        bound.setEntityNo("E");
        bound.setStoreNo("S");
        bound.setBuyerNo("U");
        bound.setActorNo("U");
        bound.setOrderNo("O");
        bound.setSubOrderNo("OS");
        bound.setQuoteNo("PQ");
        bound.setSourceVersion(1L);
        bound.setOrderMode("POSTPAY");
        bound.setStatus("BOUND");
        bound.setRequestHash(hash);
        bound.setAllocationsJson(
                JsonMapper.builder()
                        .build()
                        .writeValueAsString(
                                Map.of(
                                        "allocations",
                                        List.of(
                                                new Allocation(
                                                        "LINE",
                                                        "f".repeat(64),
                                                        10,
                                                        2,
                                                        210,
                                                        "CNY",
                                                        "a".repeat(64))),
                                        "evidence",
                                        List.of())));
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setUserNo("U");
        intent.setRequestHash(hash);
        intent.setStockAuthority("INDUSTRY_INVENTORY_V2");
        intent.setStatus(OrdCreateIntent.COMMITTED);
        intent.setStockNeedsJson(
                JsonMapper.builder()
                        .build()
                        .writeValueAsString(List.of(new StockPort.SkuQty("SKU", 2, "S", "OS", 3))));
        var parent = new OrdOrder();
        parent.setPayGroupNo("O");
        parent.setUserNo("U");
        parent.setStatus("WAIT_PAY");
        parent.setCurrency("CNY");
        parent.setPayAmount(210L);
        var child = new OrdSubOrder();
        child.setPayGroupNo("O");
        child.setStoreOrderNo("OS");
        child.setInventoryLifecycleVersion(3);
        child.setStatus("WAIT_PAY");
        var inventory = mock(InventoryReservationPort.class);
        when(bindings.selectOne(any())).thenReturn(bound);
        when(intents.selectOne(any())).thenReturn(intent);
        when(inventoryProviders.orderedStream()).thenAnswer(call -> Stream.of(inventory));
        lenient().when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient().when(payments.selectOne(any())).thenReturn(parent);
        lenient().when(subOrders.selectOne(any())).thenReturn(child);
        lenient().when(subOrders.updateById(any(OrdSubOrder.class))).thenReturn(1);
        return new AcceptedFixture(
                bound,
                parent,
                child,
                inventory,
                new InventoryReservationPort.Scope("MAIN", "E", "O"));
    }

    @Test
    void
            recoveryOfBoundPostpayUsesOriginalReservationAndAssignsOriginalOwnerPickupCodeWithoutMoney() {
        var fixture = boundPostpaid();
        when(fixture.inventory.acceptUnpaid(fixture.scope))
                .thenReturn(
                        new InventoryReservationPort.Snapshot(
                                fixture.scope,
                                "RES",
                                InventoryReservationPort.State.ACCEPTED_UNPAID,
                                3,
                                false,
                                List.of(
                                        new InventoryReservationPort.ReservedLine(
                                                "SKU", 2, "OS"))));
        var result = service.query(identity, "ORIGINAL-KEY");
        assertThat(result.acceptedUnpaid()).isTrue();
        assertThat(result.status()).isEqualTo("WAIT_PAY");
        assertThat(fixture.parent.getPaidAt()).isNull();
        assertThat(fixture.parent.getPayChannel()).isNull();
        assertThat(fixture.child.getVerifyCode()).matches("[0-9]{6}");
        assertThat(service.query(identity, "ORIGINAL-KEY").orderNo()).isEqualTo("O");
        verify(fixture.inventory, times(1)).acceptUnpaid(fixture.scope);
        verify(fixture.inventory, never()).allocatePaid(any());
        verify(fixture.inventory, never()).issue(any(), any());
        verifyNoInteractions(preparations, checkout, quotes, numbers);
        assertThatThrownBy(
                        () ->
                                service.cancel(
                                        command(
                                                identity,
                                                new Credentials(null, null, "U"),
                                                Mode.POSTPAY),
                                        "K"))
                .isInstanceOf(BizException.class);
        verify(fixture.inventory, never()).cancelAll(any());
    }

    @Test
    void
            acceptanceRejectsHeldWrongQuantityAndInventedPaymentAcknowledgmentBeforeAnyCoreTransition() {
        var fixture = boundPostpaid();
        for (var receipt :
                List.of(
                        new InventoryReservationPort.Snapshot(
                                fixture.scope,
                                "RES",
                                InventoryReservationPort.State.HELD,
                                3,
                                false,
                                List.of(new InventoryReservationPort.ReservedLine("SKU", 2, "OS"))),
                        new InventoryReservationPort.Snapshot(
                                fixture.scope,
                                "RES",
                                InventoryReservationPort.State.ACCEPTED_UNPAID,
                                3,
                                true,
                                List.of(new InventoryReservationPort.ReservedLine("SKU", 2, "OS"))),
                        new InventoryReservationPort.Snapshot(
                                fixture.scope,
                                "RES",
                                InventoryReservationPort.State.ACCEPTED_UNPAID,
                                3,
                                false,
                                List.of(
                                        new InventoryReservationPort.ReservedLine(
                                                "SKU", 1, "OS"))))) {
            when(fixture.inventory.acceptUnpaid(fixture.scope)).thenReturn(receipt);
            assertThatThrownBy(() -> service.acceptUnpaid(identity, "O"))
                    .isInstanceOf(BizException.class);
            assertThat(fixture.binding.getStatus()).isEqualTo("BOUND");
            assertThat(fixture.child.getStatus()).isEqualTo("WAIT_PAY");
        }
        verifyNoInteractions(payments, subOrders, events, logs);
    }

    @Test
    void lateUnpaidAcceptancePreservesAnAlreadyCompletedFulfillment() {
        var fixture = boundPostpaid();
        fixture.child.setStatus("COMPLETED");
        fixture.child.setVerifyCode("123456");
        when(fixture.inventory.acceptUnpaid(fixture.scope))
                .thenReturn(
                        new InventoryReservationPort.Snapshot(
                                fixture.scope,
                                "RES",
                                InventoryReservationPort.State.ISSUED_UNPAID,
                                3,
                                false,
                                List.of(
                                        new InventoryReservationPort.ReservedLine(
                                                "SKU", 2, "OS"))));
        var result = service.acceptUnpaid(identity, "O");
        assertThat(result.fulfillmentStatus()).isEqualTo("COMPLETED");
        assertThat(fixture.child.getVerifyCode()).isEqualTo("123456");
        assertThat(result.status()).isEqualTo("WAIT_PAY");
        verify(subOrders, never()).updateById(any(OrdSubOrder.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void uncertainCancellationRetainsOriginalIntentAndResumesSameOwnerReference(int channel) {
        var original = channel == 0 ? identity : new Identity("MAIN", "E", "S", "U", "STAFF");
        var command =
                command(
                        original,
                        channel == 0 ? new Credentials(null, null, "U") : null,
                        channel == 0 ? Mode.PREPAY : Mode.POSTPAY);
        String fulfillment = channel == 2 ? Fulfillments.DINE_IN : Fulfillments.STORE_PICKUP;
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setUserNo("U");
        intent.setRequestHash(
                channel == 2
                        ? PricingSnapshotHash.of(List.of("INDUSTRY_DINE_IN_PLACEMENT_V1", command))
                        : PricingSnapshotHash.of(command));
        intent.setStockAuthority("INDUSTRY_INVENTORY_V2");
        intent.setStockNeedsJson(NEEDS);
        intent.setStatus(OrdCreateIntent.PREPARED);
        intent.setNextAttemptAt(System.currentTimeMillis() + 120_000);
        var binding = new OrdIndustryOrderSource();
        binding.setTenantNo("MAIN");
        binding.setEntityNo("E");
        binding.setStoreNo("S");
        binding.setBuyerNo("U");
        binding.setActorNo(original.actorNo());
        binding.setOrderNo("O");
        binding.setOrderMode(channel == 0 ? "PREPAY" : "POSTPAY");
        binding.setSubOrderNo("OS");
        binding.setQuoteNo("PQ");
        binding.setSourceVersion(1L);
        binding.setStatus("PREPARED");
        when(intents.selectOne(any())).thenReturn(intent);
        when(intents.lock("O")).thenReturn(intent);
        when(bindings.selectOne(any())).thenReturn(binding);
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var inventory = mock(InventoryReservationPort.class);
        when(inventoryProviders.orderedStream()).thenAnswer(invocation -> Stream.of(inventory));
        var scope = new InventoryReservationPort.Scope("MAIN", "E", "O");
        when(inventory.cancelAll(scope))
                .thenThrow(new IllegalStateException("remote response unknown"))
                .thenReturn(
                        new InventoryReservationPort.Snapshot(
                                scope,
                                "R",
                                InventoryReservationPort.State.RELEASED,
                                channel == 0 ? 2 : 3,
                                false,
                                List.of()));
        assertThatThrownBy(
                        () -> {
                            if (channel == 0) service.cancel(command, "K");
                            else service.cancelForStore(command, "K", fulfillment);
                        })
                .isInstanceOf(IllegalStateException.class);
        assertThat(intent.getStatus()).isEqualTo(OrdCreateIntent.RECOVERING);
        assertThat(binding.getStatus()).isEqualTo("PREPARED");
        assertThatThrownBy(
                        () -> {
                            if (channel == 0) service.place(command, "K");
                            else if (channel == 2) service.placeForDiningRoom(command, "K");
                            else service.placeForStore(command, "K");
                        })
                .isInstanceOf(BizException.class);
        intent.setNextAttemptAt(0L);
        var recovered =
                channel == 0 ? service.query(identity, "K") : service.queryForStore(original, "K");
        assertThat(recovered.status()).isEqualTo("RELEASED");
        assertThat(recovered.payAmountMinor()).isNull();
        assertThat(intent.getStatus()).isEqualTo(OrdCreateIntent.RELEASED);
        verify(inventory, times(2)).cancelAll(scope);
        verifyNoInteractions(preparations, quotes, payments, items, sources);
    }

    /** 店员先付下单结果不明后补查：原来只认后付，批次会一直停在「未知」。 */
    @ParameterizedTest
    @ValueSource(strings = {"PREPAY", "POSTPAY"})
    void staffRecoveryReadsBothPayModes(String mode) {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setUserNo("U");
        intent.setStatus(OrdCreateIntent.RELEASED);
        var binding = new OrdIndustryOrderSource();
        binding.setTenantNo("MAIN");
        binding.setEntityNo("E");
        binding.setStoreNo("S");
        binding.setBuyerNo("U");
        binding.setActorNo("STAFF");
        binding.setOrderNo("O");
        binding.setSubOrderNo("OS");
        binding.setQuoteNo("PQ");
        binding.setOrderMode(mode);
        binding.setSourceVersion(1L);
        binding.setStatus("RELEASED");
        when(intents.selectOne(any())).thenReturn(intent);
        when(bindings.selectOne(any())).thenReturn(binding);
        assertThat(service.queryForStore(staff, "K").status()).isEqualTo("RELEASED");
    }

    @ParameterizedTest
    @CsvSource({"STORE_PICKUP,POS", "DINE_IN,POS", "DINE_IN,QR"})
    void cancellationBeforeIntentCreatesOriginalTombstoneAndBlocksLatePlacement(
            String fulfillment, String channel) {
        var actor = new Identity("MAIN", "E", "S", "U", "STAFF");
        var command = command(actor, null, Mode.POSTPAY);
        var unit =
                new PricingUnit(
                        "LINE",
                        "f".repeat(64),
                        "G",
                        "SKU",
                        "PRICE_V1",
                        "INVOICE",
                        BigDecimal.ZERO,
                        BigDecimal.ONE,
                        new MoneyMinor("CNY", 100),
                        new MoneyMinor("CNY", 100));
        var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
        var snapshot =
                PricingSourceFacts.freeze(
                        scope,
                        null,
                        source,
                        channel,
                        "b".repeat(64),
                        List.of(
                                new PricingSourceFactsPort.Component(
                                        PricingSourceFactsPort.Kind.MAIN, unit)));
        when(sources.cancellationForStore(command, "ORIGINAL", fulfillment)).thenReturn(snapshot);
        var date = LocalDate.of(2026, 10, 24);
        String order = BizNumber.ORDER.format(date, 1);
        String child = BizNumber.SUB_ORDER.format(date, 1);
        when(numbers.next(BizNumber.ORDER))
                .thenReturn(order);
        when(numbers.next(BizNumber.SUB_ORDER))
                .thenReturn(child);
        when(ownershipWrites.withStoreLock(any(), any(), any(), any()))
                .thenAnswer(call -> ((Supplier<?>) call.getArgument(3)).get());
        var storedIntent = new AtomicReference<OrdCreateIntent>();
        var storedBinding = new AtomicReference<OrdIndustryOrderSource>();
        when(intents.selectOne(any())).thenAnswer(call -> storedIntent.get());
        when(bindings.selectOne(any())).thenAnswer(call -> storedBinding.get());
        when(intents.insert(any(OrdCreateIntent.class)))
                .thenAnswer(
                        call -> {
                            storedIntent.set(call.getArgument(0));
                            return 1;
                        });
        when(bindings.insert(any(OrdIndustryOrderSource.class)))
                .thenAnswer(
                        call -> {
                            storedBinding.set(call.getArgument(0));
                            return 1;
                        });
        var cancelled = service.cancelForStore(command, "ORIGINAL", fulfillment);
        assertThat(cancelled.status()).isEqualTo("RELEASED");
        assertThat(cancelled.orderMode()).isEqualTo("POSTPAY");
        assertThat(cancelled.inventoryLifecycleVersion()).isEqualTo(3);
        assertThat(cancelled.allocations()).isEmpty();
        assertThat(storedIntent.get().getStockNeedsJson()).isEqualTo("[]");
        assertThatThrownBy(
                        () -> {
                            if (Fulfillments.DINE_IN.equals(fulfillment))
                                service.placeForDiningRoom(command, "ORIGINAL");
                            else service.placeForStore(command, "ORIGINAL");
                        })
                .isInstanceOf(BizException.class);
        assertThat(service.cancelForStore(command, "ORIGINAL", fulfillment)).isEqualTo(cancelled);
        verify(sources).cancellationForStore(command, "ORIGINAL", fulfillment);
        verify(sources, never()).staff(any(), any());
        verifyNoInteractions(inventoryProviders, preparations, checkout, payments, items, quotes);
    }

    @Test
    void ownerAbsentReadCannotMasqueradeAsDurableCancellationProof() {
        var command = command(identity, new Credentials(null, null, "U"), Mode.PREPAY);
        var intent = new OrdCreateIntent();
        intent.setPayNo("O");
        intent.setUserNo("U");
        intent.setRequestHash(PricingSnapshotHash.of(command));
        intent.setStockAuthority("INDUSTRY_INVENTORY_V2");
        intent.setStockNeedsJson(NEEDS);
        intent.setStatus(OrdCreateIntent.PREPARED);
        intent.setNextAttemptAt(System.currentTimeMillis() + 120_000);
        var binding = new OrdIndustryOrderSource();
        binding.setTenantNo("MAIN");
        binding.setEntityNo("E");
        binding.setOrderNo("O");
        binding.setStatus("PREPARED");
        when(intents.selectOne(any())).thenReturn(intent);
        when(intents.lock("O")).thenReturn(intent);
        when(bindings.selectOne(any())).thenReturn(binding);
        when(manager.getTransaction(any())).thenAnswer(invocation -> new SimpleTransactionStatus());
        var inventory = mock(InventoryReservationPort.class);
        when(inventoryProviders.orderedStream()).thenAnswer(invocation -> Stream.of(inventory));
        var scope = new InventoryReservationPort.Scope("MAIN", "E", "O");
        when(inventory.cancelAll(scope))
                .thenReturn(
                        new InventoryReservationPort.Snapshot(
                                scope,
                                null,
                                InventoryReservationPort.State.ABSENT,
                                0,
                                false,
                                List.of()));
        assertThatThrownBy(() -> service.cancel(command, "K"))
                .isInstanceOfSatisfying(
                        BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(intent.getStatus()).isEqualTo(OrdCreateIntent.RECOVERING);
        assertThat(binding.getStatus()).isEqualTo("PREPARED");
    }

    /** 非餐饮来源的到店服务单：员工代下先付，会员或散客都收；台币、带让价；不占库存 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void registeredIndustryPlacesPrepaidStoreServiceWithoutTouchingStock(boolean member) {
        markets("TWD");
        var f = new ServiceOrder(member, "SERVICE", "TWD", "TWD");
        var result = service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true);
        assertThat(result.status()).isEqualTo("WAIT_PAY");
        assertThat(result.orderMode()).isEqualTo("PREPAY");
        assertThat(result.currency()).isEqualTo("TWD");
        assertThat(result.payAmountMinor()).isEqualTo(180);
        assertThat(f.order.get().getCaller()).isEqualTo("BEAUTY");
        assertThat(f.sub.get().getCaller()).isEqualTo("BEAUTY");
        assertThat(f.sub.get().getFulfillment()).isEqualTo(Fulfillments.STORE_VERIFY);
        assertThat(f.sub.get().getOrderKind()).isEqualTo("NORMAL");
        assertThat(f.sub.get().getDiscountMerchant()).isEqualTo(20);
        assertThat(f.binding.get().getSourceSystem()).isEqualTo("BEAUTY");
        assertThat(f.binding.get().getStatus()).isEqualTo("BOUND");
        assertThat(f.binding.get().getDemandPlanHash()).isNull();
        assertThat(f.intent.get().getStockNeedsJson()).isEqualTo("[]");
        assertThat(f.intent.get().getStatus()).isEqualTo(OrdCreateIntent.COMMITTED);
        verifyNoInteractions(inventoryProviders);
        verify(sources, never()).demandPlan(any(), any(), any());
        // 自己没占过限量的行业，由零售建单时扣一次
        verify(saleRestrictions).sell(argThat(sale -> sale.storeOrderNo().equals(f.sub.get().getStoreOrderNo())
                && sale.lines().size() == 1 && sale.lines().getFirst().skuNo().equals("SKU")
                && sale.lines().getFirst().enforce()));
    }

    /** 店员代下、只给了代客方：报价算的是哪位会员，四处的买家、限购、显示的顾客名就都是他；代客方照旧留着 */
    @Test
    void staffOrderForAPartyBelongsToTheMemberInTheQuote() {
        markets("TWD");
        var f = new ServiceOrder(false, "SERVICE", "TWD", "TWD");
        f.limited(3);
        f.quotedFor("U");

        assertThat(service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true).status())
                .isEqualTo("WAIT_PAY");

        assertThat(List.of(f.intent.get().getUserNo(), f.binding.get().getBuyerNo(), f.order.get().getUserNo(),
                f.sub.get().getUserNo())).containsOnly("U");
        assertThat(f.binding.get().getPartyNo()).isEqualTo("WALK_IN");
        assertThat(f.sub.get().getBuyerNickname()).isEqualTo("Buyer");
        verify(limits).requireMeasured(eq("U"), any(), eq(Map.of("G", 3)));
    }

    /** 报价没带会员的散客单与以前一样：没有买家，显示代客方的名字 */
    @Test
    void staffOrderForAPartyWithoutAMemberStaysAnonymous() {
        markets("TWD");
        var f = new ServiceOrder(false, "SERVICE", "TWD", "TWD");
        assertThat(service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true).status())
                .isEqualTo("WAIT_PAY");
        assertThat(List.of(f.intent.get().getUserNo(), f.binding.get().getBuyerNo(), f.order.get().getUserNo(),
                f.sub.get().getUserNo())).containsOnly("");
        assertThat(f.sub.get().getBuyerNickname()).isEqualTo("Walk-in");
    }

    @Test
    void anAnonymousPartyStillCannotBuyWhatIsLimitedPerPerson() {
        var f = new ServiceOrder(false, "SERVICE", "TWD", "TWD");
        f.limited(3);
        assertUnsupported(() -> service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true));
        verifyNoInteractions(inventoryProviders, payments, items);
    }

    /** 报价之后会员的帐号停用了：不建单 */
    @Test
    void aMemberWhoseAccountIsNoLongerActiveCannotBeTheBuyer() {
        var f = new ServiceOrder(false, "SERVICE", "TWD", "TWD");
        f.quotedFor("U-GONE");
        assertUnsupported(() -> service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true));
        verifyNoInteractions(inventoryProviders, payments, items);
    }

    /** 顾客自己下单：报价算的是别的会员就拒绝，不能借这条路把单记到别人名下 */
    @Test
    void aCustomerCannotPlaceAQuotePricedForAnotherMember() {
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        var own = f.byCustomer();
        f.quotedFor("U-OTHER");
        var mine = preparations.customer(own.source(), own.credentials());
        var priced = checkout.revalidateCustomer(mine, own.credentials(), "PQ", "a".repeat(64));
        when(checkout.revalidateCustomer(mine, own.credentials(), "PQ", "a".repeat(64))).thenReturn(
                new PricingCheckoutPort.QuoteVO(priced.quoteNo(), priced.status(), priced.expiresAt(),
                        priced.sourceVersion(), priced.sourceHash(), priced.currency(), priced.lines(),
                        priced.totals(), priced.confirmationDigest(), List.of(), null));
        assertThatThrownBy(() -> service.placeForService(own, "OWN", Fulfillments.STORE_VERIFY, false))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
        verifyNoInteractions(inventoryProviders, payments, items);
    }

    /** 实物商品不走到店服务；试算单的币种必须就是来源价格的币种 */
    @ParameterizedTest
    @CsvSource({"NORMAL,TWD", "VIRTUAL,TWD", "CARD,TWD", "SERVICE,CNY"})
    void storeServiceRejectsPhysicalGoodsAndARelabelledCurrency(String goodsType, String quoteCurrency) {
        var f = new ServiceOrder(true, goodsType, "TWD", quoteCurrency);
        assertUnsupported(() -> service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true));
        verifyNoInteractions(inventoryProviders, payments, items);
    }

    /** 买家确认与自动收货都认库存回执，服务单没有回执，收下来就永远完成不了：建单时拒绝 */
    @Test
    void storeServiceIsRejectedWhereTheMerchantRequiresBuyerConfirmation() {
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        when(admission.requireFulfillmentAllowed("E", Fulfillments.STORE_VERIFY, null)).thenReturn(true);
        assertUnsupported(() -> service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true));
        verifyNoInteractions(inventoryProviders, payments, items);
    }

    /** 没有支付方式也没有收款通道：店员当面收现金，照收；顾客自己付不了，拒绝并说清原因。有一个通道就都收 */
    @Test
    void prepayWithoutAnyChannelIsTakenByStaffAndRefusedToCustomers() {
        markets("TWD");
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        when(merchants.payCapabilityOf("E", "S"))
                .thenReturn(new MerchantQueryPort.PayCapability(Set.of(), false, 0, 0));
        when(merchants.activeChannelsOf("E", "S")).thenReturn(Set.of());
        var own = f.byCustomer();
        assertThatThrownBy(() -> service.placeForService(own, "OWN", Fulfillments.STORE_VERIFY, false))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.STORE_ONLINE_PAY_NOT_OPEN));
        verifyNoInteractions(inventoryProviders, payments, items);

        assertThat(service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true).status())
                .isEqualTo("WAIT_PAY");
    }

    /** 支付服务连不上：店员代下的当面收现金，照建、根本不去问；顾客自己下的照旧被挡，什么都没写 */
    @Test
    void prepayByStaffIsTakenWhilePaymentIsDownAndCustomersAreStillRefused() {
        markets("TWD");
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        var down = new IllegalStateException("pay down");
        lenient().when(merchants.payCapabilityOf("E", "S")).thenThrow(down);
        var own = f.byCustomer();
        assertThatThrownBy(() -> service.placeForService(own, "OWN", Fulfillments.STORE_VERIFY, false)).isSameAs(down);
        verifyNoInteractions(inventoryProviders, payments, items);

        clearInvocations(merchants);
        assertThat(service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true).status())
                .isEqualTo("WAIT_PAY");
        verify(merchants, never()).payCapabilityOf(any(), any());
        verify(merchants, never()).activeChannelsOf(any(), any());
    }

    /** near-pay 只说收款号开没开通、不回支付方式：有已生效的通道，顾客就能自己下先付单 */
    @Test
    void customerPrepayIsTakenOnceAnyChannelIsActive() {
        markets("TWD");
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        when(merchants.payCapabilityOf("E", "S"))
                .thenReturn(new MerchantQueryPort.PayCapability(Set.of(), false, 0, 0));
        when(merchants.activeChannelsOf("E", "S")).thenReturn(Set.of("LINEPAY"));
        assertThat(service.placeForService(f.byCustomer(), "OWN", Fulfillments.STORE_VERIFY, false).status())
                .isEqualTo("WAIT_PAY");
    }

    /** 先付让价按声明放行：没声明的行业（餐饮）照旧拒绝 */
    @Test
    void prepaidConcessionIsRejectedUnlessTheSourceDeclaresIt() {
        var f = new ServiceOrder(true, "SERVICE", "TWD", "TWD");
        var demo = IndustrySourceFixture.DEMO;
        doReturn(Optional.of(new IndustrySourceDeclaration(demo.sourceSystem(), demo.industryCode(),
                demo.pricingTypes(), demo.orderTypes(), demo.amendmentTypes(), demo.fulfillmentTypes(),
                demo.fulfillments(), false))).when(industries).find(demo.sourceSystem());
        assertUnsupported(() -> service.placeForService(f.command, "KEY", Fulfillments.STORE_VERIFY, true));
        verifyNoInteractions(inventoryProviders, payments, items);
    }

    /** 到店服务只收先付；没登记的来源、没声明的来源类型、没声明的履约方式都明确拒绝，且不留下任何写入 */
    @Test
    void placementAdmitsOnlyWhatTheSourceDeclared() {
        var staff = new Identity("MAIN", "E", "S", "U", "STAFF");
        assertUnsupported(() -> service.placeForService(
                command(IndustrySourceFixture.DEMO_SOURCE, staff, Mode.POSTPAY), "K", Fulfillments.STORE_VERIFY, true));
        assertUnsupported(() -> service.placeForService(
                command(IndustrySourceFixture.DEMO_SOURCE, staff, Mode.POSTPAY), "K",
                Fulfillments.MERCHANT_DELIVERY, true));
        assertUnsupported(() -> service.placeForService(
                command(source, staff, Mode.PREPAY), "K", Fulfillments.STORE_VERIFY, true));
        for (var unknown : List.of(new PricingSourceRef("OTHER", "WORK_ORDER", "W1", 1, null, null),
                new PricingSourceRef("BEAUTY", "CART", "W1", 1, null, null),
                new PricingSourceRef("FOOD", "CHECK", "W1", 1, null, null))) {
            assertUnsupported(() -> service.placeForService(
                    command(unknown, staff, Mode.PREPAY), "K", Fulfillments.STORE_VERIFY, true));
            assertUnsupported(() -> service.placeForStore(command(unknown, staff, Mode.POSTPAY), "K"));
            assertUnsupported(() -> service.cancelForStore(
                    command(unknown, staff, Mode.POSTPAY), "K", Fulfillments.DINE_IN));
        }
        verifyNoInteractions(intents, preparations, inventoryProviders, payments, quotes);
    }

    private static Command command(PricingSourceRef source, Identity actor, Mode mode) {
        return new Command(actor, source, null, "PQ", "a".repeat(64), mode, "B_APP");
    }

    private static void assertUnsupported(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    /** 一张测试行业的到店服务单：单价 200，让价 20 */
    private final class ServiceOrder {
        final Command command;
        final AtomicReference<OrdCreateIntent> intent = new AtomicReference<>();
        final AtomicReference<OrdIndustryOrderSource> binding = new AtomicReference<>();
        final AtomicReference<OrdOrder> order = new AtomicReference<>();
        final AtomicReference<OrdSubOrder> sub = new AtomicReference<>();

        ServiceOrder(boolean member, String goodsType, String sourceCurrency, String quoteCurrency) {
            var demo = IndustrySourceFixture.DEMO_SOURCE;
            var actor = member ? new Identity("MAIN", "E", "S", "U", "STAFF")
                    : new Identity("MAIN", "E", "S", "", "STAFF", "WALK_IN");
            command = IndustryOrderServiceTest.command(demo, actor, Mode.PREPAY);
            var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
            var unit = new PricingUnit("LINE", "f".repeat(64), "G", "SKU", "PRICE_V1", "INVOICE", BigDecimal.ZERO,
                    BigDecimal.ONE, new MoneyMinor(sourceCurrency, 200), new MoneyMinor(sourceCurrency, 200));
            var snapshot = PricingSourceFacts.freeze(scope, null, demo, "POS", "b".repeat(64),
                    List.of(new PricingSourceFactsPort.Component(PricingSourceFactsPort.Kind.MAIN, unit)));
            var prepared = new Prepared(snapshot, null, null, null, Instant.now().plusSeconds(120), "c".repeat(64));
            var quote = new PricingCheckoutPort.QuoteVO("PQ", "READY", Instant.now().plusSeconds(120).toString(), 1,
                    "b".repeat(64), quoteCurrency,
                    List.of(new PricingCheckoutPort.LineVO("LINE", "f".repeat(64), "INVOICE", "GOODS", "G", "SKU",
                            BigDecimal.ZERO, BigDecimal.ONE, 200, 180, 0, 180)),
                    new PricingCheckoutPort.TotalsVO(200, 20, 180, 0, 180, 180), "a".repeat(64));
            lenient().when(preparations.staff(scope, demo)).thenReturn(prepared);
            lenient().when(preparations.confirmStaff(scope, demo, prepared.preparationHash())).thenReturn(prepared);
            lenient().when(checkout.revalidateStaff(prepared, "STAFF", "PQ", "a".repeat(64))).thenReturn(quote);
            lenient().when(ownerScopes.entityActive("MAIN", "E")).thenReturn(true);
            lenient().when(ownerScopes.storesOwned("MAIN", "E", Set.of("S"))).thenReturn(true);
            lenient().when(stores.cards(List.of("S"))).thenReturn(Map.of("S", new StoreDirectoryPort.StoreCard("S",
                    "Store", "E", null, "ACTIVE", true, null, null, null, null, 0, 0)));
            lenient().when(users.findActive("MAIN", "U"))
                    .thenReturn(Optional.of(new UserScopeFactsPort.ActiveUser("U", "Buyer")));
            lenient().when(sources.party(command))
                    .thenReturn(new PricingSourceFactsPort.Party(scope, "WALK_IN", "GUEST", "Walk-in", null, null, "W1", 1));
            lenient().when(merchants.find("E")).thenReturn(Optional.of(new MerchantQueryPort.MerchantBrief("E",
                    "Merchant", true, true, null, 0, 0, true, 0, false)));
            lenient().when(merchants.payCapabilityOf("E", "S"))
                    .thenReturn(new MerchantQueryPort.PayCapability(Set.of("CASH"), false, 100000, 0));
            lenient().when(goods.snapshot(List.of("SKU"), Map.of("E", "S"))).thenReturn(Map.of("SKU",
                    new GoodsQueryPort.SkuSnapshot("SKU", "G", "E", "Service", null, "60min", goodsType, "CATEGORY",
                            200, 0, true, List.of(Fulfillments.STORE_VERIFY), null, null, "NORMAL", null, null, "S")));
            lenient().when(closeRules.unpaidMinutes()).thenReturn(15);
            lenient().when(attribution.resolveTrafficSource("U", "E")).thenReturn(AttributionPort.MERCHANT_OWNED);
            lenient().when(userDetails.communityOf("U")).thenReturn(Optional.of("COMM"));
            documents();
        }

        /** 这张报价算的是哪位会员 */
        void quotedFor(String userNo) {
            lenient().when(quotes.get(any(), eq("PQ"))).thenReturn(stored(userNo));
        }

        private static PricingQuoteCommands.QuoteVO stored(String userNo) {
            String result = userNo == null ? "{}" : "{\"benefits\":{\"userNo\":\"" + userNo + "\"}}";
            return new PricingQuoteCommands.QuoteVO("PQ", "READY", Instant.now().plusSeconds(120).toString(),
                    "a".repeat(64), "b".repeat(64), "c".repeat(64), "{}", "{}", "{}", result, null);
        }

        /** 这件每人限购几份 */
        void limited(int perUser) {
            when(goods.snapshot(List.of("SKU"), Map.of("E", "S"))).thenReturn(Map.of("SKU",
                    new GoodsQueryPort.SkuSnapshot("SKU", "G", "E", "Service", null, "60min", "SERVICE", "CATEGORY",
                            200, 0, true, List.of(Fulfillments.STORE_VERIFY), null, null, "NORMAL", perUser, null,
                            "S")));
        }

        /** 同一张单由登录顾客自己下 */
        Command byCustomer() {
            var demo = IndustrySourceFixture.DEMO_SOURCE;
            var own = new Command(identity, demo, new Credentials(null, null, "U"), "PQ", "a".repeat(64), Mode.PREPAY,
                    "H5");
            var scope = new PricingSourceFactsPort.Scope("MAIN", "E", "S");
            var staff = preparations.staff(scope, demo);
            var mine = PricingSourceFacts.freeze(scope, "U", demo, "H5", "b".repeat(64), staff.source().composition());
            var prepared = new Prepared(mine, null, null, null, staff.expiresAt(), staff.preparationHash());
            var quote = checkout.revalidateStaff(staff, "STAFF", "PQ", "a".repeat(64));
            when(preparations.customer(demo, own.credentials())).thenReturn(prepared);
            lenient().when(preparations.confirmCustomer(demo, own.credentials(), prepared.preparationHash()))
                    .thenReturn(prepared);
            when(checkout.revalidateCustomer(prepared, own.credentials(), "PQ", "a".repeat(64))).thenReturn(quote);
            return own;
        }

        private void documents() {
            var date = LocalDate.of(2026, 12, 22);
            String orderNo = BizNumber.ORDER.format(date, 1);
            String subNo = BizNumber.SUB_ORDER.format(date, 1);
            lenient().when(numbers.next(BizNumber.ORDER))
                    .thenReturn(orderNo);
            lenient().when(numbers.next(BizNumber.SUB_ORDER))
                    .thenReturn(subNo);
            lenient().when(ownershipWrites.withStoreLock(any(), any(), any(), any()))
                    .thenAnswer(call -> ((Supplier<?>) call.getArgument(3)).get());
            lenient().when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
            lenient().when(intents.insert(any(OrdCreateIntent.class))).thenAnswer(call -> keep(intent, call.getArgument(0)));
            lenient().when(intents.lock(orderNo)).thenAnswer(call -> intent.get());
            lenient().when(intents.selectOne(any())).thenAnswer(call -> intent.get());
            lenient().when(bindings.insert(any(OrdIndustryOrderSource.class)))
                    .thenAnswer(call -> keep(binding, call.getArgument(0)));
            lenient().when(bindings.selectOne(any())).thenAnswer(call -> binding.get());
            lenient().when(payments.insert(any(OrdOrder.class))).thenAnswer(call -> keep(order, call.getArgument(0)));
            lenient().when(subOrders.insert(any(OrdSubOrder.class))).thenAnswer(call -> keep(sub, call.getArgument(0)));
            lenient().when(items.insert(any(OrdItem.class))).thenAnswer(call -> {
                ((OrdItem) call.getArgument(0)).setId(10L);
                return 1;
            });
            quotedFor(null);
            lenient().when(quotes.retain(any(), eq("PQ"), eq(orderNo))).thenReturn(new PricingQuoteCommands.QuoteVO(
                    "PQ", "READY", Instant.now().plusSeconds(120).toString(), "a".repeat(64), "b".repeat(64),
                    "c".repeat(64), "{}", "{}", "{}", "{}", orderNo));
        }

        private static <T> int keep(AtomicReference<T> holder, T written) {
            holder.set(written);
            return 1;
        }
    }
}

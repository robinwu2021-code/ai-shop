package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.food.service.support.PrepayTableOccupancy;
import ai.neargo.shop.food.service.SalesQuotaClaimService;
import ai.neargo.shop.food.service.BusinessReturnService;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.spi.trade.IndustryCheckoutPort;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.food.service.DiningIdentityService;
import org.mockito.ArgumentCaptor;
import ai.neargo.shop.food.dto.DiningIdentityContracts.StaffPartyReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.SessionCredentialVO;
import ai.neargo.shop.food.dto.DiningIdentityContracts.PartyVO;
import ai.neargo.shop.food.dto.CancelDiningOrderReq;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.CatalogItemVO;
import ai.neargo.shop.food.dto.CatalogMenuVO;
import ai.neargo.shop.food.dto.CatalogSkuVO;
import ai.neargo.shop.food.dto.CatalogVO;
import ai.neargo.shop.food.dto.CreateDiningOrderReq;
import ai.neargo.shop.food.dto.CreateStaffDiningOrderReq;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.DishVO;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes;
import ai.neargo.shop.food.dto.MeasurementPolicy;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.dto.StoreTradingOptions;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.service.impl.DiningTransactionRecoveryServiceImpl;
import ai.neargo.shop.food.service.impl.DiningCheckoutServiceImpl;
import ai.neargo.shop.food.service.DiningReturnService;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ChargeIntentMapper;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbChargeIntent;
import ai.neargo.shop.food.entity.FnbCheckCart;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.policy.DiningPriceSourcePolicy;
import ai.neargo.shop.food.policy.DiningPricingSourcePolicy;
import ai.neargo.shop.food.service.CheckBusinessGuardService;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningPricingFactsService;
import ai.neargo.shop.food.service.DiningOrderAuthorityService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.DiningOrderServiceImpl;
import ai.neargo.shop.food.service.impl.SalesQuotaClaimServiceImpl;
import ai.neargo.shop.food.service.support.FrozenQuoteLines;
import ai.neargo.shop.spi.food.DiningOrderAccepted;
import ai.neargo.shop.spi.product.DishOfferQueryPort.Offer;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort.SkuIdentityFact;
import ai.neargo.shop.food.dto.DiningPlaceAuthority;
import ai.neargo.shop.food.service.support.ManualDiscounts;
import ai.neargo.shop.spi.merchant.ManagerGrantPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.PricingCheckoutPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceRef;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.stubbing.Answer;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Real FOOD transactions/quota/source allocations surround a durable external owner-document
 * fixture. The fixture models the original core RPC boundary; core order/tax implementation is
 * tested by its own module.
 */
class DiningOrderServiceTest extends FoodWriteGuardFixture {
    private static final CartAccess BUYER = new CartAccess(null, null, "BUYER");
    private static final String COMPONENT =
            PricingSnapshotHash.of(List.of("SRC", List.of("MAIN", "SKU")));
    private static final String DIGEST = "d".repeat(64);
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-10-23T12:00:00Z"), ZoneOffset.UTC);

    /** 门店设定替身返回的能力清单；要测开关的用例在 run 之前改它。 */
    private List<String> capabilities = List.of();

    /** 散客桌送单时服务端建的代客方；非空时零售替身要求下单身份是它而不是会员。 */
    private String tableParty;
    /** 门店付法与这张单不同时才设 */
    private String storePayPolicy;
    private final DiningIdentityService identities = mock(DiningIdentityService.class);

    private IndustryOrderPort.Identity placingIdentity(String actor) {
        return new IndustryOrderPort.Identity(
                "MAIN", "E", "A", tableParty == null ? "BUYER" : null, actor, tableParty);
    }

    private void tableParty(String number) {
        tableParty = number;
        when(identities.createStaffParty(anyString(), anyString(), anyString(), any(), anyString()))
                .thenReturn(new SessionCredentialVO(new PartyVO("GUEST", "E", "A", number, null, "CHECK",
                        CLOCK.instant().plusSeconds(3600), List.of("STAFF_PARTY"), "CHECK", null, 0, 0L), "secret"));
    }

    private record Context(
            Fixture fixture,
            DiningOrderService service,
            Supplier<DiningOrderService> restart,
            DiningPricingFactsService facts,
            PricingCheckoutPort pricing,
            AtomicBoolean failBind,
            AtomicBoolean timeout,
            AtomicInteger coreCalls,
            AtomicReference<IndustryOrderPort.Result> receipt,
            IndustryOrderPort core,
            CheckCartService carts,
            SqlSessionTemplate session,
            PlatformTransactionManager manager,
            SalesQuotaClaimServiceImpl quotas,
            OutboxPublisher publisher) {}

    private void run(Consumer<Context> test) {
        run(false, test);
    }

    private void run(boolean postpay, Consumer<Context> test) {
        run(postpay, false, test);
    }

    private void run(boolean postpay, boolean staff, Consumer<Context> test) {
        run(postpay, staff, false, test);
    }

    private void run(boolean postpay, boolean staff, boolean dineIn, Consumer<Context> test) {
        runner().run(
                        context -> {
                            Fixture f = prepare(context);
                            SqlSessionTemplate sql = context.getBean(SqlSessionTemplate.class);
                            List<Class<?>> mapperTypes =
                                    List.of(
                                            OperationReceiptMapper.class,
                                            CheckCartMapper.class,
                                            StorePolicyMapper.class,
                                            OrderBatchMapper.class,
                                            CoreOrderBindingMapper.class,
                                            OrderLineMapper.class,
                                            CoreLineAllocationMapper.class);
                            for (Class<?> type : mapperTypes) {
                                if (!sql.getConfiguration().hasMapper(type))
                                    sql.getConfiguration().addMapper(type);
                            }
                            for (Class<?> type :
                                    List.of(
                                            FnbOperationReceipt.class,
                                            FnbCheckCart.class,
                                            FnbStorePolicy.class,
                                            FnbOrderBatch.class,
                                            FnbCoreOrderBinding.class,
                                            FnbOrderLine.class,
                                            FnbCoreLineAllocation.class)) create(f, type);
                            ProductTables.create(f.sql());
                            f.sql()
                                    .execute(
                                            "CREATE UNIQUE INDEX ux_cart ON"
                                                + " fnb_check_cart(cart_no)");
                            f.sql()
                                    .execute(
                                            "CREATE UNIQUE INDEX ux_batch_key ON"
                                                + " fnb_order_batch(entity_no,store_no,request_key)");
                            f.sql()
                                    .execute(
                                            "CREATE UNIQUE INDEX ux_binding ON"
                                                + " fnb_core_order_binding(store_order_no)");
                            f.sql()
                                    .execute(
                                            "CREATE UNIQUE INDEX ux_source_line ON"
                                                + " fnb_order_line(batch_no,source_line_ref)");
                            f.sql()
                                    .execute(
                                            "CREATE TABLE core_owner_document_fixture (source_batch"
                                                + " VARCHAR(32) PRIMARY KEY,order_no VARCHAR(32)"
                                                + " UNIQUE,receipt TEXT)");
                            f.sql()
                                    .execute(
                                            "CREATE TABLE food_acceptance_outbox_fixture (batch_no"
                                                + " VARCHAR(32) PRIMARY KEY,document TEXT)");
                            f.sql()
                                    .update(
                                            "INSERT INTO"
                                                + " fnb_check_cart(entity_no,cart_no,store_no,buyer_no,status,order_source,fulfillment,session_no)"
                                                + " VALUES('E','C','A','BUYER','OPEN','H5','PICKUP','SESSION')");
                            f.sql()
                                    .update(
                                            "INSERT INTO ind_store_policy(tenant_no,industry_code,entity_no,policy_no,store_no,timezone,cutover_minute,pay_policy) VALUES('MAIN','FNB','E','P','A','UTC',240,'PREPAY')");
                            if (postpay)
                                f.sql().update("UPDATE ind_store_policy SET pay_policy='POSTPAY'");
                            if (staff)
                                f.sql()
                                        .update(
                                                "UPDATE fnb_check_cart SET"
                                                    + " order_source='POS',buyer_no=NULL");
                            ProductTables.quota(f.sql(), "E", "A", "SKU", "R", BigDecimal.TEN);
                            ObjectMapper json = context.getBean(ObjectMapper.class);
                            if (dineIn)
                                f.sql()
                                        .update(
                                                "UPDATE fnb_check_cart SET"
                                                    + " fulfillment='DINE_IN',check_no='CHECK',session_no=NULL");
                            DiningPriceFacts evidence = facts(json, staff, dineIn);
                            var source = new PricingSourceRef("FOOD", "CART", "C", 0, null, null);
                            var projection =
                                    DiningPricingSourcePolicy.project(
                                            evidence, null, source, staff ? null : "SESSION");
                            var quote =
                                    new PricingCheckoutPort.QuoteVO(
                                            "Q",
                                            "CONFIRMED",
                                            "2026-10-23T13:00:00Z",
                                            0,
                                            projection.prices().sourceSnapshotHash(),
                                            "CNY",
                                            List.of(
                                                    new PricingCheckoutPort.LineVO(
                                                            "SRC",
                                                            COMPONENT,
                                                            "SRC",
                                                            "MAIN",
                                                            "G",
                                                            "SKU",
                                                            BigDecimal.ZERO,
                                                            new BigDecimal("2"),
                                                            1010,
                                                            918,
                                                            92,
                                                            1010)),
                                            new PricingCheckoutPort.TotalsVO(
                                                    1010, 0, 918, 92, 1010, 1010),
                                            DIGEST);
                            CheckCartService carts = mock(CheckCartService.class);
                            // 购物车的锁车、关车、解锁照真实实现的效果落到库里（带条件的更新），别的方法仍是替身
                            doAnswer(call -> {
                                String cart = call.getArgument(2);
                                Long version = call.getArgument(3);
                                if (f.sql().update("UPDATE fnb_check_cart SET status='SUBMITTING' WHERE cart_no=? "
                                        + "AND status IN ('OPEN','SUBMITTING') AND version=?", cart, version) != 1) {
                                    throw BizException.of(ErrorCode.CONFLICT);
                                }
                                return null;
                            }).when(carts).lockForPlacement(anyString(), anyString(), anyString(),
                                    anyLong(), anyString(), anyString());
                            doAnswer(call -> {
                                String cart = call.getArgument(2);
                                return f.sql().update("UPDATE fnb_check_cart SET status='CLOSED',"
                                        + "version=version+1 WHERE cart_no=? AND status IN ('OPEN','SUBMITTING')", cart);
                            })
                                    .when(carts).closePlaced(anyString(), anyString(), anyString(), anyString());
                            doAnswer(call -> {
                                String cart = call.getArgument(2);
                                return f.sql().update("UPDATE fnb_check_cart SET status='OPEN' "
                                        + "WHERE cart_no=? AND status='SUBMITTING'", cart);
                            })
                                    .when(carts).unlockPlacement(anyString(), anyString(), anyString(), anyString());
                            doAnswer(call -> {
                                String cart = call.getArgument(2);
                                return f.sql().update("UPDATE fnb_check_cart SET status='OPEN',version=version+1 "
                                        + "WHERE cart_no=? AND status='SUBMITTING'", cart);
                            })
                                    .when(carts).reopenPlacement(anyString(), anyString(), anyString(), anyString());
                            CartVO publicCart =
                                    new CartVO(
                                            "C",
                                            "A",
                                            null,
                                            "SESSION",
                                            null,
                                            "OPEN",
                                            "H5",
                                            "PICKUP",
                                            null,
                                            0L,
                                            evidence.payload().cart().lines());
                            when(carts.customerGetCart("C", BUYER))
                                    .thenReturn(new CartResultVO(publicCart));
                            when(carts.getCart("E", "A", "C"))
                                    .thenReturn(new CartResultVO(evidence.payload().cart()));
                            var diningAuthority = new AtomicInteger();
                            doAnswer(
                                            call -> {
                                                // 堂食授权只在写批次之前问一次，而且不在下单的事务里（下单不再拿预点单的锁）
                                                diningAuthority.incrementAndGet();
                                                assertThat(
                                                                TransactionSynchronizationManager
                                                                        .isActualTransactionActive())
                                                        .isFalse();
                                                assertThat(dineIn).isTrue();
                                                return null;
                                            })
                                    .when(carts)
                                    .requireDiningRoomCart("E", "A", "C");
                            DiningPricingFactsService facts = mock(DiningPricingFactsService.class);
                            when(facts.customer("C", BUYER, 0))
                                    .thenAnswer(
                                            call -> {
                                                outside();
                                                return evidence;
                                            });
                            when(facts.staff("E", "A", "C", 0))
                                    .thenAnswer(
                                            call -> {
                                                outside();
                                                return evidence;
                                            });
                            PricingCheckoutPort pricing = mock(PricingCheckoutPort.class);
                            when(pricing.revalidateCustomer(any(), any(), anyString(), anyString()))
                                    .thenAnswer(
                                            call -> {
                                                outside();
                                                return quote;
                                            });
                            when(pricing.revalidateStaff(
                                            any(), anyString(), any(), anyString(), anyString()))
                                    .thenAnswer(
                                            call -> {
                                                outside();
                                                return quote;
                                            });
                            StoreOperationService policies = mock(StoreOperationService.class);
                            when(policies.getPolicy(anyString(), anyString(), any()))
                                    .thenAnswer(
                                            call -> {
                                                outside();
                                                return new StoreOperationPolicyResultVO(
                                                        "P",
                                                        "UTC",
                                                        240,
                                                        storePayPolicy != null ? storePayPolicy : postpay ? "POSTPAY" : "PREPAY",
                                                        capabilities,
                                                        0);
                                            });
                            var quotas =
                                    new SalesQuotaClaimServiceImpl(
                                            ProductTables.quotas(sql),
                                            sql.getMapper(StorePolicyMapper.class),
                                            sql.getMapper(OrderBatchMapper.class),
                                            CLOCK);
                            AtomicBoolean failBind = new AtomicBoolean();
                            AtomicBoolean timeout = new AtomicBoolean();
                            AtomicInteger calls = new AtomicInteger();
                            AtomicReference<IndustryOrderPort.Result> receipt =
                                    new AtomicReference<>(
                                            postpay ? postpayReceipt(true) : receipt(2, 1010));
                            IndustryOrderPort core = mock(IndustryOrderPort.class);
                            Answer<IndustryOrderPort.Result> placement =
                                    call -> {
                                        outside();
                                        calls.incrementAndGet();
                                        IndustryOrderPort.Command command = call.getArgument(0);
                                        String batch = call.getArgument(1);
                                        assertThat(command.identity())
                                                .isEqualTo(
                                                        placingIdentity(staff ? "STAFF" : "BUYER"));
                                        assertThat(command.source()).isEqualTo(source);
                                        assertThat(
                                                        f.sql()
                                                                .queryForObject(
                                                                        "SELECT batch_no FROM"
                                                                            + " fnb_order_batch",
                                                                        String.class))
                                                .isEqualTo(batch);
                                        assertThat(
                                                        f.sql()
                                                                .queryForObject(
                                                                        "SELECT frozen_request FROM"
                                                                            + " fnb_order_batch",
                                                                        String.class))
                                                .isNotBlank();
                                        assertThat(
                                                        f.sql()
                                                                .queryForObject(
                                                                        "SELECT reserved_qty FROM"
                                                                            + " prd_sales_quota",
                                                                        BigDecimal.class))
                                                .isEqualByComparingTo("2");
                                        assertThat(
                                                        f.sql()
                                                                .queryForObject(
                                                                        "SELECT consumed_qty FROM"
                                                                            + " prd_sales_quota",
                                                                        BigDecimal.class))
                                                .isEqualByComparingTo("0");
                                        if (f.sql()
                                                        .queryForObject(
                                                                "SELECT COUNT(*) FROM"
                                                                    + " core_owner_document_fixture"
                                                                    + " WHERE source_batch=?",
                                                                Integer.class,
                                                                batch)
                                                == 0) {
                                            f.sql()
                                                    .update(
                                                            "INSERT INTO"
                                                                + " core_owner_document_fixture"
                                                                + " VALUES(?,?,?)",
                                                            batch,
                                                            receipt.get().orderNo(),
                                                            json.writeValueAsString(receipt.get()));
                                        }
                                        if (timeout.get())
                                            throw new IllegalStateException(
                                                    "original-core-response-lost");
                                        return json.readValue(
                                                f.sql()
                                                        .queryForObject(
                                                                "SELECT receipt FROM"
                                                                    + " core_owner_document_fixture"
                                                                    + " WHERE source_batch=?",
                                                                String.class,
                                                                batch),
                                                IndustryOrderPort.Result.class);
                                    };
                            when(core.place(any(), anyString())).thenAnswer(placement);
                            when(core.placeForStore(any(), anyString()))
                                    .thenAnswer(
                                            call -> {
                                                assertThat(dineIn).isFalse();
                                                return placement.answer(call);
                                            });
                            when(core.placeForDiningRoom(any(), anyString()))
                                    .thenAnswer(
                                            call -> {
                                                assertThat(dineIn).isTrue();
                                                assertThat(diningAuthority).hasValue(1);
                                                assertThat(
                                                                f.sql()
                                                                        .queryForObject(
                                                                                "SELECT check_no"
                                                                                    + " FROM"
                                                                                    + " fnb_order_batch",
                                                                                String.class))
                                                        .isEqualTo("CHECK");
                                                assertThat(
                                                                f.sql()
                                                                        .queryForObject(
                                                                                "SELECT fulfillment"
                                                                                    + " FROM"
                                                                                    + " fnb_order_batch",
                                                                                String.class))
                                                        .isEqualTo("DINE_IN");
                                                return placement.answer(call);
                                            });
                            when(core.placeForService(
                                            any(), anyString(), anyString(), anyBoolean()))
                                    .thenAnswer(
                                            call -> {
                                                if (dineIn) {
                                                    assertThat(diningAuthority).hasValue(1);
                                                    assertThat(call.getArgument(2, String.class))
                                                            .isEqualTo("DINE_IN");
                                                }
                                                return placement.answer(call);
                                            });
                            Answer<IndustryOrderPort.Result> query =
                                    call -> {
                                        outside();
                                        String batch = call.getArgument(1);
                                        return json.readValue(
                                                f.sql()
                                                        .queryForObject(
                                                                "SELECT receipt FROM"
                                                                    + " core_owner_document_fixture"
                                                                    + " WHERE source_batch=?",
                                                                String.class,
                                                                batch),
                                                IndustryOrderPort.Result.class);
                                    };
                            when(core.query(any(), anyString())).thenAnswer(query);
                            when(core.queryForStore(any(), anyString()))
                                    .thenAnswer(
                                            call -> {
                                                assertThat(
                                                                call.getArgument(
                                                                        0,
                                                                        IndustryOrderPort.Identity
                                                                                .class))
                                                        .isEqualTo(
                                                                placingIdentity("STAFF"));
                                                return query.answer(call);
                                            });
                            when(core.get(any(), anyString()))
                                    .thenAnswer(
                                            call -> {
                                                outside();
                                                String order = call.getArgument(1);
                                                return json.readValue(
                                                        f.sql()
                                                                .queryForObject(
                                                                        "SELECT receipt FROM"
                                                                            + " core_owner_document_fixture"
                                                                            + " WHERE order_no=?",
                                                                        String.class,
                                                                        order),
                                                        IndustryOrderPort.Result.class);
                                            });
                            CoreLineAllocationMapper original =
                                    sql.getMapper(CoreLineAllocationMapper.class);
                            CoreLineAllocationMapper allocationRows =
                                    (CoreLineAllocationMapper)
                                            Proxy.newProxyInstance(
                                                    CoreLineAllocationMapper.class.getClassLoader(),
                                                    new Class<?>[] {CoreLineAllocationMapper.class},
                                                    (proxy, method, args) -> {
                                                        if (method.getName().equals("insert")
                                                                && failBind.getAndSet(false)) {
                                                            throw new IllegalStateException(
                                                                    "food-bind-failed-after-core-created");
                                                        }
                                                        try {
                                                            return method.invoke(original, args);
                                                        } catch (
                                                                InvocationTargetException failure) {
                                                            throw failure.getCause();
                                                        }
                                                    });
                            var kitchen = mock(KitchenTaskService.class);
                            when(kitchen.freezeRoutes(anyString(), anyString(), any())).thenAnswer(call -> {
                                List<String> skus = call.getArgument(2);
                                if (stationMissing)
                                    throw BizException.of(ErrorCode.FOOD_DISH_STATION_MISSING, skus.toArray());
                                return new FrozenRoutes(List.of());
                            });
                            var publisher = mock(OutboxPublisher.class);
                            when(publisher.publish(any(), any()))
                                    .thenAnswer(
                                            call -> {
                                                assertThat(
                                                                TransactionSynchronizationManager
                                                                        .isActualTransactionActive())
                                                        .isTrue();
                                                // 先付堂食绑定、作废发的批次事件不是受理，不记进受理夹具
                                                if (!(call.getArgument(0)
                                                        instanceof DiningOrderAccepted event))
                                                    return null;
                                                f.sql()
                                                        .update(
                                                                "INSERT INTO"
                                                                    + " food_acceptance_outbox_fixture"
                                                                    + " VALUES(?,?)",
                                                                event.batchNo(),
                                                                json.writeValueAsString(event));
                                                return null;
                                            });
                            Supplier<DiningOrderService> restart =
                                    () ->
                                            new DiningOrderServiceImpl(
                                                    carts,
                                                    facts,
                                                    policies,
                                                    quotas,
                                                    sql.getMapper(CheckCartMapper.class),
                                                    sql.getMapper(StorePolicyMapper.class),
                                                    sql.getMapper(OrderBatchMapper.class),
                                                    sql.getMapper(CoreOrderBindingMapper.class),
                                                    sql.getMapper(OrderLineMapper.class),
                                                    allocationRows,
                                                    () -> core,
                                                    () -> pricing,
                                                    json,
                                                    CLOCK,
                                                    context.getBean(
                                                            PlatformTransactionManager.class),
                                                    postpay || staff ? kitchen : null,
                                                    postpay || staff ? publisher : null,
                                                    mock(OrderComponentMapper.class),
                                                    sql.getMapper(OperationReceiptMapper.class))
                                                    .withIdentities(() -> identities);
                            test.accept(
                                    new Context(
                                            f,
                                            restart.get(),
                                            restart,
                                            facts,
                                            pricing,
                                            failBind,
                                            timeout,
                                            calls,
                                            receipt,
                                            core,
                                            carts,
                                            sql,
                                            context.getBean(PlatformTransactionManager.class),
                                            quotas,
                                            publisher));
                        });
    }

    @Test
    void pendingStaffCancellationSurvivesRestartAndReplaysTheOriginalOwnerKey() {
        run(
                true,
                true,
                c -> {
                    c.receipt.set(
                            new IndustryOrderPort.Result(
                                    "ORDER",
                                    "SUB",
                                    "Q",
                                    "PREPARED",
                                    null,
                                    null,
                                    0,
                                    3,
                                    List.of(),
                                    "POSTPAY",
                                    null,
                                    false));
                    c.timeout.set(true);
                    var request =
                            new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "POSTPAY");
                    assertThatThrownBy(
                                    () -> c.service.staffPlace("E", "A", "STAFF", request, "PLACE"))
                            .isInstanceOf(IllegalStateException.class);
                    String number =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    long version =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT version FROM fnb_order_batch", Long.class);
                    var released =
                            new IndustryOrderPort.Result(
                                    "ORDER",
                                    "SUB",
                                    "Q",
                                    "RELEASED",
                                    null,
                                    null,
                                    0,
                                    3,
                                    List.of(),
                                    "POSTPAY",
                                    null,
                                    false);
                    // This batch now owns the full quota: live saleability is zero and must not
                    // block withdrawal.
                    c.fixture.sql().update("UPDATE prd_sales_quota SET quota_qty=2");
                    var cancelCalls = new AtomicInteger();
                    when(c.core.cancelForStore(any(), anyString(), anyString()))
                            .thenAnswer(
                                    call -> {
                                        outside();
                                        var command =
                                                call.getArgument(
                                                        0, IndustryOrderPort.Command.class);
                                        var frozen =
                                                c.service.authorizeCancellation(
                                                        command,
                                                        number,
                                                        call.getArgument(2, String.class));
                                        assertThat(frozen.prices().baseTotal().minor())
                                                .isEqualTo(1010);
                                        assertThat(frozen.source().sourceVersion()).isZero();
                                        assertThatThrownBy(
                                                        () ->
                                                                c.service.authorizeCancellation(
                                                                        command, number, "DINE_IN"))
                                                .isInstanceOf(BizException.class);
                                        if (cancelCalls.incrementAndGet() == 1)
                                            throw new IllegalStateException("cancel response lost");
                                        assertThat(call.getArgument(1, String.class))
                                                .isEqualTo(number);
                                        assertThat(
                                                        call.getArgument(
                                                                        0,
                                                                        IndustryOrderPort.Command
                                                                                .class)
                                                                .identity()
                                                                .actorNo())
                                                .isEqualTo("STAFF");
                                        assertThat(
                                                        c.fixture
                                                                .sql()
                                                                .queryForObject(
                                                                        "SELECT status FROM"
                                                                            + " fnb_order_batch",
                                                                        String.class))
                                                .isEqualTo("CANCEL_PENDING");
                                        return released;
                                    });
                    var cancel =
                            new CancelDiningOrderReq(version, "Guest withdrew before acceptance");
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffCancel(
                                                    "E",
                                                    "A",
                                                    "SUPERVISOR",
                                                    number,
                                                    cancel,
                                                    "CANCEL"))
                            .isInstanceOf(IllegalStateException.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("CANCEL_PENDING");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT reserved_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                    var result =
                            c.restart
                                    .get()
                                    .staffCancel("E", "A", "SUPERVISOR", number, cancel, "CANCEL");
                    assertThat(result.status()).isEqualTo("CANCELLED");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT reserved_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("0");
                    assertThat(
                                    c.restart
                                            .get()
                                            .staffCancel(
                                                    "E",
                                                    "A",
                                                    "SUPERVISOR",
                                                    number,
                                                    cancel,
                                                    "CANCEL")
                                            .status())
                            .isEqualTo("CANCELLED");
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffCancel(
                                                    "E",
                                                    "A",
                                                    "SUPERVISOR",
                                                    number,
                                                    new CancelDiningOrderReq(
                                                            version, "changed reason"),
                                                    "CANCEL"))
                            .isInstanceOf(BizException.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_operation_receipt",
                                                    Integer.class))
                            .isOne();
                    assertThat(c.coreCalls).hasValue(1);
                    verify(c.facts, times(1)).staff("E", "A", "C", 0);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isZero();
                });
    }

    @Test
    void originalCoreCommitWinsCancellationRaceWithoutDroppingDebtOrKitchenAcceptance() {
        run(
                true,
                true,
                c -> {
                    c.timeout.set(true);
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffPlace(
                                                    "E",
                                                    "A",
                                                    "STAFF",
                                                    new CreateStaffDiningOrderReq(
                                                            "BUYER", "C", 0, "Q", DIGEST,
                                                            "POSTPAY"),
                                                    "PLACE"))
                            .isInstanceOf(IllegalStateException.class);
                    String number =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    long version =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT version FROM fnb_order_batch", Long.class);
                    when(c.core.cancelForStore(any(), anyString(), anyString()))
                            .thenThrow(BizException.of(ErrorCode.CONFLICT));
                    var actual =
                            c.service.staffCancel(
                                    "E",
                                    "A",
                                    "STAFF",
                                    number,
                                    new CancelDiningOrderReq(version, "withdraw"),
                                    "CANCEL");
                    assertThat(actual.status()).isEqualTo("ACCEPTED");
                    assertThat(actual.coreStatus()).isEqualTo("WAIT_PAY");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT consumed_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_operation_receipt WHERE "
                                                            + "action='REJECT_CANCEL_PLACEMENT'",
                                                    Integer.class))
                            .isOne();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isOne();
                });
    }

    @Test
    void acceptedStaffBatchCannotUsePendingCancellationToEraseItsOriginalOrder() {
        run(
                true,
                true,
                c -> {
                    var placed =
                            c.service.staffPlace(
                                    "E",
                                    "A",
                                    "STAFF",
                                    new CreateStaffDiningOrderReq(
                                            "BUYER", "C", 0, "Q", DIGEST, "POSTPAY"),
                                    "PLACE");
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffCancel(
                                                    "E",
                                                    "A",
                                                    "STAFF",
                                                    placed.batchNo(),
                                                    new CancelDiningOrderReq(
                                                            placed.version(), "cancel"),
                                                    "CANCEL"))
                            .isInstanceOf(BizException.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("ACCEPTED");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_operation_receipt",
                                                    Integer.class))
                            .isZero();
                });
    }

    private static DiningPriceFacts facts(ObjectMapper json) {
        return facts(json, false);
    }

    private static DiningPriceFacts facts(ObjectMapper json, boolean staff) {
        return facts(json, staff, false);
    }

    private static DiningPriceFacts facts(ObjectMapper json, boolean staff, boolean dineIn) {
        return facts(json, staff, dineIn, "C", "SRC");
    }

    private static DiningPriceFacts facts(
            ObjectMapper json, boolean staff, boolean dineIn, String cartNo, String sourceLineRef) {
        OrderLineInput line =
                new OrderLineInput(
                        sourceLineRef,
                        "MENU",
                        "ITEM",
                        "REV",
                        "G",
                        "SKU",
                        new BigDecimal("2"),
                        null,
                        null,
                        List.of(),
                        List.of());
        CartVO cart =
                new CartVO(
                        cartNo,
                        "A",
                        dineIn ? "CHECK" : null,
                        dineIn ? null : "SESSION",
                        null,
                        "OPEN",
                        staff ? "POS" : "H5",
                        dineIn ? "DINE_IN" : "PICKUP",
                        null,
                        0L,
                        List.of(line));
        CatalogMenuVO menu = new CatalogMenuVO("MENU", "REV", 1L, "Menu", 0, null, List.of());
        CatalogItemVO item =
                new CatalogItemVO(
                        "MENU",
                        "ITEM",
                        "CAT",
                        "Category",
                        "G",
                        "Dish",
                        null,
                        new DishVO(
                                "G",
                                "SINGLE",
                                0,
                                null,
                                new MeasurementPolicy("EA", "COUNT", 0, null),
                                0,
                                0),
                        List.of(),
                        List.of(
                                new CatalogSkuVO(
                                        "SKU", null, null, 505L, "CNY", "KNOWN", 10, "KNOWN", true,
                                        false, null, true, false, null)));
        CatalogVO catalog =
                new CatalogVO(
                        "A",
                        staff ? "POS" : "H5",
                        dineIn ? "DINE_IN" : "PICKUP",
                        null,
                        List.of(menu),
                        List.of(item));
        Offer offer = new Offer("SKU", "G", "E", "A", 505L, "CNY", "KNOWN", 10, "KNOWN", true);
        var payload =
                new DiningPriceFacts.Payload(
                        "E",
                        staff ? null : "SESSION",
                        cart,
                        List.of(
                                new DiningPriceFacts.MenuRef(
                                        "MENU", "REV", 1, "a".repeat(64), List.of())),
                        List.of(new SkuIdentityFact("SKU", "G", "E", "A", 0)),
                        List.of(offer),
                        List.of(
                                new DiningPriceFacts.Restriction(
                                        "SKU", false, new BigDecimal("10"), true, List.of())),
                        DiningPriceSourcePolicy.compose(cart, catalog, Map.of("SKU", offer), json),
                        new DiningPriceFacts.Composition(List.of(menu), List.of(item)),
                        "CNY",
                        1010L);
        return new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
    }

    private static IndustryOrderPort.Result receipt(int qty, long amount) {
        return new IndustryOrderPort.Result(
                "ORDER",
                "SUB",
                "Q",
                "WAIT_PAY",
                "CNY",
                amount,
                0,
                2,
                List.of(
                        new IndustryOrderPort.Allocation(
                                "SRC", COMPONENT, 42, qty, amount, "CNY", "b".repeat(64))));
    }

    private static CreateDiningOrderReq request() {
        return new CreateDiningOrderReq("C", 0, "Q", DIGEST, "PREPAY");
    }

    private static void outside() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(DataScopeContext.isSkipped()).isFalse();
    }

    private static void create(Fixture f, Class<?> type) {
        var info = TableInfoHelper.getTableInfo(type);
        String columns =
                info.getFieldList().stream()
                        .map(
                                field -> {
                                    Class<?> java = field.getPropertyType();
                                    String column = field.getColumn();
                                    String sqlType =
                                            java == Long.class
                                                    ? "BIGINT"
                                                    : java == Integer.class
                                                            ? "INT"
                                                            : java == BigDecimal.class
                                                                    ? "DECIMAL(18,6)"
                                                                    : java == LocalDateTime.class
                                                                            ? "DATETIME(3)"
                                                                            : java
                                                                                            == LocalDate
                                                                                                    .class
                                                                                    ? "DATE"
                                                                                    : "VARCHAR(255)";
                                    if (Set.of(
                                                    "frozen_request",
                                                    "quota_claim_refs",
                                                    "display_snapshot",
                                                    "config_revision_nos")
                                            .contains(column)) {
                                        sqlType = "TEXT";
                                    }
                                    if (Set.of("version", "deleted").contains(column))
                                        sqlType += " DEFAULT 0";
                                    if (column.equals("tenant_no")) sqlType += " DEFAULT 'MAIN'";
                                    return column + " " + sqlType;
                                })
                        .collect(Collectors.joining(","));
        f.sql()
                .execute(
                        "CREATE TABLE "
                                + info.getTableName()
                                + " (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                                + columns
                                + ")");
    }

    private static CreateDiningOrderReq postpayRequest() {
        var original = request();
        return new CreateDiningOrderReq(
                original.cartNo(),
                original.version(),
                original.quoteNo(),
                original.confirmationDigest(),
                "POSTPAY");
    }

    private static IndustryOrderPort.Result postpayReceipt(boolean accepted) {
        var original = receipt(2, 1010);
        return new IndustryOrderPort.Result(
                original.orderNo(),
                original.subOrderNo(),
                original.quoteNo(),
                "WAIT_PAY",
                original.currency(),
                original.payAmountMinor(),
                original.sourceVersion(),
                3,
                original.allocations(),
                "POSTPAY",
                accepted ? "WAIT_FULFILL" : "WAIT_PAY",
                accepted);
    }

    private static CreateStaffDiningOrderReq staffRequest() {
        return new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "POSTPAY");
    }

    @Test
    void sameCheckSecondCartCreatesIndependentBatchAndCoreOrderWithoutOverwritingFirstRound() {
        run(true, true, true, c -> {
            var first = c.service.staffPlace("E", "A", "STAFF", staffRequest(), "DINING-ROUND-1");
            var db = c.fixture.sql();
            var firstBatch = db.queryForMap("SELECT * FROM fnb_order_batch WHERE batch_no=?", first.batchNo());
            var firstLines = db.queryForList("SELECT * FROM fnb_order_line WHERE batch_no=? ORDER BY id", first.batchNo());
            var firstAllocations = db.queryForList("SELECT a.* FROM fnb_core_line_allocation a JOIN fnb_order_line l ON l.entity_no=a.entity_no AND l.food_line_no=a.food_line_no WHERE l.batch_no=? ORDER BY a.id", first.batchNo());
            var firstBinding = db.queryForMap("SELECT * FROM fnb_core_order_binding WHERE batch_no=?", first.batchNo());
            assertThat(first.status()).isEqualTo("ACCEPTED");
            assertThat(first.checkNo()).isEqualTo("CHECK");
            assertThat(firstLines).hasSize(1);
            assertThat(firstAllocations).hasSize(1);

            db.update("INSERT INTO fnb_check_cart(entity_no,cart_no,store_no,status,order_source,fulfillment,check_no) VALUES ('E','C2','A','OPEN','POS','DINE_IN','CHECK')");
            var json = new ObjectMapper();
            var secondFacts = facts(json, true, true, "C2", "SRC2");
            var secondSource = new PricingSourceRef("FOOD", "CART", "C2", 0, null, null);
            var secondProjection = DiningPricingSourcePolicy.project(secondFacts, null, secondSource, null);
            var secondComponent = secondFacts.payload().units().getFirst().componentRef();
            var secondQuote = new PricingCheckoutPort.QuoteVO(
                    "Q2", "CONFIRMED", "2026-10-23T13:00:00Z", 0,
                    secondProjection.prices().sourceSnapshotHash(), "CNY",
                    List.of(new PricingCheckoutPort.LineVO("SRC2", secondComponent, "SRC2", "MAIN", "G", "SKU", BigDecimal.ZERO, new BigDecimal("2"), 1010, 918, 92, 1010)),
                    new PricingCheckoutPort.TotalsVO(1010, 0, 918, 92, 1010, 1010), DIGEST);
            when(c.carts.getCart("E", "A", "C2")).thenReturn(new CartResultVO(secondFacts.payload().cart()));
            when(c.facts.staff("E", "A", "C2", 0)).thenAnswer(call -> { outside(); return secondFacts; });
            var secondAuthority = new AtomicInteger();
            doAnswer(call -> {
                secondAuthority.incrementAndGet();
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                return null;
            }).when(c.carts).requireDiningRoomCart("E", "A", "C2");
            // Only this new round uses the local authoritative quote; original retries use receipts.
            doAnswer(call -> {
                outside();
                assertThat(call.getArgument(2, PricingSourceRef.class)).isEqualTo(secondSource);
                assertThat(call.getArgument(3, String.class)).isEqualTo("Q2");
                return secondQuote;
            }).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
            var secondReceipt = new IndustryOrderPort.Result(
                    "ORDER2", "SUB2", "Q2", "WAIT_PAY", "CNY", 1010L, 0, 3,
                    List.of(new IndustryOrderPort.Allocation("SRC2", secondComponent, 43, 2, 1010, "CNY", "c".repeat(64))),
                    "POSTPAY", "WAIT_FULFILL", true);
            doAnswer(call -> {
                outside();
                assertThat(secondAuthority).hasValue(1);
                IndustryOrderPort.Command command = call.getArgument(0);
                String batch = call.getArgument(1);
                assertThat(command.identity()).isEqualTo(placingIdentity("STAFF"));
                assertThat(command.source()).isEqualTo(secondSource);
                assertThat(call.getArgument(2, String.class)).isEqualTo("DINE_IN");
                assertThat(db.queryForObject("SELECT cart_no FROM fnb_order_batch WHERE batch_no=?", String.class, batch)).isEqualTo("C2");
                assertThat(db.queryForObject("SELECT check_no FROM fnb_order_batch WHERE batch_no=?", String.class, batch)).isEqualTo("CHECK");
                c.coreCalls.incrementAndGet();
                db.update("INSERT INTO core_owner_document_fixture VALUES (?,?,?)", batch, secondReceipt.orderNo(), json.writeValueAsString(secondReceipt));
                return secondReceipt;
            }).when(c.core).placeForService(any(), anyString(), anyString(), anyBoolean());
            doAnswer(call -> {
                outside();
                assertThat(call.getArgument(0, PricingSourceFactsPort.Scope.class))
                        .isEqualTo(new PricingSourceFactsPort.Scope("MAIN", "E", "A"));
                assertThat(call.getArgument(1, String.class)).isEqualTo("STAFF");
                return json.readValue(db.queryForObject("SELECT receipt FROM core_owner_document_fixture WHERE order_no=?", String.class, call.getArgument(2, String.class)), IndustryOrderPort.Result.class);
            }).when(c.core).getForStore(any(), anyString(), anyString());
            var secondRequest = new CreateStaffDiningOrderReq("BUYER", "C2", 0, "Q2", DIGEST, "POSTPAY");
            var second = c.service.staffPlace("E", "A", "STAFF", secondRequest, "DINING-ROUND-2");
            assertThat(second.status()).isEqualTo("ACCEPTED");
            assertThat(second.checkNo()).isEqualTo("CHECK");
            assertThat(second.batchNo()).isNotEqualTo(first.batchNo());
            assertThat(second.orderNo()).isEqualTo("ORDER2").isNotEqualTo(first.orderNo());
            assertThat(second.subOrderNo()).isEqualTo("SUB2").isNotEqualTo(first.subOrderNo());
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch WHERE check_no='CHECK'", Long.class)).isEqualTo(2);
            assertThat(db.queryForList("SELECT cart_no FROM fnb_order_batch ORDER BY cart_no", String.class)).containsExactly("C", "C2");
            assertThat(db.queryForObject("SELECT COUNT(DISTINCT request_key) FROM fnb_order_batch", Long.class)).isEqualTo(2);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM core_owner_document_fixture", Long.class)).isEqualTo(2);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM food_acceptance_outbox_fixture", Long.class)).isEqualTo(2);
            assertThat(db.queryForObject("SELECT source_line_ref FROM fnb_order_line WHERE batch_no=?", String.class, second.batchNo())).isEqualTo("SRC2");
            // 行上记下报价里的钱：单价、应收、币种
            assertThat(db.queryForMap("SELECT unit_amount,receivable_amount,currency FROM fnb_order_line WHERE batch_no=?",
                    second.batchNo()).values()).containsExactly(505L, 1010L, "CNY");
            assertThat(db.queryForObject("SELECT frozen_request FROM fnb_order_batch WHERE batch_no=?", String.class, second.batchNo())).isNotEqualTo(firstBatch.get("frozen_request"));
            assertThat(db.queryForList("SELECT status FROM fnb_check_cart ORDER BY cart_no", String.class)).containsExactly("CLOSED", "CLOSED");
            assertThat(c.service.staffGet("E", "A", "STAFF", first.batchNo()).orderNo()).isEqualTo(first.orderNo());
            assertThat(c.service.staffGet("E", "A", "STAFF", second.batchNo()).orderNo()).isEqualTo("ORDER2");
            assertThat(second.items()).allSatisfy(item -> assertThat(item.foodLineNo()).isNull());
            assertThat(c.service.staffGet("E", "A", "STAFF", second.batchNo()).items()).singleElement().satisfies(item -> {
                assertThat(item.foodLineNo()).isEqualTo(db.queryForObject(
                        "SELECT food_line_no FROM fnb_order_line WHERE batch_no=?", String.class, second.batchNo()));
                assertThat(item.goodsNo()).isEqualTo("G");
                assertThat(item.skuNo()).isEqualTo("SKU");
                assertThat(item.title()).isEqualTo(second.items().getFirst().title());
                assertThat(item.quantity()).isEqualByComparingTo("2");
            });
            assertThat(c.restart.get().staffPlace("E", "A", "STAFF", staffRequest(), "DINING-ROUND-1").batchNo()).isEqualTo(first.batchNo());
            assertThat(c.restart.get().staffPlace("E", "A", "STAFF", secondRequest, "DINING-ROUND-2").batchNo()).isEqualTo(second.batchNo());
            assertThat(c.coreCalls).hasValue(2);
            assertThat(db.queryForMap("SELECT * FROM fnb_order_batch WHERE batch_no=?", first.batchNo())).isEqualTo(firstBatch);
            assertThat(db.queryForList("SELECT * FROM fnb_order_line WHERE batch_no=? ORDER BY id", first.batchNo())).isEqualTo(firstLines);
            assertThat(db.queryForList("SELECT a.* FROM fnb_core_line_allocation a JOIN fnb_order_line l ON l.entity_no=a.entity_no AND l.food_line_no=a.food_line_no WHERE l.batch_no=? ORDER BY a.id", first.batchNo())).isEqualTo(firstAllocations);
            assertThat(db.queryForMap("SELECT * FROM fnb_core_order_binding WHERE batch_no=?", first.batchNo())).isEqualTo(firstBinding);
        });
    }

    @Test
    void deferredPostpayDineInIsAcceptedWithoutARetailOrder() {
        capabilities = List.of(StoreTradingOptions.POSTPAY_DEFER_RETAIL_ORDER);
        run(true, true, true, c -> {
            var placed = c.service.staffPlace("E", "A", "STAFF", staffRequest(), "DEFERRED-1");
            assertThat(placed.status()).isEqualTo("ACCEPTED");
            assertThat(placed.orderNo()).isNull();
            var db = c.fixture.sql();
            assertThat(c.coreCalls).hasValue(0);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_line", Long.class)).isPositive();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_core_order_binding", Long.class)).isZero();
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_core_line_allocation", Long.class)).isZero();
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("CLOSED");
            assertThat(db.queryForList("SELECT status FROM prd_stock_lock", String.class))
                    .containsOnly("CONFIRMED");
            // 行金额不落库：从冻结的试算结果算，各行相加等于批次应收
            var lines = FrozenQuoteLines.receivableBySourceLine(new ObjectMapper(),
                    db.queryForObject("SELECT frozen_request FROM fnb_order_batch", String.class));
            assertThat(lines.values().stream().mapToLong(Long::longValue).sum()).isEqualTo(1010L);
            // 同键重试、恢复作业都不去找零售
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffRequest(), "DEFERRED-1").batchNo())
                    .isEqualTo(placed.batchNo());
            assertThat(c.service.recoverOriginal("E", "A", placed.batchNo()).status()).isEqualTo("ACCEPTED");
            assertThat(c.coreCalls).hasValue(0);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_line", Long.class))
                    .isEqualTo((long) lines.size());
        });
    }

    private ai.neargo.shop.spi.inventory.InventoryDemandPlanPort.Plan ownPlan = BatchStockTest.plan();

    /** 不建零售单的批次由餐饮自己占库存 */
    private void holding(java.util.function.BiConsumer<Context, FakeDemandPlans> test) {
        capabilities = List.of(StoreTradingOptions.POSTPAY_DEFER_RETAIL_ORDER);
        run(true, true, true, c -> {
            var db = c.fixture.sql();
            doAnswer(call -> db.update("UPDATE fnb_check_cart SET status='SUBMITTING'")).when(c.carts)
                    .lockForPlacement(anyString(), anyString(), anyString(), anyLong(), anyString(), anyString());
            var inventory = new FakeDemandPlans();
            var plans = mock(ai.neargo.shop.food.service.DiningOrderAuthorityService.class);
            when(plans.ownPlan(any(), anyString())).thenAnswer(call -> ownPlan);
            var stock = new ai.neargo.shop.food.service.support.BatchStock(c.session.getMapper(OrderBatchMapper.class),
                    c.session.getMapper(OrderLineMapper.class), null, null, () -> null, () -> plans, () -> inventory,
                    new ObjectMapper(), CLOCK);
            ((DiningOrderServiceImpl) c.service).batchStock(stock);
            test.accept(c, inventory);
        });
    }

    private static String batchColumn(Context c, String column) {
        return c.fixture.sql().queryForObject("SELECT " + column + " FROM fnb_order_batch", String.class);
    }

    /** 送厨没成：批次作废，购物车退回可以改 */
    private static void assertVoided(Context c, String stockStatus) {
        assertThat(batchColumn(c, "status")).isEqualTo("CANCELLED");
        assertThat(batchColumn(c, "stock_status")).isEqualTo(stockStatus);
        assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_check_cart", String.class))
                .isEqualTo("OPEN");
        assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_order_line", Long.class)).isZero();
    }

    @Test
    void unbilledBatchHoldsItsOwnStockOnceBeforeItIsAccepted() {
        holding((c, inventory) -> {
            var placed = c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-1");
            assertThat(placed.status()).isEqualTo("ACCEPTED");
            assertThat(batchColumn(c, "stock_status")).isEqualTo("ACCEPTED");
            assertThat(inventory.status).as("受理后不会到期").isEqualTo("ACCEPTED_UNPAID");
            // 用料清单冻结在批次里，开工按它扣料；金额不受影响
            var frozen = batchColumn(c, "frozen_request");
            assertThat(new ObjectMapper().readTree(frozen).path("inventoryPlan").path("planHash").asString())
                    .isEqualTo(BatchStockTest.plan().planHash());
            assertThat(FrozenQuoteLines.receivableBySourceLine(new ObjectMapper(), frozen).values().stream()
                    .mapToLong(Long::longValue).sum()).isEqualTo(1010L);
            c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-1");
            assertThat(inventory.calls).containsExactly("reserve", "accept");
        });
    }

    @Test
    void shortStockVoidsTheUnbilledBatchAndReopensTheCart() {
        holding((c, inventory) -> {
            inventory.shortage = true;
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-2"))
                    .isInstanceOf(BizException.class);
            assertVoided(c, "WITHDRAWN");
        });
    }

    /** 点的菜都不记库存：不问库存，照常受理；限量仍占 */
    @Test
    void unbilledBatchOfUntrackedDishesNeverAsksTheInventory() {
        ownPlan = null;
        holding((c, inventory) -> {
            inventory.down = true;
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-7").status())
                    .isEqualTo("ACCEPTED");
            assertThat(inventory.calls).isEmpty();
            assertThat(batchColumn(c, "stock_status")).isNull();
            assertThat(c.fixture.sql().queryForObject("SELECT reserved_qty + consumed_qty FROM prd_sales_quota",
                    BigDecimal.class)).isEqualByComparingTo("2");
        });
    }

    /** 占到了、回话丢了：分别停在占用和转成不到期这两步，都要放回 */
    @Test
    void lostInventoryRepliesNeverLeaveStockHeld() {
        holding((c, inventory) -> {
            inventory.lostReply = "reserve";
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-3"))
                    .hasMessage("reply lost");
            assertVoided(c, "WITHDRAWN");
            assertThat(inventory.status).isEqualTo("WITHDRAWN");
        });
        holding((c, inventory) -> {
            inventory.lostReply = "accept";
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-4"))
                    .hasMessage("reply lost");
            assertVoided(c, "WITHDRAWN");
            assertThat(inventory.released("beer")).isEqualByComparingTo("3");
            assertThat(inventory.released("rice")).isEqualByComparingTo("1");
        });
    }

    @Test
    void stockThatCouldNotBeWithdrawnStaysDue() {
        holding((c, inventory) -> {
            inventory.down = true;
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-5"))
                    .hasMessage("inventory down");
            assertVoided(c, "WITHDRAWING");
            assertThat(batchColumn(c, "stock_next_at")).isNotNull();
        });
    }

    /** 占到之后、受理之前断掉：恢复作业作废批次并放回，不多占 */
    @Test
    void crashBetweenHoldingAndAcceptanceIsReleasedByRecovery() {
        holding((c, inventory) -> {
            doThrow(new IllegalStateException("crash")).when(c.publisher).publish(any(), any());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "HOLD-6"))
                    .hasMessage("crash");
            assertThat(batchColumn(c, "status")).isEqualTo("PREPARED");
            assertThat(batchColumn(c, "stock_status")).isEqualTo("ACCEPTED");
            c.service.recoverOriginal("E", "A", batchColumn(c, "batch_no"));
            assertVoided(c, "WITHDRAWN");
            assertThat(inventory.released("beer")).isEqualByComparingTo("3");
        });
    }

    @Test
    void theSwitchOnlyCoversDineInOnACheck() {
        capabilities = List.of(StoreTradingOptions.POSTPAY_DEFER_RETAIL_ORDER);
        // 先吃后付的自提：照旧建零售订单
        run(true, true, false, c -> {
            var placed = c.service.staffPlace("E", "A", "STAFF", staffRequest(), "PICKUP-1");
            assertThat(placed.orderNo()).isNotNull();
            assertThat(c.coreCalls).hasValue(1);
        });
    }

    @Test
    void quotaRefusedAfterTheBatchIsStagedVoidsItAndReopensTheCart() {
        run(true, true, true, c -> {
            var db = c.fixture.sql();
            // 售前检查都过了，锁车之后额度才被别的单占完：占限量是批次提交之后的事
            doAnswer(call -> {
                db.update("UPDATE fnb_check_cart SET status='SUBMITTING'");
                db.update("UPDATE prd_sales_quota SET quota_qty=0");
                return null;
            }).when(c.carts).lockForPlacement(anyString(), anyString(), anyString(), anyLong(), anyString(),
                    anyString());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "SOLD-OUT-1"))
                    .isInstanceOf(BizException.class);
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM prd_stock_lock", Long.class)).isZero();
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
            assertThat(c.coreCalls).hasValue(0);
        });
    }

    @Test
    void checkThatNoLongerTakesOrdersVoidsTheStagedBatchAndReopensTheCart() {
        run(true, true, true, c -> {
            var guard = mock(CheckBusinessGuardService.class);
            // 批次写好之后预点单才被关掉或冻结：预点单那边的短事务读到「不收了」
            doThrow(BizException.of(ErrorCode.CONFLICT)).when(guard).admitPlacement("E", "A", "CHECK");
            ((DiningOrderServiceImpl) c.service).businessLifecycles(guard, null);
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffRequest(), "REFUSED-1"))
                    .isInstanceOf(BizException.class);
            var db = c.fixture.sql();
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
            assertThat(c.coreCalls).hasValue(0);
            verify(guard, never()).invalidateSharesAfterAcceptance(anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void acceptedPlacementAsksTheCheckOnceAndInvalidatesSharesAfterCommit() {
        run(true, true, true, c -> {
            var guard = mock(CheckBusinessGuardService.class);
            ((DiningOrderServiceImpl) c.service).businessLifecycles(guard, null);
            var placed = c.service.staffPlace("E", "A", "STAFF", staffRequest(), "ADMITTED-1");
            assertThat(placed.status()).isEqualTo("ACCEPTED");
            // 同键重试：批次已受理，不重问、也不再作废一次方案
            c.service.staffPlace("E", "A", "STAFF", staffRequest(), "ADMITTED-1");
            verify(guard, times(1)).admitPlacement("E", "A", "CHECK");
            verify(guard, times(1)).invalidateSharesAfterAcceptance("E", "A", "CHECK", "STAFF");
            // 下单的事务里不再拿预点单的锁
            verify(guard, never()).assertMutable(anyString(), anyString(), anyString());
        });
    }

    @Test
    void staffDineInUsesExplicitOwnerCapabilityAndRetainsOriginalCheckAndUnpaidBatch() {
        run(
                true,
                true,
                true,
                c -> {
                    var result =
                            c.service.staffPlace("E", "A", "STAFF", staffRequest(), "DINE-IN-1");
                    assertThat(result.status()).isEqualTo("ACCEPTED");
                    assertThat(result.coreStatus()).isEqualTo("WAIT_PAY");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT check_no FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("CHECK");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT fulfillment FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("DINE_IN");
                    assertThat(
                                    c.restart
                                            .get()
                                            .staffPlace(
                                                    "E", "A", "STAFF", staffRequest(), "DINE-IN-1")
                                            .batchNo())
                            .isEqualTo(result.batchNo());
                    assertThat(c.coreCalls).hasValue(1);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_check_cart",
                                                    String.class))
                            .isEqualTo("CLOSED");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT version FROM fnb_check_cart",
                                                    Long.class))
                            .isEqualTo(1L);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT check_no FROM fnb_check_cart",
                                                    String.class))
                            .isEqualTo("CHECK");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT quote_ref FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("Q");
                });
    }

    @Test
    void tamperedFrozenDiningSourceNeverClosesUnknownCartOrCreatesLocalAcceptance() {
        run(
                true,
                true,
                true,
                c -> {
                    c.timeout.set(true);
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffPlace(
                                                    "E",
                                                    "A",
                                                    "STAFF",
                                                    staffRequest(),
                                                    "DINE-IN-LOST"))
                            .isInstanceOf(IllegalStateException.class);
                    String batch =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    String frozen =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT frozen_request FROM fnb_order_batch",
                                            String.class);
                    String changed =
                            frozen.replace("\"checkNo\":\"CHECK\"", "\"checkNo\":\"OTHER\"");
                    assertThat(changed).isNotEqualTo(frozen);
                    c.fixture.sql().update("UPDATE fnb_order_batch SET frozen_request=?", changed);
                    c.timeout.set(false);
                    assertThatThrownBy(() -> c.restart.get().recoverOriginal("E", "A", batch))
                            .isInstanceOf(BizException.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_check_cart",
                                                    String.class))
                            .isEqualTo("SUBMITTING"); // 批次还在途：车锁着，不能改也不会再送一次
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT version FROM fnb_check_cart",
                                                    Long.class))
                            .isZero();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_core_order_binding",
                                                    Integer.class))
                            .isZero();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isZero();
                });
    }

    private static CreateStaffDiningOrderReq walkIn(String payMode) {
        return new CreateStaffDiningOrderReq(null, "C", 0, "Q", DIGEST, payMode, null);
    }

    @Test
    void walkInTableIsPlacedForAServerMadePartyRecordedOnlyOnTheBatchAndReplayMakesNoSecondOne() {
        tableParty("TABLE-PARTY");
        run(true, true, true, c -> {
            var db = c.fixture.sql();
            var placed = c.service.staffPlace("E", "A", "STAFF", walkIn("POSTPAY"), "WALK-IN-1");
            assertThat(placed.status()).isEqualTo("ACCEPTED");
            var batch = db.queryForMap("SELECT buyer_no,party_no,operator_no FROM fnb_order_batch");
            assertThat(batch.get("buyer_no")).isNull();
            assertThat(batch.get("party_no")).isEqualTo("TABLE-PARTY");
            assertThat(batch.get("operator_no")).isEqualTo("STAFF");
            assertThat(db.queryForObject("SELECT session_no FROM fnb_check_cart", String.class)).isNull();
            assertThat(c.restart.get().staffPlace("E", "A", "STAFF", walkIn("POSTPAY"), "WALK-IN-1").batchNo())
                    .isEqualTo(placed.batchNo());
            assertThat(c.coreCalls).hasValue(1);
            var request = ArgumentCaptor.forClass(StaffPartyReq.class);
            verify(identities, times(1)).createStaffParty(eq("E"), eq("A"), eq("STAFF"), request.capture(), anyString());
            assertThat(request.getValue().checkNo()).isEqualTo("CHECK");
        });
    }

    /** 一张桌单一辆车：店员甲建的、没送，店员乙照样送得出去，这一批记在乙名下。 */
    @Test
    void cartOpenedByOneWaiterIsPlacedByAnotherUnderTheirOwnName() {
        tableParty("TABLE-PARTY");
        run(true, true, true, c -> {
            c.fixture.sql().update("UPDATE fnb_check_cart SET created_by='WAITER-A',updated_by='WAITER-A'");
            assertThat(c.service.staffPlace("E", "A", "STAFF", walkIn("POSTPAY"), "SECOND-WAITER").status())
                    .isEqualTo("ACCEPTED");
            assertThat(c.fixture.sql().queryForObject("SELECT operator_no FROM fnb_order_batch", String.class))
                    .isEqualTo("STAFF");
        });
    }

    /** 把这桌的车换成别人建的：来源、会话、买家都跟着变，报价重新对上。 */
    private static void opened(Context c, String source, String session, String buyer, CartAccess guest) {
        c.fixture.sql().update("UPDATE fnb_check_cart SET order_source=?,session_no=?,buyer_no=?", source, session, buyer);
        var p = c.facts.staff("E", "A", "C", 0).payload();
        var cart = new CartVO("C", "A", "CHECK", session, buyer, "OPEN", source, "DINE_IN", null, 0L, p.cart().lines());
        String subject = guest == null ? null : guest.sessionNo();
        var payload = new DiningPriceFacts.Payload(p.entityNo(), subject, cart, p.menus(), p.identities(), p.offers(),
                p.restrictions(), p.units(), p.composition(), p.currency(), p.amountMinor());
        var evidence = new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
        when(c.carts.getCart("E", "A", "C")).thenReturn(new CartResultVO(cart));
        when(c.facts.staff("E", "A", "C", 0)).thenReturn(evidence);
        if (guest != null) {
            when(c.carts.customerGetCart("C", guest)).thenReturn(new CartResultVO(cart));
            when(c.facts.customer("C", guest, 0)).thenReturn(evidence);
        }
        var q = c.pricing.revalidateCustomer(null, null, "Q", DIGEST);
        var projected = DiningPricingSourcePolicy.project(evidence, null,
                new PricingSourceRef("FOOD", "CART", "C", 0, null, null), subject);
        var quote = new PricingCheckoutPort.QuoteVO(q.quoteNo(), q.status(), q.expiresAt(), q.sourceVersion(),
                projected.prices().sourceSnapshotHash(), q.currency(), q.lines(), q.totals(), q.confirmationDigest());
        when(c.pricing.revalidateCustomer(any(), any(), anyString(), anyString())).thenReturn(quote);
        when(c.pricing.revalidateStaff(any(), anyString(), any(), anyString(), anyString())).thenReturn(quote);
    }

    /** 店员加菜送出时，顾客建的车（登录与否）一起送，这一批记店员、不挂顾客（X69）。 */
    @Test
    void staffPlacesTheCartAGuestOpenedUnderTheirOwnName() {
        for (String member : Arrays.asList(null, "MEMBER-1")) {
            tableParty("TABLE-PARTY");
            run(true, true, true, c -> {
                opened(c, "QR", "GUEST-1", member, null);
                assertThat(c.service.staffPlace("E", "A", "STAFF", walkIn("POSTPAY"), "SHARED").status())
                        .isEqualTo("ACCEPTED");
                var batch = c.fixture.sql().queryForMap(
                        "SELECT buyer_no,party_no,operator_no,actor_realm,source FROM fnb_order_batch");
                assertThat(batch).containsEntry("operator_no", "STAFF").containsEntry("party_no", "TABLE-PARTY")
                        .containsEntry("actor_realm", "MERCHANT").containsEntry("source", "QR");
                assertThat(batch.get("buyer_no")).isNull();
            });
        }
    }

    /** 店员送了顾客建的车、零售没回音时，店员自己撤得了。 */
    @Test
    void staffWithdrawsTheSharedCartTheyPlaced() {
        tableParty("TABLE-PARTY");
        run(true, true, true, c -> {
            opened(c, "QR", "GUEST-1", null, null);
            var number = withdrawable(c, () -> c.service.staffPlace("E", "A", "STAFF", walkIn("POSTPAY"), "SHARED"));
            assertThat(c.service.staffCancel("E", "A", "STAFF", number, withdraw(c), "WITHDRAW").status())
                    .isEqualTo("CANCELLED");
        });
    }

    /** 顾客送了店员建的车，这一批是顾客的：店员的「撤回送单」不能拿来撤它，也不能把它卡在撤单中。 */
    @Test
    void staffCannotWithdrawWhatAGuestPlacedFromAStaffCart() {
        var guest = new CartAccess("GUEST-2", "secret", null);
        run(true, true, true, c -> {
            opened(c, "WAITER", null, null, guest);
            var number = withdrawable(c, () -> c.service.customerPlace("A", guest, postpayRequest(), "GUEST"));
            assertThatThrownBy(() -> c.service.staffCancel("E", "A", "STAFF", number, withdraw(c), "WITHDRAW"))
                    .isInstanceOf(BizException.class);
            assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_order_batch", String.class))
                    .isNotEqualTo("CANCEL_PENDING");
        });
    }

    private static CancelDiningOrderReq withdraw(Context c) {
        return new CancelDiningOrderReq(
                c.fixture.sql().queryForObject("SELECT version FROM fnb_order_batch", Long.class), "rehearse");
    }

    /** 零售收下了但没回音：批次停在结果不明，撤单时零售照问餐饮再放开。 */
    private static String withdrawable(Context c, Runnable place) {
        doThrow(new IllegalStateException("original-core-response-lost"))
                .when(c.core).placeForService(any(), anyString(), anyString(), anyBoolean());
        doThrow(new IllegalStateException("original-core-response-lost"))
                .when(c.core).placeForDiningRoom(any(), anyString());
        assertThatThrownBy(place::run).isInstanceOf(IllegalStateException.class);
        doAnswer(call -> {
            c.service.authorizeCancellation(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            return new IndustryOrderPort.Result("ORDER", "SUB", "Q", "RELEASED", null, null, 0, 3, List.of(),
                    "POSTPAY", null, false);
        }).when(c.core).cancelForStore(any(), anyString(), anyString());
        return c.fixture.sql().queryForObject("SELECT batch_no FROM fnb_order_batch", String.class);
    }

    /** 顾客送出别人建的车：店员建的、登录会员建的、没登录的人建的，都记在送的人名下。 */
    @Test
    void guestPlacesTheTableCartWhoeverOpenedIt() {
        for (var who : List.of(new CartAccess("GUEST-2", "secret", null), new CartAccess("GUEST-2", "secret", "MEMBER-2")))
            for (var opener : List.of(new String[] {"WAITER", null, null}, new String[] {"QR", "GUEST-1", "MEMBER-1"},
                    new String[] {"QR", "GUEST-1", null}))
                run(true, true, true, c -> {
                    opened(c, opener[0], opener[1], opener[2], who);
                    var sent = new AtomicReference<IndustryOrderPort.Identity>();
                    doAnswer(call -> {
                        sent.set(((IndustryOrderPort.Command) call.getArgument(0)).identity());
                        return c.receipt.get();
                    }).when(c.core).placeForService(any(), anyString(), anyString(), anyBoolean());
                    assertThat(c.service.customerPlace("A", who, postpayRequest(), "SHARED").status())
                            .isEqualTo("ACCEPTED");
                    var batch = c.fixture.sql().queryForMap("SELECT buyer_no,party_no,actor_realm FROM fnb_order_batch");
                    assertThat(batch).containsEntry("actor_realm", "CONSUMER");
                    assertThat(batch.get("buyer_no")).isEqualTo(who.buyerNo());
                    assertThat(batch.get("party_no")).isEqualTo(who.buyerNo() == null ? "GUEST-2" : null);
                    assertThat(sent.get().actorNo()).isEqualTo(who.buyerNo() == null ? "GUEST-2" : "MEMBER-2");
                });
    }

    /** 整单备注跟着批次冻结，绑定后抄到菜品行；同一个键换了备注算冲突。 */
    @Test
    void orderNoteIsFrozenOnTheLineAndPartOfTheReplayedRequest() {
        tableParty("TABLE-PARTY");
        run(true, true, true, c -> {
            var db = c.fixture.sql();
            c.service.staffPlace("E", "A", "STAFF", noted(" 赶时间 "), "NOTE-1");
            var line = new ObjectMapper().readTree(
                    db.queryForObject("SELECT display_snapshot FROM fnb_order_line", String.class));
            assertThat(line.path("orderNote").asString()).isEqualTo("赶时间");
            assertThat(line.path("skuNo").asString()).isEqualTo("SKU");
            assertThat(c.service.staffPlace("E", "A", "STAFF", noted("赶时间"), "NOTE-1").status())
                    .isEqualTo("ACCEPTED");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", noted("不急"), "NOTE-1"))
                    .isInstanceOf(BizException.class);
        });
    }

    private static CreateStaffDiningOrderReq noted(String note) {
        var plain = walkIn("POSTPAY");
        return new CreateStaffDiningOrderReq(plain.buyerNo(), plain.cartNo(), plain.version(), plain.quoteNo(),
                plain.confirmationDigest(), plain.payMode(), plain.partyNo(), plain.tableNo(), note);
    }

    /** 先付散客：代客方不挂桌单，下单身份是它而不是会员；没收款不进厨房。 */
    @Test
    void walkInPrepayIsPlacedForAServerMadePartyWithoutACheck() {
        tableParty("WALK-IN-PARTY");
        run(false, true, c -> {
            c.fixture.sql().update("UPDATE fnb_check_cart SET session_no=NULL,order_source='POS'");
            var placed = c.service.staffPlace("E", "A", "STAFF", walkIn("PREPAY"), "WALK-IN-PREPAY");
            var batch = c.fixture.sql().queryForMap("SELECT buyer_no,party_no,status FROM fnb_order_batch");
            assertThat(batch.get("buyer_no")).isNull();
            assertThat(batch.get("party_no")).isEqualTo("WALK-IN-PARTY");
            assertThat(batch.get("status")).isNotEqualTo("ACCEPTED");
            assertThat(c.service.staffPlace("E", "A", "STAFF", walkIn("PREPAY"), "WALK-IN-PREPAY").batchNo())
                    .isEqualTo(placed.batchNo());
            var request = ArgumentCaptor.forClass(StaffPartyReq.class);
            verify(identities, times(1)).createStaffParty(eq("E"), eq("A"), eq("STAFF"), request.capture(), anyString());
            assertThat(request.getValue().checkNo()).isNull();
            assertThat(request.getValue().displayName()).isEqualTo("散客");
        });
    }

    /** 后付店的店员外带也能先付，散客可以留称呼；后付外带在收款接口接上之前不收。 */
    @Test
    void takeawayMayBePrepaidInAPostpayStoreAndKeepsTheWalkInName() {
        tableParty("WALK-IN-PARTY");
        storePayPolicy = "POSTPAY";
        run(false, true, c -> {
            var db = c.fixture.sql();
            db.update("UPDATE fnb_check_cart SET session_no=NULL,order_source='POS'");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF",
                    new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "POSTPAY"), "TAKEAWAY-POSTPAY"))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", named("BUYER"), "TAKEAWAY-MEMBER"))
                    .isInstanceOfSatisfying(BizException.class,
                            failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class)).isZero();

            var placed = c.service.staffPlace("E", "A", "STAFF", named(null), "TAKEAWAY-NAMED");

            assertThat(placed.payMode()).isEqualTo("PREPAY");
            assertThat(placed.partyName()).isEqualTo("王小姐");
            var request = ArgumentCaptor.forClass(StaffPartyReq.class);
            verify(identities).createStaffParty(eq("E"), eq("A"), eq("STAFF"), request.capture(), anyString());
            assertThat(request.getValue().displayName()).isEqualTo("王小姐");
        });
    }

    @Test
    void postpayTakeawayIsPlacedOnlyWhenItsSwitchIsOn() {
        tableParty("WALK-IN-PARTY");
        run(true, true, c -> {
            c.fixture.sql().update("UPDATE fnb_check_cart SET session_no=NULL,order_source='POS'");
            var ask = new CreateStaffDiningOrderReq(null, "C", 0, "Q", DIGEST, "POSTPAY", null, null, null, "王小姐");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", ask, "TAKEAWAY-OFF"))
                    .isInstanceOf(BizException.class);
            assertThat(c.coreCalls).hasValue(0);
            ((DiningOrderServiceImpl) c.service).withTakeawayPostpay(null, true);

            var placed = c.service.staffPlace("E", "A", "STAFF", ask, "TAKEAWAY-ON");

            assertThat(placed.payMode()).isEqualTo("POSTPAY");
            assertThat(placed.checkNo()).isNull();
            assertThat(placed.partyName()).isEqualTo("王小姐");
        });
    }

    /** 开关关着时先付单带加料在这里就拒；打开后往下走，由后面的步骤核对资料（整链见 FoodPrepayCompositionNativeIT）。 */
    @Test
    void prepaidOrderWithAnAddonIsStoppedHereUntilTheSwitchIsOn() {
        run(false, true, c -> {
            var plain = c.facts.staff("E", "A", "C", 0).payload();
            var units = new ArrayList<>(plain.units());
            units.add(new DiningPriceFacts.Unit("SRC", "b".repeat(64), "ADDON", "G", "SKU", null, BigDecimal.ONE, 0L, 0L));
            var payload = new DiningPriceFacts.Payload(plain.entityNo(), null, plain.cart(), plain.menus(),
                    plain.identities(), plain.offers(), plain.restrictions(), units, plain.composition(),
                    plain.currency(), plain.amountMinor());
            when(c.facts.staff("E", "A", "C", 0))
                    .thenReturn(new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload)));
            assertThatThrownBy(() -> placeAddon(c)).isInstanceOfSatisfying(BizException.class,
                    refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
            ((DiningOrderServiceImpl) c.service).withPrepayComposition(true);
            assertThatThrownBy(() -> placeAddon(c)).as("这份假资料没有对应的加料选项").hasMessage("Invalid restaurant source evidence");
            assertThat(c.coreCalls).hasValue(0);
        });
    }

    private static void placeAddon(Context c) {
        c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "PREPAID-ADDON");
    }

    private static CreateStaffDiningOrderReq named(String buyer) {
        return new CreateStaffDiningOrderReq(buyer, "C", 0, "Q", DIGEST, "PREPAY", null, null, null, " 王小姐 ");
    }

    @Test
    void postpayTakeawayStillNeedsACustomerAndMakesNoParty() {
        tableParty("TABLE-PARTY");
        run(true, true, c -> refusedWalkIn(c, "POSTPAY"));
        verify(identities, never()).createStaffParty(any(), any(), any(), any(), any());
    }

    private void refusedWalkIn(Context c, String payMode) {
        assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", walkIn(payMode), "WALK-IN-NO"))
                .isInstanceOfSatisfying(BizException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThat(c.coreCalls).hasValue(0);
        assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class)).isZero();
    }

    @Test
    void staffDineInWithoutOriginalCheckFailsBeforeIntentOrCore() {
        run(
                true,
                true,
                true,
                c -> {
                    c.fixture.sql().update("UPDATE fnb_check_cart SET check_no=NULL");
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffPlace(
                                                    "E",
                                                    "A",
                                                    "STAFF",
                                                    staffRequest(),
                                                    "DINE-IN-NO-CHECK"))
                            .isInstanceOf(BizException.class);
                    assertThat(c.coreCalls).hasValue(0);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_order_batch",
                                                    Integer.class))
                            .isZero();
                });
    }

    @Test
    void staffPlacementPersistsRealBuyerAndEmployeeSeparatelyAndReplaysOriginalUnpaidOrder() {
        run(
                true,
                true,
                c -> {
                    var result = c.service.staffPlace("E", "A", "STAFF", staffRequest(), "STAFF-1");
                    assertThat(result.status()).isEqualTo("ACCEPTED");
                    assertThat(result.coreStatus()).isEqualTo("WAIT_PAY");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT buyer_no FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("BUYER");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT operator_no FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("STAFF");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT actor_realm FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("MERCHANT");
                    var replay =
                            c.restart
                                    .get()
                                    .staffPlace("E", "A", "STAFF", staffRequest(), "STAFF-1");
                    assertThat(replay.batchNo()).isEqualTo(result.batchNo());
                    assertThat(c.coreCalls).hasValue(1);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isEqualTo(1);
                    var switched =
                            new CreateStaffDiningOrderReq("OTHER", "C", 0, "Q", DIGEST, "POSTPAY");
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffPlace(
                                                    "E", "A", "STAFF", switched, "STAFF-1"))
                            .isInstanceOfSatisfying(
                                    BizException.class,
                                    failure ->
                                            assertThat(failure.errorCode())
                                                    .isEqualTo(ErrorCode.CONFLICT));
                });
    }

    @Test
    void staffTimeoutRecoveryRetainsOriginalActorAndDoesNotPlaceOrConsumeTwice() {
        run(
                true,
                true,
                c -> {
                    c.timeout.set(true);
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffPlace(
                                                    "E",
                                                    "A",
                                                    "STAFF",
                                                    staffRequest(),
                                                    "STAFF-LOST"))
                            .isInstanceOf(IllegalStateException.class);
                    String batch =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("UNKNOWN");
                    c.timeout.set(false);
                    var recovered = c.restart.get().recoverOriginal("E", "A", batch);
                    assertThat(recovered.status()).isEqualTo("ACCEPTED");
                    assertThat(c.coreCalls).hasValue(1);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT consumed_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " core_owner_document_fixture",
                                                    Integer.class))
                            .isEqualTo(1);
                });
    }

    /** 把夹具的先付自提车改成先付桌车（不挂预点单、桌号 T1）。 */
    private static void prepayTableCart(Context c) {
        c.fixture.sql().update("UPDATE fnb_check_cart SET fulfillment='DINE_IN',order_source='QR',check_no=NULL");
        when(c.carts.prepayTable("E", "A", "C")).thenReturn("T1");
    }

    @Test
    void prepayDineInIsRefusedBeforeAnyWriteUntilTheStoreSwitchIsOn() {
        run(c -> {
            prepayTableCart(c);
            assertThatThrownBy(() -> c.service.customerPlace("A", BUYER, request(), "PREPAY-DINE-1"))
                    .isInstanceOf(BizException.class);
            var db = c.fixture.sql();
            assertThat(c.coreCalls).hasValue(0);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class)).isZero();
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
        });
    }

    @Test
    void prepayDineInOnACheckIsRefusedEvenWithTheSwitch() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            // 先付门店员工开出来的预点单：车挂预点单，不是桌车
            c.fixture.sql().update("UPDATE fnb_check_cart SET fulfillment='DINE_IN',check_no='CHECK'");
            assertThatThrownBy(() -> c.service.customerPlace("A", BUYER, request(), "PREPAY-CHECK-1"))
                    .isInstanceOf(BizException.class);
            assertThat(c.coreCalls).hasValue(0);
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class))
                    .isZero();
        });
    }

    @Test
    void prepayDineInBindsUnpaidKeepsTheCartSubmittingAndFreezesTheTable() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var placed = c.service.customerPlace("A", BUYER, request(), "PREPAY-DINE-2");
            assertThat(placed.status()).isEqualTo("BOUND");
            // 顾客与店员看单都带桌号与菜
            assertThat(placed.tableNo()).isEqualTo("T1");
            assertThat(placed.items()).singleElement().satisfies(item -> {
                assertThat(item.title()).isEqualTo("Dish");
                assertThat(item.quantity()).isEqualByComparingTo("2");
            });
            assertThat(c.coreCalls).hasValue(1);
            verify(c.core).placeForService(any(), anyString(), eq("DINE_IN"), eq(false));
            var db = c.fixture.sql();
            // 没付：车不关，付清受理后才关；超时作废时解锁
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class))
                    .isEqualTo("SUBMITTING");
            verify(c.carts, never()).closePlaced(anyString(), anyString(), anyString(), anyString());
            var frozen = new ObjectMapper().readTree(
                    db.queryForObject("SELECT frozen_request FROM fnb_order_batch", String.class));
            assertThat(frozen.path("tableNo").asText()).isEqualTo("T1");
            assertThat(db.queryForObject("SELECT check_no FROM fnb_order_batch", String.class)).isNull();
            // 同键重试拿回同一个批次，不再去零售
            assertThat(c.service.customerPlace("A", BUYER, request(), "PREPAY-DINE-2").batchNo())
                    .isEqualTo(placed.batchNo());
            assertThat(c.coreCalls).hasValue(1);
        });
    }

    @Test
    void prepayDineInExpiresOnlyAfterRetailClosedThenReleasesQuotaAndUnlocksTheCart() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var batch = c.service.customerPlace("A", BUYER, request(), "PREPAY-DINE-EXP").batchNo();
            var db = c.fixture.sql();
            // 零售还在等付款：不算关单，也不作废
            var open = c.service.unpaidPrepay("E", "A", batch);
            assertThat(open.closed()).isFalse();
            assertThat(open.paid()).isFalse();

            db.update("UPDATE core_owner_document_fixture SET receipt=REPLACE(receipt,"
                    + "'\"status\":\"WAIT_PAY\"','\"status\":\"CANCELLED\"')");
            assertThat(c.service.unpaidPrepay("E", "A", batch))
                    .isEqualTo(new DiningOrderService.UnpaidPrepay("CANCELLED", "ORDER", "SUB"));
            assertThat(c.service.expirePrepaid("E", "A", batch, "EXPIRED")).isTrue();

            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class))
                    .isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
            // 重跑不再动：批次已不是 BOUND，也不再去问零售
            assertThat(c.service.expirePrepaid("E", "A", batch, "EXPIRED")).isFalse();
            assertThat(c.service.unpaidPrepay("E", "A", batch)).isNull();
            verify(c.carts).reopenPlacement("E", "A", "C", "SYSTEM");
        });
    }

    /** 吃到一半会话过期：登录的下单人照样看得到自己的单；没登录的、别人都照旧。 */
    @Test
    void loggedInBuyerReadsTheirOrderAfterTheTableSessionIsGone() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var batch = c.service.customerPlace("A", BUYER, request(), "PREPAY-OWNER").batchNo();
            doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.carts).customerGetCart(anyString(), any());
            var expired = new CartAccess("SESSION", "expired", "BUYER");

            var seen = c.service.customerGet(expired, batch);

            assertThat(seen.batchNo()).isEqualTo(batch);
            verify(c.carts).keepSession(expired);
            assertThat(seen.items()).singleElement().satisfies(item -> {
                assertThat(item.foodLineNo()).isEqualTo(c.fixture.sql().queryForObject(
                        "SELECT food_line_no FROM fnb_order_line WHERE batch_no=?", String.class, batch));
                assertThat(item.goodsNo()).isNull();
                assertThat(item.skuNo()).isNull();
                assertThat(item.options()).isNull();
            });
            for (var other : List.of(new CartAccess(null, null, "OTHER"), new CartAccess("SESSION", "expired", null)))
                assertThatThrownBy(() -> c.service.customerGet(other, batch)).isInstanceOfSatisfying(
                        BizException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            // 店员代下的不算本人下单，还是要核对车
            c.fixture.sql().update("UPDATE fnb_order_batch SET actor_realm='MERCHANT'");
            assertThatThrownBy(() -> c.service.customerGet(BUYER, batch)).isInstanceOf(BizException.class);
        });
    }

    /** 换一台手机：本人凭登录身份看先付单，续付与退菜要的都带上；桌码会话、店员、列表、下单回执都没有。 */
    @Test
    void ownerSeesWhatIsNeededToPayAndReturnButTheTableSessionAndStaffDoNot() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var checkout = mock(DiningCheckoutService.class);
            var returns = mock(BusinessReturnService.class);
            var deadline = Instant.parse("2026-12-22T10:00:00Z");
            var placed = c.service.customerPlace("A", BUYER, request(), "OWN-FIELDS");
            ((DiningOrderServiceImpl) c.service).withSettlements(() -> checkout).withReturns(() -> returns);
            String batch = placed.batchNo();
            assertThat(c.service.customerGet(BUYER, batch)).satisfies(empty -> {
                assertThat(empty.settlementNo()).isNull();
                assertThat(empty.payExpiresAt()).isNull();
                assertThat(empty.returnNos()).isNull();
            });
            when(checkout.openSettlementNo("E", "A", "BUYER", placed.orderNo())).thenReturn("FSET1");
            when(checkout.payDeadline("E", "A", batch)).thenReturn(deadline);
            when(returns.returnNos("E", "A", batch)).thenReturn(List.of("R2", "R1"));

            var own = c.service.customerGet(BUYER, batch);

            assertThat(own.settlementNo()).isEqualTo("FSET1");
            assertThat(own.confirmationDigest()).isEqualTo(request().confirmationDigest());
            assertThat(own.payExpiresAt()).isEqualTo(deadline);
            assertThat(own.returnNos()).containsExactly("R2", "R1");
            assertThat(own.items()).singleElement().satisfies(item -> assertThat(item.sourceLineRef()).isEqualTo(
                    c.fixture.sql().queryForObject("SELECT source_line_ref FROM fnb_order_line WHERE batch_no=?",
                            String.class, batch)));

            c.fixture.sql().update("UPDATE fnb_order_batch SET party_no='SESSION'");
            var table = c.service.customerGet(new CartAccess("SESSION", "secret", null), batch);
            for (var seen : List.of(table, c.service.staffGet("E", "A", "STAFF", batch),
                    c.service.customerPlace("A", BUYER, request(), "OWN-FIELDS"))) {
                assertThat(seen.settlementNo()).isNull();
                assertThat(seen.confirmationDigest()).isNull();
                assertThat(seen.payExpiresAt()).isNull();
                assertThat(seen.returnNos()).isNull();
                assertThat(seen.items()).isNotEmpty().allSatisfy(item -> assertThat(item.sourceLineRef()).isNull());
            }
        });
    }

    /** 零售的取消按原身份做；返回关了的订单回执（与 fixture 里的同一张，只改状态）。 */
    private static void retailCancels(Context c, AtomicReference<IndustryOrderPort.Identity> seen) {
        var db = c.fixture.sql();
        when(c.core.cancelUnpaid(any(), anyString(), anyString())).thenAnswer(call -> {
            outside();
            seen.set(call.getArgument(0));
            db.update("UPDATE core_owner_document_fixture SET receipt=REPLACE(receipt,"
                    + "'\"status\":\"WAIT_PAY\"','\"status\":\"CANCELLED\"') WHERE order_no=?",
                    call.getArgument(1, String.class));
            return new ObjectMapper().readValue(db.queryForObject(
                    "SELECT receipt FROM core_owner_document_fixture WHERE order_no=?", String.class,
                    call.getArgument(1, String.class)), IndustryOrderPort.Result.class);
        });
    }

    /** 同桌别人建的车：报价按提交人的会话认，不按建车人的。 */
    @Test
    void prepayTableCartIsPlacedByAnotherGuestOfTheTableUnderTheirOwnSession() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var guest = new CartAccess("GUEST-2", "secret", "BUYER");
            var host = c.facts.customer("C", BUYER, 0).payload();
            var payload = new DiningPriceFacts.Payload(host.entityNo(), "GUEST-2", host.cart(), host.menus(),
                    host.identities(), host.offers(), host.restrictions(), host.units(), host.composition(),
                    host.currency(), host.amountMinor());
            var evidence = new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
            var cart = c.carts.customerGetCart("C", BUYER);
            when(c.carts.customerGetCart("C", guest)).thenReturn(cart);
            when(c.facts.customer("C", guest, 0)).thenReturn(evidence);
            var quote = c.pricing.revalidateCustomer(null, null, "Q", DIGEST);
            var projected = DiningPricingSourcePolicy.project(evidence, null,
                    new PricingSourceRef("FOOD", "CART", "C", 0, null, null), "GUEST-2");
            when(c.pricing.revalidateCustomer(any(), any(), anyString(), anyString())).thenReturn(
                    new PricingCheckoutPort.QuoteVO(quote.quoteNo(), quote.status(), quote.expiresAt(),
                            quote.sourceVersion(), projected.prices().sourceSnapshotHash(), quote.currency(),
                            quote.lines(), quote.totals(), quote.confirmationDigest()));

            assertThat(c.service.customerPlace("A", guest, request(), "GUEST-PLACE").status()).isEqualTo("BOUND");
            verify(c.core).placeForService(argThat(command -> "GUEST-2".equals(command.credentials().sessionNo())
                    && "BUYER".equals(command.credentials().buyerNo())), anyString(), eq("DINE_IN"), eq(false));
        });
    }

    /** 先付店的外带：不看堂食开关，不收桌号；当面收清后进厨房。 */
    @Test
    void staffPrepayPickupWaitsForCounterPaymentWithoutTheDineInSwitch() {
        run(false, true, c -> {
            var chain = chain(c);
            retailReadsAsStore(c);
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay("T9"), "TAKEAWAY-0"))
                    .isInstanceOf(BizException.class);

            var placed = c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "TAKEAWAY-1");

            assertThat(placed.status()).isEqualTo("BOUND");
            verify(c.core).placeForStore(any(), anyString());
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "TAKEAWAY-1").batchNo())
                    .isEqualTo(placed.batchNo());
            retailCounterCollected(c);
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).isOne();
            assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_order_batch", String.class))
                    .isEqualTo("ACCEPTED");
        });
    }

    /** 建单结果不明、零售查到没建成：先付的批次作废、限量放回，不会一直卡着。 */
    @Test
    void unknownStaffPrepayIsReleasedOnceRetailProvesNothingWasCreated() {
        run(false, true, c -> {
            c.timeout.set(true);
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "LOST-1"))
                    .isInstanceOf(IllegalStateException.class);
            var db = c.fixture.sql();
            var number = db.queryForObject("SELECT batch_no FROM fnb_order_batch", String.class);
            doAnswer(call -> new IndustryOrderPort.Result("ORDER", "SUB", "Q", "RELEASED", null, null, 0, 2,
                    List.of(), "PREPAY", null, false)).when(c.core).queryForStore(any(), anyString());

            assertThat(c.service.recoverOriginal("E", "A", number).status()).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
        });
    }

    /** 零售明确拒绝：批次只失败一次，限量放回、车能继续改；同键再来不会再送零售。 */
    @Test
    void retailRefusalFailsTheOrderOnce() {
        run(false, true, c -> {
            refuse(c, ErrorCode.CONFLICT);
            doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core).queryForStore(any(), anyString());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "REFUSED"))
                    .isInstanceOfSatisfying(BizException.class,
                            refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.FOOD_ORDER_NOT_PLACED));
            assertFailedAndReleased(c);
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "REFUSED").status())
                    .isEqualTo("FAILED");
            verify(c.core, times(1)).queryForStore(any(), anyString());
        });
    }

    /** 零售答「不支持」也是拒绝：当场作废，桌子不会被一张没结果的单占住。 */
    @Test
    void unsupportedByRetailFailsTheOrderAtOnce() {
        run(false, true, c -> {
            refuse(c, ErrorCode.PRICING_OWNER_UNSUPPORTED);
            doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core).queryForStore(any(), anyString());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "UNSUPPORTED"))
                    .isInstanceOfSatisfying(BizException.class, refused -> assertThat(refused.errorCode())
                            .isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
            assertFailedAndReleased(c);
        });
    }

    /** 依赖不可用不等于拒绝；零售那边留了意向的也不算，都等补查。 */
    @Test
    void unavailableOrHalfDoneRetailNeverFailsTheOrder() {
        run(false, true, c -> {
            refuse(c, ErrorCode.RESOURCE_DEPENDENCY_UNAVAILABLE);
            doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core).queryForStore(any(), anyString());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "DOWN"))
                    .isInstanceOf(BizException.class);
            assertThat(status(c)).isEqualTo("UNKNOWN");
        });
        run(false, true, c -> {
            refuse(c, ErrorCode.CONFLICT);
            doReturn(null).when(c.core).queryForStore(any(), anyString());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "HALF"))
                    .isInstanceOf(BizException.class);
            assertThat(status(c)).isEqualTo("UNKNOWN");
        });
    }

    private boolean stationMissing;

    /** 没分配出品站：说出菜名，不给规格号；还没写批次，车没锁 */
    @Test
    void dishWithoutAStationIsNamedAndLeavesTheCartOpen() {
        stationMissing = true;
        run(false, true, c -> {
            var facts = c.facts.staff("E", "A", "C", 0).payload();
            String dish = facts.composition().items().getFirst().title();
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "NO-STATION"))
                    .isInstanceOfSatisfying(BizException.class, refused -> {
                        assertThat(refused.errorCode()).isEqualTo(ErrorCode.FOOD_DISH_STATION_MISSING);
                        assertThat(refused.args()).hasSize(1);
                        assertThat((String) refused.args()[0]).startsWith(dish)
                                .doesNotContain(facts.units().getFirst().skuNo());
                    });
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Long.class)).isZero();
            assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_check_cart", String.class))
                    .isEqualTo("OPEN");
        });
    }

    /** 零售占库存之前先记了建单意图。没占到的，当场作废、说清原因，同一辆车接着能送。 */
    @Test
    void everyClearRefusalReopensTheCartEvenWhenRetailKeptItsIntent() {
        var refusals = java.util.Map.of(
                ErrorCode.STOCK_SHORT_ITEMS, ErrorCode.FOOD_DISH_STOCK_SHORT,
                ErrorCode.STOCK_NOT_ENOUGH, ErrorCode.FOOD_ORDER_NOT_PLACED,
                ErrorCode.FORBIDDEN, ErrorCode.FOOD_ORDER_NOT_PLACED,
                ErrorCode.FOOD_DISH_STOCK_UNREADY, ErrorCode.FOOD_DISH_STOCK_UNREADY,
                ErrorCode.FOOD_STORE_STOCK_UNREADY, ErrorCode.FOOD_STORE_STOCK_UNREADY);
        refusals.forEach((code, shown) -> run(false, true, c -> {
            var authority = mock(DiningOrderAuthorityService.class);
            when(authority.dishesUsing(any(), eq(List.of("ITEM-1", "ITEM-2")))).thenReturn("Noodles");
            ((DiningOrderServiceImpl) c.service).orderAuthority(authority);
            refuse(c, code, "ITEM-1,ITEM-2");
            doReturn(intentOnly("PREPARED")).when(c.core).queryForStore(any(), anyString());
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "SHORT"))
                    .isInstanceOfSatisfying(BizException.class, refused -> {
                        assertThat(refused.errorCode()).isEqualTo(shown);
                        if (shown == ErrorCode.FOOD_DISH_STOCK_SHORT)
                            assertThat(refused.args()).containsExactly("Noodles");
                    });
            assertFailedAndReleased(c);
            assertThat(c.fixture.sql().queryForObject("SELECT version FROM fnb_check_cart", Long.class))
                    .as("零售按车的版本认送单，换了版本才能再送").isOne();

            // 夹具里的报价、来源都按 0 版写死
            c.fixture.sql().update("UPDATE fnb_check_cart SET version=0");
            doAnswer(call -> c.receipt.get()).when(c.core).placeForStore(any(), anyString());
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "AGAIN").status())
                    .isEqualTo("BOUND");
        }));
    }

    /** 原因说不清有没有占到库存：零售取消得了才作废，取消不了的留给恢复任务。 */
    @Test
    void ambiguousRefusalIsVoidedOnlyAfterRetailCancelsItsIntent() {
        for (boolean cancels : List.of(true, false)) run(true, true, c -> {
            refuse(c, ErrorCode.CONFLICT);
            doReturn(intentOnly("PREPARED")).when(c.core).queryForStore(any(), anyString());
            if (cancels) doReturn(intentOnly("RELEASED")).when(c.core).cancelForStore(any(), anyString(), anyString());
            else doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core)
                    .cancelForStore(any(), anyString(), anyString());
            var request = new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "POSTPAY");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", request, "VAGUE"))
                    .isInstanceOfSatisfying(BizException.class, refused -> assertThat(refused.errorCode())
                            .isEqualTo(cancels ? ErrorCode.FOOD_ORDER_NOT_PLACED : ErrorCode.CONFLICT));
            if (cancels) assertFailedAndReleased(c);
            else assertThat(status(c)).isEqualTo("UNKNOWN");
        });
    }

    /** 报价过期：核对时或零售下单时被拒，都说「过期」，车没锁住，重新报价就能送成。 */
    @Test
    void expiredQuoteSaysSoAndTheSameCartIsSentWithANewQuote() {
        for (boolean atRetail : List.of(false, true)) run(false, true, c -> {
            var fresh = c.pricing.revalidateStaff(null, "STAFF", null, "Q", DIGEST);
            // 夹具的钟停在 12:00:00；零售把不足一秒的也算过期
            var late = new PricingCheckoutPort.QuoteVO(fresh.quoteNo(), fresh.status(), "2026-10-23T12:00:01Z",
                    fresh.sourceVersion(), fresh.sourceHash(), fresh.currency(), fresh.lines(), fresh.totals(),
                    fresh.confirmationDigest());
            if (atRetail) {
                doReturn(late).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
                refuse(c, ErrorCode.CONFLICT);
                doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core).queryForStore(any(), anyString());
            } else {
                doThrow(BizException.of(ErrorCode.CONFLICT)).when(c.pricing)
                        .revalidateStaff(any(), anyString(), any(), anyString(), anyString());
                doReturn(late).when(c.pricing).getStaff(any(), anyString(), any(), anyString());
            }
            assertRefused(c, "LATE", ErrorCode.FOOD_QUOTE_EXPIRED);
            var db = c.fixture.sql();
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
            if (atRetail) assertFailedAndReleased(c);
            else {
                assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Long.class)).isZero();
                doReturn(fresh).when(c.pricing).getStaff(any(), anyString(), any(), anyString());
                assertRefused(c, "CHANGED", ErrorCode.CONFLICT);
            }

            // 夹具里的报价、来源都按 0 版写死
            db.update("UPDATE fnb_check_cart SET version=0");
            doReturn(fresh).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
            doAnswer(call -> c.receipt.get()).when(c.core).placeForStore(any(), anyString());
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "AGAIN").status())
                    .isEqualTo("BOUND");
        });
    }

    /**
     * 报价刚好到期：零售按整 5 分钟算剩余时间，存下来却从存的那一刻起算，写着的到期会比真正的晚一两秒。
     * 真正到期前后被拒时，写着的到期还没到，也要说「过期」；离到期还远的照旧说不清原因。
     */
    @Test
    void quoteRefusedJustBeforeItsWrittenExpiryCountsAsExpired() {
        java.util.Map.of("2026-10-23T12:00:00.500Z", ErrorCode.FOOD_QUOTE_EXPIRED,
                "2026-10-23T12:00:02.200Z", ErrorCode.FOOD_QUOTE_EXPIRED,
                "2026-10-23T12:00:30Z", ErrorCode.FOOD_ORDER_NOT_PLACED).forEach((expiry, shown) -> run(false, true, c -> {
            var fresh = c.pricing.revalidateStaff(null, "STAFF", null, "Q", DIGEST);
            var ending = new PricingCheckoutPort.QuoteVO(fresh.quoteNo(), fresh.status(), expiry,
                    fresh.sourceVersion(), fresh.sourceHash(), fresh.currency(), fresh.lines(), fresh.totals(),
                    fresh.confirmationDigest());
            doReturn(ending).when(c.pricing)
                    .revalidateStaff(any(), anyString(), any(), anyString(), anyString());
            refuse(c, ErrorCode.CONFLICT);
            doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core).queryForStore(any(), anyString());
            assertRefused(c, "ENDING", shown);
            assertFailedAndReleased(c);
        }));
    }

    private static void assertRefused(Context c, String key, ErrorCode code) {
        assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), key))
                .isInstanceOfSatisfying(BizException.class,
                        refused -> assertThat(refused.errorCode()).isEqualTo(code));
    }

    /** 结果不明的送单，别的机器一来就补查：零售放回了就作废退车；还没结论、还有请求在途的不动。 */
    @Test
    void anotherDeviceSettlesAnUnknownPlacementWithoutWaitingForTheTask() {
        run(true, true, true, c -> {
            var db = c.fixture.sql();
            refuse(c, ErrorCode.CONFLICT);
            doReturn(intentOnly("PREPARED")).when(c.core).queryForStore(any(), anyString());
            doThrow(BizException.of(ErrorCode.CONFLICT)).when(c.core)
                    .cancelForStore(any(), anyString(), anyString());
            var request = new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "POSTPAY");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", request, "STUCK"))
                    .isInstanceOf(BizException.class);
            c.service.recheckPlacement("E", "A", "CHECK");
            assertThat(status(c)).isEqualTo("UNKNOWN");

            doReturn(intentOnly("RELEASED")).when(c.core).queryForStore(any(), anyString());
            db.update("UPDATE fnb_order_batch SET next_recovery_at='2026-10-23 12:05:00'");
            c.service.recheckPlacement("E", "A", "CHECK");
            assertThat(status(c)).as("还有请求在途").isEqualTo("UNKNOWN");
            db.update("UPDATE fnb_order_batch SET next_recovery_at=NULL");
            c.service.recheckPlacement("E", "A", "CHECK");
            assertThat(status(c)).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
        });
    }

    private static IndustryOrderPort.Result intentOnly(String status) {
        return new IndustryOrderPort.Result("ORDER", "SUB", "Q", status, null, null, 0, 3, List.of(), "POSTPAY",
                null, false);
    }

    /** 回应丢了：请求可能还在途，五分钟内不下结论；之后零售仍说没有，才算失败。 */
    @Test
    void lostReplyIsFailedOnlyAfterRetailProvesItAbsent() {
        run(false, true, c -> {
            c.timeout.set(true);
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "LOST-2"))
                    .isInstanceOf(IllegalStateException.class);
            var db = c.fixture.sql();
            var number = db.queryForObject("SELECT batch_no FROM fnb_order_batch", String.class);
            db.update("UPDATE fnb_order_batch SET created_at='2026-10-23 11:00:00'");
            doThrow(BizException.of(ErrorCode.NOT_FOUND)).when(c.core).queryForStore(any(), anyString());
            assertThat(c.service.settleRejected("E", "A", number)).isFalse();
            assertThat(status(c)).isEqualTo("UNKNOWN");
            db.update("UPDATE fnb_order_batch SET next_recovery_at='2026-10-23 12:02:00'");
            assertThat(c.service.settleRejected("E", "A", number)).isTrue();
            assertFailedAndReleased(c);
        });
    }

    private static void refuse(Context c, ErrorCode code, Object... args) {
        doThrow(BizException.of(code, args)).when(c.core).placeForStore(any(), anyString());
        doThrow(BizException.of(code, args)).when(c.core).placeForService(any(), anyString(), anyString(), anyBoolean());
    }

    private static String status(Context c) {
        return c.fixture.sql().queryForObject("SELECT status FROM fnb_order_batch", String.class);
    }

    private static void assertFailedAndReleased(Context c) {
        var db = c.fixture.sql();
        assertThat(status(c)).isEqualTo("FAILED");
        assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                .isEqualByComparingTo("0");
        assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("OPEN");
    }

    @Test
    void unpaidPrepayPickupIsVoidedOnceRetailClosedAndItsQuotaReturnsWhileTheCartStaysClosed() {
        run(c -> {
            var chain = chain(c);
            var db = c.fixture().sql();
            var batch = c.service.customerPlace("A", BUYER, request(), "PICKUP-EXP").batchNo();
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("CLOSED");
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("2");
            assertThat(c.service.unpaidPrepay("E", "A", batch).closed()).isFalse();

            db.update("UPDATE core_owner_document_fixture SET receipt=REPLACE(receipt,"
                    + "'\"status\":\"WAIT_PAY\"','\"status\":\"CANCELLED\"')");
            db.update("UPDATE fnb_order_batch SET updated_at='2000-01-01 00:00:00'");
            chain.recovery().recoverDue(10);

            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
            // 自提的车绑定时已关，作废不重开
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("CLOSED");
        });
    }

    /** 顾客自己下的外带：付清后由结帐模块判断——线上付的、库存没确认的留给结帐单，店员当面收清且库存已确认的就地受理。 */
    @Test
    void paidCustomerPickupIsAcceptedOnlyWhenCollectedAtTheCounterWithStockConfirmed() {
        run(c -> {
            var checkoutPort = mock(IndustryCheckoutPort.class);
            var chain = chain(c, checkoutPort);
            var db = c.fixture().sql();
            var batch = c.service.customerPlace("A", BUYER, request(), "PICKUP-PAID").batchNo();
            retailCounterCollected(c);
            assertThat(c.service.unpaidPrepay("E", "A", batch).paid()).isTrue();
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).isZero();
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("BOUND");
            when(checkoutPort.counterPaidReady(any(), eq("ORDER"))).thenReturn(true);
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).isOne();
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("ACCEPTED");
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).as("已受理的不再动").isZero();
        });
    }

    @Test
    void customerCancelsOwnUnpaidPrepayPickup() {
        run(c -> {
            var batch = c.service.customerPlace("A", BUYER, request(), "PICKUP-CANCEL").batchNo();
            retailCancels(c, new AtomicReference<>());
            assertThat(c.service.customerCancel(BUYER, batch).status()).isEqualTo("CANCELLED");
            assertThat(c.fixture.sql().queryForObject("SELECT reserved_qty FROM prd_sales_quota",
                    BigDecimal.class)).isEqualByComparingTo("0");
            assertThat(c.service.customerCancel(BUYER, batch).status()).isEqualTo("CANCELLED");
        });
    }

    @Test
    void customerCancelsOwnUnpaidPrepayDineInThroughRetailThenVoidsTheBatch() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var batch = c.service.customerPlace("A", BUYER, request(), "PREPAY-CANCEL").batchNo();
            var seen = new AtomicReference<IndustryOrderPort.Identity>();
            retailCancels(c, seen);
            // 别人撤不了：按买家找不到
            assertThatThrownBy(() -> c.service.customerCancel(new CartAccess(null, null, "OTHER"), batch))
                    .isInstanceOf(BizException.class);

            var cancelled = c.service.customerCancel(BUYER, batch);

            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            verify(c.core).cancelUnpaid(any(), eq("ORDER"), eq("FOOD_CUSTOMER_CANCEL"));
            assertThat(seen.get().actorNo()).isEqualTo("BUYER");
            var db = c.fixture.sql();
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
            verify(c.carts).reopenPlacement("E", "A", "C", "SYSTEM");
            // 重试原样返回，不再去零售
            assertThat(c.service.customerCancel(BUYER, batch).status()).isEqualTo("CANCELLED");
            verify(c.core, times(1)).cancelUnpaid(any(), anyString(), anyString());
        });
    }

    @Test
    void customerCancelIsRefusedOnceRetailIsPaidAndTheBatchStaysBound() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var batch = c.service.customerPlace("A", BUYER, request(), "PREPAY-PAID").batchNo();
            // 零售已付：取消回当前状态，不关单
            when(c.core.cancelUnpaid(any(), anyString(), anyString())).thenAnswer(call -> {
                var receipt = c.receipt().get();
                return new IndustryOrderPort.Result(receipt.orderNo(), receipt.subOrderNo(), receipt.quoteNo(),
                        "PAID", receipt.currency(), receipt.payAmountMinor(), receipt.sourceVersion(),
                        receipt.inventoryLifecycleVersion(), receipt.allocations());
            });
            assertThatThrownBy(() -> c.service.customerCancel(BUYER, batch)).isInstanceOf(BizException.class);
            assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_order_batch", String.class))
                    .isEqualTo("BOUND");
            verify(c.carts, never()).unlockPlacement(anyString(), anyString(), anyString(), anyString());
        });
    }

    private static CreateStaffDiningOrderReq staffPrepay(String table) {
        return new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "PREPAY", null, table);
    }

    @Test
    void staffPrepayDineInBindsUnpaidWithTheChosenTableAndReadsRetailAsTheStore() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(false, true, c -> {
            var db = c.fixture.sql();
            db.update("UPDATE fnb_check_cart SET fulfillment='DINE_IN'");
            when(c.carts.activeTable("E", "A", "T9")).thenReturn(true);
            // 不是本店在用的桌：写批次、去零售之前就拒
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay("T0"), "STAFF-PREPAY-0"))
                    .isInstanceOf(BizException.class);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class)).isZero();

            var placed = c.service.staffPlace("E", "A", "STAFF", staffPrepay("T9"), "STAFF-PREPAY-1");

            assertThat(placed.status()).isEqualTo("BOUND");
            verify(c.core).placeForService(any(), anyString(), eq("DINE_IN"), eq(true));
            verify(c.carts, never()).requireDiningRoomCart(anyString(), anyString(), anyString());
            var frozen = new ObjectMapper().readTree(
                    db.queryForObject("SELECT frozen_request FROM fnb_order_batch", String.class));
            assertThat(frozen.path("tableNo").asText()).isEqualTo("T9");
            assertThat(db.queryForObject("SELECT actor_realm FROM fnb_order_batch", String.class))
                    .isEqualTo("MERCHANT");
            // 没付不进厨房、不关车
            verify(c.carts, never()).closePlaced(anyString(), anyString(), anyString(), anyString());
            // 员工代下的单按门店口径读零售
            doAnswer(call -> {
                outside();
                assertThat(call.getArgument(1, String.class)).isEqualTo("STAFF");
                return new ObjectMapper().readValue(db.queryForObject(
                        "SELECT receipt FROM core_owner_document_fixture WHERE order_no=?", String.class,
                        call.getArgument(2, String.class)), IndustryOrderPort.Result.class);
            }).when(c.core).getForStore(any(), anyString(), anyString());
            assertThat(c.service.unpaidPrepay("E", "A", placed.batchNo()).retailStatus()).isEqualTo("WAIT_PAY");
            // 同键重试拿回同一个批次，不再去零售下单
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay("T9"), "STAFF-PREPAY-1").batchNo())
                    .isEqualTo(placed.batchNo());
            verify(c.core, times(1)).placeForService(any(), anyString(), anyString(), anyBoolean());
        });
    }

    @Test
    void staffPrepayNeedsTheSwitchAndADineInCartWithoutACheckAndPostpayTakesNoTable() {
        run(false, true, c -> {
            var db = c.fixture.sql();
            db.update("UPDATE fnb_check_cart SET fulfillment='DINE_IN'");
            // 开关没开
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "SP-1"))
                    .isInstanceOf(BizException.class);
            capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
            // 后付带桌号是错的入参
            var postpay = new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "POSTPAY", null, "T9");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", postpay, "SP-2"))
                    .isInstanceOf(BizException.class);
            // 外送不收先付
            db.update("UPDATE fnb_check_cart SET fulfillment='DELIVERY'");
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "SP-3"))
                    .isInstanceOf(BizException.class);
            assertThat(c.coreCalls).hasValue(0);
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class)).isZero();
        });
    }

    @Test
    void staffCancelsAnUnpaidStaffPrepayThroughRetailAsTheStore() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(false, true, c -> {
            var db = c.fixture.sql();
            db.update("UPDATE fnb_check_cart SET fulfillment='DINE_IN'");
            var placed = c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "SC-1");
            var receipt = c.receipt().get();
            when(c.core.cancelUnpaidForStore(any(), anyString(), anyString(), anyString())).thenAnswer(call -> {
                outside();
                return new IndustryOrderPort.Result(receipt.orderNo(), receipt.subOrderNo(), receipt.quoteNo(),
                        "CANCELLED", receipt.currency(), receipt.payAmountMinor(), receipt.sourceVersion(),
                        receipt.inventoryLifecycleVersion(), receipt.allocations());
            });
            long version = db.queryForObject("SELECT version FROM fnb_order_batch", Long.class);

            var cancelled = c.service.staffCancel("E", "A", "OTHER-STAFF", placed.batchNo(),
                    new CancelDiningOrderReq(version, "guest left"), "SC-CANCEL");

            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            // 零售的顾客口径要求操作人就是顾客，店员撤单走门店口径；记撤单的人和填的原因，不是下单的人
            verify(c.core).cancelUnpaidForStore(eq(new PricingSourceFactsPort.Scope("MAIN", "E", "A")),
                    eq("OTHER-STAFF"), eq("ORDER"), eq("guest left"));
            verify(c.core, never()).cancelUnpaid(any(), anyString(), anyString());
            verify(c.carts).reopenPlacement("E", "A", "C", "SYSTEM");
        });
    }

    /** 顾客自己下的先付单由店员撤，记的也是店员；原因超过零售的 64 字就截短，不因此撤不掉 */
    @Test
    void staffCancelsACustomersUnpaidPrepayUnderTheirOwnName() {
        run(c -> {
            var db = c.fixture.sql();
            var batch = c.service.customerPlace("A", BUYER, request(), "PICKUP-STAFF-CANCEL").batchNo();
            var receipt = c.receipt().get();
            when(c.core.cancelUnpaidForStore(any(), anyString(), anyString(), anyString())).thenReturn(
                    new IndustryOrderPort.Result(receipt.orderNo(), receipt.subOrderNo(), receipt.quoteNo(),
                            "CANCELLED", receipt.currency(), receipt.payAmountMinor(), receipt.sourceVersion(),
                            receipt.inventoryLifecycleVersion(), receipt.allocations()));
            long version = db.queryForObject("SELECT version FROM fnb_order_batch", Long.class);

            assertThat(c.service.staffCancel("E", "A", "STAFF", batch,
                    new CancelDiningOrderReq(version, "客".repeat(63) + "😀走了"), "CUSTOMER-SC").status())
                    .isEqualTo("CANCELLED");

            verify(c.core).cancelUnpaidForStore(eq(new PricingSourceFactsPort.Scope("MAIN", "E", "A")), eq("STAFF"),
                    eq("ORDER"), eq("客".repeat(63)));
            verify(c.core, never()).cancelUnpaid(any(), anyString(), anyString());
        });
    }

    @Test
    void cancelStillFreesTheTableWhenTheRetailEventVoidsTheBatchFirst() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(false, true, c -> {
            var db = c.fixture.sql();
            db.update("UPDATE fnb_check_cart SET fulfillment='DINE_IN'");
            var tables = mock(PrepayTableOccupancy.class);
            when(c.carts.activeTable("E", "A", "T9")).thenReturn(true);
            var placed = c.service.staffPlace("E", "A", "STAFF", staffPrepay("T9"), "SR-1");
            ((DiningOrderServiceImpl) c.service).withPrepayTables(() -> tables);
            var receipt = c.receipt().get();
            when(c.core.cancelUnpaidForStore(any(), anyString(), anyString(), anyString())).thenAnswer(call -> {
                // 取消事件在另一条线程先处理完批次，桌还没放
                db.update("UPDATE fnb_order_batch SET status='CANCELLED',version=version+1");
                return new IndustryOrderPort.Result(receipt.orderNo(), receipt.subOrderNo(), receipt.quoteNo(),
                        "CANCELLED", receipt.currency(), receipt.payAmountMinor(), receipt.sourceVersion(),
                        receipt.inventoryLifecycleVersion(), receipt.allocations());
            });
            long version = db.queryForObject("SELECT version FROM fnb_order_batch", Long.class);

            var cancelled = c.service.staffCancel("E", "A", "STAFF", placed.batchNo(),
                    new CancelDiningOrderReq(version, "guest left"), "SR-CANCEL");

            assertThat(cancelled.status()).isEqualTo("CANCELLED");
            verify(tables).afterBatchChanged(eq("E"), eq("A"), anyString());
        });
    }

    /** 整条链要的结帐模块与恢复作业：同一个库、同一个零售替身，真实实现（TDD-餐饮先付堂食 第 6 步）。 */
    private record Chain(DiningCheckoutServiceImpl checkout, DiningTransactionRecoveryServiceImpl recovery) {}

    private static Chain chain(Context c) {
        return chain(c, null);
    }

    private static Chain chain(Context c, IndustryCheckoutPort core) {
        var session = c.session();
        for (Class<?> type : List.of(SettlementMapper.class, SettlementItemMapper.class, ChargeIntentMapper.class))
            if (!session.getConfiguration().hasMapper(type)) session.getConfiguration().addMapper(type);
        for (Class<?> type : List.of(FnbSettlement.class, FnbSettlementItem.class, FnbChargeIntent.class))
            create(c.fixture(), type);
        c.fixture().sql().execute("CREATE TABLE fnb_return (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                + "tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),batch_no VARCHAR(32),status VARCHAR(24),"
                + "financial_status VARCHAR(24),deleted TINYINT DEFAULT 0)");
        var checkout = new DiningCheckoutServiceImpl(c.carts(), session.getMapper(OrderBatchMapper.class),
                session.getMapper(CoreOrderBindingMapper.class), session.getMapper(SettlementMapper.class),
                session.getMapper(SettlementItemMapper.class), session.getMapper(ChargeIntentMapper.class), transactional(c),
                () -> core, c.publisher(), new ObjectMapper(), CLOCK, c.manager());
        ((DiningOrderServiceImpl) c.service()).withSettlements(() -> checkout);
        var recovery = new DiningTransactionRecoveryServiceImpl(session.getMapper(OrderBatchMapper.class),
                session.getMapper(SettlementMapper.class), mock(ReturnMapper.class), c.service(), checkout,
                mock(DiningReturnService.class), CLOCK, c.manager())
                .withPrepayExpiry(session.getMapper(CoreOrderBindingMapper.class));
        return new Chain(checkout, recovery);
    }

    /** 装配里限量服务有事务代理，没有外层事务时自己开一个；直接 new 出来的要补上这一层。 */
    private static SalesQuotaClaimService transactional(Context c) {
        var tx = new TransactionTemplate(c.manager());
        return (SalesQuotaClaimService) Proxy.newProxyInstance(DiningOrderServiceTest.class.getClassLoader(),
                new Class<?>[] {SalesQuotaClaimService.class}, (proxy, method, args) -> tx.execute(status -> {
                    try {
                        return method.invoke(c.quotas(), args);
                    } catch (ReflectiveOperationException failure) {
                        throw new IllegalStateException(failure.getCause());
                    }
                }));
    }

    /** 零售替身：按订单号读 fixture 里那张回执（员工口径），付清就把状态改成已付。 */
    private static void retailReadsAsStore(Context c) {
        var db = c.fixture().sql();
        doAnswer(call -> {
            outside();
            return new ObjectMapper().readValue(db.queryForObject(
                    "SELECT receipt FROM core_owner_document_fixture WHERE order_no=?", String.class,
                    call.getArgument(2, String.class)), IndustryOrderPort.Result.class);
        }).when(c.core()).getForStore(any(), anyString(), anyString());
    }

    private static void retailCounterCollected(Context c) {
        c.fixture().sql().update("UPDATE core_owner_document_fixture SET receipt=REPLACE(receipt,"
                + "'\"status\":\"WAIT_PAY\"','\"status\":\"PAID\"')");
    }

    @Test
    void chainStaffPrepayDineInWaitsUnpaidThenCounterPaymentAcceptsItThroughTheRetailEvent() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(false, true, c -> {
            var db = c.fixture().sql();
            db.update("UPDATE fnb_check_cart SET fulfillment='DINE_IN'");
            when(c.carts().activeTable("E", "A", "T9")).thenReturn(true);
            var chain = chain(c);
            retailReadsAsStore(c);

            // 1 员工代客下先付堂食单：零售建单、批次待付，车留在提交中
            var placed = c.service().staffPlace("E", "A", "STAFF", staffPrepay("T9"), "CHAIN-STAFF-1");
            assertThat(placed.status()).isEqualTo("BOUND");
            assertThat(db.queryForObject("SELECT status FROM fnb_check_cart", String.class)).isEqualTo("SUBMITTING");
            assertThat(db.queryForObject("SELECT table_no FROM fnb_order_batch", String.class)).isEqualTo("T9");
            // 顾客顺手扫了码、开了结帐单但没付
            db.update("INSERT INTO fnb_settlement(entity_no,settlement_no,store_no,status,core_cashier_ref)"
                    + " VALUES('E','SET1','A','FROZEN','ORDER')");

            // 2 零售的事件先到、钱还没收：读到待付，什么都不动
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).isZero();
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("BOUND");

            // 3 店员当面收齐（零售把合并支付单置已付、发门店订单已付）→ 同一事件：结帐单取消、批次受理、限量转消耗、关车
            retailCounterCollected(c);
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).isOne();
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("ACCEPTED");
            assertThat(db.queryForObject("SELECT status FROM fnb_settlement", String.class)).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT consumed_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("2");
            verify(c.carts()).closePlaced("E", "A", "C", "STAFF");

            // 4 轮询兜底再扫一遍：已受理的不再动
            chain.recovery().recoverDue(10);
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", null)).isZero();
            assertThat(db.queryForObject("SELECT consumed_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("2");
        });
    }

    @Test
    void chainCustomerPrepayDineInCancelGoesThroughRetailAndTheEchoedEventFindsNothingLeft() {
        capabilities = List.of(StoreTradingOptions.PREPAY_DINE_IN);
        run(c -> {
            prepayTableCart(c);
            var chain = chain(c);
            var db = c.fixture().sql();
            var batch = c.service().customerPlace("A", BUYER, request(), "CHAIN-CUSTOMER-1").batchNo();
            retailCancels(c, new AtomicReference<>());

            // 1 顾客撤单：零售关单 → 结帐单（这里没开）→ 批次作废、放限量、解锁车
            assertThat(c.service().customerCancel(BUYER, batch).status()).isEqualTo("CANCELLED");
            assertThat(db.queryForObject("SELECT reserved_qty FROM prd_sales_quota", BigDecimal.class))
                    .isEqualByComparingTo("0");
            verify(c.carts()).reopenPlacement("E", "A", "C", "SYSTEM");

            // 2 零售关单发回来的「门店订单已取消」：批次已不是待付，什么都不动
            assertThat(chain.recovery().reconcileStoreOrder("E", "SUB", "FOOD_CUSTOMER_CANCEL")).isZero();
            chain.recovery().recoverDue(10);
            assertThat(db.queryForObject("SELECT status FROM fnb_order_batch", String.class)).isEqualTo("CANCELLED");
        });
    }

    @Test
    void staffCrossStoreAndPrepayAreRejectedBeforeCorePlacement() {
        run(
                true,
                true,
                true,
                c -> {
                    assertThatThrownBy(
                                    () ->
                                            c.service.staffPlace(
                                                    "E", "OTHER", "STAFF", staffRequest(), "CROSS"))
                            .isInstanceOf(BizException.class);
                    var prepay =
                            new CreateStaffDiningOrderReq("BUYER", "C", 0, "Q", DIGEST, "PREPAY");
                    assertThatThrownBy(
                                    () -> c.service.staffPlace("E", "A", "STAFF", prepay, "PREPAY"))
                            .isInstanceOf(BizException.class);
                    assertThat(c.coreCalls).hasValue(0);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_order_batch",
                                                    Integer.class))
                            .isZero();
                });
    }

    /** 先吃后付的堂食只能记在开着的台上：没开台就在建零售单之前拒，不留一张绑不上的待付单。 */
    @Test
    void customerDineInWithoutAnOpenCheckIsRefusedBeforeRetailPlacement() {
        run(true, c -> {
            c.fixture.sql().update("UPDATE fnb_check_cart SET fulfillment='DINE_IN',check_no=NULL");
            assertThatThrownBy(() -> c.service.customerPlace("A", BUYER, postpayRequest(), "DINE-NO-CHECK"))
                    .isInstanceOf(BizException.class);
            assertThat(c.coreCalls).hasValue(0);
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class))
                    .isZero();
        });
    }

    /** 同桌的人都没登录、共用一辆车：谁提交，单就记在谁名下，提交的人才查得到自己的单。 */
    @Test
    void sharedCartIsRecordedUnderTheGuestWhoSubmitsIt() {
        run(true, c -> {
            c.fixture.sql().update("UPDATE fnb_check_cart SET buyer_no=NULL,session_no='GUEST-1'");
            var guest = new CartAccess("GUEST-2", "secret", null);
            var host = c.facts.customer("C", BUYER, 0).payload();
            var payload = new DiningPriceFacts.Payload(host.entityNo(), "GUEST-2", host.cart(), host.menus(),
                    host.identities(), host.offers(), host.restrictions(), host.units(), host.composition(),
                    host.currency(), host.amountMinor());
            var evidence = new DiningPriceFacts(1, payload, PricingSnapshotHash.of(payload));
            var cart = c.carts.customerGetCart("C", BUYER);
            when(c.carts.customerGetCart("C", guest)).thenReturn(cart);
            when(c.facts.customer("C", guest, 0)).thenReturn(evidence);
            var quote = c.pricing.revalidateCustomer(null, null, "Q", DIGEST);
            var projected = DiningPricingSourcePolicy.project(evidence, null,
                    new PricingSourceRef("FOOD", "CART", "C", 0, null, null), "GUEST-2");
            when(c.pricing.revalidateCustomer(any(), any(), anyString(), anyString())).thenReturn(
                    new PricingCheckoutPort.QuoteVO(quote.quoteNo(), quote.status(), quote.expiresAt(),
                            quote.sourceVersion(), projected.prices().sourceSnapshotHash(), quote.currency(),
                            quote.lines(), quote.totals(), quote.confirmationDigest()));

            var sent = new AtomicReference<IndustryOrderPort.Identity>();
            doAnswer(call -> {
                sent.set(((IndustryOrderPort.Command) call.getArgument(0)).identity());
                return c.receipt.get();
            }).when(c.core).place(any(), anyString());

            assertThat(c.service.customerPlace("A", guest, postpayRequest(), "GUEST-SHARED").status())
                    .isEqualTo("ACCEPTED");
            assertThat(c.fixture.sql().queryForObject("SELECT party_no FROM fnb_order_batch", String.class))
                    .isEqualTo("GUEST-2");
            assertThat(sent.get().partyNo()).isEqualTo("GUEST-2");
        });
    }

    @Test
    void postpayAcceptsRealUnpaidOwnerProofAndPublishesQuotaAndDispatchInOneTransaction() {
        run(
                true,
                c -> {
                    var result = c.service.customerPlace("A", BUYER, postpayRequest(), "POSTPAY-1");
                    assertThat(result.status()).isEqualTo("ACCEPTED");
                    assertThat(result.coreStatus()).isEqualTo("WAIT_PAY");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT consumed_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT reserved_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("0");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isEqualTo(1);
                    assertThat(
                                    c.restart
                                            .get()
                                            .customerPlace(
                                                    "A", BUYER, postpayRequest(), "POSTPAY-1")
                                            .batchNo())
                            .isEqualTo(result.batchNo());
                    assertThat(c.coreCalls.get()).isEqualTo(1);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isEqualTo(1);
                });
    }

    @Test
    void postpayUnknownOriginalRecoversWithoutReplacingOwnerOrDoubleConsumingQuota() {
        run(
                true,
                c -> {
                    c.timeout.set(true);
                    assertThatThrownBy(
                                    () ->
                                            c.service.customerPlace(
                                                    "A", BUYER, postpayRequest(), "POSTPAY-1"))
                            .isInstanceOf(IllegalStateException.class);
                    String batch =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("UNKNOWN");
                    c.timeout.set(false);
                    var recovered = c.restart.get().recoverOriginal("E", "A", batch);
                    assertThat(recovered.status()).isEqualTo("ACCEPTED");
                    assertThat(recovered.coreStatus()).isEqualTo("WAIT_PAY");
                    assertThat(c.coreCalls.get()).isEqualTo(1);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT consumed_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                });
    }

    @Test
    void postpayBoundWithoutUnpaidAcceptanceProofNeverConsumesQuotaOrDispatches() {
        run(
                true,
                c -> {
                    c.receipt.set(postpayReceipt(false));
                    var result = c.service.customerPlace("A", BUYER, postpayRequest(), "POSTPAY-1");
                    assertThat(result.status()).isEqualTo("UNKNOWN");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT consumed_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("0");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_core_order_binding",
                                                    Integer.class))
                            .isZero();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isZero();
                });
    }

    @Test
    void postpayBindRollbackCannotLeakAcceptedEventOrConsumeQuota() {
        run(
                true,
                c -> {
                    c.failBind.set(true);
                    assertThatThrownBy(
                                    () ->
                                            c.service.customerPlace(
                                                    "A", BUYER, postpayRequest(), "POSTPAY-1"))
                            .isInstanceOf(IllegalStateException.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " food_acceptance_outbox_fixture",
                                                    Integer.class))
                            .isZero();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT consumed_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("0");
                    assertThat(
                                    c.restart
                                            .get()
                                            .customerPlace(
                                                    "A", BUYER, postpayRequest(), "POSTPAY-1")
                                            .status())
                            .isEqualTo("ACCEPTED");
                    assertThat(c.coreCalls.get()).isEqualTo(2);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " core_owner_document_fixture",
                                                    Integer.class))
                            .isEqualTo(1);
                });
    }

    @Test
    void stagesDurablyBeforeRpcAndBindsOriginalWholeQuantityTaxInclusiveAmountAndComponent() {
        run(
                c -> {
                    var scope = DataScopeSpec.of(ScopeDim.MERCHANT, Set.of("E"));
                    DataScopeContext.set(scope);
                    try {
                        var result = c.service.customerPlace("A", BUYER, request(), "KEY");
                        assertThat(result.orderNo()).isEqualTo("ORDER");
                        assertThat(result.amountMinor()).isEqualTo(1010L);
                        assertThat(DataScopeContext.current()).isSameAs(scope);
                        assertThat(DataScopeContext.isSkipped()).isFalse();
                    } finally {
                        DataScopeContext.clear();
                    }
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_check_cart",
                                                    String.class))
                            .isEqualTo("CLOSED");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT version FROM fnb_check_cart",
                                                    Long.class))
                            .isEqualTo(1L);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT qty FROM fnb_core_line_allocation",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT core_amount FROM"
                                                        + " fnb_core_line_allocation",
                                                    Long.class))
                            .isEqualTo(1010L);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT source_component_ref FROM"
                                                        + " fnb_core_line_allocation",
                                                    String.class))
                            .isEqualTo(COMPONENT);
                    var frozen =
                            new ObjectMapper()
                                    .readTree(
                                            c.fixture
                                                    .sql()
                                                    .queryForObject(
                                                            "SELECT frozen_request FROM"
                                                                + " fnb_order_batch",
                                                            String.class));
                    assertThat(frozen.path("quote").path("totals").path("taxMinor").asLong())
                            .isEqualTo(92L);
                    assertThat(c.coreCalls).hasValue(1);
                });
    }

    @Test
    void coreDocumentSurvivesFoodBindRollbackAndRestartReusesSameBatchAndOriginalOrder() {
        run(
                c -> {
                    c.failBind.set(true);
                    assertThatThrownBy(() -> c.service.customerPlace("A", BUYER, request(), "KEY"))
                            .hasMessage("food-bind-failed-after-core-created");
                    String batch =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " core_owner_document_fixture",
                                                    Integer.class))
                            .isOne();
                    for (String table :
                            List.of(
                                    "fnb_order_line",
                                    "fnb_core_line_allocation",
                                    "fnb_core_order_binding")) {
                        assertThat(
                                        c.fixture
                                                .sql()
                                                .queryForObject(
                                                        "SELECT COUNT(*) FROM " + table,
                                                        Integer.class))
                                .isZero();
                    }
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_check_cart",
                                                    String.class))
                            .isEqualTo("SUBMITTING"); // 批次还在途：车锁着，不能改也不会再送一次
                    var replay = c.restart.get().customerPlace("A", BUYER, request(), "KEY");
                    assertThat(replay.batchNo()).isEqualTo(batch);
                    assertThat(replay.orderNo()).isEqualTo("ORDER");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM"
                                                        + " core_owner_document_fixture",
                                                    Integer.class))
                            .isOne();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_order_batch",
                                                    Integer.class))
                            .isOne();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_core_order_binding",
                                                    Integer.class))
                            .isOne();
                    verify(c.facts, times(1)).customer("C", BUYER, 0);
                });
    }

    @Test
    void changedExternalKeyRequestAndIncorrectQuantityOrMoneyCannotBindAsSuccessfulFoodOrder() {
        run(
                c -> {
                    c.service.customerPlace("A", BUYER, request(), "KEY");
                    var changed = new CreateDiningOrderReq("C", 0, "OTHER_QUOTE", DIGEST, "PREPAY");
                    assertThatThrownBy(
                                    () -> c.restart.get().customerPlace("A", BUYER, changed, "KEY"))
                            .isInstanceOfSatisfying(
                                    BizException.class,
                                    failure ->
                                            assertThat(failure.errorCode())
                                                    .isEqualTo(ErrorCode.CONFLICT));
                    assertThat(c.coreCalls).hasValue(1);
                });
        for (IndustryOrderPort.Result corrupt : List.of(receipt(1, 1010), receipt(2, 1011))) {
            run(
                    c -> {
                        c.receipt.set(corrupt);
                        assertThatThrownBy(
                                        () -> c.service.customerPlace("A", BUYER, request(), "KEY"))
                                .isInstanceOf(BizException.class);
                        assertThat(
                                        c.fixture
                                                .sql()
                                                .queryForObject(
                                                        "SELECT COUNT(*) FROM"
                                                            + " fnb_core_order_binding",
                                                        Integer.class))
                                .isZero();
                        assertThat(
                                        c.fixture
                                                .sql()
                                                .queryForObject(
                                                        "SELECT COUNT(*) FROM"
                                                            + " fnb_core_line_allocation",
                                                        Integer.class))
                                .isZero();
                        assertThat(
                                        c.fixture
                                                .sql()
                                                .queryForObject(
                                                        "SELECT status FROM fnb_check_cart",
                                                        String.class))
                                .isEqualTo("SUBMITTING"); // 批次还在途：车锁着，不能改也不会再送一次
                    });
        }
    }

    @Test
    void timeoutKeepsUnknownOriginalIntentAndQuotaUntilOriginalDocumentRecovery() {
        run(
                c -> {
                    c.timeout.set(true);
                    assertThatThrownBy(() -> c.service.customerPlace("A", BUYER, request(), "KEY"))
                            .hasMessage("original-core-response-lost");
                    String batch =
                            c.fixture
                                    .sql()
                                    .queryForObject(
                                            "SELECT batch_no FROM fnb_order_batch", String.class);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("UNKNOWN");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT reserved_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("2");
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM prd_stock_lock"
                                                        + " WHERE status='LOCKED'",
                                                    Integer.class))
                            .isOne();
                    c.timeout.set(false);
                    var recovered = c.restart.get().customerGet(BUYER, batch);
                    assertThat(recovered.status()).isEqualTo("BOUND");
                    assertThat(recovered.orderNo()).isEqualTo("ORDER");
                    assertThat(c.coreCalls).hasValue(1);
                });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
    void nativeCartEditWinsRowLockAndStalePlacementCannotStageQuotaOrCallCore() {
        run(
                c -> {
                    AtomicReference<Thread> thread = new AtomicReference<>();
                    try (var workers = Executors.newSingleThreadExecutor();
                            var connection = c.fixture.source().getConnection()) {
                        connection.setAutoCommit(false);
                        try (var statement =
                                        connection.prepareStatement(
                                                "SELECT id FROM fnb_check_cart WHERE cart_no='C'"
                                                    + " FOR UPDATE");
                                var rows = statement.executeQuery()) {
                            assertThat(rows.next()).isTrue();
                        }
                        var pending =
                                workers.submit(
                                        () -> {
                                            thread.set(Thread.currentThread());
                                            try {
                                                c.service.customerPlace(
                                                        "A", BUYER, request(), "KEY");
                                                return true;
                                            } catch (BizException conflict) {
                                                assertThat(conflict.errorCode())
                                                        .isEqualTo(ErrorCode.CONFLICT);
                                                return false;
                                            }
                                        });
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                        long observed = 0;
                        boolean blocked = false;
                        // 下单不再自己锁购物车行：等在写批次前的锁车命令上（staged → lockForPlacement）
                        while (System.nanoTime() < deadline) {
                            Thread current = thread.get();
                            StackTraceElement[] stack =
                                    current == null
                                            ? new StackTraceElement[0]
                                            : current.getStackTrace();
                            boolean waiting =
                                    Arrays.stream(stack)
                                                    .anyMatch(
                                                            frame ->
                                                                    frame.getClassName()
                                                                                    .endsWith(
                                                                                            ".DiningOrderServiceImpl")
                                                                            && frame.getMethodName()
                                                                                    .equals("staged"))
                                            && Arrays.stream(stack)
                                                    .anyMatch(
                                                            frame ->
                                                                    frame.getClassName()
                                                                                    .startsWith(
                                                                                            "com.mysql.")
                                                                            || frame.getClassName()
                                                                                    .startsWith(
                                                                                            "org.mariadb."));
                            if (waiting) {
                                if (observed == 0) observed = System.nanoTime();
                                if (System.nanoTime() - observed
                                        >= TimeUnit.MILLISECONDS.toNanos(100)) {
                                    blocked = true;
                                    break;
                                }
                            } else observed = 0;
                            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
                        }
                        assertThat(blocked).isTrue();
                        try (var statement =
                                connection.prepareStatement(
                                        "UPDATE fnb_check_cart SET version=version+1 WHERE"
                                            + " cart_no='C'")) {
                            statement.executeUpdate();
                        }
                        connection.commit();
                        assertThat(pending.get(20, TimeUnit.SECONDS)).isFalse();
                    } catch (Exception failure) {
                        throw new IllegalStateException(failure);
                    }
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT COUNT(*) FROM fnb_order_batch",
                                                    Integer.class))
                            .isZero();
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT reserved_qty FROM"
                                                        + " prd_sales_quota",
                                                    BigDecimal.class))
                            .isEqualByComparingTo("0");
                    assertThat(c.coreCalls).hasValue(0);
                    assertThat(
                                    c.fixture
                                            .sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_check_cart",
                                                    String.class))
                            .isEqualTo("OPEN");
                });
    }

    // ------------------------------------------------------------------ 先付单的人工折扣（零售-先付单用活动券与整单折扣 §3）

    private static final PricingCheckoutPort.Manual OFF =
            new PricingCheckoutPort.Manual("AMOUNT", 300L, null, "等太久");

    /** 报价带人工折扣；后面那条「取整」也记成 MANUAL，不算店员给的 */
    private static PricingCheckoutPort.QuoteVO discounted(PricingCheckoutPort.QuoteVO quote, long receivable) {
        return new PricingCheckoutPort.QuoteVO(quote.quoteNo(), quote.status(), quote.expiresAt(),
                quote.sourceVersion(), quote.sourceHash(), quote.currency(), quote.lines(),
                new PricingCheckoutPort.TotalsVO(receivable, 0, receivable, 0, receivable, receivable),
                quote.confirmationDigest(),
                List.of(new IndustryStoreOrderPort.Discount("MANUAL", null, "等太久", 300),
                        new IndustryStoreOrderPort.Discount("MANUAL", null, "取整", 10)), OFF);
    }

    /** 店员的报价带折扣；授权单 G1 只认同一次下单的重送 */
    private static ManagerGrantPort discounts(Context c) {
        var quote = discounted(c.pricing.revalidateStaff(null, "STAFF", null, "Q", DIGEST), 1010);
        doReturn(quote).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
        var used = new AtomicReference<String>();
        var grants = mock(ManagerGrantPort.class);
        when(grants.consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong())).thenAnswer(call -> {
            outside();
            String by = call.getArgument(5);
            if (!"G1".equals(call.getArgument(2)) || !used.compareAndSet(null, by) && !by.equals(used.get()))
                throw BizException.of(ErrorCode.MANAGER_GRANT_INVALID);
            return new ManagerGrantPort.Approval("G1", "BOSS");
        });
        ((DiningOrderServiceImpl) c.service).withManualDiscounts(new ManualDiscounts(() -> grants,
                c.session.getMapper(OperationReceiptMapper.class), new ObjectMapper(), CLOCK));
        return grants;
    }

    private static void refusedBeforeAnyBatch(Context c, ErrorCode expected, Runnable place) {
        assertThatThrownBy(place::run).isInstanceOfSatisfying(BizException.class,
                refused -> assertThat(refused.errorCode()).isEqualTo(expected));
        var db = c.fixture.sql();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_order_batch", Integer.class)).isZero();
        assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class)).isZero();
        assertThat(c.coreCalls).hasValue(0);
    }

    /** 直接调下单接口、内部接口、预点转单都走到这里：没说清谁授权的折扣一律不收 */
    @Test
    void aDiscountedPrepaidQuoteIsRefusedWithoutRepriceOrAGrant() {
        run(false, true, c -> {
            var grants = discounts(c);
            refusedBeforeAnyBatch(c, ErrorCode.BIZ_ROLE_FORBIDDEN,
                    () -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-1"));
            refusedBeforeAnyBatch(c, ErrorCode.BIZ_ROLE_FORBIDDEN,
                    () -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-1", null));
            assertThat(ManualDiscounts.PERM_LABEL).isEqualTo("收银时改成交价");
            verify(grants, never()).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
            refusedBeforeAnyBatch(c, ErrorCode.MANAGER_GRANT_INVALID, () -> c.service.staffPlace("E", "A", "STAFF",
                    staffPrepay(null), "OFF-1", new DiningPlaceAuthority(false, "G2", "CLERK")));
            refusedBeforeAnyBatch(c, ErrorCode.BAD_REQUEST, () -> c.service.staffPlace("E", "A", "STAFF",
                    staffPrepay(null), "OFF-1", new DiningPlaceAuthority(false, "G1", null)));
        });
    }

    @Test
    void aGrantedDiscountIsLoggedOnceWithTheApproverAndTheSameKeyKeepsTheGrant() {
        run(false, true, c -> {
            var grants = discounts(c);
            var granted = new DiningPlaceAuthority(false, "G1", "CLERK");
            var placed = c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-2", granted);

            assertThat(placed.status()).isEqualTo("BOUND");
            verify(c.core).placeForStore(argThat(command -> "BOSS".equals(command.manualApprovedBy())), anyString());
            verify(grants).consumeFor(eq("E"), eq("A"), eq("G1"), eq("biz:order:reprice"), eq("CLERK"), anyString(),
                    eq("C"), eq(300L));
            var log = c.fixture.sql().queryForMap("SELECT * FROM fnb_operation_receipt");
            assertThat(log).containsEntry("OBJECT_TYPE", "ORDER_BATCH").containsEntry("OBJECT_NO", placed.batchNo())
                    .containsEntry("ACTION", ManualDiscounts.ACTION).containsEntry("REASON", "等太久")
                    .containsEntry("OPERATOR_NO", "STAFF");
            var result = new ObjectMapper().readTree(log.get("RESULT_JSON").toString());
            assertThat(result.path("approverNo").asText()).isEqualTo("BOSS");
            assertThat(result.path("grantNo").asText()).isEqualTo("G1");
            assertThat(result.path("discountMinor").asLong()).as("不含取整").isEqualTo(300);
            assertThat(result.path("dueMinor").asLong()).isEqualTo(1010);

            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-2", granted).batchNo())
                    .isEqualTo(placed.batchNo());
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-2").batchNo())
                    .as("已经放行过的单，重送不用再授权").isEqualTo(placed.batchNo());
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class))
                    .isOne();
        });
    }

    /** 车锁住了才核销授权单：车被别人动过时先被挡下，店长不用再来授权一次；核销没过，车照样能改 */
    @Test
    void theGrantIsUsedOnlyAfterTheCartIsLocked() {
        run(false, true, c -> {
            var grants = discounts(c);
            var seen = new ArrayList<String>();
            doAnswer(call -> {
                seen.add(c.fixture.sql().queryForObject("SELECT status FROM fnb_check_cart", String.class));
                throw BizException.of(ErrorCode.MANAGER_GRANT_INVALID);
            }).when(grants).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
            refusedBeforeAnyBatch(c, ErrorCode.MANAGER_GRANT_INVALID, () -> c.service.staffPlace("E", "A", "STAFF",
                    staffPrepay(null), "OFF-4", new DiningPlaceAuthority(false, "G1", "CLERK")));
            assertThat(seen).containsExactly("SUBMITTING");
            assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_check_cart", String.class))
                    .isEqualTo("OPEN");
        });
    }

    /** 限量售罄、停止收单在核销之前就挡下，恢复后同一张授权单换个请求照样能用（TDD-餐饮设定保存假成功 §7） */
    @Test
    void aSoldOutDishOrAClosedStoreDoesNotUseUpTheGrant() {
        run(false, true, c -> {
            var grants = discounts(c);
            var granted = new DiningPlaceAuthority(false, "G1", "CLERK");
            var evidence = c.facts.staff("E", "A", "C", 0);
            var refused = new AtomicBoolean(true);
            // 取价时查限量与门店状态，见 DiningPricingFactsServiceTest#soldOutShortQuotaAndAClosedStoreAreRefusedHere
            doAnswer(call -> {
                if (refused.get()) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
                return evidence;
            }).when(c.facts).staff("E", "A", "C", 0);
            refusedBeforeAnyBatch(c, ErrorCode.PRICING_OWNER_UNSUPPORTED, () -> c.service.staffPlace("E", "A",
                    "STAFF", staffPrepay(null), "OFF-9", granted));
            verify(grants, never()).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
            assertThat(c.fixture.sql().queryForObject("SELECT status FROM fnb_check_cart", String.class))
                    .isEqualTo("OPEN");

            refused.set(false);
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-10", granted).status())
                    .isEqualTo("BOUND");
            verify(grants, times(1)).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
        });
    }

    @Test
    void staffWhoMayRepriceDiscountWithoutAGrant() {
        run(false, true, c -> {
            var grants = discounts(c);
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-3",
                    DiningPlaceAuthority.reprice("SELF")).status()).isEqualTo("BOUND");
            verify(c.core).placeForStore(argThat(command -> "SELF".equals(command.manualApprovedBy())), anyString());
            verify(grants, never()).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
            var result = new ObjectMapper().readTree(c.fixture.sql().queryForObject(
                    "SELECT result_json FROM fnb_operation_receipt", String.class));
            assertThat(result.has("approverNo")).isFalse();
            assertThat(result.path("discountMinor").asLong()).isEqualTo(300);
        });
    }

    /** 帐号查不到员工号：不打折照样能下，打折说不出授权人就拒 */
    @Test
    void aRepricerWithoutAStaffNumberCannotDiscount() {
        run(false, true, c -> {
            var plain = c.pricing.revalidateStaff(null, "STAFF", null, "Q", DIGEST);
            discounts(c);
            refusedBeforeAnyBatch(c, ErrorCode.FORBIDDEN, () -> c.service.staffPlace("E", "A", "STAFF",
                    staffPrepay(null), "OFF-8", DiningPlaceAuthority.reprice(null)));
            doReturn(plain).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-8",
                    DiningPlaceAuthority.reprice(null)).status()).isEqualTo("BOUND");
            verify(c.core).placeForStore(argThat(command -> command.manualApprovedBy() == null), anyString());
        });
    }

    /** 零售建单结果不明、由补偿找回来的单，也要有授权记录 */
    @Test
    void aDiscountRecoveredAfterATimeoutIsStillLogged() {
        run(false, true, c -> {
            discounts(c);
            c.failBind.set(true);
            assertThatThrownBy(() -> c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-4",
                    new DiningPlaceAuthority(false, "G1", "CLERK"))).isInstanceOf(RuntimeException.class);
            assertThat(c.fixture.sql().queryForObject("SELECT COUNT(*) FROM fnb_operation_receipt", Integer.class))
                    .isZero();
            c.failBind.set(false);
            assertThat(c.service.staffPlace("E", "A", "STAFF", staffPrepay(null), "OFF-4").status())
                    .isEqualTo("BOUND");
            assertThat(c.fixture.sql().queryForObject("SELECT result_json FROM fnb_operation_receipt", String.class))
                    .contains("BOSS");
            verify(c.core, atLeastOnce()).placeForStore(
                    argThat(command -> "BOSS".equals(command.manualApprovedBy())), anyString());
            verify(c.core, never()).placeForStore(argThat(command -> command.manualApprovedBy() == null), anyString());
        });
    }

    @Test
    void aDiscountMustLeaveAtLeastOneYuan() {
        run(false, true, c -> {
            var grants = discounts(c);
            var almostFree = discounted(c.pricing.revalidateStaff(null, "STAFF", null, "Q", DIGEST), 99);
            doReturn(almostFree).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
            refusedBeforeAnyBatch(c, ErrorCode.STORE_ORDER_TOTAL_INVALID, () -> c.service.staffPlace("E", "A",
                    "STAFF", staffPrepay(null), "OFF-5", new DiningPlaceAuthority(false, "G1", "CLERK")));
            verify(grants, never()).consumeFor(any(), any(), any(), any(), any(), any(), any(), anyLong());
        });
    }

    /** 后付的折扣在整桌结帐时打，点菜单不收 */
    @Test
    void aPostpaidOrderNeverTakesADiscountedQuote() {
        run(true, true, true, c -> {
            discounts(c);
            refusedBeforeAnyBatch(c, ErrorCode.BAD_REQUEST, () -> c.service.staffPlace("E", "A", "STAFF",
                    staffRequest(), "OFF-6", DiningPlaceAuthority.reprice("SELF")));
            // 活动、券也一样：不建点菜单时零售不会替我们拒，收下就会折两次
            var quote = c.pricing.revalidateStaff(null, "STAFF", null, "Q", DIGEST);
            var activity = new PricingCheckoutPort.QuoteVO(quote.quoteNo(), quote.status(), quote.expiresAt(),
                    quote.sourceVersion(), quote.sourceHash(), quote.currency(), quote.lines(), quote.totals(),
                    quote.confirmationDigest(),
                    List.of(new IndustryStoreOrderPort.Discount("ACTIVITY", "A1", "满减", 300)), null);
            doReturn(activity).when(c.pricing).revalidateStaff(any(), anyString(), any(), anyString(), anyString());
            refusedBeforeAnyBatch(c, ErrorCode.BAD_REQUEST, () -> c.service.staffPlace("E", "A", "STAFF",
                    staffRequest(), "OFF-9", DiningPlaceAuthority.reprice("SELF")));
        });
    }

    @Test
    void aCustomerOrderNeverTakesADiscountedQuote() {
        run(c -> {
            discounts(c);
            var quote = discounted(c.pricing.revalidateCustomer(null, null, "Q", DIGEST), 1010);
            doReturn(quote).when(c.pricing).revalidateCustomer(any(), any(), anyString(), anyString());
            refusedBeforeAnyBatch(c, ErrorCode.BAD_REQUEST,
                    () -> c.service.customerPlace("A", BUYER, request(), "OFF-7"));
        });
    }
}

package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.service.support.RowTimes;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.dto.DiningReturnVO;
import ai.neargo.shop.food.dto.DiningSettlementVO;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.FoodStuckContracts.StuckVO;
import ai.neargo.shop.food.service.OrderExceptionService;
import ai.neargo.shop.food.service.impl.FoodStuckOrderServiceImpl;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.DiningCheckoutService;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.service.DiningOrderService.UnpaidPrepay;
import ai.neargo.shop.food.service.DiningReturnService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.impl.DiningTransactionRecoveryServiceImpl;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Real claim transactions fence external owner queries; owner fixtures never authorize a new
 * payment.
 */
class DiningTransactionRecoveryServiceTest extends FoodWriteGuardFixture {
    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-10-23T12:00:00Z"), ZoneOffset.UTC);

    private record State(
            Fixture f,
            DiningTransactionRecoveryServiceImpl service,
            DiningOrderService orders,
            DiningCheckoutService checkout,
            DiningReturnService returns,
            SqlSessionTemplate sql) {}

    private void run(Consumer<State> action) {
        runner().run(
                        context -> {
                            Fixture f = prepare(context);
                            var sql = context.getBean(SqlSessionTemplate.class);
                            for (Class<?> mapper :
                                    List.of(
                                            OrderBatchMapper.class,
                                            CoreOrderBindingMapper.class,
                                            SettlementMapper.class,
                                            SettlementItemMapper.class,
                                            ReturnMapper.class)) {
                                if (!sql.getConfiguration().hasMapper(mapper))
                                    sql.getConfiguration().addMapper(mapper);
                            }
                            for (Class<?> entity :
                                    List.of(
                                            FnbOrderBatch.class,
                                            FnbCoreOrderBinding.class,
                                            FnbSettlement.class,
                                            FnbSettlementItem.class,
                                            FnbReturn.class)) create(f, entity);
                            var orders = mock(DiningOrderService.class);
                            var checkout = mock(DiningCheckoutService.class);
                            var returns = mock(DiningReturnService.class);
                            var service =
                                    new DiningTransactionRecoveryServiceImpl(
                                            sql.getMapper(OrderBatchMapper.class),
                                            sql.getMapper(SettlementMapper.class),
                                            sql.getMapper(ReturnMapper.class),
                                            orders,
                                            checkout,
                                            returns,
                                            CLOCK,
                                            context.getBean(PlatformTransactionManager.class))
                                            .withPaidLookup(sql.getMapper(SettlementItemMapper.class))
                                            .withPrepayExpiry(sql.getMapper(CoreOrderBindingMapper.class));
                            action.accept(new State(f, service, orders, checkout, returns, sql));
                        });
    }

    private static void create(Fixture f, Class<?> entity) {
        var table = TableInfoHelper.getTableInfo(entity);
        String columns =
                table.getFieldList().stream()
                        .map(
                                field -> {
                                    Class<?> type = field.getPropertyType();
                                    String name = field.getColumn();
                                    String sqlType =
                                            type == Long.class
                                                    ? "BIGINT"
                                                    : type == Integer.class
                                                            ? "INT"
                                                            : type == BigDecimal.class
                                                                    ? "DECIMAL(18,6)"
                                                                    : type == LocalDateTime.class
                                                                            ? "DATETIME(3)"
                                                                            : type
                                                                                            == LocalDate
                                                                                                    .class
                                                                                    ? "DATE"
                                                                                    : "TEXT";
                                    if (Set.of("version", "deleted").contains(name))
                                        sqlType += " DEFAULT 0";
                                    if (name.equals("tenant_no"))
                                        sqlType = "VARCHAR(32) DEFAULT 'MAIN'";
                                    return name + " " + sqlType;
                                })
                        .collect(Collectors.joining(","));
        f.sql()
                .execute(
                        "CREATE TABLE "
                                + table.getTableName()
                                + " (id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                                + columns
                                + ")");
    }

    private static void order(State s, String number) {
        s.f.sql()
                .update(
                        "INSERT INTO"
                            + " fnb_order_batch(entity_no,store_no,batch_no,status,pay_mode,frozen_request,created_at)"
                            + " VALUES('E','A',?,'UNKNOWN','POSTPAY','original','2026-10-23"
                            + " 09:00:00')",
                        number);
    }

    private static void outside() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        assertThat(DataScopeContext.isSkipped()).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    private static DiningOrderBatchVO bound(String number) {
        return new DiningOrderBatchVO(
                number,
                "A",
                null,
                "C",
                0,
                "Q",
                "BOUND",
                "PREPAY",
                null,
                "O",
                "SUB",
                "WAIT_PAY",
                "CNY",
                100L,
                2);
    }

    @Test
    void poisonBackoffAllowsOtherQueuesAndQueriesOwnersAfterClaimCommit() {
        run(
                s -> {
                    order(s, "POISON");
                    s.f.sql()
                            .update(
                                    "INSERT INTO"
                                        + " fnb_return(entity_no,store_no,return_no,status,request_snapshot,created_at)"
                                        + " VALUES('E','A','RETURN','UNKNOWN','original','2026-10-23"
                                        + " 10:00:00')");
                    when(s.orders.recoverOriginal("E", "A", "POISON"))
                            .thenAnswer(
                                    call -> {
                                        outside();
                                        // The committed claim is a lease, not a business change:
                                        // the echoed client version is untouched.
                                        assertThat(
                                                        s.f.sql()
                                                                .queryForObject(
                                                                        "SELECT version FROM"
                                                                            + " fnb_order_batch",
                                                                        Long.class))
                                                .isZero();
                                        assertThat(
                                                        s.f.sql()
                                                                .queryForObject(
                                                                        "SELECT next_recovery_at"
                                                                            + " FROM"
                                                                            + " fnb_order_batch",
                                                                        LocalDateTime.class))
                                                .isEqualTo(LocalDateTime.of(2026, 10, 23, 12, 2));
                                        throw new IllegalStateException("owner unavailable");
                                    });
                    when(s.returns.recoverOriginal("E", "A", "RETURN"))
                            .thenAnswer(
                                    call -> {
                                        outside();
                                        return new DiningReturnVO(
                                                "RETURN",
                                                "B",
                                                "A",
                                                "REFUNDED",
                                                "REFUNDED",
                                                "PENDING",
                                                "CASE",
                                                "reason",
                                                List.of(),
                                                null);
                                    });
                    assertThat(s.service.recoverDue(1).failed()).isEqualTo(1);
                    assertThat(s.service.recoverDue(1).complete()).isEqualTo(1);
                    assertThat(s.service.recoverDue(200).claimed()).isZero();
                    verify(s.orders).recoverOriginal("E", "A", "POISON");
                    verify(s.returns).recoverOriginal("E", "A", "RETURN");
                    verifyNoMoreInteractions(s.orders, s.returns);
                    verifyNoInteractions(s.checkout);
                    assertThat(
                                    s.f.sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_order_batch",
                                                    String.class))
                            .isEqualTo("UNKNOWN");
                });
    }

    @Test
    void businessOnlyReturnsNeverEnterFinancialRecoveryAndLegacyNullStillRecovers() {
        run(
                s -> {
                    s.f.sql()
                            .update(
                                    "INSERT INTO"
                                        + " fnb_return(entity_no,store_no,return_no,status,financial_status,request_snapshot,created_at)"
                                        + " VALUES('E','A','BUSINESS','BUSINESS_REQUESTED','NOT_REQUESTED','business-only','2026-10-23"
                                        + " 09:00:00')");
                    s.f.sql()
                            .update(
                                    "INSERT INTO"
                                        + " fnb_return(entity_no,store_no,return_no,status,request_snapshot,created_at)"
                                        + " VALUES('E','A','LEGACY','UNKNOWN','original','2026-10-23"
                                        + " 10:00:00')");
                    when(s.returns.recoverOriginal("E", "A", "LEGACY"))
                            .thenReturn(
                                    new DiningReturnVO(
                                            "LEGACY",
                                            "B",
                                            "A",
                                            "REFUNDED",
                                            "REFUNDED",
                                            "PENDING",
                                            "CASE",
                                            "reason",
                                            List.of(),
                                            null));
                    var result = s.service.recoverDue(200);
                    assertThat(result.claimed()).isEqualTo(1);
                    assertThat(result.complete()).isEqualTo(1);
                    verify(s.returns).recoverOriginal("E", "A", "LEGACY");
                    verifyNoMoreInteractions(s.returns);
                    verifyNoInteractions(s.orders, s.checkout);
                    assertThat(
                                    s.f.sql()
                                            .queryForObject(
                                                    "SELECT version FROM fnb_return WHERE"
                                                        + " return_no='BUSINESS'",
                                                    Long.class))
                            .isZero();
                    assertThat(
                                    s.f.sql()
                                            .queryForObject(
                                                    "SELECT financial_status FROM fnb_return WHERE"
                                                        + " return_no='BUSINESS'",
                                                    String.class))
                            .isEqualTo("NOT_REQUESTED");
                });
    }

    @Test
    void settledCashWithoutKitchenAcceptanceRemainsPendingAndCannotRewriteCashHistory() {
        run(
                s -> {
                    s.f.sql()
                            .update(
                                    "INSERT INTO"
                                        + " fnb_settlement(entity_no,store_no,settlement_no,status,request_snapshot,created_at)"
                                        + " VALUES('E','A','PAY','SETTLED','original','2026-10-23"
                                        + " 10:00:00')");
                    when(s.checkout.recoverOriginal("E", "A", "PAY"))
                            .thenAnswer(
                                    call -> {
                                        outside();
                                        return new DiningSettlementVO(
                                                "PAY",
                                                "A",
                                                "B",
                                                null,
                                                "O",
                                                "SUB",
                                                "SETTLED",
                                                "CNY",
                                                100,
                                                "scope",
                                                "digest",
                                                2,
                                                "BOUND",
                                                "PARTIAL_REFUND",
                                                null,
                                                false);
                                    });
                    var result = s.service.recoverDue(5);
                    assertThat(result.pending()).isEqualTo(1);
                    assertThat(result.complete()).isZero();
                    assertThat(
                                    s.f.sql()
                                            .queryForObject(
                                                    "SELECT status FROM fnb_settlement",
                                                    String.class))
                            .isEqualTo("SETTLED");
                    verify(s.checkout).recoverOriginal("E", "A", "PAY");
                    verifyNoMoreInteractions(s.checkout);
                    verifyNoInteractions(s.orders, s.returns);
                });
    }

    /**
     * C2: a staff cancel that read the batch before the claim still wins, and its write-back cannot
     * drop the lease.
     */
    @Test
    void businessWriteWithThePreviouslyReadVersionSucceedsAndCannotRewriteTheRecoveryLease() {
        run(
                s -> {
                    order(s, "B");
                    var mapper = s.sql.getMapper(OrderBatchMapper.class);
                    FnbOrderBatch staleRead = mapper.selectList(null).get(0);
                    assertThat(staleRead.getVersion()).isZero();
                    when(s.orders.recoverOriginal("E", "A", "B"))
                            .thenReturn(
                                    new DiningOrderBatchVO(
                                            "B", "A", null, "C", 0, "Q", "UNKNOWN", "POSTPAY", null,
                                            null, null, null, "CNY", 100L, 0));
                    assertThat(s.service.recoverDue(5).pending()).isOne();
                    staleRead.setStatus("CANCEL_PENDING");
                    assertThat(mapper.updateById(staleRead)).isOne();
                    assertThat(
                                    s.f.sql()
                                            .queryForObject(
                                                    "SELECT version FROM fnb_order_batch",
                                                    Long.class))
                            .isOne();
                    assertThat(
                                    s.f.sql()
                                            .queryForObject(
                                                    "SELECT next_recovery_at FROM fnb_order_batch",
                                                    LocalDateTime.class))
                            .isEqualTo(LocalDateTime.of(2026, 10, 23, 12, 2));
                });
    }

    @Test
    void channelPreparationIsRecoveredOnlyByItsOriginalChannelOwner() {
        run(
                s -> {
                    order(s, "CHANNEL_BATCH");
                    s.f.sql().execute("UPDATE fnb_order_batch SET pay_mode='CHANNEL'");
                    assertThat(s.service.recoverDue(5).claimed()).isZero();
                    verifyNoInteractions(s.orders, s.checkout, s.returns);
                });
    }

    @Test
    void acceptedBatchWithoutAMakeTicketIsDispatchedAgain() {
        run(s -> {
            var kitchen = mock(KitchenTaskService.class);
            s.service.withKitchenDispatch(kitchen);
            // CLOCK 之前 10 分钟受理的两个批次、1 分钟前受理的一个、定时出品的一个
            for (String[] row : new String[][] {{"B1", "10", "0"}, {"B2", "10", "0"}, {"B3", "1", "0"}, {"B4", "10", "1"}}) {
                var accepted = LocalDateTime.ofInstant(CLOCK.instant(), ZoneOffset.UTC)
                        .minusMinutes(Long.parseLong(row[1]));
                s.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,deleted,accepted_at,"
                        + "scheduled_at) VALUES('E','A',?,'ACCEPTED',0,?,?)", row[0], accepted,
                        "1".equals(row[2]) ? accepted : null);
            }
            when(kitchen.withoutMakeTicket("E", List.of("B1", "B2"))).thenReturn(List.of("B2"));
            s.service.recoverDue(1);
            verify(kitchen).accepted("E", "A", "B2", "RECOVER:B2");
            verify(kitchen, never()).accepted(anyString(), anyString(), eq("B1"), anyString());
        });
    }

    @Test
    void oneFailedDispatchDoesNotBlockTheOthers() {
        run(s -> {
            var kitchen = mock(KitchenTaskService.class);
            var exceptions = mock(OrderExceptionService.class);
            s.service.withKitchenDispatch(kitchen).withOrderExceptions(exceptions);
            var accepted = LocalDateTime.ofInstant(CLOCK.instant(), ZoneOffset.UTC).minusMinutes(10);
            for (String batch : List.of("B1", "B2"))
                s.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,deleted,accepted_at)"
                        + " VALUES('E','A',?,'ACCEPTED',0,?)", batch, accepted);
            when(kitchen.withoutMakeTicket("E", List.of("B1", "B2"))).thenReturn(List.of("B1", "B2"));
            when(kitchen.accepted("E", "A", "B1", "RECOVER:B1")).thenThrow(new IllegalStateException("bad routes"));
            s.service.recoverDue(1);
            verify(kitchen).accepted("E", "A", "B2", "RECOVER:B2");
            verify(exceptions).recordOverdue(50);
        });
    }

    @Test
    void orderRetailNeverHadIsFinishedNotRetried() {
        run(s -> {
            order(s, "GONE");
            when(s.orders.recoverOriginal("E", "A", "GONE")).thenThrow(BizException.of(ErrorCode.NOT_FOUND));
            assertThat(s.service.recoverDue(1).failed()).as("还不能确定时照旧重试").isOne();
            s.f.sql().update("UPDATE fnb_order_batch SET next_recovery_at=NULL");
            when(s.orders.settleRejected("E", "A", "GONE")).thenReturn(true);
            assertThat(s.service.recoverDue(1).complete()).isOne();
            assertThat(s.service.recoverDue(1).claimed()).isZero();
        });
    }

    @Test
    void platformRetriesStuckOrdersButNeverEndsUndecidedMoney() {
        run(s -> {
            var exceptions = mock(OrderExceptionService.class);
            when(exceptions.list(anyString(), anyString(), any())).thenReturn(PageData.empty(1, 100));
            var support = new FoodStuckOrderServiceImpl(s.sql.getMapper(OrderBatchMapper.class),
                    s.sql.getMapper(SettlementMapper.class), s.sql.getMapper(ReturnMapper.class), s.orders,
                    s.checkout, s.returns, exceptions, CLOCK);
            order(s, "OLD");
            order(s, "NEW");
            s.f.sql().update("UPDATE fnb_order_batch SET created_at='2026-10-23 11:55:00' WHERE batch_no='NEW'");
            s.f.sql().update("INSERT INTO fnb_return(entity_no,store_no,return_no,status,request_snapshot,created_at)"
                    + " VALUES('E','A','R1','UNKNOWN','original','2026-10-23 10:00:00')");
            assertThat(support.pending("E", "A")).extracting(StuckVO::sourceNo).containsExactly("OLD", "R1");
            assertThat(support.pending("E", "OTHER")).isEmpty();
            when(exceptions.undecidedRefunds("E", "A")).thenReturn(List.of(
                    new OrderExceptionService.CheckingRefund("X1", "SO1", 1200, "CNY", CLOCK.instant())));
            assertThat(support.pending("E", "A").getLast()).isEqualTo(new StuckVO("ORDER_EXCEPTION", "X1", "CHECKING",
                    CLOCK.instant(), List.of(), "SO1", 1200L, "CNY"));

            when(s.orders.recoverOriginal("E", "A", "OLD")).thenReturn(bound("OLD"));
            assertThat(support.retry("E", "A", "OP", "ORDER_BATCH", "OLD").status()).isEqualTo("BOUND");
            for (var row : List.of(List.of("ORDER_BATCH", "OLD"), List.of("CHECKOUT", "S1"), List.of("RETURN", "R1")))
                assertThatThrownBy(() -> support.close("E", "A", "OP", row.get(0), row.get(1), "查过了"))
                        .isInstanceOfSatisfying(BizException.class,
                                refused -> assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            when(s.orders.settleRejected("E", "A", "OLD")).thenReturn(true);
            assertThat(support.close("E", "A", "OP", "ORDER_BATCH", "OLD", "零售没有").status()).isEqualTo("FAILED");
        });
    }

    @Test
    void boundsAndCallerTransactionRejectBeforeOwnerAccess() {
        run(
                s -> {
                    assertThatThrownBy(() -> s.service.recoverDue(201))
                            .isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> s.f.tx().execute(tx -> s.service.recoverDue(1)))
                            .isInstanceOf(IllegalStateException.class);
                    verifyNoInteractions(s.orders, s.checkout, s.returns);
                });
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FOOD_TEST_DISPOSABLE", matches = "true")
    void concurrentScannerCannotReclaimAnOwnerQueryInFlight() {
        run(
                s -> {
                    order(s, "B");
                    var entered = new CountDownLatch(1);
                    var release = new CountDownLatch(1);
                    when(s.orders.recoverOriginal(anyString(), anyString(), anyString()))
                            .thenAnswer(
                                    call -> {
                                        outside();
                                        entered.countDown();
                                        assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                                        return bound("B");
                                    });
                    try (var pool = Executors.newFixedThreadPool(2)) {
                        var first = pool.submit(() -> s.service.recoverDue(1));
                        assertThat(entered.await(15, TimeUnit.SECONDS)).isTrue();
                        try {
                            assertThat(
                                            pool.submit(() -> s.service.recoverDue(1))
                                                    .get(10, TimeUnit.SECONDS)
                                                    .claimed())
                                    .isZero();
                        } finally {
                            release.countDown();
                        }
                        assertThat(first.get(15, TimeUnit.SECONDS).complete()).isEqualTo(1);
                    } catch (Exception failure) {
                        throw new IllegalStateException(failure);
                    }
                    verify(s.orders).recoverOriginal("E", "A", "B");
                    verifyNoMoreInteractions(s.orders);
                    verifyNoInteractions(s.checkout, s.returns);
                });
    }

    private static DiningSettlementVO accepted(String number) {
        return new DiningSettlementVO(number, "A", "B", null, "O", "SUB", "SETTLED", "CNY", 100,
                "scope", "digest", 2, "ACCEPTED", "PAID", null, false);
    }

    /** R1：已付事件按门店订单号找到结账单，立刻走与轮询同一条受理（同一租约，不会重复出菜）。 */
    @Test
    void paidEventAcceptsTheSettlementForThatStoreOrderRightAway() {
        run(
                s -> {
                    s.f.sql().update("INSERT INTO fnb_settlement(entity_no,store_no,settlement_no,status,"
                            + "request_snapshot,created_at) VALUES('E','A','PAY','COLLECTING','original',"
                            + "'2026-10-23 10:00:00')");
                    s.f.sql().update("INSERT INTO fnb_settlement_item(entity_no,settlement_no,"
                            + "payment_root_no,store_order_no) VALUES('E','PAY','O','SUB')");
                    when(s.checkout.recoverOriginal("E", "A", "PAY")).thenAnswer(call -> {
                        outside();
                        return accepted("PAY");
                    });
                    assertThat(s.service.recoverPaid("E", "OTHER")).isZero();
                    assertThat(s.service.recoverPaid("E", "SUB")).isOne();
                    verify(s.checkout).recoverOriginal("E", "A", "PAY");
                    assertThat(s.f.sql().queryForObject("SELECT next_recovery_at FROM fnb_settlement",
                            LocalDateTime.class)).isEqualTo(LocalDateTime.of(9999, 12, 31, 23, 59, 59));
                    // 已收尾：重复投递的事件、之后的轮询都不再处理。
                    assertThat(s.service.recoverPaid("E", "SUB")).isZero();
                    assertThat(s.service.recoverDue(5).claimed()).isZero();
                    verifyNoMoreInteractions(s.checkout);
                    verifyNoInteractions(s.orders, s.returns);
                });
    }

    @Test
    void paidEventLeavesASettlementLeasedByTheRecoveryJobAlone() {
        run(
                s -> {
                    s.f.sql().update("INSERT INTO fnb_settlement(entity_no,store_no,settlement_no,status,"
                            + "request_snapshot,next_recovery_at,created_at) VALUES('E','A','PAY','COLLECTING',"
                            + "'original','2026-10-23 12:01:00','2026-10-23 10:00:00')");
                    s.f.sql().update("INSERT INTO fnb_settlement_item(entity_no,settlement_no,"
                            + "payment_root_no,store_order_no) VALUES('E','PAY','O','SUB')");
                    assertThat(s.service.recoverPaid("E", "SUB")).isZero();
                    verifyNoInteractions(s.orders, s.checkout, s.returns);
                });
    }

    private static void prepaid(State s, String number, String check, String updatedAt) {
        s.f.sql().update("INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,check_no,status,pay_mode,fulfillment,"
                + "frozen_request,created_at,updated_at) VALUES('E','A',?,?,'BOUND','PREPAY','DINE_IN','original',"
                + "'2026-10-23 09:00:00',?)", number, check,
                // 绑定零售订单走 updateById，改动时间由公共填充按本机时区写
                RowTimes.local(LocalDateTime.parse(updatedAt.replace(' ', 'T')).toInstant(ZoneOffset.UTC)));
    }

    private static UnpaidPrepay retail(String status) {
        return new UnpaidPrepay(status, "ROOT", "SO1");
    }

    @Test
    void unpaidPrepaidDineInPastGraceIsExpiredOnlyAfterRetailClosedAndSettlementsCancelFirst() {
        run(s -> {
            prepaid(s, "STALE", null, "2026-10-23 11:50:00");
            prepaid(s, "OPEN_RETAIL", null, "2026-10-23 11:40:00");
            prepaid(s, "FRESH", null, "2026-10-23 11:58:00");
            prepaid(s, "ON_CHECK", "CHECK1", "2026-10-23 11:00:00");
            prepaid(s, "PICKUP", null, "2026-10-23 11:45:00");
            s.f.sql().update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no='PICKUP'");
            when(s.orders.unpaidPrepay("E", "A", "STALE")).thenAnswer(call -> {
                outside();
                return retail("CANCELLED");
            });
            when(s.orders.unpaidPrepay("E", "A", "OPEN_RETAIL")).thenReturn(retail("WAIT_PAY"));
            when(s.orders.expirePrepaid("E", "A", "STALE", "EXPIRED")).thenReturn(true);

            s.service.recoverDue(10);

            var order = inOrder(s.orders, s.checkout);
            order.verify(s.orders).unpaidPrepay("E", "A", "STALE");
            order.verify(s.checkout).cancelClosedUnpaid("E", "A", "ROOT");
            order.verify(s.orders).expirePrepaid("E", "A", "STALE", "EXPIRED");
            verify(s.orders).unpaidPrepay("E", "A", "PICKUP");
            // 零售还没关的只问不动；没过宽限期、挂在预点单上的不问
            verify(s.orders).unpaidPrepay("E", "A", "OPEN_RETAIL");
            verify(s.orders, never()).expirePrepaid(eq("E"), eq("A"), eq("OPEN_RETAIL"), anyString());
            verify(s.checkout, never()).acceptPaidPrepay(anyString(), anyString(), anyString(), anyString(), anyString());
            verify(s.orders, never()).unpaidPrepay(anyString(), anyString(), eq("FRESH"));
            verify(s.orders, never()).unpaidPrepay(anyString(), anyString(), eq("ON_CHECK"));
        });
    }

    @Test
    void retailPaidWithoutASettlementIsAcceptedByCheckoutNotExpired() {
        run(s -> {
            // 第 5 步：店员当面收（或顾客扫店员的码）付清，没有结帐单走受理，由轮询或已付事件交给结帐模块受理
            prepaid(s, "COUNTER", null, "2026-10-23 11:00:00");
            when(s.orders.unpaidPrepay("E", "A", "COUNTER")).thenReturn(retail("PAID"));

            s.service.recoverDue(10);

            verify(s.checkout).acceptPaidPrepay("E", "A", "COUNTER", "ROOT", "SO1");
            verify(s.checkout, never()).cancelClosedUnpaid(anyString(), anyString(), anyString());
            verify(s.orders, never()).expirePrepaid(anyString(), anyString(), anyString(), anyString());
        });
    }

    @Test
    void settlementCancelFailureLeavesTheBatchForTheNextRoundAndDoesNotBlockOthers() {
        run(s -> {
            prepaid(s, "FIRST", null, "2026-10-23 11:00:00");
            prepaid(s, "SECOND", null, "2026-10-23 11:10:00");
            when(s.orders.unpaidPrepay(eq("E"), eq("A"), anyString())).thenReturn(retail("CLOSED"));
            when(s.checkout.cancelClosedUnpaid("E", "A", "ROOT"))
                    .thenThrow(new IllegalStateException("down")).thenReturn(1);

            s.service.recoverDue(10);

            verify(s.orders, never()).expirePrepaid(eq("E"), eq("A"), eq("FIRST"), anyString());
            verify(s.orders).expirePrepaid("E", "A", "SECOND", "EXPIRED");
        });
    }

    @Test
    void retailStoreOrderEventsReconcileTheBoundPrepaidBatchImmediately() {
        run(s -> {
            prepaid(s, "B1", null, "2026-10-23 11:59:00");
            s.f.sql().update("INSERT INTO fnb_core_order_binding(entity_no,binding_no,batch_no,payment_root_no,"
                    + "store_order_no,status) VALUES('E','BIND1','B1','ROOT','SO1','BOUND')");
            when(s.orders.unpaidPrepay("E", "A", "B1")).thenReturn(retail("CANCELLED"));
            when(s.orders.expirePrepaid(eq("E"), eq("A"), eq("B1"), anyString())).thenReturn(true);

            // 餐饮撤单给零售的原因带回来：批次事件记撤单；别的原因（到期关单）记超时
            assertThat(s.service.reconcileStoreOrder("E", "SO1", "FOOD_CUSTOMER_CANCEL")).isEqualTo(1);
            verify(s.orders).expirePrepaid("E", "A", "B1", "CANCELLED");
            assertThat(s.service.reconcileStoreOrder("E", "SO1", "PAY_TIMEOUT")).isEqualTo(1);
            verify(s.orders).expirePrepaid("E", "A", "B1", "EXPIRED");
            assertThat(s.service.reconcileStoreOrder("E", "OTHER", null)).isZero();
            verify(s.checkout, times(2)).cancelClosedUnpaid("E", "A", "ROOT");
        });
    }
}

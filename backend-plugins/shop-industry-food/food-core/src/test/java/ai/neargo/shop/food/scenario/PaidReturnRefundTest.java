package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.entity.FnbOrderLinePortion;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApprovalVO;
import ai.neargo.shop.food.dto.BusinessReturnApprovalContracts.ApproveReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CancelReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CreateReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerApplyReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.CustomerLine;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Line;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ListReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.PortionReturn;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RejectReq;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ReturnVO;
import ai.neargo.shop.food.dto.BusinessReturnContracts.ShortageFact;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.DiningPriceFacts.Unit;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoute;
import ai.neargo.shop.food.dto.KitchenContracts.FrozenRoutes;
import ai.neargo.shop.food.dto.KitchenContracts.TaskActionReq;
import ai.neargo.shop.food.dto.OrderExceptionContracts;
import ai.neargo.shop.food.dto.OrderExceptionContracts.ExceptionVO;
import ai.neargo.shop.food.dto.OrderExceptionContracts.HandleReq;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.service.impl.OrderExceptionServiceImpl;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.spi.FoodOrderExceptionChanged;
import ai.neargo.shop.food.entity.FnbReturnAction;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.food.entity.FnbCoreLineAllocation;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbCourse;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAmendment;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnActionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckCartMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ConfigRevisionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreLineAllocationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CourseMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.impl.BusinessReturnApprovalServiceImpl;
import ai.neargo.shop.food.service.impl.BusinessReturnServiceImpl;
import ai.neargo.shop.food.service.impl.KitchenTaskServiceImpl;
import ai.neargo.shop.food.service.support.BatchStock;
import ai.neargo.shop.food.service.support.PaidBatchRefunds;
import ai.neargo.shop.food.service.support.PaidReturnApproval;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.PickupReceipts;
import ai.neargo.shop.food.service.support.UndeliveredReturns;
import ai.neargo.shop.food.service.support.WrittenOffKitchenStop;
import ai.neargo.shop.food.service.impl.UnpaidPickupServiceImpl;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.service.support.ReturnKitchenSettlement;
import ai.neargo.shop.food.service.support.ReturnRefundRecords;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.trade.IndustryAmendmentSourcePort;
import ai.neargo.shop.spi.trade.IndustryOrderAmendmentPort;
import ai.neargo.shop.spi.trade.IndustryOrderPort;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 付款后退菜退款（TDD-餐饮付款后退菜退款 §5）：真实的批次、退菜、审批意图、厨房任务表，
 * 交易那边的退款是一份内存账（同键回同一笔、额度会用完、可以让它失败或断线）。
 */
class PaidReturnRefundTest extends FoodWriteGuardFixture {
    private static final String MAIN = "a".repeat(64);
    private static final String ADDON = "c".repeat(64);
    private static final CartAccess TABLE = new CartAccess("SES1", "TOKEN", null);
    private static final List<Class<?>> TABLES = List.of(FnbCheck.class, FnbOrderBatch.class, FnbOrderLine.class,
            FnbOrderComponent.class, FnbKitchenTicket.class, FnbKitchenTask.class, FnbKitchenEvent.class,
            FnbCourse.class, FnbCoreOrderBinding.class, FnbCoreLineAllocation.class, FnbReturn.class,
            FnbReturnItem.class, FnbReturnAmendment.class, FnbSettlement.class, FnbSettlementItem.class,
            FnbReturnAction.class, FnbOrderLinePortion.class, FnbLineGift.class,
            FnbOperationReceipt.class);
    private static final List<Class<?>> MAPPERS = List.of(CheckMapper.class, OrderBatchMapper.class,
            OrderLineMapper.class, OrderComponentMapper.class, KitchenTicketMapper.class, KitchenTaskMapper.class,
            KitchenEventMapper.class, CourseMapper.class, CoreOrderBindingMapper.class,
            CoreLineAllocationMapper.class, ReturnMapper.class, ReturnItemMapper.class,
            FoodReturnAmendmentMapper.class, SettlementMapper.class, SettlementItemMapper.class,
            ReturnActionMapper.class, OrderExceptionMapper.class, OrderLinePortionMapper.class, LineGiftMapper.class,
            OperationReceiptMapper.class);

    /** 交易那边：每行的单价与件数，退过的记账 */
    private static final class Ledger implements IndustryOrderRefundPort {
        final Map<Long, Item> items = new LinkedHashMap<>();
        final Map<Long, Long> amounts = new HashMap<>();
        final Map<Long, Integer> refunded = new HashMap<>();
        final Map<String, View> byKey = new LinkedHashMap<>();
        final List<Command> executed = new ArrayList<>();
        final List<List<Release>> releases = new ArrayList<>();
        final List<List<Release>> waived = new ArrayList<>();
        boolean handingOver;
        String outcome = SUCCEEDED;
        boolean lostReply;
        boolean refuse;
        boolean stockDown;
        boolean down;
        boolean eventsDown;
        int asked;
        /** 门店订单现在的状态 */
        final Map<String, String> orders = new HashMap<>();

        IndustryStoreOrderPort storeOrders() {
            var port = mock(IndustryStoreOrderPort.class);
            when(port.list(any())).thenAnswer(call -> {
                outsideTransaction();
                if (down) throw new IllegalStateException("retail down");
                return call.<Collection<IndustryStoreOrderPort.Ref>>getArgument(0).stream()
                        .map(ref -> new IndustryStoreOrderPort.View(ref.storeOrderNo(), null,
                                orders.getOrDefault(ref.storeOrderNo(), "PAID"), "CNY", 3600, 3600)).toList();
            });
            return port;
        }

        @Override public List<Item> items(String entity, String store, String order) {
            outsideTransaction();
            return List.copyOf(items.values());
        }

        @Override public synchronized View preview(Command c) {
            outsideTransaction();
            return refuse ? refused(c) : view(null, c, PROCESSING, amount(c), 0);
        }

        @Override public synchronized View refund(Command c) {
            outsideTransaction();
            if (byKey.containsKey(c.requestKey())) return byKey.get(c.requestKey());
            if (refuse) return refused(c);
            executed.add(c);
            long amount = c.amountMinor() != null ? c.amountMinor() : amount(c);
            if (c.lines() != null) c.lines().forEach(l -> refunded.merge(l.orderItemId(), l.quantity(), Integer::sum));
            var result = view("SRX" + executed.size(), c, outcome, amount, FAILED.equals(outcome) ? amount : 0);
            byKey.put(c.requestKey(), result);
            if (lostReply) {
                lostReply = false;
                throw new IllegalStateException("reply lost");
            }
            return result;
        }

        @Override public synchronized View get(String entity, String store, String order, String refundNo) {
            outsideTransaction();
            asked++;
            if (down) throw new IllegalStateException("retail down");
            return byKey.values().stream().filter(v -> refundNo.equals(v.refundNo())).findFirst().orElseThrow();
        }

        /** 混合付款：退成 {@code done}，其余失败 */
        void halfFailed(long done) {
            byKey.replaceAll((k, v) -> new View(v.refundNo(), v.storeOrderNo(), FAILED, v.amountMinor(),
                    v.amountMinor() - done, v.currency(), List.of(
                            new Leg("CASH", "CASH", null, done, "CASH_TO_RETURN", null),
                            new Leg("COLLECT", null, "P", v.amountMinor() - done, FAILED, "X")), null, null));
        }

        void legs(String outcome) {
            byKey.replaceAll((k, v) -> new View(v.refundNo(), v.storeOrderNo(), v.status(), v.amountMinor(), 0,
                    v.currency(), List.of(new Leg("CARD", "CARD", "P", v.amountMinor(), outcome, null)), null, null));
        }

        /** 通道后来有了结果 */
        void settle(String status) {
            byKey.replaceAll((k, v) -> new View(v.refundNo(), v.storeOrderNo(), status, v.amountMinor(),
                    FAILED.equals(status) ? v.amountMinor() : 0, v.currency(), v.legs().stream().map(l ->
                            new Leg(l.kind(), l.paymentMethod(), l.payOrderNo(), l.amountMinor(), status, null)).toList(),
                    null, null));
        }

        @Override public void releaseStock(String entity, String store, String order, String operation,
                List<Release> cumulative) {
            outsideTransaction();
            if (stockDown) throw new IllegalStateException("inventory down");
            releases.add(cumulative);
        }

        @Override public void waive(String entity, String store, String order, String operator,
                List<Release> cumulative) {
            outsideTransaction();
            if (handingOver) throw BizException.of(ErrorCode.CONFLICT);
            waived.add(cumulative);
        }

        /** 最后一次报的累计数 */
        Map<String, String> lastWaived() {
            return waived.getLast().stream().collect(Collectors.toMap(Release::sourceComponentRef,
                    r -> r.cancelled().toPlainString()));
        }

        private long amount(Command c) {
            return c.lines().stream().mapToLong(l -> amounts.get(l.orderItemId()) * l.quantity()
                    / items.get(l.orderItemId()).quantity()).sum();
        }

        private static View view(String no, Command c, String status, long amount, long failed) {
            return new View(no, c.storeOrderNo(), status, amount, failed, "CNY",
                    no == null ? List.of() : List.of(new Leg("CASH", "CASH", null, amount, status, null)), null, null);
        }

        private static View refused(Command c) {
            return new View(null, c.storeOrderNo(), REFUSED, 0, 0, null, List.of(), "PAY_REFUND_EXCEEDS", 0L);
        }

        private static void outsideTransaction() {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        }
    }

    /** 退菜叫厨房停做时出的毛病：没停成；停成了但没收到回音；停成后连厨房的现状也问不到（进程断在定案前）。 */
    private static final class KitchenFault {
        boolean refused;
        /** 厨房说现在停不了（有人在改这道菜），不是连不上 */
        boolean busy;
        boolean replyLost;
        boolean cutOff;
        private boolean down;
        private boolean stopping;

        KitchenTaskService around(KitchenTaskService kitchen) {
            return (KitchenTaskService) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {KitchenTaskService.class}, (proxy, method, args) -> {
                        stopping = "returnAct".equals(method.getName());
                        if (down || stopping && refused) throw new IllegalStateException("kitchen down");
                        if (stopping && busy) throw BizException.of(ErrorCode.CONFLICT);
                        try {
                            return method.invoke(kitchen, args);
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }

        /** 停做与批次锁同一个事务，真正提交在放锁时；回音丢在提交之后。 */
        PlatformTransactionManager around(PlatformTransactionManager manager) {
            return new PlatformTransactionManager() {
                @Override public TransactionStatus getTransaction(TransactionDefinition definition) {
                    return manager.getTransaction(definition);
                }

                @Override public void commit(TransactionStatus status) {
                    boolean outer = status.isNewTransaction();
                    manager.commit(status);
                    if (!outer || !stopping || !(replyLost || cutOff)) return;
                    stopping = false;
                    down = cutOff;
                    throw new IllegalStateException("kitchen reply lost");
                }

                @Override public void rollback(TransactionStatus status) {
                    manager.rollback(status);
                }
            };
        }

        void heal() {
            refused = busy = replyLost = cutOff = down = false;
        }
    }

    private record Context(JdbcTemplate db, Ledger ledger, KitchenFault fault, BusinessReturnServiceImpl returns,
            BusinessReturnApprovalServiceImpl approvals, KitchenTaskService kitchen, List<String> events,
            ObjectMapper json, OrderExceptionServiceImpl exceptions, BatchStock stock, PickupReceipts pickups,
            OrderBatchMapper batches) {
        List<ExceptionVO> open() {
            return exceptions.list("E", "S", new OrderExceptionContracts.ListReq(null, null, null, null)).records();
        }

        ExceptionVO handle(ExceptionVO row, String action, String reason) {
            return exceptions.handle("E", "S", "CLERK",
                    new HandleReq(row.exceptionNo(), row.version(), action, reason));
        }

        /** 退菜的 1200 在终端处理中，订单中心又直接退了 1200，已经过了三小时 */
        void stuckAtTheTerminal() {
            ledger.outcome = IndustryOrderRefundPort.PROCESSING;
            approve(request("k1", "1"), "a1");
            exceptions.recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
            assertThat(count("fnb_order_exception WHERE status='CHECKING'")).isEqualTo(1);
            assertThat(open()).isEmpty();
            wait3h();
        }

        ReturnVO cancel(ReturnVO row, String key) {
            return returns.cancel("E", "S", "WAITER", row.returnNo(), new CancelReq(row.version(), "点错了"), key);
        }

        ReturnVO reject(ReturnVO row, String key) {
            return returns.reject("E", "S", "BOSS", new RejectReq(row.returnNo(), row.version(), "不退"), key);
        }

        /** 跑一轮核对，看有没有问零售 */
        boolean asksRetail() {
            int before = ledger.asked;
            exceptions.recheckRefunds(10);
            return ledger.asked > before;
        }

        /** 订单页把整单退完：事件带着零售的退款单号 */
        void refundedWhole(String refundNo, long amount) {
            ledger.orders.put("SO1", "REFUNDED");
            exceptions.recordRefund("E", "S", "SO1", refundNo, amount, 3600, "CNY", "SRF-" + refundNo);
        }

        List<ExceptionVO> handled() {
            return exceptions.list("E", "S", new OrderExceptionContracts.ListReq("HANDLED", null, null, null)).records();
        }

        void wait3h() {
            passed(180);
        }

        /** 时钟是固定的，把记录往前挪 */
        void passed(int minutes) {
            db.update("UPDATE fnb_order_exception SET created_at=TIMESTAMPADD(MINUTE,?,created_at),"
                    + "updated_at=TIMESTAMPADD(MINUTE,?,updated_at)", -minutes, -minutes);
        }

        int count(String table) {
            return db.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        }

        /** 厨房做一步，一份 */
        void act(String task, String action) {
            kitchen.act("E", "S", "COOK", task, new TaskActionReq(task(task, "version").longValue(), action,
                    BigDecimal.ONE, "厨房"), task + action);
        }

        ReturnVO request(String key, String qty) {
            return request(key, "L", qty, null);
        }

        ReturnVO request(String key, String line, String qty, String component) {
            return returns.create("E", "S", "CLERK", "B", new CreateReq(0L,
                    List.of(new Line(line, new BigDecimal(qty), component)), "太咸"), key);
        }

        ApprovalVO approve(ReturnVO row, String key) {
            return approvals.approve("E", "S", "BOSS", row.returnNo(), new ApproveReq(row.version(), "同意", null), key);
        }

        String text(String sql, Object... args) {
            return db.queryForObject(sql, String.class, args);
        }

        BigDecimal task(String task, String column) {
            return db.queryForObject("SELECT " + column + " FROM fnb_kitchen_task WHERE task_no=?", BigDecimal.class,
                    task).stripTrailingZeros();
        }

        String disposition(ReturnVO row) {
            return text("SELECT kitchen_disposition FROM fnb_return_item WHERE return_no=?", row.returnNo());
        }
    }

    /** 先付堂食单：一道菜 3 份，每份 1000，配一份加料 200；两行都在零售订单上 */
    private void prepaid(Consumer<Context> test) {
        run(c -> {
            batch(c, "PREPAY", null, List.of(unit("SRC", MAIN, "MAIN", "SKU", "3"),
                    unit("SRC", ADDON, "ADDON", "SKU_A", "3")));
            line(c, "L", "SRC", "SKU", "3");
            component(c, "CM", "L", unit("SRC", MAIN, "MAIN", "SKU", "3"));
            component(c, "CA", "L", unit("SRC", ADDON, "ADDON", "SKU_A", "3"));
            binding(c);
            c.db().update("INSERT INTO fnb_core_line_allocation(tenant_no,entity_no,allocation_no,food_line_no,"
                    + "source_component_ref,order_item_id,qty,version,deleted) VALUES('MAIN','E','AL1','L',?,11,3,0,0),"
                    + "('MAIN','E','AL2','L',?,12,3,0,0)", MAIN, ADDON);
            item(c, 11, null, MAIN, "SKU", 3, 3000);
            item(c, 12, null, ADDON, "SKU_A", 3, 600);
            task(c, "T1", "L", "CM", "3", "0", "0");
            test.accept(c);
        });
    }

    /** 已结帐的后付桌：两批共一张结帐单，本批一道菜 2 份共 2000，订单上只有一行，加料并在里面 */
    private void settled(boolean retailOrder, Consumer<Context> test) {
        run(c -> {
            batch(c, "POSTPAY", "C1", List.of(unit("SRC", MAIN, "MAIN", "SKU", "2"),
                    unit("SRC", ADDON, "ADDON", "SKU_A", "2")));
            line(c, "L", "SRC", "SKU", "2");
            component(c, "CM", "L", unit("SRC", MAIN, "MAIN", "SKU", "2"));
            component(c, "CA", "L", unit("SRC", ADDON, "ADDON", "SKU_A", "2"));
            if (retailOrder) binding(c);
            c.db().update("INSERT INTO fnb_check(tenant_no,entity_no,store_no,check_no,status,version,deleted) "
                    + "VALUES('MAIN','E','S','C1','CLOSED',0,0)");
            c.db().update("INSERT INTO fnb_settlement(tenant_no,entity_no,store_no,settlement_no,status,"
                    + "core_cashier_ref,request_snapshot,version,deleted) "
                    + "VALUES('MAIN','E','S','SET1','SETTLED','SO1',?,0,0)", c.json().writeValueAsString(Map.of(
                    "lines", List.of(snapshotLine("B0", "SKU"), snapshotLine("B", "SKU"), snapshotLine("B", null)),
                    "foodLineNos", List.of("L0", "L", ""))));
            c.db().update("INSERT INTO fnb_settlement_item(tenant_no,entity_no,scope_no,settlement_no,check_no,"
                    + "scope_key,version,deleted) VALUES('MAIN','E','SC1','SET1','C1','CHECK:C1:B',0,0)");
            item(c, 20, "B0", null, "SKU", 1, 900);
            item(c, 21, "B", null, "SKU", 2, 2000);
            item(c, 22, "B", null, "OTHER", 1, 100);
            task(c, "T1", "L", "CM", "2", "0", "0");
            test.accept(c);
        });
    }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var db = prepare(context).sql();
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : MAPPERS) {
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            }
            for (var type : TABLES) create(db, type);
            IndustrySchema.create(db.getDataSource(), "fnb_order_exception");
            for (var owner : List.of("fnb_check_line_membership(active_line_no VARCHAR(64)",
                    "fnb_check_batch_membership(detached_at DATETIME(3)")) {
                db.execute("CREATE TABLE " + owner + ",tenant_no VARCHAR(32),entity_no VARCHAR(32),batch_no VARCHAR(32),"
                        + "check_no VARCHAR(32),version BIGINT,deleted INT)");
            }
            var manager = context.getBean(PlatformTransactionManager.class);
            var json = new ObjectMapper();
            var ledger = new Ledger();
            var fault = new KitchenFault();
            var events = new ArrayList<String>();
            var batches = sql.getMapper(OrderBatchMapper.class);
            var lines = sql.getMapper(OrderLineMapper.class);
            var components = sql.getMapper(OrderComponentMapper.class);
            var bindings = sql.getMapper(CoreOrderBindingMapper.class);
            var allocations = sql.getMapper(CoreLineAllocationMapper.class);
            var returns = sql.getMapper(ReturnMapper.class);
            var items = sql.getMapper(ReturnItemMapper.class);
            var actions = sql.getMapper(ReturnActionMapper.class);
            var intents = sql.getMapper(FoodReturnAmendmentMapper.class);
            var kitchen = new KitchenTaskServiceImpl(batches, lines, components, stations(),
                    sql.getMapper(KitchenTicketMapper.class), sql.getMapper(KitchenTaskMapper.class),
                    sql.getMapper(KitchenEventMapper.class), sql.getMapper(CourseMapper.class),
                    sql.getMapper(CheckMapper.class), items, new Receipts(), json, manager, (event, options) -> null);
            var paid = new PaidBatchRefunds(lines, bindings, allocations, sql.getMapper(SettlementMapper.class),
                    sql.getMapper(SettlementItemMapper.class), returns, () -> ledger, json)
                    .withPortions(new LinePortions(sql.getMapper(OrderLinePortionMapper.class),
                            sql.getMapper(LineGiftMapper.class), returns, json));
            var service = new BusinessReturnServiceImpl(batches, bindings, lines, allocations, components, returns,
                    items, actions, () -> mock(IndustryOrderPort.class), json, Clock.systemUTC(), manager);
            service.paidRefunds(paid, new ReturnRefundRecords(intents, json));
            service.kitchenTasks(provider(KitchenTaskService.class, kitchen));
            service.orderChangePublisher((event, options) -> null);
            var carts = mock(CheckCartService.class);
            when(carts.customerGetCart(anyString(), any())).thenAnswer(call -> {
                if (!TABLE.equals(call.getArgument(1)) || !"CART".equals(call.getArgument(0))) {
                    throw BizException.of(ErrorCode.FORBIDDEN);
                }
                return null;
            });
            service.customerAccess(provider(CheckCartService.class, carts));
            var stock = mock(BatchStock.class);
            when(stock.sync(any())).thenReturn(true);
            var approvals = new BusinessReturnApprovalServiceImpl(intents, returns, batches, bindings,
                    mock(CheckCartMapper.class), mock(IndustryAmendmentSourcePort.class),
                    provider(IndustryOrderAmendmentPort.class, null), json, manager);
            approvals.paidReturns(new PaidReturnApproval(intents, returns, items, batches,
                    new ReturnKitchenSettlement(returns, items, batches, actions, fault.around(kitchen), manager,
                            fault.around(manager)), paid,
                    () -> ledger, json, manager).withEvents((event, options) -> {
                        events.add(event.eventType());
                        return null;
                    }).withStock(stock).withUndelivered(new UndeliveredReturns(returns, items,
                            sql.getMapper(KitchenTaskMapper.class), sql.getMapper(KitchenEventMapper.class), json)));
            var rows = sql.getMapper(OrderExceptionMapper.class);
            // 批次 12:00 受理，这里是两小时后
            var later = Clock.fixed(Instant.parse("2026-12-22T14:00:00Z"), ZoneOffset.UTC);
            var records = new OrderExceptionRecords(rows, batches, (event, options) -> {
                if (ledger.eventsDown) throw new IllegalStateException("outbox down");
                events.add(((FoodOrderExceptionChanged) event).action());
                return null;
            }, json, later, manager);
            kitchen.orderExceptions(records);
            service.orderExceptions(records);
            var exceptions = new OrderExceptionServiceImpl(rows, batches, lines, bindings,
                    sql.getMapper(SettlementMapper.class), sql.getMapper(SettlementItemMapper.class), records,
                    () -> kitchen, () -> service, later)
                    .withRefundedStops(() -> approvals, ledger::storeOrders);
            test.accept(new Context(db, ledger, fault, service, approvals, kitchen, events, json, exceptions,
                    stock, new PickupReceipts(batches, sql.getMapper(OperationReceiptMapper.class), json,
                            Clock.systemUTC(), manager), batches));
        });
    }

    @Test
    void prepaidDishIsStoppedRestockedAndRefundedForWhatWasPaid() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            assertThat(asked.refundRequested()).isTrue();
            assertThat(asked.refund().status()).isEqualTo("WAIT_APPROVAL");
            assertThat(asked.refund().amountMinor()).isEqualTo(1200);
            assertThat(c.ledger().executed).isEmpty();

            var done = c.approve(asked, "a1");
            assertThat(done.status()).isEqualTo("CONFIRMED");
            assertThat(done.pending()).isFalse();
            assertThat(done.originalPayableChanged()).isFalse();
            assertThat(done.refund().status()).isEqualTo("SUCCEEDED");
            assertThat(done.refund().amountMinor()).isEqualTo(1200);
            // 一道菜连加料各退一份，请求键就是审批号
            assertThat(c.ledger().executed).singleElement().satisfies(command -> {
                assertThat(command.requestKey()).isEqualTo(done.approvalNo());
                assertThat(command.lines()).containsExactlyInAnyOrder(new IndustryOrderRefundPort.Line(11, 1),
                        new IndustryOrderRefundPort.Line(12, 1));
            });
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
            assertThat(c.disposition(asked)).isEqualTo("CANCEL");
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
            assertThat(c.text("SELECT status FROM fnb_return WHERE return_no=?", asked.returnNo()))
                    .isEqualTo("APPROVED");
            assertThat(c.events()).containsExactly("DINING_ORDER_CHANGED");
        });
    }

    @Test
    void madePortionsAreLossesOnlyTheUntouchedOnesGoBackToStock() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=2,ready_qty=1,served_qty=1,status='MAKING'");
            var asked = c.request("k1", "3");
            assertThat(c.approve(asked, "a1").refund().amountMinor()).isEqualTo(3600);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
            assertThat(c.db().queryForObject("SELECT SUM(qty) FROM fnb_kitchen_event WHERE event_type IN "
                    + "('LOSS','RETURN_LOSS')", BigDecimal.class)).isEqualByComparingTo("2");
            assertThat(c.disposition(asked)).isEqualTo("LOSS");
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
        });
    }

    @Test
    void secondReturnReleasesTheRunningTotalAndTheLastOneTakesWhatIsLeft() {
        prepaid(c -> {
            c.approve(c.request("k1", "1"), "a1");
            c.approve(c.request("k2", "2"), "a2");
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "3"), Map.entry(ADDON, "3"));
            assertThat(c.ledger().refunded).containsOnly(Map.entry(11L, 3), Map.entry(12L, 3));
            assertThat(code(() -> c.request("k3", "1"))).isEqualTo(ErrorCode.CONFLICT);
        });
    }

    @Test
    void replayAndConcurrentApprovalRefundOnce() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            assertThat(c.request("k1", "1").returnNo()).isEqualTo(asked.returnNo());
            var barrier = new CyclicBarrier(2);
            try (var pool = Executors.newFixedThreadPool(2)) {
                var racing = List.of("a1", "a2").stream().map(key -> pool.submit((Callable<String>) () -> {
                    barrier.await();
                    try {
                        return c.approve(asked, key).refund().status();
                    } catch (BizException refused) {
                        return refused.errorCode().name();
                    }
                })).toList();
                var results = new ArrayList<String>();
                for (var one : racing) results.add(one.get());
                assertThat(results).containsExactlyInAnyOrder("SUCCEEDED", "CONFLICT");
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            assertThat(c.ledger().executed).hasSize(1);
            String key = c.text("SELECT status FROM fnb_return_amendment");
            assertThat(key).isEqualTo("CONFIRMED");
        });
    }

    /** 没有零售单的批次：停做的由餐饮自己放回；没放成不挡退款，恢复时接着放，钱不再退一次 */
    @Test
    void unbilledBatchPutsItsOwnStockBackWithoutHoldingUpTheRefund() {
        settled(false, c -> {
            var asked = c.request("k1", "1");
            when(c.stock().sync(any())).thenReturn(false);
            assertThat(c.approve(asked, "a1").refund().status()).isEqualTo("SUCCEEDED");
            assertThat(c.text("SELECT status FROM fnb_return_amendment")).isEqualTo("PREPARED");
            when(c.stock().sync(any())).thenReturn(true);
            c.approvals().recover(10);
            assertThat(c.text("SELECT status FROM fnb_return_amendment")).isEqualTo("CONFIRMED");
            assertThat(c.ledger().executed).hasSize(1);
            assertThat(c.ledger().releases).as("零售没有占过这批的库存").isEmpty();
            var order = org.mockito.Mockito.inOrder(c.stock());
            order.verify(c.stock()).changed(any());
            order.verify(c.stock()).sync(any());
        });
    }

    @Test
    void lostReplyIsFinishedByRecoveryWithoutASecondRefund() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.ledger().lostReply = true;
            assertThatThrownBy(() -> c.approve(asked, "a1"))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(c.text("SELECT status FROM fnb_return_amendment")).isEqualTo("UNKNOWN");
            assertThat(c.approvals().recover(10).processed()).isEqualTo(1);
            assertThat(c.approvals().get("E", "S", "BOSS", asked.returnNo()).refund().status()).isEqualTo("SUCCEEDED");
            assertThat(c.ledger().executed).hasSize(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
        });
    }

    @Test
    void kitchenThatCouldNotStopTheDishKeepsMoneyAndStockUntouched() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.fault().refused = true;
            assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
            untouchedMoneyAndStock(c);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");

            c.fault().heal();
            c.approvals().recover(10);
            refundedOnce(c, asked);
        });
    }

    /** 厨房没做成、停在批准中的单：换个人、换个键再同意一次就接着做；页面版本旧了不行 */
    @Test
    void approvalStuckAtTheKitchenContinuesWhenApprovedAgain() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.fault().refused = true;
            assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
            c.fault().heal();

            assertThat(code(() -> c.approve(asked, "a2"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.approve(c.returns().get("E", "S", asked.returnNo()), "a2").refund().status())
                    .isEqualTo("SUCCEEDED");
            refundedOnce(c, asked);
        });
    }

    /** 停住的单打得开，只看不做：厨房好了再打开也不停菜、不退钱，仍可撤回；由恢复作业接着做 */
    @Test
    void approvalStuckAtTheKitchenCanStillBeOpened() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.fault().busy = true;
            assertThat(code(() -> c.approve(asked, "a1"))).isEqualTo(ErrorCode.CONFLICT);

            var seen = c.approvals().get("E", "S", "BOSS", asked.returnNo());
            assertThat(seen.pending()).isTrue();
            assertThat(seen.returnNo()).isEqualTo(asked.returnNo());
            untouchedMoneyAndStock(c);

            c.fault().heal();
            assertThat(c.approvals().get("E", "S", "BOSS", asked.returnNo()).pending()).isTrue();
            untouchedMoneyAndStock(c);
            assertThat(c.task("T1", "void_qty")).as("打开不会停菜").isEqualByComparingTo("0");

            c.approvals().recover(10);
            refundedOnce(c, asked);
        });
    }

    /** 同样停住的单也能撤回：菜照做、钱不退，恢复作业不会再把它做掉，之后能重新申请 */
    @Test
    void approvalStuckAtTheKitchenCanBeWithdrawn() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.fault().refused = true;
            assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
            c.fault().heal();

            assertThat(c.cancel(c.returns().get("E", "S", asked.returnNo()), "c1").status()).isEqualTo("CANCELLED");
            c.approvals().recover(10);
            untouchedMoneyAndStock(c);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");

            var again = c.request("k2", "1");
            assertThat(c.approve(again, "a3").refund().status()).isEqualTo("SUCCEEDED");
            assertThat(code(() -> c.cancel(c.returns().get("E", "S", again.returnNo()), "c2")))
                    .as("退过钱的不能撤").isEqualTo(ErrorCode.CONFLICT);
        });
    }

    @Test
    void lostKitchenReplyIsCheckedAgainstTheKitchenBeforeRefunding() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.fault().replyLost = true;
            assertThat(c.approve(asked, "a1").refund().status()).isEqualTo("SUCCEEDED");
            refundedOnce(c, asked);
        });
    }

    @Test
    void crashBetweenKitchenAndReturnIsFinishedByRecoveryWithoutStoppingTwice() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.fault().cutOff = true;
            assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
            assertThat(c.task("T1", "void_qty")).as("厨房已经停了").isEqualByComparingTo("1");
            assertThat(c.text("SELECT kitchen_status FROM fnb_return")).as("还没定案").isNotEqualTo("HANDLED");
            untouchedMoneyAndStock(c);
            c.approvals().recover(10);
            untouchedMoneyAndStock(c);

            c.fault().heal();
            c.approvals().recover(10);
            refundedOnce(c, asked);
        });
    }

    private static void untouchedMoneyAndStock(Context c) {
        assertThat(c.ledger().executed).as("没定案不退钱").isEmpty();
        assertThat(c.ledger().releases).as("没定案不放库存").isEmpty();
    }

    private static void refundedOnce(Context c, ReturnVO asked) {
        assertThat(c.approvals().get("E", "S", "BOSS", asked.returnNo()).refund().status()).isEqualTo("SUCCEEDED");
        assertThat(c.ledger().executed).hasSize(1);
        assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
        assertThat(released(c)).containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
    }

    @Test
    void stockThatCouldNotBeReleasedIsReleasedLater() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.ledger().stockDown = true;
            var first = c.approve(asked, "a1");
            assertThat(first.refund().status()).isEqualTo("SUCCEEDED");
            assertThat(first.pending()).isTrue();
            assertThat(c.ledger().releases).isEmpty();
            c.ledger().stockDown = false;
            assertThat(c.approvals().recover(10).processed()).isEqualTo(1);
            assertThat(c.ledger().releases).hasSize(1);
            assertThat(c.ledger().executed).hasSize(1);
            assertThat(c.events()).hasSize(1);
        });
    }

    @Test
    void processingRefundIsPolledToItsEnd() {
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            var asked = c.request("k1", "1");
            assertThat(c.approve(asked, "a1").refund().status()).isEqualTo("PROCESSING");
            assertThat(c.text("SELECT status FROM fnb_return")).isEqualTo("APPROVAL_PENDING");
            assertThat(c.approvals().recover(10).processed()).isZero();
            c.ledger().settle(IndustryOrderRefundPort.SUCCEEDED);
            assertThat(c.approvals().recover(10).processed()).isEqualTo(1);
            assertThat(c.text("SELECT status FROM fnb_return")).isEqualTo("APPROVED");
            assertThat(c.ledger().executed).hasSize(1);
        });
    }

    /** 打开时只问已经发出去的那笔：问到了就记下来，问不到照上次的显示，都不会再退一次 */
    @Test
    void openingAReturnOnlyAsksAboutTheRefundAlreadySent() {
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            var asked = c.request("k1", "1");
            c.approve(asked, "a1");
            c.ledger().down = true;
            assertThat(c.approvals().get("E", "S", "BOSS", asked.returnNo()).refund().status()).isEqualTo("PROCESSING");
            c.ledger().down = false;
            c.ledger().settle(IndustryOrderRefundPort.SUCCEEDED);
            assertThat(c.approvals().get("E", "S", "BOSS", asked.returnNo()).refund().status()).isEqualTo("SUCCEEDED");
            assertThat(c.text("SELECT status FROM fnb_return")).isEqualTo("APPROVED");
            assertThat(c.ledger().executed).hasSize(1);
        });
    }

    @Test
    void failedRefundWaitsForAPersonAndRetriesOnlyTheFailedPart() {
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.FAILED;
            var asked = c.request("k1", "1");
            assertThat(c.approve(asked, "a1").status()).isEqualTo(ReturnRefundRecords.REFUND_FAILED);
            assertThat(c.approvals().recover(10).processed()).isZero();
            assertThat(c.ledger().executed).hasSize(1);

            c.ledger().outcome = IndustryOrderRefundPort.SUCCEEDED;
            var retried = c.approvals().retryRefund("E", "S", "BOSS", asked.returnNo(), "r1");
            assertThat(retried.status()).isEqualTo("CONFIRMED");
            assertThat(retried.refund().amountMinor()).isEqualTo(1200);
            assertThat(retried.refund().failedMinor()).isZero();
            assertThat(c.approvals().retryRefund("E", "S", "BOSS", asked.returnNo(), "r1").status())
                    .isEqualTo("CONFIRMED");
            assertThat(c.approvals().retryRefund("E", "S", "BOSS", asked.returnNo(), "r2").status())
                    .isEqualTo("CONFIRMED");
            // 补退只按没退成的金额，不再动行上的已退件数
            assertThat(c.ledger().executed).hasSize(2);
            assertThat(c.ledger().executed.getLast().lines()).isNull();
            assertThat(c.ledger().executed.getLast().amountMinor()).isEqualTo(1200);
            assertThat(c.ledger().releases).hasSize(1);
        });
    }

    @Test
    void refundThatNoLongerFitsTheOrderIsRefusedBeforeTheKitchenStops() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.ledger().refuse = true;
            assertThat(code(() -> c.approve(asked, "a1"))).isEqualTo(ErrorCode.FOOD_RETURN_REFUND_EXCEEDS);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");
            assertThat(c.text("SELECT status FROM fnb_return")).isEqualTo("BUSINESS_REQUESTED");
            assertThat(code(() -> c.request("k2", "1"))).isEqualTo(ErrorCode.FOOD_RETURN_REFUND_EXCEEDS);
            c.ledger().refuse = false;
            assertThat(c.approve(asked, "a2").status()).isEqualTo("CONFIRMED");
        });
    }

    @Test
    void quantityThatHasNoWholePortionOnTheOrderIsRefused() {
        prepaid(c -> {
            assertThat(code(() -> c.request("k1", "0.5"))).isEqualTo(ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE);
            // 先付单的加料在订单上有自己的一行，可以单独退
            assertThat(c.request("k2", "L", "1", "CA").refund().amountMinor()).isEqualTo(200);
        });
    }

    @Test
    void settledTableRefundsItsOwnLineOfTheCheckoutOrder() {
        settled(false, c -> {
            assertThat(code(() -> c.request("k0", "L", "1", "CA"))).isEqualTo(ErrorCode.FOOD_RETURN_COMPONENT_SETTLED);
            var asked = c.request("k1", "1");
            assertThat(asked.refund().storeOrderNo()).isEqualTo("SO1");
            var done = c.approve(asked, "a1");
            assertThat(done.refund().amountMinor()).isEqualTo(1000);
            assertThat(c.ledger().executed).singleElement().satisfies(command -> assertThat(command.lines())
                    .containsExactly(new IndustryOrderRefundPort.Line(21, 1)));
            // 没有零售订单的批次没锁过库存
            assertThat(c.ledger().releases).isEmpty();
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
            assertThat(c.approve(c.request("k2", "1"), "a2").refund().amountMinor()).isEqualTo(1000);
        });
    }

    /** 店员后付外带按批次结清的帐，本批一道菜 2 份共 2000 */
    private void takeaway(Consumer<Context> test) {
        settled(true, c -> {
            c.db().update("UPDATE fnb_order_batch SET check_no=NULL,fulfillment='PICKUP'");
            c.db().update("UPDATE fnb_settlement SET quote_ref='BATCH:B'");
            c.db().update("UPDATE fnb_settlement_item SET check_no=NULL,scope_key='BATCH:B'");
            test.accept(c);
        });
    }

    /** 没收到钱的外带，一道菜 2 份；{@code P1} 是它的打包任务 */
    private void unpaidTakeaway(Consumer<Unpaid> test) {
        takeaway(c -> {
            c.db().update("DELETE FROM fnb_settlement");
            c.db().update("DELETE FROM fnb_settlement_item");
            c.db().update("INSERT INTO fnb_kitchen_task(tenant_no,entity_no,task_no,ticket_no,food_line_no,station_no,"
                    + "route_version,task_role,status,qty,making_qty,ready_qty,served_qty,void_qty,version,deleted)"
                    + " VALUES('MAIN','E','P1','K1','L','ST',1,'PACK','QUEUED',2,0,0,0,0,0,0)");
            var checkout = mock(DiningPostpayCheckout.class);
            when(checkout.writeOff(any(), anyLong(), any())).thenAnswer(call -> {
                FnbOrderBatch batch = call.getArgument(0);
                PickupReceipts.Request request = call.getArgument(2);
                return c.pickups().locked(batch, locked -> {
                    var prior = c.pickups().replay(locked, PickupReceipts.CANCEL, request);
                    return prior != null ? prior
                            : c.pickups().record(locked, PickupReceipts.CANCEL, request, 2000, "CNY");
                });
            });
            test.accept(new Unpaid(c, checkout, new WrittenOffKitchenStop(c.pickups(), checkout, c::returns,
                    c::approvals)).pickedUp(false));
        });
    }

    private record Unpaid(Context c, DiningPostpayCheckout checkout, WrittenOffKitchenStop stops) {
        Unpaid pickedUp(boolean yes) {
            when(checkout.pickupDue(any(), anyString())).thenReturn(new DiningPostpayCheckout.PickupDue(false, true,
                    0, "CNY", yes, "PG1", "SO1", null, null));
            return this;
        }

        String writeOff() {
            return new UnpaidPickupServiceImpl(c.batches(), c.pickups(), checkout).withKitchenStop(() -> stops)
                    .cancel("E", "S", "BOSS", "B", 0, "客人没来", "w1").operationNo();
        }

        /** 菜与打包各停了几份 */
        void stopped(String dish, String packing) {
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo(dish);
            assertThat(c.task("P1", "void_qty")).isEqualByComparingTo(packing);
            assertThat(c.ledger().executed).as("没收过钱，不退").isEmpty();
        }

        String status(String task) {
            return c.text("SELECT status FROM fnb_kitchen_task WHERE task_no=?", task);
        }
    }

    /** 作废外带：没开始的菜和它的打包都停掉，系统出一张不退钱的退菜；同一个请求重送不停两次 */
    @Test
    void writingOffATakeawayStopsWhatTheKitchenHasNotStarted() {
        unpaidTakeaway(u -> {
            String first = u.writeOff();
            u.stopped("2", "2");
            assertThat(released(u.c())).containsOnly(Map.entry(MAIN, "2"), Map.entry(ADDON, "2"));
            assertThat(u.status("T1")).isEqualTo("VOIDED");
            assertThat(u.status("P1")).isEqualTo("VOIDED");
            assertThat(u.c().events()).as("店员端、厨房据此刷新").containsExactly("DINING_ORDER_CHANGED");
            int kitchen = u.c().count("fnb_kitchen_event");

            assertThat(u.writeOff()).isEqualTo(first);
            assertThat(u.stops().recover(10)).as("停完了就不再看").isZero();
            u.stopped("2", "2");
            assertThat(u.c().count("fnb_kitchen_event")).isEqualTo(kitchen);
            assertThat(u.c().ledger().releases).as("库存只放一次").hasSize(1);
            assertThat(u.c().count("fnb_return")).isEqualTo(1);
            assertThat(u.c().returns().list("E", "S", new ListReq(null, "APPROVED", null, null)).records())
                    .singleElement().satisfies(row -> assertThat(row.origin()).isEqualTo("WRITTEN_OFF"));
        });
    }

    @Test
    void writingOffATakeawayLeavesWhatIsBeingCookedToTheStaff() {
        unpaidTakeaway(u -> {
            u.c().act("T1", "START");
            u.writeOff();
            u.stopped("1", "1");
            assertThat(released(u.c())).as("只放停掉的那份").containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
            assertThat(u.status("T1")).isEqualTo("MAKING");
            assertThat(u.c().task("T1", "making_qty")).isEqualByComparingTo("1");
            assertThat(u.stops().recover(10)).as("在做的不等").isZero();
        });
    }

    /** 做好了的不停；没做完、但餐已经放行取走的也不停 */
    @Test
    void writingOffATakeawayNeverStopsCookedOrHandedOverFood() {
        unpaidTakeaway(u -> {
            u.c().db().update("UPDATE fnb_kitchen_task SET making_qty=2,ready_qty=2,status='READY' WHERE task_no='T1'");
            u.writeOff();
            u.stopped("0", "0");
            assertThat(u.c().count("fnb_return")).isZero();
            assertThat(u.c().ledger().releases).as("做好的不放回").isEmpty();
            assertThat(u.stops().recover(10)).isZero();
        });
        unpaidTakeaway(u -> {
            u.pickedUp(true).writeOff();
            u.stopped("0", "0");
            assertThat(u.c().count("fnb_return")).isZero();
            assertThat(u.stops().recover(10)).isZero();
        });
    }

    /** 作废成了、菜没停成：恢复任务接着停，只停一次 */
    @Test
    void writtenOffTakeawayIsStoppedLaterWhenTheKitchenWasDown() {
        unpaidTakeaway(u -> {
            u.c().fault().refused = true;
            u.writeOff();
            u.stopped("0", "0");
            assertThat(u.stops().recover(10)).isZero();
            u.c().fault().heal();
            assertThat(u.c().ledger().releases).isEmpty();
            assertThat(u.stops().recover(10)).isEqualTo(1);
            assertThat(u.stops().recover(10)).isZero();
            u.stopped("2", "2");
            assertThat(u.c().ledger().releases).hasSize(1);
            assertThat(released(u.c())).containsOnly(Map.entry(MAIN, "2"), Map.entry(ADDON, "2"));
            assertThat(u.c().count("fnb_return")).isEqualTo(1);
        });
        unpaidTakeaway(u -> {
            // 停成了，没收到回音
            u.c().fault().replyLost = true;
            u.writeOff();
            u.c().fault().heal();
            u.stops().recover(10);
            u.stopped("2", "2");
            assertThat(u.c().count("fnb_return")).isEqualTo(1);
        });
    }

    /** 菜停了、库存没放成：照退菜的补偿再放，不用再停一次 */
    @Test
    void stockOfAWrittenOffTakeawayIsGivenBackLaterWhenInventoryWasDown() {
        unpaidTakeaway(u -> {
            u.c().ledger().stockDown = true;
            u.writeOff();
            u.stopped("2", "2");
            assertThat(u.c().ledger().releases).isEmpty();
            u.c().ledger().stockDown = false;
            u.c().approvals().recover(10);
            u.c().approvals().recover(10);
            u.stops().recover(10);
            u.stopped("2", "2");
            assertThat(u.c().ledger().releases).hasSize(1);
            assertThat(released(u.c())).containsOnly(Map.entry(MAIN, "2"), Map.entry(ADDON, "2"));
        });
    }

    /** 没停成的那张退菜被店员撤回：照做，恢复任务不再停 */
    @Test
    void stopWithdrawnByTheStaffIsNotTriedAgain() {
        unpaidTakeaway(u -> {
            u.c().fault().refused = true;
            u.writeOff();
            u.c().fault().heal();
            var row = u.c().returns().get("E", "S", u.c().text("SELECT return_no FROM fnb_return"));
            u.c().cancel(row, "c1");
            assertThat(u.stops().recover(10)).isEqualTo(1);
            assertThat(u.stops().recover(10)).isZero();
            u.stopped("0", "0");
        });
    }

    @Test
    void collectedTakeawayRefundsOnePortionThenTheRest() {
        takeaway(c -> {
            c.db().update("UPDATE fnb_settlement SET status='COLLECTING'");
            assertThat(code(() -> c.request("k0", "1"))).as("正在收款先不能退").isEqualTo(ErrorCode.CONFLICT);
            c.db().update("UPDATE fnb_settlement SET status='SETTLED'");
            var asked = c.request("k1", "1");
            assertThat(asked.refund().storeOrderNo()).isEqualTo("SO1");
            assertThat(c.approve(asked, "a1").refund().amountMinor()).isEqualTo(1000);
            assertThat(c.approve(c.request("k2", "1"), "a2").refund().amountMinor()).isEqualTo(1000);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("2");
        });
        takeaway(c -> assertThat(c.approve(c.request("k1", "2"), "a1").refund().amountMinor())
                .as("一次全退").isEqualTo(2000));
    }

    /** 收款后退的告诉零售不用再交，报的是累计数；没报成不挡退款，恢复时接着报，钱不再退一次 */
    @Test
    void returnsAfterCollectingTellRetailWhatIsNoLongerOwed() {
        takeaway(c -> {
            c.ledger().handingOver = true;
            var first = c.approve(c.request("k1", "1"), "a1");
            assertThat(first.refund().status()).isEqualTo("SUCCEEDED");
            assertThat(first.pending()).isTrue();
            c.ledger().handingOver = false;
            assertThat(c.approvals().recover(10).processed()).isEqualTo(1);
            assertThat(c.ledger().lastWaived()).containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
            assertThat(c.ledger().executed).hasSize(1);
            assertThat(c.approve(c.request("k2", "1"), "a2").pending()).isFalse();
            assertThat(c.ledger().lastWaived()).containsOnly(Map.entry(MAIN, "2"), Map.entry(ADDON, "2"));
        });
        prepaid(c -> {
            assertThat(c.approve(c.request("k1", "1"), "a1").pending()).isFalse();
            assertThat(c.ledger().waived).as("先付单零售按已退份数算").isEmpty();
        });
    }

    /** 做好没交就退的要报；已经交给顾客又退的不报，不然没交的那份会被当成不用交 */
    @Test
    void portionsAlreadyHandedOverAreNotWaived() {
        takeaway(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=1,ready_qty=1,served_qty=1,status='MAKING'");
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=2,ready_qty=2");
            assertThat(c.approve(c.request("k1", "1"), "a1").pending()).isFalse();
            assertThat(c.ledger().waived).as("退的是客人手上那份").isEmpty();
            assertThat(c.approve(c.request("k2", "1"), "a2").pending()).isFalse();
            assertThat(c.ledger().lastWaived()).containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
        });
    }

    @Test
    void shortageOnACollectedTakeawayAsksForTheRefund() {
        takeaway(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET void_qty=1");
            c.returns().shortage(SHORT);
            c.returns().shortage(SHORT);
            var made = c.returns().list("E", "S", new ListReq(null, null, null, null)).records();
            assertThat(made).singleElement().satisfies(row -> assertThat(row.origin()).isEqualTo("SHORTAGE"));
            var row = c.returns().get("E", "S", made.getFirst().returnNo());
            assertThat(c.approve(row, "a1").refund().amountMinor()).isEqualTo(1000);
            assertThat(c.open()).isEmpty();
        });
    }

    /** 在订单中心直接退外带收款单上的钱：要认得是哪一批；餐饮自己退的不算 */
    @Test
    void refundMadeElsewhereOnACollectedTakeawayIsTiedToItsBatch() {
        takeaway(c -> {
            c.approve(c.request("k1", "1"), "a1");
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1000, 1000, "CNY", null);
            assertThat(c.open()).isEmpty();
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 300, 1300, "CNY", null);
            assertThat(c.open()).singleElement().satisfies(row -> {
                assertThat(row.batchNo()).isEqualTo("B");
                assertThat(row.refundMinor()).isEqualTo(300);
            });
        });
    }

    @Test
    void settledTableWithARetailOrderReleasesItsStock() {
        settled(true, c -> {
            c.approve(c.request("k1", "1"), "a1");
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "1"), Map.entry(ADDON, "1"));
        });
    }

    @Test
    void oldCheckoutSnapshotIsUsableOnlyWhenTheDishIsUnambiguous() {
        settled(false, c -> {
            c.db().update("UPDATE fnb_settlement SET request_snapshot=?", c.json().writeValueAsString(Map.of("lines",
                    List.of(snapshotLine("B0", "SKU"), snapshotLine("B", "SKU"), snapshotLine("B", null)))));
            assertThat(c.request("k1", "1").refund().amountMinor()).isEqualTo(1000);
            line(c, "L2", "SRC2", "SKU", "1");
            assertThat(code(() -> c.request("k2", "1"))).isEqualTo(ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE);
        });
    }

    /** 一批拆到两桌：C1 付清（菜 L），L2 移到还没结的 C2 */
    private void split(Consumer<Context> test) {
        settled(false, c -> {
            line(c, "L2", "SRC2", "SKU2", "1");
            var second = unit("SRC2", "e".repeat(64), "MAIN", "SKU2", "1");
            component(c, "CM2", "L2", second);
            c.db().update("UPDATE fnb_order_batch SET frozen_request=?", c.json().writeValueAsString(Map.of("facts",
                    Map.of("payload", Map.of("units", List.of(unit("SRC", MAIN, "MAIN", "SKU", "2"),
                            unit("SRC", ADDON, "ADDON", "SKU_A", "2"), second))))));
            c.db().update("INSERT INTO fnb_check(tenant_no,entity_no,store_no,check_no,status,version,deleted) "
                    + "VALUES('MAIN','E','S','C2','OPEN',0,0)");
            c.db().update("INSERT INTO fnb_check_line_membership(tenant_no,entity_no,batch_no,active_line_no,check_no,"
                    + "version,deleted) VALUES('MAIN','E','B','L2','C2',0,0)");
            test.accept(c);
        });
    }

    @Test
    void splitBatchRefundsThePaidTableAndOnlyReducesTheUnpaidOne() {
        split(c -> {
            var mixed = new CreateReq(0L, List.of(new Line("L", BigDecimal.ONE, null),
                    new Line("L2", BigDecimal.ONE, null)), "太咸");
            assertThat(code(() -> c.returns().create("E", "S", "CLERK", "B", mixed, "k0")))
                    .isEqualTo(ErrorCode.FOOD_RETURN_DIFFERENT_BILLS);
            assertThat(c.db().queryForObject("SELECT COUNT(*) FROM fnb_return", Long.class)).isZero();

            var unpaid = c.request("k1", "L2", "1", null);
            assertThat(unpaid.refundRequested()).isFalse();
            assertThat(unpaid.refund()).isNull();

            var paid = c.request("k2", "L", "1", null);
            assertThat(paid.refundRequested()).isTrue();
            assertThat(c.approve(paid, "a2").refund().amountMinor()).isEqualTo(1000);
            assertThat(c.ledger().executed).hasSize(1);
        });
    }

    /** 移走的那道在自己那桌付清：退的是那桌的单，不是下单那桌的 */
    @Test
    void movedDishIsRefundedOnTheBillThatCollectedIt() {
        split(c -> {
            c.db().update("INSERT INTO fnb_settlement(tenant_no,entity_no,store_no,settlement_no,status,core_cashier_ref,"
                    + "request_snapshot,version,deleted) VALUES('MAIN','E','S','SET2','SETTLED','SO2',?,0,0)",
                    c.json().writeValueAsString(Map.of("lines", List.of(snapshotLine("B", "SKU2")),
                            "foodLineNos", List.of("L2"))));
            c.db().update("INSERT INTO fnb_settlement_item(tenant_no,entity_no,scope_no,settlement_no,check_no,"
                    + "scope_key,version,deleted) VALUES('MAIN','E','SC2','SET2','C2','CHECK:C2:B',0,0)");
            c.ledger().items.clear();
            item(c, 31, "B", null, "SKU2", 1, 700);
            c.approve(c.request("k1", "L2", "1", null), "a1");
            assertThat(c.ledger().executed).singleElement().satisfies(command -> {
                assertThat(command.storeOrderNo()).isEqualTo("SO2");
                assertThat(command.lines()).containsExactly(new IndustryOrderRefundPort.Line(31L, 1));
            });
        });
    }

    @Test
    void customerAppliesFromTheTableAndOnlyStaffCanRefund() {
        prepaid(c -> {
            var ask = new CustomerApplyReq("SES1", "B", List.of(new CustomerLine("SRC", BigDecimal.ONE)), "太咸");
            var applied = c.returns().customerApply(TABLE, ask, "c1");
            assertThat(applied.status()).isEqualTo("BUSINESS_REQUESTED");
            assertThat(applied.refund().status()).isEqualTo("WAIT_APPROVAL");
            assertThat(applied.lines()).containsExactly(new CustomerLine("SRC", BigDecimal.ONE));
            assertThat(c.returns().customerApply(TABLE, ask, "c1").returnNo()).isEqualTo(applied.returnNo());
            assertThat(c.ledger().executed).isEmpty();
            assertThat(c.returns().list("E", "S", new ListReq(null, null, null, null)).records())
                    .singleElement().satisfies(row -> {
                        assertThat(row.origin()).isEqualTo("CUSTOMER");
                        assertThat(row.refund().amountMinor()).isEqualTo(1200);
                    });

            var other = new CartAccess("SES2", "TOKEN2", null);
            assertThat(code(() -> c.returns().customerApply(other, ask, "c2"))).isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(code(() -> c.returns().customerGet(other, applied.returnNo()))).isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(code(() -> c.returns().customerCancel(other, applied.returnNo(), "x1")))
                    .isEqualTo(ErrorCode.FORBIDDEN);

            assertThat(c.returns().customerCancel(TABLE, applied.returnNo(), "x1").status()).isEqualTo("CANCELLED");
            assertThat(c.returns().customerCancel(TABLE, applied.returnNo(), "x1").status()).isEqualTo("CANCELLED");
            // 撤回后不再显示等批准：顾客和店员两边都没有退款这一项
            assertThat(c.returns().customerGet(TABLE, applied.returnNo()).refund()).isNull();
            assertThat(c.returns().get("E", "S", applied.returnNo()).refund()).isNull();

            // 店员建的、顾客撤不掉；顾客申请的，店员批准后才退钱
            var staff = c.request("k1", "1");
            assertThat(code(() -> c.returns().customerCancel(TABLE, staff.returnNo(), "x2")))
                    .isEqualTo(ErrorCode.NOT_FOUND);
            var again = c.returns().customerApply(TABLE, ask, "c3");
            var row = c.returns().get("E", "S", again.returnNo());
            assertThat(c.approve(row, "a1").refund().status()).isEqualTo("SUCCEEDED");
            assertThat(c.returns().customerGet(TABLE, again.returnNo()).refund().status()).isEqualTo("SUCCEEDED");
        });
    }

    /** 会话过期或根本没有会话：登录的下单人本人照样能申请、看、撤；别人不行。 */
    @Test
    void loggedInBuyerReturnsWithoutATableSession() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_order_batch SET buyer_no='BUYER'");
            var me = new CartAccess(null, null, "BUYER");
            var ask = new CustomerApplyReq(null, "B", List.of(new CustomerLine("SRC", BigDecimal.ONE)), "太咸");
            var applied = c.returns().customerApply(me, ask, "c1");
            assertThat(c.returns().customerGet(me, applied.returnNo()).status()).isEqualTo("BUSINESS_REQUESTED");
            var second = c.returns().customerApply(me, ask, "c1-again");
            assertThat(c.returns().returnNos("E", "S", "B")).as("新的在前")
                    .containsExactly(second.returnNo(), applied.returnNo());
            assertThat(c.returns().returnNos("E", "S2", "B")).isEmpty();
            var other = new CartAccess(null, null, "OTHER");
            assertThat(code(() -> c.returns().customerApply(other, ask, "c2"))).isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(code(() -> c.returns().customerGet(other, applied.returnNo()))).isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(code(() -> c.returns().customerCancel(other, applied.returnNo(), "x1")))
                    .isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(c.returns().customerCancel(me, applied.returnNo(), "x1").status()).isEqualTo("CANCELLED");
        });
    }

    @Test
    void anotherStoreCannotSeeOrApproveAndRejectionReleasesThePortion() {
        prepaid(c -> {
            var asked = c.request("k1", "3");
            assertThat(code(() -> c.approvals().approve("E", "S2", "BOSS", asked.returnNo(),
                    new ApproveReq(asked.version(), "同意", null), "a1"))).isEqualTo(ErrorCode.NOT_FOUND);
            assertThat(code(() -> c.returns().create("E", "S2", "CLERK", "B", new CreateReq(0L,
                    List.of(new Line("L", BigDecimal.ONE, null)), "太咸"), "k9"))).isEqualTo(ErrorCode.NOT_FOUND);
            c.returns().reject("E", "S", "BOSS", new RejectReq(asked.returnNo(), asked.version(), "不退"), "j1");
            assertThat(c.returns().get("E", "S", asked.returnNo()).refund()).as("驳回后不再等批准").isNull();
            assertThat(c.ledger().executed).isEmpty();
            assertThat(c.approve(c.request("k2", "3"), "a2").refund().amountMinor()).isEqualTo(3600);
        });
    }

    @Test
    void kitchenShortageOnAPaidOrderAsksForTheRefundAndIsNotCountedTwice() {
        prepaid(c -> {
            // 退两份：一份停做、一份已经在做（整行记报损）；厨房再说缺货停一份：只为后面那一份生成退菜
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=2,status='MAKING'");
            c.approve(c.request("k1", "2"), "a1");
            c.db().update("UPDATE fnb_kitchen_task SET void_qty=void_qty+1,making_qty=1");
            c.returns().shortage(new ShortageFact("E", "S", "CHEF", "B", "T1", "EV1", BigDecimal.ONE, "没货"));
            var made = c.returns().list("E", "S", new ListReq(null, null, null, null)).records();
            assertThat(made).singleElement().satisfies(row -> {
                assertThat(row.origin()).isEqualTo("SHORTAGE");
                assertThat(row.lines().getFirst().qty()).isEqualByComparingTo("1");
            });
            var row = c.returns().get("E", "S", made.getFirst().returnNo());
            assertThat(c.approve(row, "a2").refund().amountMinor()).isEqualTo(1200);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("2");
        });
    }

    /** 主菜与加料都在 ST 工位做，发布版本 REV。 */
    private static ConfigRevisionMapper stations() {
        var revision = new FnbConfigRevision();
        revision.setConfigKind("STATION");
        revision.setConfigNo("ST");
        revision.setContentHash(MAIN);
        revision.setDefinitionSnapshot("""
                {"contentSchema":5,"configKind":"STATION","configNo":"ST","sourceVersion":0,
                 "entityNo":"E","storeNo":"S","station":{"configNo":"ST","storeNo":"S",
                 "name":"Kitchen","stationType":"KITCHEN","enabled":true,"status":"PUBLISHED","version":0},
                 "routes":[{"skuNo":"SKU","taskRole":"MAKE","routeVersion":1},
                  {"skuNo":"SKU","taskRole":"PACK","routeVersion":1},
                  {"skuNo":"SKU_A","taskRole":"MAKE","routeVersion":1}],
                 "skuFacts":[{"skuNo":"SKU","goodsNo":"G","entityNo":"E","storeNo":"S","version":0},
                  {"skuNo":"SKU_A","goodsNo":"G","entityNo":"E","storeNo":"S","version":0}],
                 "approvalRef":"APPROVAL"}
                """);
        var revisions = mock(ConfigRevisionMapper.class);
        when(revisions.findRevision("E", "REV")).thenReturn(revision);
        return revisions;
    }

    /** 先付单受理了两小时，厨房一直没有出品单 */
    private void uncooked(Consumer<Context> test) {
        prepaid(c -> {
            c.db().update("DELETE FROM fnb_kitchen_task");
            c.db().update("DELETE FROM fnb_kitchen_ticket");
            var frozen = new HashMap<String, Object>(c.json().readValue(
                    c.text("SELECT frozen_request FROM fnb_order_batch"), Map.class));
            frozen.put("kitchenRoutes", new FrozenRoutes(List.of(
                    new FrozenRoute("SKU", "ST", "MAKE", 1, "REV", MAIN),
                    new FrozenRoute("SKU_A", "ST", "MAKE", 1, "REV", MAIN))));
            frozen.put("tableNo", "T8");
            c.db().update("UPDATE fnb_order_batch SET frozen_request=?", c.json().writeValueAsString(frozen));
            assertThat(c.exceptions().recordOverdue(50)).isOne();
            test.accept(c);
        });
    }

    @Test
    void overdueBatchIsRecordedOnceAndSentToTheKitchenOnce() {
        uncooked(c -> {
            assertThat(c.exceptions().recordOverdue(50)).isZero();
            var row = c.open().getFirst();
            assertThat(row.kind()).isEqualTo("KITCHEN_OVERDUE");
            assertThat(row.tableNo()).isEqualTo("T8");
            assertThat(row.items()).singleElement().satisfies(item -> {
                assertThat(item.foodLineNo()).isEqualTo("L");
                assertThat(item.qty()).isEqualByComparingTo("3");
            });
            assertThat(row.actions()).containsExactly("SEND_KITCHEN", "COOKED", "RETURN");
            assertThat(c.exceptions().list("E", "S2", new OrderExceptionContracts.ListReq(null, null, null, null))
                    .total()).isZero();
            assertThat(code(() -> c.exceptions().handle("E", "S2", "CLERK",
                    new HandleReq(row.exceptionNo(), 0L, "SEND_KITCHEN", null)))).isEqualTo(ErrorCode.NOT_FOUND);

            assertThat(c.handle(row, "SEND_KITCHEN", null).status()).isEqualTo("HANDLED");
            assertThat(c.handle(row, "SEND_KITCHEN", null).resolution()).isEqualTo("SEND_KITCHEN");
            assertThat(code(() -> c.handle(row, "RETURN", null))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.count("fnb_kitchen_ticket")).isOne();
            assertThat(c.db().queryForObject("SELECT SUM(qty) FROM fnb_kitchen_task WHERE component_no IS NULL",
                    BigDecimal.class)).isEqualByComparingTo("3");
            assertThat(c.open()).isEmpty();
            assertThat(c.events()).containsExactly("OPENED", "HANDLED");
        });
    }

    /** 内用不打包：只建做菜的任务；外带照样要打包 */
    @Test
    void onlyOrdersThatLeaveTheStoreGetAPackingTask() {
        for (var example : Map.of("DINE_IN", 0L, "PICKUP", 1L).entrySet())
            uncooked(c -> {
                var frozen = new HashMap<String, Object>(c.json().readValue(
                        c.text("SELECT frozen_request FROM fnb_order_batch"), Map.class));
                frozen.put("kitchenRoutes", new FrozenRoutes(List.of(
                        new FrozenRoute("SKU", "ST", "MAKE", 1, "REV", MAIN),
                        new FrozenRoute("SKU", "ST", "PACK", 1, "REV", MAIN),
                        new FrozenRoute("SKU_A", "ST", "MAKE", 1, "REV", MAIN))));
                c.db().update("UPDATE fnb_order_batch SET frozen_request=?,fulfillment=?",
                        c.json().writeValueAsString(frozen), example.getKey());
                c.kitchen().accepted("E", "S", "B", "EVENT");
                assertThat(c.db().queryForObject("SELECT COUNT(*) FROM fnb_kitchen_task WHERE task_role='PACK'",
                        Long.class)).as(example.getKey()).isEqualTo(example.getValue());
                assertThat(c.db().queryForObject("SELECT COUNT(*) FROM fnb_kitchen_task WHERE task_role='MAKE'",
                        Long.class)).isPositive();
            });
    }

    /** 店员没写原因：默认原因照操作人 App 的语言，词条就是正式包里那四份；写了的照写的存 */
    @Test
    void theDefaultReturnReasonFollowsTheStaffLanguage() {
        var words = new org.springframework.context.support.ReloadableResourceBundleMessageSource();
        words.setBasename("file:../../../backend/shop-app/src/main/resources/i18n/messages");
        words.setDefaultEncoding("UTF-8");
        words.setFallbackToSystemLocale(false);
        new ai.neargo.shop.common.Messages(words);
        try {
            Map.of("zh-CN", "没有送到厨房", "zh-TW", "沒有送到廚房", "en", "Not sent to the kitchen",
                    "ar", "لم يُرسل إلى المطبخ").forEach((language, expected) -> {
                org.springframework.context.i18n.LocaleContextHolder.setLocale(java.util.Locale.forLanguageTag(language));
                uncooked(c -> {
                    c.handle(c.open().getFirst(), "RETURN", null);
                    assertThat(c.db().queryForObject("SELECT reason FROM fnb_return", String.class)).isEqualTo(expected);
                });
            });
            uncooked(c -> {
                c.handle(c.open().getFirst(), "RETURN", "客人不等了");
                assertThat(c.db().queryForObject("SELECT reason FROM fnb_return", String.class)).isEqualTo("客人不等了");
            });
        } finally {
            org.springframework.context.i18n.LocaleContextHolder.resetLocaleContext();
            new ai.neargo.shop.common.Messages(null);
        }
    }

    @Test
    void batchThatNeverReachedTheKitchenIsReturnedWhole() {
        uncooked(c -> {
            var done = c.handle(c.open().getFirst(), "RETURN", null);
            assertThat(done.returnNo()).isNotNull();
            assertThat(c.open()).isEmpty();
            // 受理事件这时才送到：不能再做
            assertThat(c.kitchen().accepted("E", "S", "B", "EVENT").ticketNo()).isNull();
            assertThat(c.count("fnb_kitchen_ticket")).isZero();
            assertThat(c.ledger().executed).as("批准之前不退钱").isEmpty();
            var row = c.returns().get("E", "S", done.returnNo());
            assertThat(c.approve(row, "a1").refund().amountMinor()).isEqualTo(3600);
            assertThat(c.ledger().executed).hasSize(1);
            // 批准过就不能反悔
            var approved = c.returns().get("E", "S", row.returnNo());
            assertThat(code(() -> c.reject(approved, "j1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(code(() -> c.cancel(approved, "c1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.open()).isEmpty();
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "3"), Map.entry(ADDON, "3"));
        });
    }

    /** 批准前撤回：异常重新等人处理并再提醒，谁转的、谁撤的都留着；系统不自己送厨，店员选补送才做。 */
    @Test
    void withdrawnReturnReopensTheExceptionAndOnlyAPersonSendsItToTheKitchen() {
        uncooked(c -> {
            var turned = c.handle(c.open().getFirst(), "RETURN", "客人不等了");
            assertThat(c.returns().list("E", "S", new ListReq(null, null, null, null)).records()).singleElement()
                    .satisfies(r -> assertThat(r.origin()).isEqualTo("UNCOOKED"));
            var row = c.returns().get("E", "S", turned.returnNo());
            assertThat(c.cancel(row, "c1").status()).isEqualTo("CANCELLED");
            assertThat(c.cancel(row, "c1").status()).as("同一个键重放").isEqualTo("CANCELLED");
            assertThat(c.events()).filteredOn("OPENED"::equals).hasSize(2);
            var open = c.open().getFirst();
            assertThat(open.exceptionNo()).isEqualTo(turned.exceptionNo());
            assertThat(open.actions()).contains("SEND_KITCHEN", "COOKED", "RETURN");
            assertThat(c.count("fnb_order_exception WHERE status='OPEN' AND resolution IS NULL AND return_no IS NULL"
                    + " AND handled_by IS NULL AND handled_at IS NULL AND handled_reason IS NULL")).isOne();
            assertThat(c.text("SELECT detail_json FROM fnb_order_exception")).contains(turned.returnNo(),
                    "\"turnedBy\":\"CLERK\"", "客人不等了", "\"undoneBy\":\"WAITER\"", "点错了", "\"rejected\":false");
            assertThat(c.text("SELECT operator_no FROM fnb_return_action WHERE action='CANCEL'")).isEqualTo("WAITER");

            // 迟到的受理事件、恢复任务都不能把它做出来
            assertThat(c.kitchen().accepted("E", "S", "B", "EVENT").ticketNo()).isNull();
            assertThat(c.kitchen().accepted("E", "S", "B", "RECOVER:B").ticketNo()).isNull();
            assertThat(c.count("fnb_kitchen_ticket")).isZero();
            assertThat(c.handle(open, "SEND_KITCHEN", null).resolution()).isEqualTo("SEND_KITCHEN");
            assertThat(c.count("fnb_kitchen_ticket")).isOne();
            assertThat(c.db().queryForObject("SELECT SUM(qty-void_qty) FROM fnb_kitchen_task",
                    BigDecimal.class)).as("主菜、加料各 3 份，撤回的那张不能扣掉").isEqualByComparingTo("6");
            assertThat(c.returns().uncookedReturn("E", "S", open.exceptionNo())).isNull();
            assertThat(c.ledger().executed).isEmpty();
        });
    }

    /** 驳回之后再转一次：是新的一张，只退一次钱；这时不能又去送厨。 */
    @Test
    void rejectedReturnCanBeTurnedAgainAndIsRefundedOnce() {
        uncooked(c -> {
            var first = c.handle(c.open().getFirst(), "RETURN", null).returnNo();
            assertThat(c.reject(c.returns().get("E", "S", first), "j1").status()).isEqualTo("REJECTED");
            var stale = c.open().getFirst();
            assertThat(c.text("SELECT detail_json FROM fnb_order_exception")).contains("\"rejected\":true",
                    "\"undoneBy\":\"BOSS\"");
            var second = c.handle(stale, "RETURN", null).returnNo();
            assertThat(second).isNotEqualTo(first);
            for (var action : List.of("SEND_KITCHEN", "COOKED"))
                assertThat(code(() -> c.handle(stale, action, null))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.kitchen().accepted("E", "S", "B", "EVENT").ticketNo()).isNull();
            assertThat(c.count("fnb_kitchen_ticket")).isZero();
            assertThat(code(() -> c.approve(c.returns().get("E", "S", first), "a1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.approve(c.returns().get("E", "S", second), "a2").refund().amountMinor()).isEqualTo(3600);
            assertThat(c.ledger().executed).hasSize(1);
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "3"), Map.entry(ADDON, "3"));
        });
    }

    /** 退菜建好、异常还没记下就断了：不能又送厨；这张照样能驳回，驳回后才能送。 */
    @Test
    void halfTurnedReturnBlocksTheKitchenUntilItIsRejected() {
        uncooked(c -> {
            var row = c.open().getFirst();
            var number = c.returns().returnUncooked("E", "S", "CLERK", "B", row.exceptionNo(), "没送到");
            assertThat(c.kitchen().accepted("E", "S", "B", "EVENT").ticketNo()).isNull();
            for (var action : List.of("SEND_KITCHEN", "COOKED"))
                assertThat(code(() -> c.handle(row, action, null))).isEqualTo(ErrorCode.CONFLICT);
            c.reject(c.returns().get("E", "S", number), "j1");
            assertThat(c.handle(row, "SEND_KITCHEN", null).resolution()).isEqualTo("SEND_KITCHEN");
            assertThat(c.count("fnb_kitchen_ticket")).isOne();
            assertThat(code(() -> c.returns().returnUncooked("E", "S", "CLERK", "B", row.exceptionNo(), "再退")))
                    .as("已经送厨的不能再转").isEqualTo(ErrorCode.CONFLICT);
        });
    }

    /** 撤回做完、异常还没重新打开就断了：恢复任务补上，只补一次。 */
    @Test
    void interruptedReopeningIsFinishedByTheRecovery() {
        uncooked(c -> {
            var turned = c.handle(c.open().getFirst(), "RETURN", null);
            c.ledger().eventsDown = true;
            assertThat(c.cancel(c.returns().get("E", "S", turned.returnNo()), "c1").status()).isEqualTo("CANCELLED");
            assertThat(c.open()).isEmpty();
            assertThat(c.kitchen().accepted("E", "S", "B", "EVENT").ticketNo()).isNull();
            assertThat(c.exceptions().reopenWithdrawn(200)).isZero();
            c.ledger().eventsDown = false;
            assertThat(c.exceptions().reopenWithdrawn(200)).isOne();
            assertThat(c.exceptions().reopenWithdrawn(200)).isZero();
            assertThat(c.open()).hasSize(1);
            assertThat(c.events()).filteredOn("OPENED"::equals).hasSize(2);
        });
    }

    /** 批准过、退款没受理的回到待批准，但库存可能已放回：不能再反悔成要做。 */
    @Test
    void approvedOnceCannotBeUndoneEvenWhenTheRefundIsRefused() {
        uncooked(c -> {
            var number = c.handle(c.open().getFirst(), "RETURN", null).returnNo();
            c.ledger().outcome = IndustryOrderRefundPort.REFUSED;
            assertThatThrownBy(() -> c.approve(c.returns().get("E", "S", number), "a1"))
                    .isInstanceOf(BizException.class);
            var row = c.returns().get("E", "S", number);
            assertThat(row.status()).isEqualTo("BUSINESS_REQUESTED");
            assertThat(code(() -> c.cancel(row, "c1"))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.open()).isEmpty();
        });
    }

    /** 批准与撤回同时到：只成一个。 */
    @Test
    void approvalAndWithdrawalTogetherOnlyOneWins() {
        for (int round = 0; round < 5; round++) {
            uncooked(c -> {
                var row = c.returns().get("E", "S", c.handle(c.open().getFirst(), "RETURN", null).returnNo());
                var together = new CyclicBarrier(2);
                var won = new AtomicInteger();
                try (var pool = Executors.newFixedThreadPool(2)) {
                    var both = List.<Runnable>of(() -> c.approve(row, "a1"), () -> c.cancel(row, "c1")).stream()
                            .map(act -> pool.submit(() -> {
                                together.await();
                                try {
                                    act.run();
                                    won.incrementAndGet();
                                } catch (BizException refused) {
                                    assertThat(refused.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                                }
                                return null;
                            })).toList();
                    for (var one : both) one.get(30, TimeUnit.SECONDS);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                }
                assertThat(won).hasValue(1);
                boolean cancelled = "CANCELLED".equals(c.returns().get("E", "S", row.returnNo()).status());
                assertThat(c.ledger().executed).hasSize(cancelled ? 0 : 1);
                assertThat(c.open()).hasSize(cancelled ? 1 : 0);
            });
        }
    }

    /** 建好退菜、还没记下结果就断了：换个店员重试，仍是那一张。 */
    @Test
    void interruptedReturnIsPickedUpNotRepeated() {
        uncooked(c -> {
            var row = c.open().getFirst();
            var first = c.returns().returnUncooked("E", "S", "OTHER", "B", row.exceptionNo(), "没送到");
            assertThat(c.handle(row, "RETURN", null).returnNo()).isEqualTo(first);
            assertThat(c.count("fnb_return")).isOne();
        });
    }

    @Test
    void undecidedReturnBlocksTurningTheRestIntoAReturn() {
        uncooked(c -> {
            c.request("k1", "1");
            assertThat(code(() -> c.handle(c.open().getFirst(), "RETURN", null))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.open()).hasSize(1);
        });
    }

    @Test
    void batchCookedAnotherWayIsNeverSentAgainByALateEvent() {
        uncooked(c -> {
            var row = c.open().getFirst();
            assertThat(code(() -> c.handle(row, "CLOSE", "不管了"))).as("没退钱又没送厨，不能直接结束")
                    .isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.handle(row, "COOKED", "口头通知，已经做了").reason()).isEqualTo("口头通知，已经做了");
            assertThat(c.kitchen().accepted("E", "S", "B", "EVENT").ticketNo()).isNull();
            assertThat(c.count("fnb_kitchen_ticket")).isZero();
        });
    }

    @Test
    void overdueBatchThatReachesTheKitchenByItselfNeedsNobody() {
        uncooked(c -> {
            var row = c.open().getFirst();
            c.kitchen().accepted("E", "S", "B", "EVENT");
            assertThat(code(() -> c.handle(row, "COOKED", null))).isEqualTo(ErrorCode.CONFLICT);
            assertThat(c.open()).isEmpty();
            assertThat(c.exceptions().list("E", "S", new OrderExceptionContracts.ListReq("HANDLED", null, null, null))
                    .records()).singleElement().satisfies(r -> assertThat(r.resolution()).isEqualTo("AUTO"));
        });
    }

    private static final ShortageFact SHORT =
            new ShortageFact("E", "S", "CHEF", "B", "T1", "EV1", BigDecimal.ONE, "没货");

    @Test
    void shortageThatCannotBeRefundedWaitsForAPerson() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET void_qty=1");
            c.ledger().refuse = true;
            c.returns().shortage(SHORT);
            c.returns().shortage(SHORT);
            var row = c.open().getFirst();
            assertThat(c.open()).hasSize(1);
            assertThat(row.kind()).isEqualTo("SHORTAGE_UNREFUNDED");
            assertThat(row.refusal()).isEqualTo("FOOD_RETURN_REFUND_EXCEEDS");
            assertThat(row.items().getFirst().qty()).isEqualByComparingTo("1");
            assertThat(code(() -> c.handle(row, "RETRY", null))).isEqualTo(ErrorCode.FOOD_RETURN_REFUND_EXCEEDS);
            assertThat(c.open()).hasSize(1);

            c.ledger().refuse = false;
            assertThat(c.handle(row, "RETRY", null).status()).isEqualTo("HANDLED");
            c.returns().shortage(SHORT);
            assertThat(c.open()).isEmpty();
            assertThat(c.count("fnb_return")).isOne();
        });
    }

    @Test
    void closedShortageIsNotRefundedByAReplay() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET void_qty=1");
            c.ledger().refuse = true;
            c.returns().shortage(SHORT);
            assertThat(code(() -> c.handle(c.open().getFirst(), "CLOSE", " "))).isEqualTo(ErrorCode.BAD_REQUEST);
            c.handle(c.open().getFirst(), "CLOSE", "收银台退了现金");
            c.ledger().refuse = false;
            c.returns().shortage(SHORT);
            assertThat(c.count("fnb_return")).isZero();
        });
    }

    @Test
    void shortageAlreadyCoveredByAReturnNeedsNobody() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET void_qty=1");
            c.ledger().refuse = true;
            c.returns().shortage(SHORT);
            assertThat(c.open()).hasSize(1);
            c.ledger().refuse = false;
            c.returns().retryShortage(SHORT);
            assertThat(c.open()).isEmpty();
        });
    }

    @Test
    void partOfTheMoneyRefundedInTheOrderCentreWaitsForAPerson() {
        prepaid(c -> {
            for (int i = 0; i < 2; i++) c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
            var row = c.open().getFirst();
            assertThat(c.open()).hasSize(1);
            assertThat(row.kind()).isEqualTo("REFUNDED_ELSEWHERE");
            assertThat(row.batchNo()).isEqualTo("B");
            assertThat(row.refundNo()).isEqualTo("DIRECT");
            assertThat(row.refundMinor()).isEqualTo(1200);
            assertThat(row.actions()).containsExactly("CLOSE");
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");
            c.handle(row, "CLOSE", "菜已经上了");
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
            assertThat(c.open()).isEmpty();
        });
        settled(false, c -> {
            c.exceptions().recordRefund("E", "S", "SET-OTHER", "X", 1, 1, "CNY", null);
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 2000, 2000, "CNY", null);
            assertThat(c.open()).singleElement().satisfies(row -> {
                assertThat(row.checkNo()).isEqualTo("C1");
                assertThat(row.batchNo()).isNull();
                assertThat(row.items()).isEmpty();
            });
            assertThat(c.handle(c.open().getFirst(), "CLOSE", "知道了").status()).isEqualTo("HANDLED");
        });
    }

    /** 订单页整单退完：没开始的停做、放回库存，做过的不动，钱不再退一次；重发、同一次退款的另一笔先到后到都一样 */
    @Test
    void wholeOrderRefundedInTheOrderCentreStopsOnlyWhatWasNotStarted() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=1,status='MAKING'");
            // 现金那一笔先到，单还没退完
            c.exceptions().recordRefund("E", "S", "SO1", "CASH", 600, 600, "CNY", "SRF-1");
            assertThat(c.open()).hasSize(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");

            for (int i = 0; i < 2; i++) c.refundedWhole("CARD", 3000);
            c.exceptions().stopRefunded(10);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("2");
            assertThat(c.db().queryForObject("SELECT COUNT(*) FROM fnb_kitchen_event WHERE event_type IN "
                    + "('LOSS','RETURN_LOSS')", Integer.class)).as("做过的不动").isZero();
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "2"), Map.entry(ADDON, "2"));
            assertThat(c.ledger().executed).as("钱已经退过了").isEmpty();
            assertThat(c.count("fnb_return")).isEqualTo(1);
            assertThat(c.open()).as("还有一份在做，留最新的一条给店员定").singleElement().satisfies(row -> {
                assertThat(row.refundNo()).isEqualTo("CARD");
                assertThat(row.fullyRefunded()).isTrue();
                assertThat(row.actions()).containsExactly("CLOSE");
                assertThat(row.unfinished()).singleElement().satisfies(task -> {
                    assertThat(task.taskNo()).isEqualTo("T1");
                    assertThat(task.qty()).isEqualByComparingTo("1");
                    assertThat(task.startedQty()).isEqualByComparingTo("1");
                });
            });
            c.act("T1", "READY");
            assertThat(c.exceptions().stopRefunded(10)).as("做好了还没上").isZero();
            c.act("T1", "SERVE");
            assertThat(c.exceptions().stopRefunded(10)).isEqualTo(1);
            assertThat(c.open()).isEmpty();
            assertThat(c.handled()).extracting(ExceptionVO::resolution).containsExactly("AUTO", "AUTO");
            assertThat(c.handled().stream().mapToLong(ExceptionVO::refundMinor).sum()).as("日结照样算得到").isEqualTo(3600);
            assertThat(c.returns().list("E", "S", new ListReq(null, "APPROVED", null, null)).records())
                    .singleElement().satisfies(row -> assertThat(row.origin()).isEqualTo("REFUNDED"));
        });
    }

    /** 店员把在做的那份报损了，异常自己了结；报损不会另外生成一条「缺货没退钱」 */
    @Test
    void disposingWhatIsStillCookingEndsTheException() {
        prepaid(c -> cookingWhenRefunded(c, 3600, "2"));
        settled(false, c -> cookingWhenRefunded(c, 3000, "1"));
        takeaway(c -> cookingWhenRefunded(c, 2000, "1"));
    }

    private static void cookingWhenRefunded(Context c, long amount, String stopped) {
        c.db().update("UPDATE fnb_kitchen_task SET making_qty=1,status='MAKING'");
        c.refundedWhole("CARD", amount);
        assertThat(c.task("T1", "void_qty")).isEqualByComparingTo(stopped);
        assertThat(c.open()).singleElement().satisfies(row -> assertThat(row.unfinished()).hasSize(1));
        assertThat(c.events()).filteredOn("OPENED"::equals).as("只提醒一次").hasSize(1);
        c.exceptions().stopRefunded(10);
        assertThat(c.open()).as("还在做就一直留着").hasSize(1);
        c.act("T1", "LOSS");
        assertThat(c.exceptions().stopRefunded(10)).isEqualTo(1);
        assertThat(c.open()).isEmpty();
        assertThat(c.handled()).singleElement().satisfies(row -> assertThat(row.resolution()).isEqualTo("AUTO"));
    }

    /** 菜都上完了才退整单：没有要定的，照旧不提醒；店员也可以不等，写原因直接结束 */
    @Test
    void servedDishesNeedNobodyAndTheStaffMayEndItAnyTime() {
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=3,ready_qty=3,served_qty=3,status='SERVED'");
            c.refundedWhole("CARD", 3600);
            assertThat(c.open()).isEmpty();
            assertThat(c.events()).doesNotContain("OPENED");
        });
        prepaid(c -> {
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=3,status='MAKING'");
            c.refundedWhole("CARD", 3600);
            assertThat(c.handle(c.open().getFirst(), "CLOSE", "照样送给客人").status()).isEqualTo("HANDLED");
            assertThat(c.exceptions().stopRefunded(10)).isZero();
            assertThat(c.open()).isEmpty();
        });
    }

    /** 缺货退不成的，整单在订单页退完就一并了结；零售问不到时列表照样看得到 */
    @Test
    void openShortageEndsWithTheWholeRefundAndTheListSurvivesRetailBeingDown() {
        prepaid(c -> {
            c.act("T1", "VOID");
            c.ledger().refuse = true;
            c.returns().shortage(SHORT);
            assertThat(c.open()).extracting(ExceptionVO::kind).containsExactly("SHORTAGE_UNREFUNDED");
            c.db().update("UPDATE fnb_kitchen_task SET making_qty=1,status='MAKING'");
            c.refundedWhole("CARD", 3600);
            assertThat(c.open()).extracting(ExceptionVO::kind).containsExactly("REFUNDED_ELSEWHERE");
            c.ledger().down = true;
            assertThat(c.open()).singleElement().satisfies(row -> {
                assertThat(row.fullyRefunded()).isNull();
                assertThat(row.unfinished()).isEmpty();
            });
        });
    }

    /** 事件先于退款入账、零售一时问不到：先提醒店员，恢复任务补停 */
    @Test
    void refundedOrderIsStoppedLaterWhenRetailCouldNotConfirmIt() {
        prepaid(c -> {
            c.exceptions().recordRefund("E", "S", "SO1", "CARD", 3600, 3600, "CNY", "SRF-1");
            c.ledger().down = true;
            assertThatThrownBy(() -> c.exceptions().stopRefunded(10)).isInstanceOf(IllegalStateException.class);
            c.ledger().down = false;
            assertThat(c.exceptions().stopRefunded(10)).as("单还没退完").isZero();
            assertThat(c.open()).hasSize(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");

            c.ledger().orders.put("SO1", "REFUNDED");
            assertThat(c.exceptions().stopRefunded(10)).isEqualTo(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("3");
            assertThat(c.open()).isEmpty();
        });
    }

    /** 停到一半断掉的接着停，不会停两次、放两次 */
    @Test
    void interruptedStopIsFinishedWithoutStoppingTwice() {
        prepaid(c -> {
            c.fault().refused = true;
            c.refundedWhole("CARD", 3600);
            assertThat(c.open()).as("停不了就让店员知道").hasSize(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");
            c.fault().heal();
            assertThat(c.exceptions().stopRefunded(10)).isEqualTo(1);
            assertThat(c.exceptions().stopRefunded(10)).isZero();
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("3");
            assertThat(c.count("fnb_return")).isEqualTo(1);
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "3"), Map.entry(ADDON, "3"));
            assertThat(c.open()).isEmpty();
        });
    }

    /** 店员的退菜还没定案：别的份先停，等它定了再停剩下的 */
    @Test
    void dishWithAnUndecidedReturnWaitsForIt() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.refundedWhole("CARD", 3600);
            assertThat(c.open()).hasSize(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");
            c.reject(asked, "r1");
            assertThat(c.exceptions().stopRefunded(10)).isEqualTo(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("3");
            assertThat(c.open()).isEmpty();
        });
    }

    /** 退菜自己退完整单的不停菜；先直接退了一部分、再由退菜退完的，剩下的要停 */
    @Test
    void ownReturnIsRecognisedByItsNumberAndFinishesAnEarlierDirectRefund() {
        prepaid(c -> {
            c.approve(c.request("k1", "1"), "a1");
            c.ledger().orders.put("SO1", "REFUNDED");
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1200, "CNY", "SRX1");
            assertThat(c.count("fnb_order_exception")).isZero();
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
        });
        prepaid(c -> {
            // 金额和退菜的一样，也按单号认得出是直接退的
            c.approve(c.request("k1", "1"), "a1");
            c.exceptions().recordRefund("E", "S", "SO1", "D1", 1200, 1200, "CNY", "SRF-1");
            assertThat(c.open()).singleElement().satisfies(row -> assertThat(row.refundNo()).isEqualTo("D1"));
            c.ledger().orders.put("SO1", "REFUNDED");
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 3600, "CNY", "SRX1");
            assertThat(c.open()).isEmpty();
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("3");
            assertThat(c.ledger().executed).hasSize(1);
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "3"), Map.entry(ADDON, "3"));
        });
    }

    /** 还没进厨房的整批停掉，「没进厨房」那条也了结；迟到的受理事件不再做出来 */
    @Test
    void refundedBatchThatNeverReachedTheKitchenIsNotCookedLater() {
        uncooked(c -> {
            assertThat(c.open()).singleElement().satisfies(row -> assertThat(row.kind()).isEqualTo("KITCHEN_OVERDUE"));
            c.refundedWhole("CARD", 3600);
            assertThat(c.open()).isEmpty();
            assertThat(released(c)).containsOnly(Map.entry(MAIN, "3"), Map.entry(ADDON, "3"));
            c.kitchen().accepted("E", "S", "B", "EVENT");
            assertThat(c.count("fnb_kitchen_task")).isZero();
            assertThat(c.ledger().executed).isEmpty();
        });
    }

    /** 后付整桌：只停这张单收的那批；没有零售单的批次由餐饮自己放回库存 */
    @Test
    void refundedCheckoutStopsTheDishesItCollected() {
        settled(false, c -> {
            c.refundedWhole("CARD", 3000);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("2");
            org.mockito.Mockito.verify(c.stock()).sync(any());
            assertThat(c.open()).isEmpty();
            assertThat(c.handled()).singleElement().satisfies(row -> assertThat(row.checkNo()).isEqualTo("C1"));
        });
    }

    /** 餐饮自己退菜发起的不算；退款发出去还没记下单号时分不清，先存着再认。 */
    @Test
    void refundStartedByAReturnIsNotAnException() {
        prepaid(c -> {
            var asked = c.request("k1", "1");
            c.ledger().lostReply = true;
            assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1200, "CNY", null);
            c.exceptions().recheckRefunds(10);
            assertThat(c.count("fnb_order_exception WHERE status='CHECKING'")).isEqualTo(1);
            c.approve(asked, "a1");
            // 渠道单号和餐饮记的退款单号不是一回事
            assertThat(c.exceptions().recheckRefunds(10)).isEqualTo(1);
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1200, "CNY", null);
            assertThat(c.open()).isEmpty();
            // 删掉的那行还占着来源编号：重投时就算又分不清，也不再存一行
            c.ledger().down = true;
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1200, "CNY", null);
            c.ledger().down = false;
            assertThat(c.count("fnb_order_exception WHERE source_no='PR-1' AND deleted=1")).isEqualTo(1);
            assertThat(c.count("fnb_order_exception")).isEqualTo(1);
            // 同一张单后来又在订单中心退了 300：只记那 300，再重投也不多记
            for (int i = 0; i < 2; i++) c.exceptions().recordRefund("E", "S", "SO1", "PR-2", 300, 1500, "CNY", null);
            assertThat(c.open()).singleElement().satisfies(row -> assertThat(row.refundMinor()).isEqualTo(300));
        });
        settled(false, c -> {
            c.approve(c.request("k1", "1"), "a1");
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1000, 1000, "CNY", null);
            assertThat(c.open()).isEmpty();
        });
    }

    /** 退菜的退款还没退成，不能先当成退了：它后来失败时没有事件。 */
    @Test
    void directRefundIsNotHiddenByAReturnStillBeingRefunded() {
        // 还在退，订单中心另外退了 500：马上记，退菜失败、退成都不影响
        for (String end : List.of(IndustryOrderRefundPort.FAILED, IndustryOrderRefundPort.SUCCEEDED)) {
            prepaid(c -> {
                c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
                c.approve(c.request("k1", "1"), "a1");
                c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 500, 500, "CNY", null);
                assertThat(c.open()).singleElement().satisfies(row -> {
                    assertThat(row.refundNo()).isEqualTo("DIRECT");
                    assertThat(row.refundMinor()).isEqualTo(500);
                });
                c.ledger().settle(end);
                if (IndustryOrderRefundPort.SUCCEEDED.equals(end))
                    c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1700, "CNY", null);
                assertThat(c.open()).hasSize(1);
            });
        }
        // 零售已判失败、餐饮还没刷新到，店员就在订单中心全退了
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            c.approve(c.request("k1", "1"), "a1");
            c.ledger().settle(IndustryOrderRefundPort.FAILED);
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
            assertThat(c.open()).singleElement()
                    .satisfies(row -> assertThat(row.refundMinor()).isEqualTo(1200));
        });
        // 零售已退成、餐饮还没刷新到：是退菜自己的
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            c.approve(c.request("k1", "1"), "a1");
            c.ledger().settle(IndustryOrderRefundPort.SUCCEEDED);
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1200, "CNY", null);
            assertThat(c.open()).isEmpty();
        });
        // 要去终端刷卡退、还没去的，不会是它
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            c.approve(c.request("k1", "1"), "a1");
            c.ledger().legs("TERMINAL_REQUIRED");
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
            assertThat(c.open()).singleElement()
                    .satisfies(row -> assertThat(row.refundNo()).isEqualTo("DIRECT"));
        });
    }

    /** 终端刷卡退款一直在处理，订单中心又退了一样多：分不清，存着；多久都等，失败了就知道是直接退的。 */
    @Test
    void sameAmountWaitsForTheTerminalAndIsRecordedWhenItFails() {
        prepaid(c -> {
            c.stuckAtTheTerminal();
            assertThat(c.exceptions().recheckRefunds(10)).as("过了重投的时限还在处理，照样等").isZero();
            assertThat(c.open()).isEmpty();
            c.passed(30);
            c.ledger().settle(IndustryOrderRefundPort.FAILED);
            assertThat(c.exceptions().recheckRefunds(10)).isEqualTo(1);
            for (int i = 0; i < 2; i++) {
                c.exceptions().recheckRefunds(10);
                c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
                assertThat(c.open()).singleElement().satisfies(row -> {
                    assertThat(row.refundNo()).isEqualTo("DIRECT");
                    assertThat(row.refundMinor()).isEqualTo(1200);
                });
            }
            assertThat(c.events()).filteredOn("OPENED"::equals).hasSize(1);
        });
    }

    /** 每次核对都会问到支付渠道：越久隔得越开。满 24 小时还没结论的只给平台看，店员看不到也不提醒。 */
    @Test
    void longCheckingAsksLessOftenAndShowsUpForThePlatform() {
        prepaid(c -> {
            c.stuckAtTheTerminal();
            c.passed(-180);
            assertThat(c.asksRetail()).as("前两小时每轮都问").isTrue();
            assertThat(c.asksRetail()).isTrue();
            c.passed(121);
            assertThat(c.asksRetail()).isTrue();
            c.passed(29);
            assertThat(c.asksRetail()).as("两小时后隔 30 分钟").isFalse();
            c.passed(1);
            assertThat(c.asksRetail()).isTrue();
            assertThat(c.exceptions().undecidedRefunds("E", "S")).isEmpty();
            c.passed(24 * 60);
            assertThat(c.asksRetail()).isTrue();
            c.passed(239);
            assertThat(c.asksRetail()).as("满一天后隔 4 小时").isFalse();
            c.passed(1);
            assertThat(c.asksRetail()).isTrue();

            assertThat(c.exceptions().undecidedRefunds("E", "S")).singleElement().satisfies(row -> {
                assertThat(row.storeOrderNo()).isEqualTo("SO1");
                assertThat(row.refundMinor()).isEqualTo(1200);
                assertThat(row.currency()).isEqualTo("CNY");
            });
            assertThat(c.exceptions().undecidedRefunds("E", "OTHER")).isEmpty();
            assertThat(c.open()).isEmpty();
            assertThat(c.events()).doesNotContain("OPENED");
            c.ledger().settle(IndustryOrderRefundPort.FAILED);
            c.passed(240);
            assertThat(c.exceptions().recheckRefunds(10)).isEqualTo(1);
            assertThat(c.exceptions().undecidedRefunds("E", "S")).isEmpty();
            assertThat(c.open()).hasSize(1);
        });
    }

    /** 终端最后退成了：两笔一样多，只知道有一笔是直接退的，记金额、不写单号。先核对还是先收到事件都一样。 */
    @Test
    void sameAmountIsRecordedWithoutANumberWhenTheTerminalSucceeds() {
        for (boolean recheckFirst : List.of(true, false)) {
            prepaid(c -> {
                c.stuckAtTheTerminal();
                c.ledger().settle(IndustryOrderRefundPort.SUCCEEDED);
                if (recheckFirst) c.exceptions().recheckRefunds(10);
                for (int i = 0; i < 2; i++) {
                    c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 2400, "CNY", null);
                    c.exceptions().recheckRefunds(10);
                    c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 1200, 1200, "CNY", null);
                }
                assertThat(c.open()).singleElement().satisfies(row -> {
                    assertThat(row.refundNo()).isNull();
                    assertThat(row.refundMinor()).isEqualTo(1200);
                });
                assertThat(c.count("fnb_order_exception WHERE status='CHECKING' AND deleted=0")).isZero();
            });
        }
    }

    /** 零售问不到时不能丢；问到了，直接退的那笔用自己的单号。退菜那笔的事件先到也一样。 */
    @Test
    void directRefundKeepsItsOwnNumberWhateverArrivesFirst() {
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            c.approve(c.request("k1", "1"), "a1");
            c.ledger().settle(IndustryOrderRefundPort.SUCCEEDED);
            c.ledger().down = true;
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 500, 500, "CNY", null);
            assertThat(c.exceptions().recheckRefunds(10)).isZero();
            c.ledger().down = false;
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1700, "CNY", null);
            for (int i = 0; i < 2; i++) c.exceptions().recheckRefunds(10);
            assertThat(c.open()).singleElement().satisfies(row -> {
                assertThat(row.refundNo()).isEqualTo("DIRECT");
                assertThat(row.refundMinor()).isEqualTo(500);
            });
            assertThat(c.count("fnb_order_exception WHERE status='CHECKING' AND deleted=0")).isZero();
        });
    }

    /** 直接退的那笔事件一直没来：过了重投的时限，按多出来的金额记，不写单号；它后来补投也不再记。 */
    @Test
    void moneyWithoutItsEventIsStillRecordedOnce() {
        prepaid(c -> {
            c.approve(c.request("k1", "1"), "a1");
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 1200, 1700, "CNY", null);
            assertThat(c.exceptions().recheckRefunds(10)).isZero();
            assertThat(c.open()).isEmpty();
            c.wait3h();
            assertThat(c.exceptions().recheckRefunds(10)).isEqualTo(1);
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 500, 500, "CNY", null);
            assertThat(c.open()).singleElement().satisfies(row -> {
                assertThat(row.refundNo()).isNull();
                assertThat(row.refundMinor()).isEqualTo(500);
            });
        });
    }

    /** 混合付款退成一半：只有退成的那一笔是自己的。 */
    @Test
    void onlyTheRefundedPartOfAFailedReturnIsItsOwn() {
        prepaid(c -> {
            c.ledger().outcome = IndustryOrderRefundPort.PROCESSING;
            c.approve(c.request("k1", "1"), "a1");
            c.ledger().halfFailed(700);
            c.exceptions().recordRefund("E", "S", "SO1", "PR-1", 700, 700, "CNY", null);
            assertThat(c.open()).isEmpty();
            c.exceptions().recordRefund("E", "S", "SO1", "DIRECT", 500, 1200, "CNY", null);
            assertThat(c.open()).singleElement()
                    .satisfies(row -> assertThat(row.refundMinor()).isEqualTo(500));
        });
    }

    private static Map<String, String> released(Context c) {
        var result = new HashMap<String, String>();
        c.ledger().releases.getLast().forEach(r ->
                result.put(r.sourceComponentRef(), r.cancelled().stripTrailingZeros().toPlainString()));
        return result;
    }

    /** 已结帐的 2 份里，P1 是赠的、P2 收了 1000 */
    private void halfGifted(Consumer<Context> test) {
        settled(false, c -> {
            for (String portion : List.of("P1", "P2"))
                c.db().update("INSERT INTO fnb_order_line_portion(entity_no,store_no,portion_no,batch_no,food_line_no,"
                        + "check_no,qty,line_amount,currency,status) VALUES('E','S',?,'B','L','C1',1,1000,'CNY','ACTIVE')",
                        portion);
            c.db().update("INSERT INTO fnb_line_gift(entity_no,store_no,gift_no,portion_no,active_portion_no,batch_no,"
                    + "food_line_no,check_no,status) VALUES('E','S','G1','P1','P1','B','L','C1','ACTIVE')");
            c.db().update("UPDATE fnb_settlement SET request_snapshot=?", c.json().writeValueAsString(Map.of(
                    "lines", List.of(snapshotLine("B0", "SKU"), snapshotLine("B", "SKU"), snapshotLine("B", null)),
                    "foodLineNos", List.of("L0", "L", ""), "portionNos", List.of("", "P2", ""))));
            item(c, 21, "B", null, "SKU", 1, 1000);
            test.accept(c);
        });
    }

    /** 没指定就先退收过钱的那份；再退的是赠的，菜停做、不退钱，也不惊动零售 */
    @Test
    void aGiftedPortionIsReturnedWithoutARefund() {
        halfGifted(c -> {
            assertThat(c.approve(c.request("k1", "1"), "a1").refund().amountMinor()).isEqualTo(1000);
            assertThat(c.ledger().executed).hasSize(1);

            var given = c.approve(c.request("k2", "1"), "a2");
            assertThat(given.status()).isEqualTo("CONFIRMED");
            assertThat(given.refund().status()).isEqualTo("SUCCEEDED");
            assertThat(given.refund().amountMinor()).isZero();
            assertThat(c.ledger().executed).as("没有第二笔退款").hasSize(1);
            assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("2");
            assertThat(code(() -> c.request("k3", "1"))).isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
        });
        // 指明退赠的那份，就不会退到收过钱的
        halfGifted(c -> {
            var asked = c.returns().create("E", "S", "CLERK", "B", new CreateReq(0L,
                    List.of(new Line("L", BigDecimal.ONE, null, "P1")), "太咸"), "k1");
            assertThat(c.approve(asked, "a1").refund().amountMinor()).isZero();
            assertThat(c.ledger().executed).isEmpty();
            assertThat(c.approve(c.request("k2", "1"), "a2").refund().amountMinor()).isEqualTo(1000);
        });
    }

    /** 两份各在一桌：C1 那份（P1）收过 1000，C2 那份（P2）还没结 */
    private void onTwoTables(Consumer<Context> test) {
        halfGifted(c -> {
            c.db().update("DELETE FROM fnb_line_gift");
            c.db().update("UPDATE fnb_order_line_portion SET check_no='C2' WHERE portion_no='P2'");
            c.db().update("UPDATE fnb_settlement SET request_snapshot=REPLACE(request_snapshot,'P2','P1')");
            test.accept(c);
        });
    }

    /** 指明退收过钱的那份：只退那份的钱；从没结帐的那桌发起，只退那桌的，不退钱 */
    @Test
    void aPortionIsRefundedOnTheTableThatPaidForIt() {
        onTwoTables(c -> {
            var asked = c.returns().create("E", "S", "CLERK", "B", new CreateReq(0L,
                    List.of(new Line("L", BigDecimal.ONE, null, "P1")), "太咸"), "k1");
            assertThat(c.approve(asked, "a1").refund().amountMinor()).isEqualTo(1000);
            assertThat(c.ledger().executed).hasSize(1);
        });
        onTwoTables(c -> {
            c.returns().create("E", "S", "CLERK", "B", dish("1", "C2"), "k1");
            assertThat(c.db().queryForObject("SELECT request_snapshot FROM fnb_return", String.class))
                    .contains("\"portionNo\":\"P2\"").doesNotContain("\"portionNo\":\"P1\"");
            assertThat(c.ledger().executed).isEmpty();
        });
    }

    private static CreateReq dish(String qty, String checkNo) {
        return new CreateReq(0L, List.of(new Line("L", new BigDecimal(qty), null)), "太咸", checkNo);
    }

    /** 两桌都有份：只退发起的那桌；没说是哪桌的拒绝，不替他挑；另一桌退完了就只剩一桌，不用说 */
    @Test
    void aStaffReturnTakesThePortionOfTheTableItStartedFrom() {
        onTwoTables(c -> {
            assertThat(code(() -> c.request("k1", "1"))).isEqualTo(ErrorCode.FOOD_LINE_SPLIT);
            assertThat(code(() -> c.returns().create("E", "S", "CLERK", "B", dish("2", "C1"), "k2")))
                    .as("这桌只有一份").isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            assertThat(code(() -> c.returns().create("E", "S", "CLERK", "B", dish("1", "C9"), "k3")))
                    .as("这桌没有这道菜").isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            assertThat(c.db().queryForObject("SELECT COUNT(*) FROM fnb_return", Integer.class)).isZero();

            var paid = c.returns().create("E", "S", "CLERK", "B", dish("1", "C1"), "k4");
            assertThat(c.approve(paid, "a1").refund().amountMinor()).isEqualTo(1000);
            c.request("k5", "1");
            assertThat(c.db().queryForObject("SELECT request_snapshot FROM fnb_return ORDER BY id DESC LIMIT 1",
                    String.class)).contains("\"portionNo\":\"P2\"");
            assertThat(c.returns().list("E", "S", new ListReq(null, null, null, null)).records())
                    .as("还在审核中就看得出退的是哪一份").singleElement()
                    .satisfies(r -> assertThat(r.portions()).extracting(PortionReturn::portionNo).containsExactly("P2"));
        });
    }

    /** 批准了但厨房没做成：赠的、收过钱的那份都能接着做，也能撤回；停着时那份被占住，撤回后放出来 */
    @Test
    void aPortionStuckAtTheKitchenContinuesOrIsWithdrawn() {
        for (boolean gifted : List.of(true, false)) {
            Consumer<Consumer<Context>> dish = gifted ? this::halfGifted : this::onTwoTables;
            long money = gifted ? 0 : 1000;
            int refunds = gifted ? 0 : 1;
            var ask = new CreateReq(0L, List.of(new Line("L", BigDecimal.ONE, null, "P1")), "太咸");
            dish.accept(c -> {
                var asked = c.returns().create("E", "S", "CLERK", "B", ask, "k1");
                c.fault().refused = true;
                assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
                assertThat(c.ledger().executed).isEmpty();
                assertThat(code(() -> c.returns().create("E", "S", "CLERK", "B", ask, "k2")))
                        .as("停着时这份被占住").isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
                c.fault().heal();

                var done = c.approve(c.returns().get("E", "S", asked.returnNo()), "a2");
                assertThat(done.status()).isEqualTo("CONFIRMED");
                assertThat(done.refund().amountMinor()).isEqualTo(money);
                c.approvals().recover(10);
                assertThat(c.ledger().executed).hasSize(refunds);
                assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("1");
            });
            dish.accept(c -> {
                var asked = c.returns().create("E", "S", "CLERK", "B", ask, "k1");
                c.fault().refused = true;
                assertThatThrownBy(() -> c.approve(asked, "a1")).isInstanceOf(IllegalStateException.class);
                c.fault().heal();

                assertThat(c.cancel(c.returns().get("E", "S", asked.returnNo()), "c1").status()).isEqualTo("CANCELLED");
                c.approvals().recover(10);
                assertThat(c.ledger().executed).isEmpty();
                assertThat(c.task("T1", "void_qty")).isEqualByComparingTo("0");

                var again = c.returns().create("E", "S", "CLERK", "B", ask, "k2");
                assertThat(c.approve(again, "a2").refund().amountMinor()).isEqualTo(money);
                assertThat(c.ledger().executed).hasSize(refunds);
            });
        }
    }

    /** 顾客只能退自己这桌的那份，别桌的没结帐也不会替他退 */
    @Test
    void aCustomerReturnsOnlyThePortionOnTheirTable() {
        onTwoTables(c -> {
            assertThat(code(() -> c.returns().customerApply(TABLE, new CustomerApplyReq("SES1", "B",
                    List.of(new CustomerLine("SRC", new BigDecimal("2"))), "太咸"), "c1")))
                    .isEqualTo(ErrorCode.FOOD_PORTION_QTY_INVALID);
            c.returns().customerApply(TABLE, new CustomerApplyReq("SES1", "B",
                    List.of(new CustomerLine("SRC", BigDecimal.ONE)), "太咸"), "c2");
            assertThat(c.db().queryForObject("SELECT request_snapshot FROM fnb_return", String.class))
                    .contains("\"portionNo\":\"P1\"");
        });
    }

    private static Map<String, Object> snapshotLine(String batchNo, String skuNo) {
        var line = new HashMap<String, Object>();
        line.put("sourceBatchNo", batchNo);
        line.put("skuNo", skuNo);
        line.put("quantity", 1);
        return line;
    }

    private static Unit unit(String line, String ref, String kind, String sku, String qty) {
        return new Unit(line, ref, kind, "G" + sku, sku, "REV", new BigDecimal(qty), 100L, 300L);
    }

    private static void batch(Context c, String payMode, String check, List<Unit> units) {
        c.db().update("INSERT INTO fnb_order_batch(tenant_no,entity_no,store_no,batch_no,check_no,status,pay_mode,"
                + "fulfillment,buyer_no,party_no,cart_no,cart_version,quote_ref,accepted_at,frozen_request,version,"
                + "deleted) VALUES('MAIN','E','S','B',?,'ACCEPTED',?,'DINE_IN',NULL,'SES1','CART',1,'Q',?,?,0,0)",
                check, payMode, LocalDateTime.of(2026, 12, 22, 12, 0), c.json().writeValueAsString(
                        Map.of("facts", Map.of("payload", Map.of("units", units)))));
    }

    private static void line(Context c, String no, String ref, String sku, String qty) {
        c.db().update("INSERT INTO fnb_order_line(tenant_no,entity_no,food_line_no,batch_no,sku_no,qty,"
                + "source_line_ref,version,deleted) VALUES('MAIN','E',?,'B',?,?,?,0,0)", no, sku, new BigDecimal(qty),
                ref);
    }

    private static void component(Context c, String no, String line, Unit unit) {
        c.db().update("INSERT INTO fnb_order_component(tenant_no,entity_no,component_no,food_line_no,component_kind,"
                + "source_component_ref,sku_no,qty,selection_snapshot,version,deleted) "
                + "VALUES('MAIN','E',?,?,?,?,?,?,?,0,0)", no, line, unit.kind(), unit.componentRef(), unit.skuNo(),
                unit.quantity(), c.json().writeValueAsString(unit));
    }

    private static void binding(Context c) {
        c.db().update("INSERT INTO fnb_core_order_binding(tenant_no,entity_no,binding_no,batch_no,payment_root_no,"
                + "store_order_no,status,version,deleted) VALUES('MAIN','E','BIND','B','PG1','SO1','BOUND',0,0)");
    }

    private static void item(Context c, long id, String batch, String component, String sku, int qty, long amount) {
        c.ledger().items.put(id, new IndustryOrderRefundPort.Item(id, batch, component, sku, qty, 0, 0, 0));
        c.ledger().amounts.put(id, amount);
    }

    private static void task(Context c, String no, String line, String component, String qty, String making,
            String served) {
        c.db().update("INSERT INTO fnb_kitchen_ticket(tenant_no,entity_no,ticket_no,batch_no,kind,status,version,"
                + "deleted) VALUES('MAIN','E','K1','B','MAKE','QUEUED',0,0)");
        c.db().update("INSERT INTO fnb_kitchen_task(tenant_no,entity_no,task_no,ticket_no,food_line_no,component_no,"
                + "station_no,route_version,task_role,status,qty,making_qty,ready_qty,served_qty,void_qty,version,"
                + "deleted) VALUES('MAIN','E',?,'K1',?,?,'ST',1,'MAKE','QUEUED',?,?,0,?,0,0,0)", no, line, component,
                new BigDecimal(qty), new BigDecimal(making), new BigDecimal(served));
    }

    static void create(JdbcTemplate db, Class<?> entity) {
        var table = TableInfoHelper.getTableInfo(entity);
        var columns = new StringBuilder("id BIGINT AUTO_INCREMENT PRIMARY KEY");
        for (var field : table.getFieldList()) {
            Class<?> type = field.getPropertyType();
            String column = field.getColumn();
            columns.append(',').append(column).append(' ').append(
                    type == Long.class || type == Integer.class ? "BIGINT"
                    : type == BigDecimal.class ? "DECIMAL(18,6)"
                    : type == LocalDateTime.class ? "DATETIME(3)"
                    : column.endsWith("_snapshot") || "frozen_request".equals(column) ? "TEXT" : "VARCHAR(255)")
                    .append("tenant_no".equals(column) ? " DEFAULT 'MAIN'"
                            : "deleted".equals(column) || "version".equals(column) || "stock_change_no".equals(column)
                            ? " DEFAULT 0" : "");
        }
        if (entity == FnbReturn.class) columns.append(",UNIQUE(entity_no,store_no,request_key)");
        if (entity == FnbReturnAmendment.class) columns.append(",UNIQUE(entity_no,return_no)");
        db.execute("CREATE TABLE " + table.getTableName() + " (" + columns + ")");
    }

    private static ErrorCode code(Runnable action) {
        try {
            action.run();
        } catch (BizException refused) {
            return refused.errorCode();
        }
        throw new AssertionError("expected BizException");
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }

    private static final class Receipts implements RequestIdempotencyPort {
        private final Map<String, Object> done = new HashMap<>();

        @Override public <T> T execute(String key, String endpoint, String user, Class<T> type, Supplier<T> action) {
            return execute(key, endpoint, user, null, type, action);
        }

        @Override public synchronized <T> T execute(String key, String endpoint, String user, String hash,
                Class<T> type, Supplier<T> action) {
            if (!done.containsKey(key)) done.put(key, action.get());
            return type.cast(done.get(key));
        }

        @Override public <T> Optional<T> findCompleted(String key, String endpoint, String user, String hash,
                Class<T> type) {
            return Optional.ofNullable(type.cast(done.get(key)));
        }
    }
}

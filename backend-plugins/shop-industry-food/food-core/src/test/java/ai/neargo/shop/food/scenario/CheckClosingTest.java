package ai.neargo.shop.food.scenario;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.food.service.DiningOrderService;
import ai.neargo.shop.food.dto.DiningOrderBatchVO;
import ai.neargo.shop.food.service.support.UnsettledOrders;
import ai.neargo.shop.food.service.support.CarryRecheck;
import ai.neargo.shop.food.service.support.OrderRecoveryLease;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.FoodFeatures;
import ai.neargo.shop.food.dto.ActionLogVO;
import ai.neargo.shop.food.dto.CancelCheckReq;
import ai.neargo.shop.food.dto.CheckVO;
import ai.neargo.shop.food.dto.ClearCheckReq;
import ai.neargo.shop.food.dto.OpenCheckReq;
import ai.neargo.shop.food.dto.TableVersionReq;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbLineGift;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderException;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbSettlementItem;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderExceptionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.service.CheckCartService;
import ai.neargo.shop.food.service.CheckService;
import ai.neargo.shop.food.service.impl.CheckServiceImpl;
import ai.neargo.shop.food.service.support.DiningPostpayCheckout;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.OrderExceptionRecords;
import ai.neargo.shop.food.service.support.TableFees;
import ai.neargo.shop.food.service.support.UnfinishedDishes;
import ai.neargo.shop.spi.trade.IndustryOrderPort;

import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 先吃后付的桌收尾：取消开台、作废（TDD-餐饮关台放台作废与改人数）。批次、退菜、结帐单是真实的行，零售应收是假的。 */
class CheckClosingTest extends FoodWriteGuardFixture {
    private record Context(CheckService service, JdbcTemplate db, CheckVO check, Map<String, Retail> retail,
            CheckCartService carts, AtomicReference<Runnable> whileReadingRetail, DiningPostpayCheckout postpay,
            DiningOrderService orders) {
        String no() { return check.checkNo(); }

        void batch(String batch, String status) {
            db.update("INSERT INTO fnb_order_batch(tenant_no,entity_no,store_no,batch_no,check_no,status,pay_mode,fulfillment) "
                    + "VALUES('MAIN','E','A',?,?,?,'POSTPAY','DINE_IN')", batch, no(), status);
        }

        /** 有零售订单的批次：应收、状态由 {@link #retail} 给 */
        void billed(String batch, String status, long owed) {
            batch(batch, "ACCEPTED");
            db.update("INSERT INTO fnb_core_order_binding(tenant_no,entity_no,batch_no,payment_root_no,store_order_no,status) "
                    + "VALUES('MAIN','E',?,?,?,'BOUND')", batch, "O-" + batch, "S-" + batch);
            retail.put("O-" + batch, new Retail(status, owed));
        }

        /** 不欠钱的一道菜（赠送）和它在厨房的任务 */
        void dish(String role, String status) {
            if (retail.isEmpty()) {
                billed("B1", "WAIT_PAY", 0);
                db.update("INSERT INTO fnb_order_line(tenant_no,entity_no,batch_no,food_line_no,source_line_ref,qty) "
                        + "VALUES('MAIN','E','B1','FL1','L1',1)");
            }
            db.update("INSERT INTO fnb_kitchen_task(entity_no,food_line_no,task_no,task_role,status) "
                    + "VALUES('E','FL1',?,?,?)", role, role, status);
        }

        void returned(String number, String batch, String status) {
            db.update("INSERT INTO fnb_return(tenant_no,entity_no,store_no,return_no,batch_no,check_no,status) "
                    + "VALUES('MAIN','E','A',?,?,?,?)", number, batch, no(), status);
        }

        void cart(String cart, String status, int items) {
            db.update("INSERT INTO fnb_check_cart(entity_no,cart_no,check_no,status) VALUES('E',?,?,?)", cart, no(), status);
            for (int i = 0; i < items; i++)
                db.update("INSERT INTO fnb_check_cart_item(entity_no,cart_no) VALUES('E',?)", cart);
        }

        void settlement(String status) {
            db.update("INSERT INTO fnb_settlement(tenant_no,entity_no,store_no,settlement_no,quote_ref,status) "
                    + "VALUES('MAIN','E','A',?,?,?)", "SET-" + status, "CHECK:" + no(), status);
            db.update("INSERT INTO fnb_settlement_item(tenant_no,entity_no,settlement_no,check_no) VALUES('MAIN','E',?,?)",
                    "SET-" + status, no());
        }

        void release() {
            db.update("UPDATE fnb_check SET service_state='RELEASED'");
        }

        ai.neargo.shop.food.dto.OperationVO clear(String key) {
            var tables = service.getCheck("E", "A", no()).occupancies().stream().map(o -> o.occupancyNo()).toList();
            return service.clearCheck("E", "A", no(), "actor", new ClearCheckReq(0L, "客人不吃了", null, tables), key);
        }

        ai.neargo.shop.food.dto.CheckCancelVO cancel(boolean writeOff, String key) {
            return service.cancelCheck("E", "A", no(), "actor", new CancelCheckReq(0L, "跑单", writeOff), key);
        }

        String text(String sql) { return db.queryForObject(sql, String.class); }

        /** 没关掉：帐单、桌台、占用都原样，也没留下操作记录。 */
        void untouched(String serviceState) {
            assertThat(text("SELECT CONCAT(status,':',service_state,':',version) FROM fnb_check")).isEqualTo("OPEN:" + serviceState + ":0");
            assertThat(text("SELECT turnover_state FROM fnb_table")).isEqualTo("IN_USE");
            assertThat(db.queryForObject("SELECT COUNT(*) FROM fnb_table_occupancy WHERE ended_at IS NULL", Integer.class)).isOne();
            assertThat(service.listActions("E", "A", no(), null).records()).extracting(ActionLogVO::action).containsExactly("OPEN_CHECK");
        }

        void finished(String endReason) {
            assertThat(text("SELECT status FROM fnb_check")).isEqualTo("VOIDED");
            assertThat(text("SELECT service_state FROM fnb_check")).isEqualTo("RELEASED");
            assertThat(db.queryForObject("SELECT closed_at IS NOT NULL FROM fnb_check", Boolean.class)).isTrue();
            assertThat(text("SELECT turnover_state FROM fnb_table")).isEqualTo("TO_CLEAN");
            assertThat(db.queryForObject("SELECT ended_at IS NOT NULL FROM fnb_table_occupancy", Boolean.class)).isTrue();
            assertThat(text("SELECT end_reason FROM fnb_table_occupancy")).isEqualTo(endReason);
        }
    }

    private record Retail(String status, long owed) { }

    private void run(Consumer<Context> test) {
        var base = new CheckServiceTest();
        base.run(c -> {
            var f = base.fixture(c, "POSTPAY");
            var db = f.sql();
            var sql = c.getBean("foodSqlSessionTemplate", SqlSessionTemplate.class);
            for (var mapper : List.of(OrderExceptionMapper.class, OrderLinePortionMapper.class, LineGiftMapper.class,
                    OrderBatchMapper.class, OrderLineMapper.class, OrderComponentMapper.class,
                    CoreOrderBindingMapper.class, ReturnMapper.class, ReturnItemMapper.class, SettlementItemMapper.class))
                if (!sql.getConfiguration().hasMapper(mapper)) sql.getConfiguration().addMapper(mapper);
            for (var type : List.of(FnbOrderBatch.class, FnbOrderLine.class, FnbOrderComponent.class,
                    FnbCoreOrderBinding.class, FnbReturn.class, FnbReturnItem.class, FnbSettlement.class,
                    FnbSettlementItem.class, FnbOrderException.class, FnbLineGift.class)) {
                db.execute("DROP TABLE IF EXISTS " + TableInfoHelper.getTableInfo(type).getTableName());
                CartServiceTest.create(db, type);
            }
            for (String table : List.of("fnb_check_batch_membership", "fnb_check_line_membership")) db.execute("DROP TABLE " + table);
            db.execute("CREATE TABLE fnb_check_batch_membership ("
                    + "tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                    + "entity_no VARCHAR(32),check_no VARCHAR(32),batch_no VARCHAR(32),"
                    + "detached_at DATETIME(3),deleted INT DEFAULT 0)");
            PortionTable.create(db);
            db.execute("CREATE TABLE fnb_check_line_membership ("
                    + "tenant_no VARCHAR(32) DEFAULT 'MAIN',entity_no VARCHAR(32),"
                    + "store_no VARCHAR(32) DEFAULT 'A',"
                    + "check_no VARCHAR(32),batch_no VARCHAR(32),"
                    + "active_line_no VARCHAR(32),deleted INT DEFAULT 0)");

            var retail = new ConcurrentHashMap<String, Retail>();
            var hook = new AtomicReference<Runnable>();
            var roots = mock(IndustryOrderPort.class);
            when(roots.getForStore(any(), anyString(), anyString())).thenAnswer(i -> {
                String order = i.getArgument(2);
                var fact = retail.get(order);
                var run = hook.getAndSet(null);
                if (run != null) run.run();
                return new IndustryOrderPort.Result(order, "S" + order.substring(1), "Q", fact.status(), "CNY", 3000L, 1, 3,
                        List.of(), "POSTPAY", "FULFILLING", true, null, fact.owed(), null, null, null);
            });
            var postpay = new DiningPostpayCheckout(sql.getMapper(OrderBatchMapper.class), sql.getMapper(OrderLineMapper.class),
                    sql.getMapper(CoreOrderBindingMapper.class), sql.getMapper(CheckMapper.class),
                    sql.getMapper(SettlementMapper.class), sql.getMapper(SettlementItemMapper.class), () -> roots, () -> null,
                    new ObjectMapper(), Clock.systemUTC(), c.getBean("transactionManager", PlatformTransactionManager.class))
                    .withReturns(sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnMapper.class),
                            sql.getMapper(ReturnItemMapper.class));
            var carts = mock(CheckCartService.class);
            var beans = new DefaultListableBeanFactory();
            beans.registerSingleton("postpay", postpay);
            beans.registerSingleton("carts", carts);
            var service = c.getBean(CheckService.class);
            CheckServiceImpl impl = AopTestUtils.getUltimateTargetObject(service);
            impl.setPostpay(beans.getBeanProvider(DiningPostpayCheckout.class));
            impl.setCarts(beans.getBeanProvider(CheckCartService.class));
            var orders = mock(DiningOrderService.class);
            var batches = sql.getMapper(OrderBatchMapper.class);
            impl.setUnsettledOrders(new UnsettledOrders(batches, new CarryRecheck(batches, new OrderRecoveryLease(batches,
                    c.getBean("transactionManager", PlatformTransactionManager.class)), () -> orders, Clock.systemUTC()),
                    Duration.ofMillis(500)));
            var json = new ObjectMapper();
            var manager = c.getBean("transactionManager", PlatformTransactionManager.class);
            impl.setUnfinished(new UnfinishedDishes(sql.getMapper(CheckMapper.class),
                    new FoodIndustryOperationsMapper(db.getDataSource()), sql.getMapper(ReturnItemMapper.class),
                    new LinePortions(sql.getMapper(OrderLinePortionMapper.class), sql.getMapper(LineGiftMapper.class),
                            sql.getMapper(ReturnMapper.class), json),
                    new OrderExceptionRecords(sql.getMapper(OrderExceptionMapper.class),
                            sql.getMapper(OrderBatchMapper.class), (event, options) -> null, json, Clock.systemUTC(),
                            manager)));
            impl.setServiceForms(new FoodBusinessOperationsMapper(db.getDataSource(), db.getDataSource(),
                    db.getDataSource(), FoodFeatures.of(new MockEnvironment())));
            db.execute("CREATE TABLE IF NOT EXISTS fnb_kitchen_task (tenant_no VARCHAR(32) DEFAULT 'MAIN',"
                    + "entity_no VARCHAR(32),food_line_no VARCHAR(32),task_no VARCHAR(32),station_no VARCHAR(32),"
                    + "component_no VARCHAR(32),task_part_key VARCHAR(96),qty INT,"
                    + "task_role VARCHAR(32),status VARCHAR(32),version BIGINT DEFAULT 0,deleted INT DEFAULT 0)");
            var table = base.table(c, "T1");
            var check = service.openCheck("E", "A", "actor", new OpenCheckReq(List.of(table.tableNo()), 2, "POSTPAY", null,
                    List.of(new TableVersionReq(table.tableNo(), table.version())), "EXCLUSIVE", List.of(), null), "open").check();
            test.accept(new Context(service, db, check, retail, carts, hook, postpay, orders));
        });
    }

    /** 菜全退光、整批撤光：能取消开台，桌台待清，占用有结束原因，重放同一结果。 */
    @Test void aTableWhoseDishesWereAllReturnedCanBeClosed() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 0);
            t.returned("R1", "B1", "APPROVED");
            t.returned("R2", "B1", "REJECTED");
            t.batch("B2", "CANCELLED");
            t.batch("B3", "FAILED");
            t.settlement("CANCELLED");
            t.cart("EMPTY", "OPEN", 0);
            var done = t.clear("clear");
            t.finished("CLEARED");
            verify(t.carts()).closeCheckCarts("E", "A", t.no(), "actor");
            assertThat(t.service().clearCheck("E", "A", t.no(), "actor", new ClearCheckReq(0L, "客人不吃了", null,
                    List.of(t.text("SELECT occupancy_no FROM fnb_table_occupancy"))), "clear")).isEqualTo(done);
            verify(t.carts(), atLeastOnce()).closeCheckCarts("E", "A", t.no(), "actor");
        });
    }

    /** 菜全赠送、一分不欠，厨房还没做完的不能取消开台，哪一步都不行；都上了或退了才能。 */
    @Test void dishesTheKitchenHasNotFinishedKeepTheTableOpen() {
        for (String status : List.of("HELD", "QUEUED", "MAKING", "READY")) run(t -> {
            t.dish("MAKE", "SERVED");
            t.dish("PACK", status);
            DiningSessionTest.code(() -> t.clear(status), ErrorCode.FOOD_DISHES_UNFINISHED);
            t.untouched("OPEN");
            t.db().update("UPDATE fnb_kitchen_task SET status='VOIDED' WHERE task_role='PACK'");
            t.clear("done");
            t.finished("CLEARED");
        });
        run(t -> {
            // 算完欠款之后又回到厨房
            t.dish("MAKE", "SERVED");
            t.whileReadingRetail().set(() -> t.db().update("UPDATE fnb_kitchen_task SET status='QUEUED'"));
            DiningSessionTest.code(() -> t.clear("race"), ErrorCode.FOOD_DISHES_UNFINISHED);
            t.untouched("OPEN");
        });
    }

    /** 受理了、还没进厨房的也没做完；整道退了、店员处理成不用做、单子没受理的不算。 */
    @Test void dishesNotYetSentToTheKitchenKeepTheTableOpen() {
        Map<String, Consumer<Context>> settled = Map.of(
                "整道退了", t -> {
                    t.returned("R1", "B1", "APPROVED");
                    t.db().update("UPDATE fnb_return SET kitchen_status='HANDLED'");
                    t.db().update("INSERT INTO fnb_return_item(tenant_no,entity_no,return_no,food_line_no,qty,"
                            + "kitchen_disposition) VALUES('MAIN','E','R1','FL1',1,'CANCEL')");
                },
                "已口头通知厨房", t -> t.db().update("INSERT INTO fnb_order_exception(tenant_no,entity_no,store_no,"
                        + "exception_no,kind,source_no,batch_no,status,resolution) VALUES('MAIN','E','A','EX1',"
                        + "'KITCHEN_OVERDUE','B1','B1','HANDLED','COOKED')"),
                "被拒的单", t -> t.db().update("UPDATE fnb_order_batch SET status='FAILED'"));
        settled.forEach((name, settle) -> run(t -> {
            t.dish("MAKE", "QUEUED");
            t.db().update("DELETE FROM fnb_kitchen_task");
            DiningSessionTest.code(() -> t.clear(name), ErrorCode.FOOD_DISHES_UNFINISHED);
            t.untouched("OPEN");
            settle.accept(t);
            t.clear("done");
            t.finished("CLEARED");
        }));
    }

    /** 空车、关了的车不挡；车里有菜、正在提交、状态不明的挡。 */
    @Test void onlyCartsWithSomethingInThemBlockClosing() {
        run(t -> {
            t.cart("EMPTY", "OPEN", 0);
            t.cart("DONE", "CLOSED", 2);
            t.cart("MOVED", "ARCHIVED", 1);
            t.cart("FULL", "OPEN", 1);
            DiningSessionTest.code(() -> t.clear("full"), ErrorCode.CONFLICT);
            t.db().update("DELETE FROM fnb_check_cart WHERE cart_no='FULL'");
            t.cart("SENDING", "SUBMITTING", 0);
            DiningSessionTest.code(() -> t.clear("sending"), ErrorCode.CONFLICT);
            t.untouched("OPEN");
            t.db().update("DELETE FROM fnb_check_cart WHERE cart_no='SENDING'");
            t.clear("clear");
            t.finished("CLEARED");
        });
    }

    /** 说不清或还有钱没收：取消开台一律拒绝，什么都不改。 */
    @Test void moneyOrUnsettledWorkKeepsTheTableOpen() {
        Map<String, Consumer<Context>> cases = Map.of(
                "还有应收", t -> t.billed("B1", "WAIT_PAY", 1500),
                "单独付清过", t -> t.billed("B1", "PAID", 900),
                "批次没落定", t -> t.batch("B1", "PLACING"),
                "批次状态不明", t -> t.batch("B1", null),
                "先付批次", t -> { t.billed("B1", "WAIT_PAY", 0); t.db().update("UPDATE fnb_order_batch SET pay_mode='PREPAY'"); },
                "正在结帐", t -> { t.billed("B1", "WAIT_PAY", 0); t.settlement("COLLECTING"); },
                "结过帐", t -> { t.billed("B1", "WAIT_PAY", 0); t.settlement("SETTLED"); });
        cases.forEach((name, prepare) -> run(t -> {
            prepare.accept(t);
            DiningSessionTest.code(() -> t.clear(name), ErrorCode.CONFLICT);
            t.untouched("OPEN");
        }));
        for (String status : FnbReturn.UNSETTLED) run(t -> {
            t.billed("B1", "WAIT_PAY", 0);
            t.returned("R1", "B1", status);
            DiningSessionTest.code(() -> t.clear("return"), ErrorCode.FOOD_RETURN_PENDING);
            t.untouched("OPEN");
        });
    }

    /** 送单没回应：批次结果不明、车锁着。{@code landed} 是补查时零售给出的结局 */
    private static void unanswered(Context t, Runnable landed) {
        t.batch("B1", "UNKNOWN");
        t.db().update("UPDATE fnb_order_batch SET cart_no='SENT',cart_version=1");
        t.cart("SENT", "SUBMITTING", 1);
        t.db().update("UPDATE fnb_check_cart SET version=1,updated_by='actor'");
        when(t.orders().recoverOriginal("E", "A", "B1")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            landed.run();
            var seen = mock(DiningOrderBatchVO.class);
            when(seen.status()).thenReturn(t.text("SELECT status FROM fnb_order_batch"));
            return seen;
        });
    }

    /** 落定成失败时程序的收尾：批次作废，车重开、版本加一，菜还在车里 */
    private static void failed(Context t) {
        t.db().update("UPDATE fnb_order_batch SET status='FAILED'");
        t.db().update("UPDATE fnb_check_cart SET status='OPEN',version=2,updated_by='SYSTEM'");
    }

    private static void refused(Runnable work, String reason) {
        assertThatThrownBy(work::run).isInstanceOfSatisfying(BizException.class, e -> {
            assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT);
            assertThat(e).isInstanceOfSatisfying(BizDetailedException.class,
                    d -> assertThat(d.details()).isEqualTo(Map.of("reason", reason)));
        });
    }

    /** 送单其实没成：取消开桌时补查一次就清楚了，桌子能空出来；别处已查清的也一样 */
    @Test void clearingSettlesAnOrderThatNeverReachedTheStore() {
        run(t -> {
            unanswered(t, () -> failed(t));
            t.clear("clear");
            t.finished("CLEARED");
            verify(t.carts()).closeCheckCarts("E", "A", t.no(), "actor");
        });
        run(t -> {
            unanswered(t, () -> { });
            failed(t);
            t.clear("clear");
            t.finished("CLEARED");
        });
        run(t -> {
            unanswered(t, () -> { });
            failed(t);
            // 有人又动过这辆车：里面的菜是新点的
            t.db().update("UPDATE fnb_check_cart SET version=3,updated_by='actor'");
            refused(() -> t.clear("edited"), "CART_NOT_EMPTY");
            t.untouched("OPEN");
        });
    }

    /** 送单其实成了：桌上有菜，说的是有菜，不是没落定 */
    @Test void clearingFindsTheOrderWasPlaced() {
        run(t -> {
            unanswered(t, () -> {
                t.db().update("INSERT INTO fnb_core_order_binding(tenant_no,entity_no,batch_no,payment_root_no,"
                        + "store_order_no,status) VALUES('MAIN','E','B1','O-B1','S-B1','BOUND')");
                t.retail().put("O-B1", new Retail("WAIT_PAY", 1500));
                t.db().update("UPDATE fnb_order_batch SET status='ACCEPTED'");
                t.db().update("UPDATE fnb_check_cart SET status='CLOSED'");
            });
            refused(() -> t.clear("clear"), "ORDERED");
            t.untouched("OPEN");
        });
    }

    /** 还是查不清：照旧拒绝，说明原因；零售不回话不能把人拖住 */
    @Test void anOrderStillUnclearKeepsTheTableOpenAndSaysSo() {
        run(t -> {
            unanswered(t, () -> { });
            refused(() -> t.clear("unknown"), "ORDER_UNSETTLED");
            t.untouched("OPEN");
        });
        run(t -> {
            unanswered(t, () -> { throw new IllegalStateException("零售不通"); });
            refused(() -> t.clear("down"), "ORDER_UNSETTLED");
            t.untouched("OPEN");
        });
        run(t -> {
            var release = new CountDownLatch(1);
            unanswered(t, () -> {
                try {
                    release.await();
                } catch (InterruptedException stopped) {
                    throw new IllegalStateException(stopped);
                }
            });
            try {
                assertTimeoutPreemptively(Duration.ofSeconds(4),
                        () -> refused(() -> t.clear("slow"), "ORDER_UNSETTLED"));
            } finally {
                release.countDown();
            }
            t.untouched("OPEN");
        });
    }

    /** 帐单版本变了是另一回事，也不用去问零售 */
    @Test void aChangedCheckIsToldApartFromAnUnsettledOrder() {
        run(t -> {
            unanswered(t, () -> failed(t));
            t.db().update("UPDATE fnb_check SET version=1");
            refused(() -> t.clear("stale"), "CHECK_CHANGED");
            verifyNoInteractions(t.orders());
        });
    }

    /** 其余拒绝各有原因 */
    @Test void everyOtherRefusalSaysWhy() {
        Map<Consumer<Context>, String> cases = Map.of(
                t -> t.billed("B1", "WAIT_PAY", 1500), "ORDERED",
                t -> { t.billed("B1", "WAIT_PAY", 0); t.db().update("UPDATE fnb_order_batch SET pay_mode='PREPAY'"); }, "ORDERED",
                t -> t.billed("B1", "PAID", 900), "CHECKOUT",
                t -> { t.billed("B1", "WAIT_PAY", 0); t.settlement("SETTLED"); }, "CHECKOUT",
                t -> t.db().update("UPDATE fnb_check SET status='SETTLING'"), "CHECKOUT",
                t -> t.db().update("UPDATE fnb_check SET service_state='RELEASED'"), "CHECK_CLOSED",
                t -> t.cart("FULL", "OPEN", 1), "CART_NOT_EMPTY",
                t -> t.cart("SENDING", "SUBMITTING", 1), "ORDER_UNSETTLED",
                t -> { t.billed("B1", "WAIT_PAY", 0); t.whileReadingRetail().set(() -> t.billed("B2", "WAIT_PAY", 1500)); },
                "CHECK_CHANGED");
        cases.forEach((prepare, reason) -> run(t -> {
            prepare.accept(t);
            refused(() -> t.clear(reason), reason);
        }));
    }

    /** 桌上有没落定的点菜，列表与详情标出来；落定了就不出现 */
    @Test void aTableWithAnUnsettledOrderIsMarked() {
        run(t -> {
            assertThat(t.service().getCheck("E", "A", t.no()).check().orderUnsettled()).isNull();
            unanswered(t, () -> { });
            assertThat(t.service().getCheck("E", "A", t.no()).check().orderUnsettled()).isTrue();
            assertThat(t.service().listChecks("E", "A", null).records()).singleElement()
                    .extracting(CheckVO::orderUnsettled).isEqualTo(true);
            failed(t);
            assertThat(t.service().listChecks("E", "A", null).records()).singleElement()
                    .extracting(CheckVO::orderUnsettled).isNull();
        });
    }

    /** 别桌移进来的批次也算这桌的钱。 */
    @Test void aBatchMovedInCountsAsMoneyOwed() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 1500);
            t.db().update("UPDATE fnb_order_batch SET check_no='OTHER'");
            t.db().update("INSERT INTO fnb_order_line(tenant_no,entity_no,batch_no,food_line_no) VALUES('MAIN','E','B1','L1')");
            t.db().update("INSERT INTO fnb_check_batch_membership(entity_no,check_no,batch_no) VALUES('E',?,'B1')", t.no());
            DiningSessionTest.code(() -> t.clear("moved"), ErrorCode.CONFLICT);
            t.untouched("OPEN");
        });
    }

    /** 菜都移走的桌能取消开台；只移走一部分的，剩下的还是欠款。 */
    @Test void onlyATableWithNothingLeftCanBeCleared() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 1500);
            t.db().update("INSERT INTO fnb_check_batch_membership(entity_no,check_no,batch_no) VALUES('E','OTHER','B1')");
            t.clear("all-moved");
            t.finished("CLEARED");
        });
        run(t -> {
            t.billed("B1", "WAIT_PAY", 1500);
            t.db().update("INSERT INTO fnb_order_line(tenant_no,entity_no,batch_no,food_line_no,source_line_ref,qty) "
                    + "VALUES('MAIN','E','B1','FL1','L1',1),('MAIN','E','B1','FL2','L2',1)");
            t.db().update("INSERT INTO fnb_check_line_membership(entity_no,check_no,batch_no,active_line_no) VALUES('E','OTHER','B1','FL2')");
            DiningSessionTest.code(() -> t.clear("part-moved"), ErrorCode.CONFLICT);
            t.untouched("OPEN");
        });
    }

    /** 算完欠款到锁住帐单之间又受理了一批：不能按旧数字关掉或作废。 */
    @Test void aBatchAcceptedWhileReadingTheBillStopsTheClose() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 0);
            t.whileReadingRetail().set(() -> t.billed("B2", "WAIT_PAY", 1500));
            DiningSessionTest.code(() -> t.clear("race"), ErrorCode.CONFLICT);
            t.untouched("OPEN");
        });
        run(t -> {
            t.billed("B1", "WAIT_PAY", 0);
            t.release();
            t.whileReadingRetail().set(() -> t.billed("B2", "WAIT_PAY", 1500));
            DiningSessionTest.code(() -> t.cancel(false, "race"), ErrorCode.CONFLICT);
            t.untouched("RELEASED");
        });
    }

    /** 附加费的设置坏了：照样能作废，没收的只记菜钱，并标明附加费未知；菜钱是 0 也要写明不收 */
    @Test void writingOffWithoutKnowingTheFeesSaysSo() {
        for (long dishes : List.of(1500L, 0L)) run(t -> {
            t.postpay().withTableFees(mock(TableFees.class, call -> {
                throw BizException.of(ErrorCode.FOOD_TABLE_FEE_INVALID);
            }));
            t.billed("B1", "WAIT_PAY", dishes);
            t.release();
            DiningSessionTest.code(() -> t.cancel(false, "plain"), ErrorCode.CONFLICT);
            t.untouched("RELEASED");
            var done = t.cancel(true, "off");
            assertThat(done.unpaidMinor()).isEqualTo(dishes);
            assertThat(done.feesUnknown()).isTrue();
            var log = t.service().listActions("E", "A", t.no(), null).records().stream()
                    .filter(a -> "CANCEL".equals(a.action())).findFirst().orElseThrow();
            assertThat(log.unpaidMinor()).isEqualTo(dishes);
            assertThat(log.feesUnknown()).isTrue();
            assertThat(t.cancel(true, "off")).as("重放").isEqualTo(done);
        });
    }

    /** 放台后有欠款：要写明按坏帐作废，欠款、原因、操作人都留下，不当成没有欠款。 */
    @Test void writingOffAReleasedCheckKeepsTheUnpaidAmount() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 1500);
            t.billed("B2", "WAIT_PAY", 700);
            t.returned("R1", "B1", "APPROVED");
            DiningSessionTest.code(() -> t.cancel(true, "seated"), ErrorCode.CONFLICT);
            t.untouched("OPEN");
            t.release();
            DiningSessionTest.code(() -> t.cancel(false, "plain"), ErrorCode.CONFLICT);
            t.untouched("RELEASED");
            var done = t.cancel(true, "off");
            assertThat(done.unpaidMinor()).isEqualTo(2200);
            assertThat(done.currency()).isEqualTo("CNY");
            t.finished("RELEASED");
            verify(t.carts()).closeCheckCarts("E", "A", t.no(), "actor");
            var log = t.service().listActions("E", "A", t.no(), null).records().stream()
                    .filter(a -> "CANCEL".equals(a.action())).findFirst().orElseThrow();
            assertThat(log.unpaidMinor()).isEqualTo(2200);
            assertThat(log.currency()).isEqualTo("CNY");
            assertThat(log.reason()).isEqualTo("跑单");
            assertThat(log.actorRef()).isEqualTo("actor");
            // 重放回原结果；换键再作废是冲突
            t.retail().clear();
            assertThat(t.cancel(true, "off")).isEqualTo(done);
            DiningSessionTest.code(() -> t.cancel(true, "again"), ErrorCode.CONFLICT);
        });
    }

    /** 放台后没结的帐单带放台前的桌、时间、原因、欠款；客人还在、已作废的都不带 */
    @Test void aReleasedUnpaidCheckTellsWhereWhenWhyAndHowMuch() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 1500);
            t.billed("B2", "WAIT_PAY", 700);
            assertThat(shown(t)).isEqualTo(t.check());
            var before = java.time.Instant.now().minusSeconds(1);
            released(t, "RELEASED");
            var row = shown(t);
            // 拼桌的两张都给；早先换走的不给
            assertThat(row.releasedTableNos()).hasSize(2).contains("T-JOINED").doesNotContain("T-OLD");
            assertThat(row.releasedAt()).isBetween(before, java.time.Instant.now().plusSeconds(1));
            assertThat(row.releaseReason()).isEqualTo("客人先走");
            assertThat(row.owedMinor()).isEqualTo(2200);
            assertThat(row.owedCurrency()).isEqualTo("CNY");
            assertThat(row.tableNos()).isEmpty();
            // 退菜没批完、零售问不到：说不清就不给，不能当成不欠
            t.returned("R1", "B1", "BUSINESS_REQUESTED");
            assertThat(shown(t).owedMinor()).isNull();
            assertThat(shown(t).releaseReason()).isEqualTo("客人先走");
            t.db().update("DELETE FROM fnb_return");
            t.whileReadingRetail().set(() -> { throw new IllegalStateException("down"); });
            assertThat(t.service().getCheck("E", "A", t.no()).check().owedMinor()).isNull();
            t.cancel(true, "off");
            assertThat(shown(t).releasedAt()).isNull();
            assertThat(shown(t).owedMinor()).isNull();
        });
        // 放台后中断、由补做扫描结束的占用记成 CLEARED，桌号照样要有；全退光的欠 0
        run(t -> {
            t.billed("B1", "WAIT_PAY", 0);
            released(t, "CLEARED");
            assertThat(shown(t).releasedTableNos()).hasSize(2);
            assertThat(shown(t).owedMinor()).isZero();
        });
    }

    /** 几张帐单一起算，每张只算自己的；一张说不清不影响别张 */
    @Test void severalReleasedChecksAreEachChargedTheirOwnDishes() {
        run(t -> {
            t.billed("B1", "WAIT_PAY", 1500);
            t.db().update("INSERT INTO fnb_check(entity_no,store_no,check_no,business_date,status,service_state,pay_mode,party_size,"
                    + "opened_at,version,deleted) SELECT entity_no,store_no,'C-OTHER',business_date,status,'RELEASED',pay_mode,party_size,"
                    + "opened_at,0,0 FROM fnb_check");
            t.db().update("INSERT INTO fnb_check(entity_no,store_no,check_no,business_date,status,service_state,pay_mode,party_size,"
                    + "opened_at,version,deleted) SELECT entity_no,store_no,'C-UNCLEAR',business_date,status,'RELEASED',pay_mode,"
                    + "party_size,opened_at,0,0 FROM fnb_check WHERE check_no='C-OTHER'");
            t.billed("B2", "WAIT_PAY", 700);
            t.db().update("UPDATE fnb_order_batch SET check_no='C-OTHER' WHERE batch_no='B2'");
            t.batch("B3", "PLACING");
            t.db().update("UPDATE fnb_order_batch SET check_no='C-UNCLEAR' WHERE batch_no='B3'");
            t.release();
            var owed = new java.util.HashMap<String, Long>();
            t.service().listChecks("E", "A", null).records().forEach(c -> owed.put(c.checkNo(), c.owedMinor()));
            assertThat(owed).containsEntry(t.no(), 1500L).containsEntry("C-OTHER", 700L).containsEntry("C-UNCLEAR", null);
        });
    }

    /** 列表和单张给的要一样 */
    private static CheckVO shown(Context t) {
        var listed = t.service().listChecks("E", "A", null).records().getFirst();
        assertThat(t.service().getCheck("E", "A", t.no()).check()).isEqualTo(listed);
        return listed;
    }

    /** 放台留下的行：操作记录、结束了的占用（拼桌两张、早先换走的一张） */
    private static void released(Context t, String endReason) {
        t.release();
        t.db().update("INSERT INTO fnb_operation_receipt(entity_no,store_no,operation_no,object_type,object_no,action,operator_no,"
                + "reason,request_no,result_hash,created_at,deleted) VALUES('E','A','REL','CHECK',?,'CHECK_SERVICE_RELEASE','actor',"
                + "'客人先走','rel','h',?,0)", t.no(), java.time.LocalDateTime.now());
        var utc = java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).plusSeconds(1);
        t.db().update("UPDATE fnb_table_occupancy SET ended_at=?,end_reason=?", utc, endReason);
        for (var past : Map.of("T-JOINED", endReason, "T-OLD", "MOVED").entrySet())
            t.db().update("INSERT INTO fnb_table_occupancy(entity_no,occupancy_no,table_no,check_no,source_kind,source_no,seats,"
                    + "started_at,ended_at,end_reason,sharing_mode,version,deleted) SELECT entity_no,?,?,check_no,source_kind,"
                    + "source_no,seats,started_at,ended_at,?,sharing_mode,version,deleted FROM fnb_table_occupancy"
                    + " WHERE table_no NOT IN ('T-JOINED','T-OLD')", "O" + past.getKey(), past.getKey(), past.getValue());
    }

    /** 放台后不欠钱（没点过菜、全退光）：不用坏帐确认，欠款记 0。 */
    @Test void aReleasedCheckOwingNothingIsCancelledWithoutWriteOff() {
        for (boolean ordered : List.of(false, true)) run(t -> {
            if (ordered) t.billed("B1", "WAIT_PAY", 0);
            t.release();
            var done = t.cancel(false, "off");
            assertThat(done.unpaidMinor()).isZero();
            t.finished("RELEASED");
        });
    }

    /** 收过钱、正在结帐、退菜没批完的，勾了坏帐也不能作废。 */
    @Test void writeOffNeverCoversMoneyTakenOrAnOpenReturn() {
        run(t -> {
            t.billed("B1", "PAID", 900);
            t.release();
            DiningSessionTest.code(() -> t.cancel(true, "paid"), ErrorCode.CONFLICT);
            t.untouched("RELEASED");
        });
        run(t -> {
            t.billed("B1", "WAIT_PAY", 900);
            t.settlement("COLLECTING");
            t.release();
            DiningSessionTest.code(() -> t.cancel(true, "collecting"), ErrorCode.CONFLICT);
            t.untouched("RELEASED");
        });
        run(t -> {
            t.billed("B1", "WAIT_PAY", 900);
            t.returned("R1", "B1", "BUSINESS_REQUESTED");
            t.release();
            DiningSessionTest.code(() -> t.cancel(true, "return"), ErrorCode.FOOD_RETURN_PENDING);
            t.untouched("RELEASED");
            verify(t.carts(), never()).closeCheckCarts(any(), any(), any(), any());
        });
    }
}

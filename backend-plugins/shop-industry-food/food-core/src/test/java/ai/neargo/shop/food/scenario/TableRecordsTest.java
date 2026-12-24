package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.InstanceOfAssertFactories.LIST;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.TableCommands.RecordList;
import ai.neargo.shop.food.dto.TableRecordVO;
import ai.neargo.shop.food.entity.*;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.*;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.support.ManualDiscounts;
import ai.neargo.shop.food.service.support.TableOccupancyOperations;
import ai.neargo.shop.food.service.support.TableRecords;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Actor;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;

import org.h2.util.DateTimeUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 整桌操作记录（TDD-餐饮整桌操作记录与取消结帐提醒 §2），真实的查询与表（H2）。固定在台北时区跑：
 * 有的表按本机时区写、有的按 UTC 写，换算漏一处就会错开 8 小时。
 */
class TableRecordsTest extends FoodWriteGuardFixture {
    private static final Instant T0 = Instant.parse("2026-12-23T04:00:00Z");
    private static final ZoneId HERE = ZoneId.of("Asia/Taipei");
    private TimeZone machine;

    @BeforeEach void outsideUtc() {
        machine = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(HERE));
        // H2 把时区缓存在进程里，不清会带到后面的测试类
        DateTimeUtils.resetCalendar();
    }

    @AfterEach void restore() {
        TimeZone.setDefault(machine);
        // H2 把时区缓存在进程里，不清会带到后面的测试类
        DateTimeUtils.resetCalendar();
    }

    /** 零售回的每张单怎么结束的；空 = 查不到，{@code null} = 零售没接上 */
    private List<Closing> closings = List.of();
    private final List<List<String>> asked = new ArrayList<>();

    private record Context(TableRecords records, JdbcTemplate sql) {
        List<TableRecordVO> check(String no) {
            return records.list("E", "S", new RecordList(no, null, null, 1, 100)).records();
        }

        List<TableRecordVO> batch(String no) {
            return records.list("E", "S", new RecordList(null, no, null, 1, 100)).records();
        }

        void insert(String table, String columns, Object... values) {
            sql.update("INSERT INTO " + table + "(entity_no," + columns + ") VALUES('E',"
                    + Stream.of(values).map(v -> "?").collect(Collectors.joining(",")) + ")", values);
        }

        void receipt(String no, String type, String object, String action, String actor, String reason,
                LocalDateTime at) {
            insert("fnb_operation_receipt", "store_no,operation_no,object_type,object_no,action,operator_no,reason,"
                    + "created_at", "S", no, type, object, action, actor, reason, at);
        }

        void check(String no, String table, int minute) {
            insert("fnb_check", "check_no,store_no,status", no, "S", "OPEN");
            stay("O" + no, table, "CHECK", null, no, minute, null);
        }

        void stay(String no, String table, String kind, String source, String check, int from, Integer to) {
            insert("fnb_table_occupancy", "occupancy_no,table_no,source_kind,source_no,check_no,started_at,ended_at",
                    no, table, kind, source, check, utc(from), to == null ? null : utc(to));
        }

        void order(String batch, String check, String mode, String table, int minute, String... dishes) {
            var lines = Stream.of(dishes).map(d -> "{\"sourceLineRef\":\"R" + d + "\",\"menuNo\":\"M\",\"menuItemNo\":\""
                    + d + "\",\"qty\":1}").collect(Collectors.joining(","));
            var names = Stream.of(dishes).map(d -> "{\"menuNo\":\"M\",\"menuItemNo\":\"" + d + "\",\"title\":\"菜" + d
                    + "\"}").collect(Collectors.joining(","));
            insert("fnb_order_batch", "batch_no,store_no,check_no,table_no,status,pay_mode,fulfillment,actor_realm,"
                            + "operator_no,buyer_no,cart_no,created_at,accepted_at,frozen_request",
                    batch, "S", check, table, "ACCEPTED", mode, "DINE_IN", "MERCHANT", "U1", "BUYER", "CART" + batch,
                    utc(minute), utc(minute + 1),
                    "{\"quote\":{\"currency\":\"TWD\",\"totals\":{\"receivableMinor\":5000}},\"facts\":{\"payload\":"
                            + "{\"cart\":{\"lines\":[" + lines + "]},\"composition\":{\"items\":[" + names + "]}}}}");
            for (var dish : dishes)
                insert("fnb_order_line", "food_line_no,batch_no,source_line_ref,qty", dish, batch, "R" + dish,
                        BigDecimal.ONE);
        }

        void cooked(String dish, String action, String actor, int minute) {
            if (sql.queryForObject("SELECT COUNT(*) FROM fnb_kitchen_task WHERE task_no=?", Long.class, "K" + dish) == 0)
                insert("fnb_kitchen_task", "task_no,food_line_no", "K" + dish, dish);
            insert("fnb_kitchen_event", "event_no,task_no,event_type,qty,created_by,created_at", "KE" + dish + action,
                    "K" + dish, action, BigDecimal.ONE, actor, utc(minute));
        }

        void task(String no, String ticket, String dish) {
            insert("fnb_kitchen_task", "task_no,ticket_no,food_line_no", no, ticket, dish);
        }

        void event(String task, String action, int minute) {
            insert("fnb_kitchen_event", "event_no,task_no,event_type,qty,created_by,created_at", "KE" + task + action,
                    task, action, BigDecimal.ONE, "U3", utc(minute));
        }

        void movedLine(String op, String batch, String dish, String to, boolean active, int minute) {
            insert("fnb_check_line_membership", "store_no,membership_no,check_no,batch_no,food_line_no,active_line_no,"
                            + "qty,unit,operation_no,attached_at,detached_at,created_by", "S", "M" + op + dish, to, batch,
                    dish, active ? dish : null, BigDecimal.ONE, "PIECE", op, utc(minute), active ? null : utc(minute + 1),
                    "U2");
        }
    }

    private static Instant at(int minute) {
        return T0.plusSeconds(60L * minute);
    }

    private static LocalDateTime utc(int minute) {
        return LocalDateTime.ofInstant(at(minute), ZoneOffset.UTC);
    }

    private static LocalDateTime local(int minute) {
        return LocalDateTime.ofInstant(at(minute), HERE);
    }

    private void run(Consumer<Context> test) {
        var storeOrders = mock(IndustryStoreOrderPort.class);
        runner().run(context -> {
            var f = prepare(context);
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(CheckMapper.class, TableMapper.class, TableOccupancyMapper.class,
                    TableOperationMapper.class, OperationReceiptMapper.class, OrderBatchMapper.class,
                    OrderLineMapper.class, CoreOrderBindingMapper.class, CheckCartMapper.class,
                    GuestSessionMapper.class, KitchenTaskMapper.class, KitchenEventMapper.class, ReturnMapper.class,
                    ReturnItemMapper.class, ReturnActionMapper.class, FoodReturnAmendmentMapper.class,
                    SettlementMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var entity : List.of(FnbCheck.class, FnbTable.class, FnbTableOccupancy.class, FnbTableOperation.class,
                    FnbOperationReceipt.class, FnbOrderBatch.class, FnbOrderLine.class, FnbCoreOrderBinding.class,
                    FnbCheckCart.class, FnbGuestSession.class, FnbKitchenTask.class, FnbKitchenEvent.class,
                    FnbReturn.class, FnbReturnItem.class, FnbReturnAction.class, FnbReturnAmendment.class,
                    FnbSettlement.class)) create(f, entity);
            PortionTable.create(new org.springframework.jdbc.core.JdbcTemplate(f.source()));
            IndustrySchema.create(f.source(), "fnb_check_batch_membership", "fnb_check_line_membership");
            var json = new ObjectMapper();
            var ops = new TableOccupancyOperations(null, sql.getMapper(TableMapper.class),
                    sql.getMapper(TableOccupancyMapper.class), sql.getMapper(TableOperationMapper.class), null,
                    new FoodIndustryOperationsMapper(f.source()),
                    context.getBean(PlatformTransactionManager.class), json, (e, s, t, a) -> { });
            var records = new TableRecords(new TableRecords.Orders(sql.getMapper(CheckMapper.class),
                    sql.getMapper(TableMapper.class), sql.getMapper(TableOccupancyMapper.class),
                    sql.getMapper(TableOperationMapper.class), sql.getMapper(OperationReceiptMapper.class),
                    sql.getMapper(OrderBatchMapper.class), sql.getMapper(OrderLineMapper.class),
                    sql.getMapper(CoreOrderBindingMapper.class), sql.getMapper(CheckCartMapper.class),
                    sql.getMapper(GuestSessionMapper.class)),
                    new TableRecords.Followups(sql.getMapper(KitchenTaskMapper.class),
                            sql.getMapper(KitchenEventMapper.class), sql.getMapper(ReturnMapper.class),
                            sql.getMapper(ReturnItemMapper.class), sql.getMapper(ReturnActionMapper.class),
                            sql.getMapper(FoodReturnAmendmentMapper.class), sql.getMapper(SettlementMapper.class)),
                    ops, json).withStoreOrders(() -> storeOrders);
            when(storeOrders.closings(eq("E"), eq("S"), any())).thenAnswer(call -> {
                asked.add(call.getArgument(2));
                if (closings == null) throw BizException.of(ErrorCode.NOT_FOUND);
                return closings;
            });
            var c = new Context(records, f.sql());
            for (int i = 1; i <= 3; i++) c.insert("fnb_table", "table_no,store_no,code", "T" + i, "S", "" + i);
            test.accept(c);
        });
    }

    private static void create(Fixture f, Class<?> entity) {
        var table = TableInfoHelper.getTableInfo(entity);
        var columns = new StringBuilder("id BIGINT AUTO_INCREMENT PRIMARY KEY");
        for (var field : table.getFieldList()) {
            Class<?> type = field.getPropertyType();
            String column = field.getColumn();
            columns.append(',').append(column).append(' ').append(type == Long.class || type == Integer.class ? "BIGINT"
                    : type == BigDecimal.class ? "DECIMAL(18,6)" : type == LocalDateTime.class ? "DATETIME(3)"
                    : "VARCHAR(4000)").append("tenant_no".equals(column) ? " DEFAULT 'MAIN'"
                    : "deleted".equals(column) || "version".equals(column) ? " DEFAULT 0" : "");
        }
        f.sql().execute("CREATE TABLE " + table.getTableName() + " (" + columns + ")");
    }

    /** 每种来源各一条，时刻逐条核对；购物车要了才带；收款、取消不知道是谁就留空。 */
    @Test void everySourceIsPlacedAtItsOwnInstant() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.receipt("R1", "CHECK", "C1", "OPEN_CHECK", "U1", null, local(0));
            c.insert("fnb_guest_session", "session_no,store_no,check_no,buyer_no", "GS", "S", "C1", "GUEST");
            c.receipt("R2", "GUEST_SESSION", "GS", "START_BUYER_SESSION", "GUEST", null, local(1));
            c.insert("fnb_check_cart", "cart_no,store_no,check_no", "CARTB1", "S", "C1");
            c.receipt("R3", "CHECK_CART", "CARTB1", "REPLACE_CART_LINE", "GUEST", null, local(2));
            c.order("B1", "C1", "POSTPAY", null, 3, "L1", "L2");
            c.receipt("R4", "ORDER_BATCH", "B1", "CANCEL_PLACEMENT", "U1", "点错", utc(4));
            c.receipt("R5", "ORDER_BATCH", "B1", "COLLECTED", "U1", null, utc(4));
            c.cooked("L1", "SERVE", "U3", 5);
            c.insert("fnb_return", "return_no,store_no,batch_no,reason,created_by,created_at", "RT", "S", "B1", "太咸",
                    "GUEST", utc(6));
            c.insert("fnb_return_item", "return_item_no,return_no,food_line_no,qty", "RI", "RT", "L2", BigDecimal.ONE);
            c.insert("fnb_return_action", "operation_no,store_no,return_no,action,operator_no,created_at", "RA1", "S",
                    "RT", "HANDLED", "U3", local(7));
            c.insert("fnb_return_amendment", "approval_no,store_no,return_no,actor_no,request_snapshot,created_at", "AP",
                    "S", "RT", "BOSS", "{\"version\":1,\"reason\":\"同意\"}", local(8));
            c.insert("fnb_return_action", "operation_no,store_no,return_no,action,operator_no,created_at", "RA2", "S",
                    "RT", "REJECT", "BOSS", utc(9));
            c.insert("fnb_settlement", "settlement_no,store_no,quote_ref,status,due_amount,currency,created_by,"
                    + "created_at,updated_at", "FS1", "S", "CHECK:C1", "CANCELLED", 5000, "TWD", "U1", utc(10), local(11));
            c.insert("fnb_settlement", "settlement_no,store_no,quote_ref,status,due_amount,currency,created_by,"
                    + "created_at,updated_at", "FS2", "S", "CHECK:C1", "SETTLED", 5000, "TWD", "U1", utc(12), local(20));
            c.sql().update("UPDATE fnb_check SET status='CLOSED',closed_at=? WHERE check_no='C1'", utc(13));

            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::actorKind, TableRecordVO::actorNo, TableRecordVO::reason).containsExactly(
                    tuple("PAID", at(13), null, null, null),
                    tuple("CHECKOUT_START", at(12), "STAFF", "U1", null),
                    tuple("CHECKOUT_CANCEL", at(11), null, null, null),
                    tuple("CHECKOUT_START", at(10), "STAFF", "U1", null),
                    tuple("RETURN_REJECT", at(9), "STAFF", "BOSS", null),
                    tuple("RETURN_APPROVE", at(8), "STAFF", "BOSS", "同意"),
                    tuple("RETURN_HANDLED", at(7), "STAFF", "U3", null),
                    tuple("RETURN_REQUEST", at(6), "CUSTOMER", null, "太咸"),
                    tuple("SERVE", at(5), "STAFF", "U3", null),
                    tuple("CANCEL_PLACEMENT", at(4), "STAFF", "U1", "点错"),
                    tuple("PLACE_ORDER", at(3), "STAFF", "U1", null),
                    tuple("START_BUYER_SESSION", at(1), "CUSTOMER", null, null),
                    tuple("OPEN_CHECK", at(0), "STAFF", "U1", null));
            assertThat(named(c.check("C1"), "RETURN_REQUEST").items()).extracting(TableRecordVO.Item::name)
                    .containsExactly("菜L2");
            assertThat(named(c.check("C1"), "PLACE_ORDER").amountMinor()).isEqualTo(5000);
            assertThat(c.records().list("E", "S", new RecordList("C1", null, true, 1, 100)).records())
                    .filteredOn(r -> "REPLACE_CART_LINE".equals(r.action())).singleElement()
                    .extracting(TableRecordVO::occurredAt, TableRecordVO::actorKind).containsExactly(at(2), "CUSTOMER");
        });
    }

    /** 菜从 1 桌移到 2 桌再到 3 桌：历史跟到 3 桌，看得出原来的单、当时的桌和每次移动；留在 1 桌的菜不跟。 */
    @Test void movedDishesBringTheirHistoryToTheTableTheyAreOnNow() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.check("C2", "T2", 0);
            c.check("C3", "T3", 0);
            c.order("B1", "C1", "POSTPAY", null, 1, "L1", "L2");
            c.cooked("L1", "SERVE", "U3", 2);
            c.cooked("L2", "SERVE", "U3", 2);
            c.movedLine("OP1", "B1", "L1", "C2", false, 5);
            c.movedLine("OP2", "B1", "L1", "C3", true, 6);
            c.receipt("OP1", "CHECK", "C1", "CHECK_LINE_MOVE", "U2", "拆桌", local(5));
            c.receipt("OP2", "CHECK", "C2", "CHECK_LINE_MOVE", "U2", "再移", local(6));
            // 1 桌之后换到了别的桌，不影响当时是 1 桌
            c.sql().update("UPDATE fnb_table_occupancy SET ended_at=? WHERE occupancy_no='OC1'", utc(9));
            c.stay("OC1B", "T3", "CHECK", null, "C1", 9, null);

            assertThat(c.check("C3")).extracting(TableRecordVO::action, TableRecordVO::fromCheckNo,
                    TableRecordVO::fromTable, TableRecordVO::toTable, TableRecordVO::reason).containsExactly(
                    tuple("CHECK_LINE_MOVE", "C2", "2", "3", "再移"),
                    tuple("CHECK_LINE_MOVE", "C1", "1", "2", "拆桌"),
                    tuple("SERVE", "C1", "1", null, null),
                    tuple("PLACE_ORDER", "C1", "1", null, null));
            assertThat(named(c.check("C3"), "PLACE_ORDER")).satisfies(r -> {
                assertThat(r.items()).extracting(TableRecordVO.Item::name).containsExactly("菜L1");
                assertThat(r.amountMinor()).as("整批的金额不能算到一道菜头上").isNull();
            });
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::fromCheckNo,
                    r -> r.items().getFirst().name()).containsExactly(
                    tuple("CHECK_LINE_MOVE", null, "菜L1"), tuple("SERVE", null, "菜L2"),
                    tuple("PLACE_ORDER", null, "菜L2"));
            assertThat(c.check("C2")).extracting(TableRecordVO::recordNo).containsExactly("MOVE:OP2", "MOVE:OP1");
        });
    }

    /** 整批移桌也跟；换桌、并桌写明前后是哪几张桌。 */
    @Test void movedBatchesFollowAndTableMovesNameBothEnds() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.check("C2", "T2", 0);
            c.order("B1", "C1", "POSTPAY", null, 1, "L1");
            c.insert("fnb_check_batch_membership", "membership_no,check_no,batch_no,operation_no,attached_at,created_by",
                    "M1", "C2", "B1", "OP1", utc(3), "U2");
            c.receipt("OP1", "CHECK", "C1", "CHECK_BATCH_MOVE", "U2", "并单", local(3));
            c.insert("fnb_table_operation", "operation_no,store_no,kind,check_no,target_scope,status,reason,created_at",
                    "TO1", "S", "COMBINE_TABLES", "C2", "{\"tableNos\":[\"T2\",\"T3\"]}", "APPLIED", "人多", local(4));
            c.receipt("TO1", "CHECK", "C2", "COMBINE_TABLES", "U1", "人多", local(4));
            assertThat(c.check("C2")).extracting(TableRecordVO::action, TableRecordVO::fromTable,
                    TableRecordVO::toTable).containsExactly(tuple("COMBINE_TABLES", "2", "2+3"),
                    tuple("CHECK_BATCH_MOVE", "1", "2"), tuple("PLACE_ORDER", "1", null));
            assertThat(c.check("C1")).extracting(TableRecordVO::action).containsExactly("CHECK_BATCH_MOVE");
        });
    }

    /** 并桌：两桌各看到一次，写明哪桌并到哪桌、有哪些菜；菜的来历跟到留下那桌，再移到第三桌也带得出来 */
    @Test void aMergeIsSeenFromBothTables() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.check("C2", "T2", 0);
            c.check("C3", "T3", 0);
            c.order("B1", "C2", "POSTPAY", null, 1, "L1", "L2");
            c.insert("fnb_check_batch_membership", "membership_no,check_no,batch_no,operation_no,attached_at,created_by",
                    "M1", "C1", "B1", "OP1", utc(3), "U2");
            c.receipt("OP1", "CHECK", "C2", "CHECK_MERGE", "U2", "拼桌", local(3));
            c.receipt("OP1T", "CHECK", "C1", "CHECK_MERGE", "U2", "拼桌", local(3));
            c.sql().update("UPDATE fnb_operation_receipt SET result_json=? WHERE action='CHECK_MERGE'",
                    "{\"operationNo\":\"OP1\",\"sourceCheckNo\":\"C2\",\"targetCheckNo\":\"C1\",\"items\":["
                            + "{\"batchNo\":\"B1\",\"foodLineNo\":\"L1\",\"qty\":1},"
                            + "{\"batchNo\":\"B1\",\"foodLineNo\":\"L2\",\"qty\":1}]}");
            c.movedLine("OP2", "B1", "L1", "C3", true, 5);
            c.receipt("OP2", "CHECK", "C1", "CHECK_LINE_MOVE", "U2", "再移", local(5));

            assertThat(c.check("C1")).extracting(TableRecordVO::recordNo, TableRecordVO::action, TableRecordVO::fromCheckNo,
                    TableRecordVO::fromTable, TableRecordVO::toTable).containsExactly(
                    tuple("MOVE:OP2", "CHECK_LINE_MOVE", null, "1", "3"),
                    tuple("OP:OP1", "CHECK_MERGE", "C2", "2", "1"),
                    tuple("BATCH:B1", "PLACE_ORDER", "C2", "2", null));
            assertThat(c.check("C2")).singleElement().satisfies(r -> {
                assertThat(r.action()).isEqualTo("CHECK_MERGE");
                assertThat(r.fromCheckNo()).isNull();
                assertThat(r.reason()).isEqualTo("拼桌");
                assertThat(r.items()).extracting(TableRecordVO.Item::name).containsExactly("菜L1", "菜L2");
            });
            assertThat(c.check("C3")).extracting(TableRecordVO::action)
                    .containsExactly("CHECK_LINE_MOVE", "CHECK_MERGE", "PLACE_ORDER");
        });
    }

    /** 按份拆：两桌各看到一次，写明拆了几份、从哪桌到哪桌 */
    @Test void aSplitIsSeenFromBothTables() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.check("C2", "T2", 0);
            c.order("B1", "C1", "POSTPAY", null, 1, "L1");
            for (var held : java.util.List.of("C1", "C2"))
                c.sql().update("INSERT INTO fnb_order_line_portion(entity_no,store_no,portion_no,batch_no,food_line_no,"
                        + "check_no,qty,status) VALUES('E','A',?,'B1','L1',?,1,'ACTIVE')", "P" + held, held);
            c.receipt("OP1", "CHECK", "C1", "CHECK_LINE_SPLIT", "U2", "各付各的", local(3));
            c.receipt("OP1T", "CHECK", "C2", "CHECK_LINE_SPLIT", "U2", "各付各的", local(3));
            c.sql().update("UPDATE fnb_operation_receipt SET result_json=? WHERE action='CHECK_LINE_SPLIT'",
                    "{\"operationNo\":\"OP1\",\"sourceCheckNo\":\"C1\",\"targetCheckNo\":\"C2\",\"items\":["
                            + "{\"batchNo\":\"B1\",\"foodLineNo\":\"L1\",\"qty\":1}]}");
            for (var no : java.util.List.of("C1", "C2"))
                assertThat(c.check(no)).as(no).extracting(TableRecordVO::recordNo, TableRecordVO::action,
                        TableRecordVO::fromTable, TableRecordVO::toTable, r -> r.items().size()).contains(
                        tuple("OP:OP1", "CHECK_LINE_SPLIT", "1", "2", 1));
            assertThat(c.check("C2")).extracting(TableRecordVO::action).contains("PLACE_ORDER");
        });
    }

    /** 同一时刻的行次序固定，一页一页翻完不重不漏。 */
    @Test void pagesNeitherRepeatNorSkipRowsOfTheSameInstant() {
        run(c -> {
            c.check("C1", "T1", 0);
            for (int i = 0; i < 7; i++)
                c.receipt("R" + (i * 5 % 7), "CHECK", "C1", "SAVE_SEATS", "U1", null, local(1));
            var seen = new ArrayList<String>();
            for (int page = 1; page <= 4; page++) {
                var got = c.records().list("E", "S", new RecordList("C1", null, null, page, 2));
                assertThat(got.total()).isEqualTo(7);
                got.records().forEach(r -> seen.add(r.recordNo()));
            }
            assertThat(seen).containsExactly("OP:R6", "OP:R5", "OP:R4", "OP:R3", "OP:R2", "OP:R1", "OP:R0");
        });
    }

    /** 两个编号都给、都不给回 10400；别的主体、别的门店查不到。 */
    @Test void exactlyOneNumberAndOnlyTheCurrentStore() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.order("B1", null, "PREPAY", "T1", 1, "L1");
            c.order("B2", "C1", "POSTPAY", null, 1, "L2");
            refused(ErrorCode.BAD_REQUEST, () -> c.records().list("E", "S", new RecordList("C1", "B1", null, 1, 20)));
            refused(ErrorCode.BAD_REQUEST, () -> c.records().list("E", "S", new RecordList(null, " ", null, 1, 20)));
            for (var query : List.of(new RecordList("C1", null, null, 1, 20), new RecordList(null, "B1", null, 1, 20))) {
                refused(ErrorCode.NOT_FOUND, () -> c.records().list("OTHER", "S", query));
                refused(ErrorCode.NOT_FOUND, () -> c.records().list("E", "S2", query));
            }
            refused(ErrorCode.NOT_FOUND, () -> c.batch("B2"));
        });
    }

    /** 先付桌：给任一批都返回同一桌客人的全部；换过的桌看得出；同一张桌前后两桌客人不混。 */
    @Test void prepaidPartyIsReadAsOneTableAcrossATransfer() {
        run(c -> {
            c.stay("P0", "T2", "PREPAY", "OLD", null, 0, 5);
            c.order("OLD", null, "PREPAY", "T2", 0, "L0");
            c.stay("P1", "T1", "PREPAY", "B1", null, 2, 10);
            c.stay("P2", "T2", "PREPAY", "B1", null, 2, null);
            c.order("B1", null, "PREPAY", "T2", 1, "L1");
            c.order("B2", null, "PREPAY", "T2", 12, "L2");
            c.insert("fnb_table_operation", "operation_no,store_no,kind,check_no,target_check_no,target_scope,status,"
                            + "reason,created_at", "TX", "S", "PREPAY_TRANSFER", "P1", "P2",
                    "{\"fromTableNo\":\"T1\",\"toTableNo\":\"T2\",\"movedAt\":\"" + utc(10)
                            + "\",\"operatorNo\":\"U2\",\"batchNos\":[\"B1\"],\"resultVersion\":0}", "APPLIED", "太吵",
                    local(10));
            var expected = List.of(tuple("PAID", at(13), null), tuple("PLACE_ORDER", at(12), null),
                    tuple("TRANSFER", at(10), "太吵"), tuple("SEATED", at(2), null), tuple("PAID", at(2), null),
                    tuple("PLACE_ORDER", at(1), null));
            for (var no : List.of("B1", "B2"))
                assertThat(c.batch(no)).as(no).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                        TableRecordVO::reason).containsExactlyElementsOf(expected);
            assertThat(named(c.batch("B1"), "TRANSFER")).extracting(TableRecordVO::fromTable, TableRecordVO::toTable,
                    TableRecordVO::actorNo).containsExactly("1", "2", "U2");
            assertThat(c.batch("OLD")).extracting(TableRecordVO::action)
                    .containsExactly("PAID", "SEATED", "PLACE_ORDER");
        });
    }

    /** 后付外带：只有这一批，收款用收清那一刻，不用结帐单后来又改过的时间。 */
    @Test void postpaidPickupIsReadAloneWithItsCollectionTime() {
        run(c -> {
            c.order("B1", null, "POSTPAY", null, 1, "L1");
            c.sql().update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no='B1'");
            c.insert("fnb_settlement", "settlement_no,store_no,quote_ref,status,due_amount,currency,created_by,"
                    + "created_at,updated_at", "FS", "S", "BATCH:B1", "SETTLED", 5000, "TWD", "U1", utc(2), local(30));
            c.receipt("R1", "ORDER_BATCH", "B1", "COLLECTED", "U1", null, utc(3));
            c.receipt("R2", "ORDER_BATCH", "B1", "HANDOVER_REPORTED", "U1", null, utc(4));
            assertThat(c.batch("B1")).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::actorNo).containsExactly(tuple("PAID", at(3), null),
                    tuple("CHECKOUT_START", at(2), "U1"), tuple("PLACE_ORDER", at(1), "U1"));
        });
    }

    /** 收款、取消结帐的人与时间取零售的；零售查不到或连不上，两行照样有，只是不知道是谁。 */
    @Test void whoCollectedAndWhoCancelledComeFromRetail() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.insert("fnb_settlement", "settlement_no,store_no,quote_ref,status,due_amount,currency,created_by,"
                    + "core_cashier_ref,created_at,updated_at", "FS1", "S", "CHECK:C1", "CANCELLED", 5000, "TWD", "U1",
                    "SO1", utc(1), local(30));
            c.insert("fnb_settlement", "settlement_no,store_no,quote_ref,status,due_amount,currency,created_by,"
                    + "core_cashier_ref,created_at,updated_at", "FS2", "S", "CHECK:C1", "SETTLED", 5000, "TWD", "U1",
                    "SO2", utc(3), local(30));
            closings = List.of(cancelled("SO1", 2, "STAFF", "U7", "加菜"), paid("SO2", 4, "STAFF", "U8"));
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::actorKind, TableRecordVO::actorNo, TableRecordVO::reason).containsExactly(
                    tuple("PAID", at(4), "STAFF", "U8", null), tuple("CHECKOUT_START", at(3), "STAFF", "U1", null),
                    tuple("CHECKOUT_CANCEL", at(2), "STAFF", "U7", "加菜"),
                    tuple("CHECKOUT_START", at(1), "STAFF", "U1", null));
            assertThat(asked).singleElement().asInstanceOf(LIST).containsExactlyInAnyOrder("SO1", "SO2");

            // 顾客自己付的、系统取消的：只给种类；系统写的原因是代码，不给人看
            closings = List.of(cancelled("SO1", 2, "SYSTEM", null, "PAY_TIMEOUT"), paid("SO2", 4, "CUSTOMER", null));
            assertThat(c.check("C1")).filteredOn(r -> r.recordNo().contains("FS") && !r.action().endsWith("START"))
                    .extracting(TableRecordVO::actorKind, TableRecordVO::actorNo, TableRecordVO::reason)
                    .containsExactly(tuple("CUSTOMER", null, null), tuple("SYSTEM", null, null));

            closings = null;
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::actorKind).contains(
                    tuple("PAID", null), tuple("CHECKOUT_CANCEL", null));
        });
    }

    /** 先付单：付清写收款的人；没付就撤掉的多一行「撤回下单」，写是谁撤的。 */
    @Test void prepaidOrdersSayWhoCollectedOrWithdrewThem() {
        run(c -> {
            c.stay("P1", "T1", "PREPAY", "B1", null, 2, null);
            for (var no : List.of("B1", "B2")) {
                c.order(no, null, "PREPAY", "T" + no.charAt(1), 1, "L" + no);
                c.insert("fnb_core_order_binding", "binding_no,batch_no,payment_root_no,store_order_no,status",
                        "BD" + no, no, "R" + no, "SO" + no, "BOUND");
            }
            c.sql().update("UPDATE fnb_order_batch SET status='CANCELLED',accepted_at=NULL WHERE batch_no='B2'");
            closings = List.of(paid("SOB1", 2, "STAFF", "U8"), cancelled("SOB2", 5, "STAFF", "U7", "客人走了"));
            assertThat(named(c.batch("B1"), "PAID")).extracting(TableRecordVO::occurredAt, TableRecordVO::actorKind,
                    TableRecordVO::actorNo).containsExactly(at(2), "STAFF", "U8");
            assertThat(c.batch("B2")).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::actorNo, TableRecordVO::reason).containsExactly(
                    tuple("CANCEL_PLACEMENT", at(5), "U7", "客人走了"), tuple("PLACE_ORDER", at(1), "U1", null));
        });
    }

    private static Closing paid(String order, int minute, String kind, String no) {
        return new Closing(order, Closing.PAID, at(minute).toEpochMilli(), new Actor(kind, no), null, List.of());
    }

    private static Closing cancelled(String order, int minute, String kind, String no, String reason) {
        return new Closing(order, Closing.CANCELLED, at(minute).toEpochMilli(), new Actor(kind, no), reason, List.of());
    }

    /** 上一次菜后厨记三笔，这里只出一笔：堂食是上菜，外带是交餐。 */
    @Test void handingADishOverIsOneRecord() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.order("B1", "C1", "POSTPAY", null, 1, "L1");
            c.order("B2", null, "POSTPAY", null, 1, "L2");
            c.sql().update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no='B2'");
            for (String dish : List.of("L1", "L2"))
                for (String action : List.of("SERVE", "CUSTODY_HANDOVER", "HANDOVER")) c.cooked(dish, action, "U3", 5);
            assertThat(c.check("C1")).extracting(TableRecordVO::action).containsExactly("SERVE", "PLACE_ORDER");
            assertThat(c.batch("B2")).extracting(TableRecordVO::action)
                    .containsExactly("CUSTODY_HANDOVER", "PLACE_ORDER");
        });
    }

    /** 一道菜拆给两个工位做：开始只记最早那次，做好、上菜只记最后那次；重做的另算 */
    @Test void aDishMadeAtTwoStationsIsOneRecordPerStep() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.order("B1", "C1", "POSTPAY", null, 1, "L1");
            for (var task : List.of("K1", "K2")) c.task(task, "TICKET", "L1");
            c.task("K3", "REMAKE", "L1");
            c.event("K1", "START", 2);
            c.event("K2", "START", 3);
            c.event("K1", "READY", 4);
            c.event("K2", "READY", 6);
            c.event("K1", "SERVE", 7);
            c.event("K2", "SERVE", 7);
            c.event("K3", "START", 9);
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::occurredAt).containsExactly(
                    tuple("START", at(9)), tuple("SERVE", at(7)), tuple("READY", at(6)), tuple("START", at(2)),
                    tuple("PLACE_ORDER", at(1)));
        });
    }

    /** 结帐时的人工折扣：原因与减了多少都带；挂帐单的是本机时间，挂外带批次的是 UTC。 */
    @Test void checkoutDiscountsCarryTheReasonAndHowMuchWasTakenOff() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.receipt("R1", "CHECK", "C1", ManualDiscounts.ACTION, "U1", "熟客", local(3));
            c.order("B1", null, "POSTPAY", null, 1, "L1");
            c.sql().update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no='B1'");
            c.receipt("R2", "ORDER_BATCH", "B1", ManualDiscounts.ACTION, "U1", "等太久", utc(4));
            c.sql().update("UPDATE fnb_operation_receipt SET result_json="
                    + "'{\"discountMinor\":400,\"dueMinor\":4600,\"currency\":\"TWD\"}'");
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::reason, TableRecordVO::amountMinor, TableRecordVO::currency)
                    .containsExactly(tuple("CHECKOUT_DISCOUNT", at(3), "熟客", 400L, "TWD"));
            assertThat(c.batch("B1").getFirst()).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::reason, TableRecordVO::amountMinor)
                    .containsExactly("CHECKOUT_DISCOUNT", at(4), "等太久", 400L);
        });
    }

    /** 放台后作废帐单、外带没收款先交餐后作废：原因与没收的金额都带。 */
    @Test void writtenOffRowsCarryTheReasonAndTheUnpaidAmount() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.receipt("R1", "CHECK", "C1", "CHECK_SERVICE_RELEASE", "U1", "客人先走", local(1));
            c.receipt("R2", "CHECK", "C1", "CANCEL", "U1", "追不到", local(2));
            c.order("B1", null, "POSTPAY", null, 1, "L1");
            c.sql().update("UPDATE fnb_order_batch SET fulfillment='PICKUP' WHERE batch_no='B1'");
            c.receipt("R3", "ORDER_BATCH", "B1", "RELEASE_UNPAID", "U1", "熟客", utc(3));
            c.receipt("R4", "ORDER_BATCH", "B1", "CANCEL_UNPAID", "U1", "没来付", utc(4));
            c.sql().update("UPDATE fnb_operation_receipt SET result_json='{\"unpaidMinor\":5000,\"currency\":\"TWD\"}'"
                    + " WHERE operation_no IN ('R2','R3','R4')");
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::reason,
                    TableRecordVO::amountMinor, TableRecordVO::currency).containsExactly(
                    tuple("CANCEL", "追不到", 5000L, "TWD"), tuple("CHECK_SERVICE_RELEASE", "客人先走", null, null));
            assertThat(c.batch("B1")).extracting(TableRecordVO::action, TableRecordVO::reason,
                    TableRecordVO::amountMinor, TableRecordVO::currency).containsExactly(
                    tuple("CANCEL_UNPAID", "没来付", 5000L, "TWD"), tuple("RELEASE_UNPAID", "熟客", 5000L, "TWD"),
                    tuple("PLACE_ORDER", null, 5000L, "TWD"));
        });
    }

    /** 付清后桌子由系统放台、店员再清台；下一桌客人的清台不算进来，没付清就关掉的只有店员那一笔。 */
    @Test void leavingAndCleaningAreSeparateRows() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.stay("OC1B", "T2", "CHECK", null, "C1", 0, null);
            c.sql().update("UPDATE fnb_check SET status='CLOSED',closed_at=? WHERE check_no='C1'", utc(5));
            c.sql().update("UPDATE fnb_table_occupancy SET ended_at=?,end_reason='CLEARED' WHERE check_no='C1'", utc(6));
            c.receipt("K0", "TABLE", "T1", "CLEAN_TABLE", "U9", null, local(-5));
            c.receipt("K1", "TABLE", "T1", "CLEAN_TABLE", "U3", null, local(8));
            c.receipt("K2", "TABLE", "T1", "CLEAN_TABLE", "U9", null, local(60));
            assertThat(c.check("C1")).extracting(TableRecordVO::action, TableRecordVO::occurredAt,
                    TableRecordVO::actorKind, TableRecordVO::actorNo, TableRecordVO::fromTable).containsExactly(
                    tuple("CLEAN_TABLE", at(8), "STAFF", "U3", "1"),
                    tuple("TABLE_RELEASED", at(6), "SYSTEM", null, "1+2"));

            c.check("C2", "T3", 0);
            c.sql().update("UPDATE fnb_check SET status='VOIDED',closed_at=? WHERE check_no='C2'", utc(5));
            c.sql().update("UPDATE fnb_table_occupancy SET ended_at=?,end_reason='CLEARED' WHERE check_no='C2'", utc(5));
            c.receipt("K3", "CHECK", "C2", "CLEAR", "U1", "没点菜", local(5));
            assertThat(c.check("C2")).extracting(TableRecordVO::action).containsExactly("CLEAR");
        });
    }

    /** 先付桌用餐到时由系统放台；店员趁客人提早离开直接清台的，只有清台一笔。 */
    @Test void prepaidLeavingIsSystemWhenExpiredAndOneRowWhenCleanedEarly() {
        run(c -> {
            c.order("B1", null, "PREPAY", "T1", 1, "L1");
            c.stay("P1", "T1", "PREPAY", "B1", null, 2, 50);
            c.sql().update("UPDATE fnb_table_occupancy SET end_reason='EXPIRED' WHERE occupancy_no='P1'");
            c.receipt("K1", "TABLE", "T1", "CLEAN_TABLE", "U3", null, local(55));
            assertThat(c.batch("B1")).extracting(TableRecordVO::action, TableRecordVO::actorKind).startsWith(
                    tuple("CLEAN_TABLE", "STAFF"), tuple("TABLE_RELEASED", "SYSTEM"));

            c.order("B2", null, "PREPAY", "T2", 1, "L2");
            c.stay("P2", "T2", "PREPAY", "B2", null, 2, 20);
            c.sql().update("UPDATE fnb_table_occupancy SET end_reason='CLEARED' WHERE occupancy_no='P2'");
            c.receipt("K2", "TABLE", "T2", "CLEAN_TABLE", "U3", null, local(20));
            assertThat(c.batch("B2")).extracting(TableRecordVO::action)
                    .containsExactlyInAnyOrder("CLEAN_TABLE", "SEATED", "PAID", "PLACE_ORDER");
        });
    }

    private static TableRecordVO named(List<TableRecordVO> rows, String action) {
        return rows.stream().filter(r -> action.equals(r.action())).findFirst().orElseThrow();
    }

    private static void refused(ErrorCode code, Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    /** 赠菜、撤销带菜名、份数、免掉的金额与原因；菜移走后，两桌都查得到 */
    @Test void giftsNameTheDishesAndFollowThemToAnotherTable() {
        run(c -> {
            c.check("C1", "T1", 0);
            c.check("C2", "T2", 0);
            c.order("B1", "C1", "POSTPAY", null, 1, "L1", "L2");
            c.receipt("G1", "CHECK", "C1", "CHECK_LINE_GIFT", "U1", "等太久", local(2));
            c.receipt("G2", "CHECK", "C1", "CHECK_LINE_GIFT_REVOKE", "BOSS", "点错了", local(3));
            c.sql().update("UPDATE fnb_operation_receipt SET result_json='{\"giftMinor\":800,\"currency\":\"TWD\","
                    + "\"items\":[{\"foodLineNo\":\"L1\",\"qty\":1}]}'");
            var gift = named(c.check("C1"), "CHECK_LINE_GIFT");
            assertThat(gift.amountMinor()).isEqualTo(800);
            assertThat(gift.reason()).isEqualTo("等太久");
            assertThat(gift.actorNo()).isEqualTo("U1");
            assertThat(gift.items()).singleElement().satisfies(item -> {
                assertThat(item.name()).isEqualTo("菜L1");
                assertThat(item.quantity()).isEqualByComparingTo("1");
            });
            assertThat(named(c.check("C1"), "CHECK_LINE_GIFT_REVOKE").actorNo()).isEqualTo("BOSS");

            c.movedLine("OP1", "B1", "L1", "C2", true, 5);
            c.receipt("OP1", "CHECK", "C1", "CHECK_LINE_MOVE", "U2", "换座", local(5));
            var here = named(c.check("C2"), "CHECK_LINE_GIFT");
            assertThat(here.fromCheckNo()).isEqualTo("C1");
            assertThat(here.fromTable()).isEqualTo("1");
            assertThat(here.items()).hasSize(1);
            assertThat(c.check("C1")).extracting(TableRecordVO::action).contains("CHECK_LINE_GIFT");
        });
    }
}

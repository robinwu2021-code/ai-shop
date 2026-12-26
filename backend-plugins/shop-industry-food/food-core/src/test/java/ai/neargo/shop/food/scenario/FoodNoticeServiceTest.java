package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.Market;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.MarketFacts;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.MarketScope;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.event.outbox.OutboxPublisher;
import ai.neargo.shop.event.outbox.PublishReceipt;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import ai.neargo.shop.food.dto.ServiceCallContracts.CallReq;
import ai.neargo.shop.food.dto.TableContracts.TableAccessVO;
import ai.neargo.shop.food.entity.FnbOperationReceipt;
import ai.neargo.shop.food.entity.FnbGuestSession;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OperationReceiptMapper;
import ai.neargo.shop.food.mapper.FoodMappers.GuestSessionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.FoodTableViewService;
import ai.neargo.shop.food.service.impl.FoodNoticeServiceImpl;
import ai.neargo.shop.food.service.impl.FoodServiceCallServiceImpl;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import ai.neargo.shop.food.spi.FoodCustomerCalled;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）：真实的规则、待播、设备与订阅表（H2），时钟可拨。
 * 看规则读写与版本冲突、事件按规则生成待播且重投不多出、停用不生成、领取租约与确认、过期不领、凭证不对拒绝。
 */
class FoodNoticeServiceTest extends FoodWriteGuardFixture {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final Instant T0 = Instant.parse("2026-12-21T04:00:00Z");

    /** 测试里拨得动的时钟。 */
    static final class Dial extends Clock {
        Instant now = T0;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void pass(Duration d) {
            now = now.plus(d);
        }
    }

    private record Context(FoodNoticeServiceImpl service, Dial clock, Fixture f) {
        long deliveries() {
            return f.sql().queryForObject("SELECT COUNT(*) FROM fnb_notice_delivery", Long.class);
        }
    }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(NoticeRuleMapper.class, NoticeDeliveryMapper.class, OrderBatchMapper.class,
                    TableMapper.class, TableOccupancyMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var entity : List.of(FnbOrderBatch.class, FnbTable.class, FnbTableOccupancy.class))
                create(f, entity);
            IndustrySchema.create(f.source(), "fnb_notice_rule", "fnb_notice_delivery");
            KdsDeviceFixture.create(f.sql());
            device(f, "POS1", "OFFLINE_POS");
            device(f, "OS1", "ORDER_SCREEN");
            f.sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T1','S','5')");
            f.sql().update("INSERT INTO fnb_table_occupancy(entity_no,occupancy_no,table_no,check_no) "
                    + "VALUES('E','O1','T1','C1')");
            f.sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status) "
                    + "VALUES('E','B1','S','C1','ACCEPTED')");
            var clock = new Dial();
            var service = new FoodNoticeServiceImpl(sql.getMapper(NoticeRuleMapper.class),
                    sql.getMapper(NoticeDeliveryMapper.class), new FoodKdsMapper(f.sql()),
                    new FoodNoticeServiceImpl.Places(sql.getMapper(TableOccupancyMapper.class),
                            sql.getMapper(TableMapper.class), sql.getMapper(OrderBatchMapper.class)),
                    JSON, context.getBean(PlatformTransactionManager.class), clock);
            test.accept(new Context(service, clock, f));
        });
    }

    static void device(Fixture f, String no, String type) {
        f.sql().update("INSERT INTO ind_store_device(tenant_no,entity_no,store_no,device_no,device_type,display_name,"
                + "status,generation,deleted,version,created_at,created_by,updated_at,updated_by)"
                + " VALUES('MAIN','E','S',?,?,'设备','ACTIVE',0,0,0,CURRENT_TIMESTAMP,'T',CURRENT_TIMESTAMP,'T')",
                no, type);
    }

    static void create(Fixture f, Class<?> entity) {
        var table = TableInfoHelper.getTableInfo(entity);
        var columns = new StringBuilder("id BIGINT AUTO_INCREMENT PRIMARY KEY");
        for (var field : table.getFieldList()) {
            Class<?> type = field.getPropertyType();
            String sqlType = type == Long.class || type == Integer.class ? "BIGINT"
                    : type == BigDecimal.class ? "DECIMAL(18,6)"
                    : type == LocalDateTime.class ? "DATETIME(3)" : "VARCHAR(255)";
            String column = field.getColumn();
            String fallback = "tenant_no".equals(column) ? " DEFAULT 'MAIN'"
                    : "deleted".equals(column) || "version".equals(column) ? " DEFAULT 0" : "";
            columns.append(',').append(column).append(' ').append(sqlType).append(fallback);
        }
        f.sql().execute("CREATE TABLE " + table.getTableName() + " (" + columns + ")");
    }

    static RuleReq rule(String type, String action, String kind, String ref, String template, boolean on,
            long version) {
        return new RuleReq(type, action, kind, ref, template, true, on, version);
    }

    static OutboxEnvelope event(String no, String type, String payload, Instant at) {
        return new OutboxEnvelope(no, "PLATFORM", no, "FOOD_CHECK", "C1", type, 1, "FOOD_CHECK:C1", 1, payload, at);
    }

    private static String settled() {
        return "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"checkNo\":\"C1\",\"settlementNo\":\"FS1\","
                + "\"storeOrderNo\":\"SO1\",\"action\":\"SETTLED\"}";
    }

    private static void conflict(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test void rulesAreSavedByVersionAndConflictWhenStale() {
        run(c -> {
            var s = c.service();
            var created = s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", null, "{tableLabel} 桌已结帐", true, 0));
            assertThat(created.version()).isZero();
            assertThat(created.targetRef()).isEmpty();
            var changed = s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", "", "{tableLabel} 桌结帐完成", false, 0));
            assertThat(changed.version()).isEqualTo(1);
            assertThat(changed.enabled()).isFalse();
            // 拿着读到的旧版本再存（别人已先改过）就冲突
            conflict(() -> s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", "", "y", true, 0)));
            assertThat(s.rules("E", "S")).extracting(RuleVO::template).containsExactly("{tableLabel} 桌结帐完成");
            assertThat(s.rules("E", "OTHER")).isEmpty();
            assertThatThrownBy(() -> s.saveRule("E", "S", "U1",
                    rule("FOOD_CART_CHANGED", "LINE_CHANGED", "CASHIER", null, "x", true, 0)))
                    .isInstanceOf(BizException.class);
            assertThatThrownBy(() -> s.saveRule("E", "S", "U1",
                    rule("DINING_SERVICE_EVENT", "READY", "STATION", null, "x", true, 0)))
                    .isInstanceOf(BizException.class);
        });
    }

    @Test void eventMakesOneDeliveryPerTargetAndReplayAddsNone() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", null, "{tableLabel} 桌已结帐", true, 0));
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "WAITER", null, "请清 {tableLabel} 桌", true, 0));
            // 动作不同、停用的规则都不算
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "STARTED", "CASHIER", null, "开始结帐", true, 0));
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", "POS1", "停用的", false, 0));
            var settled = event("EV1", "DINING_SETTLEMENT_CHANGED", settled(), T0);
            assertThat(s.ingest(settled)).isEqualTo(2);
            assertThat(c.deliveries()).isEqualTo(2);
            assertThat(s.ingest(settled)).isZero();
            assertThat(c.deliveries()).isEqualTo(2);
            assertThat(c.f().sql().queryForList("SELECT text FROM fnb_notice_delivery ORDER BY id", String.class))
                    .containsExactly("5 桌已结帐", "请清 5 桌");
        });
    }

    /** 实时通知（TDD-实时通知模块SSE §9 第二步）：每生成一条待播唤醒该领的端；重投不再唤醒。 */
    @Test void newDeliveriesWakeTheirTargetsThroughRealtime() {
        run(c -> {
            var s = c.service();
            var sent = new java.util.ArrayList<ai.neargo.shop.realtime.RealtimeNotice>();
            s.setRealtime(sent::add);
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", null, "{tableLabel} 桌已结帐", true, 0));
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "WAITER", "OS1", "请清 {tableLabel} 桌", true, 0));
            var settled = event("EV9", "DINING_SETTLEMENT_CHANGED", settled(), T0);
            assertThat(s.ingest(settled)).isEqualTo(2);
            assertThat(s.ingest(settled)).isZero();
            assertThat(sent).hasSize(2).allSatisfy(n -> {
                assertThat(n.bizCode()).isEqualTo("FOOD_NOTICE");
                assertThat(n.noticeId()).startsWith("FNTC:");
                assertThat(n.storeNo()).isEqualTo("S");
            });
            assertThat(sent.get(0).target().kind()).isEqualTo("STORE");
            assertThat(sent.get(0).target().clientCodes()).containsExactly("CASHIER_POS");
            assertThat(sent.get(1).target().kind()).isEqualTo("DEVICE");
            assertThat(sent.get(1).target().values()).containsExactly("OS1");
        });
    }

    @Test void staleEventAndUnmatchedEventMakeNothing() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1",
                    rule("DINING_SERVICE_EVENT", "READY", "WAITER", null, "{tableLabel} 桌 {stationNo} 出菜了", true, 0));
            String ready = "{\"eventNo\":\"K1\",\"entityNo\":\"E\",\"storeNo\":\"S\",\"batchNo\":\"B1\","
                    + "\"stationNo\":\"ST\",\"action\":\"READY\",\"qty\":1}";
            assertThat(s.ingest(event("EV0", "DINING_SERVICE_EVENT", ready, T0.minus(Duration.ofMinutes(11)))))
                    .isZero();
            assertThat(s.ingest(event("EV2", "DINING_SERVICE_EVENT", ready.replace("READY", "START"), T0)))
                    .isZero();
            // 出品进度只带批次：经批次找到预点单，再找到桌号
            assertThat(s.ingest(event("EV3", "DINING_SERVICE_EVENT", ready, T0))).isEqualTo(1);
            assertThat(c.f().sql().queryForObject("SELECT text FROM fnb_notice_delivery", String.class))
                    .isEqualTo("5 桌 ST 出菜了");
        });
    }

    @Test void devicesClaimTheirOwnLeaseAndAcknowledge() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", null, "收银：{tableLabel}", true, 0));
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "STATION", "ST", "工位：{tableLabel}", true, 0));
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "WAITER", "OS1", "点单屏：{tableLabel}", true, 0));
            s.ingest(event("EV1", "DINING_SETTLEMENT_CHANGED", settled(), T0));
            assertThat(s.claim("E", "S", "U1", "POS1")).extracting(NoticeVO::text).containsExactly("收银：5");
            assertThat(s.claim("E", "S", "U1", KdsDeviceFixture.DEVICE)).extracting(NoticeVO::text)
                    .containsExactly("工位：5");
            var mine = s.claim("E", "S", "U1", "OS1");
            assertThat(mine).extracting(NoticeVO::text).containsExactly("点单屏：5");
            // 已领、租约没过，再领不到
            assertThat(s.claim("E", "S", "U1", "POS1")).isEmpty();
            var notice = mine.getFirst();
            var done = s.acknowledge("E", "S", "U1", new AckReq(notice.deliveryNo(), notice.leaseToken(), "PLAYED"));
            assertThat(done.status()).isEqualTo("DONE");
            // 同一结果重复确认回原样，换结果冲突
            assertThat(s.acknowledge("E", "S", "U1",
                    new AckReq(notice.deliveryNo(), notice.leaseToken(), "PLAYED")).status()).isEqualTo("DONE");
            conflict(() -> s.acknowledge("E", "S", "U1",
                    new AckReq(notice.deliveryNo(), notice.leaseToken(), "NOT_PLAYED")));
            assertThatThrownBy(() -> s.claim("E", "S", "U1", "NOPE")).isInstanceOfSatisfying(BizException.class,
                    e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        });
    }

    @Test void lapsedLeaseIsReclaimedAndTheOldTokenIsRejected() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", null, "收银：{tableLabel}", true, 0));
            s.ingest(event("EV1", "DINING_SETTLEMENT_CHANGED", settled(), T0));
            var first = s.claim("E", "S", "U1", "POS1").getFirst();
            conflict(() -> s.acknowledge("E", "S", "U1", new AckReq(first.deliveryNo(), "wrong", "PLAYED")));
            c.clock().pass(Duration.ofSeconds(31));
            // 租约过了：旧凭证不认，可以再领，拿到新凭证
            conflict(() -> s.acknowledge("E", "S", "U1",
                    new AckReq(first.deliveryNo(), first.leaseToken(), "PLAYED")));
            var again = s.claim("E", "S", "U1", "POS1").getFirst();
            assertThat(again.deliveryNo()).isEqualTo(first.deliveryNo());
            assertThat(again.leaseToken()).isNotEqualTo(first.leaseToken());
            conflict(() -> s.acknowledge("E", "S", "U1",
                    new AckReq(first.deliveryNo(), first.leaseToken(), "PLAYED")));
            assertThat(s.acknowledge("E", "S", "U1",
                    new AckReq(again.deliveryNo(), again.leaseToken(), "NOT_PLAYED")).status()).isEqualTo("DONE");
        });
    }

    /** 顾客叫人：没设规则也播给点单屏；设了按规则，停用就不播。没有预点单的桌也报得出桌号。 */
    @Test void customerCallsReachTheWaiterEvenWithoutARule() {
        run(c -> {
            var s = c.service();
            String call = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"tableNo\":\"T1\",\"action\":\"URGE\"}";
            assertThat(s.ingest(event("EV1", "CUSTOMER_CALL", call, T0))).isEqualTo(1);
            assertThat(s.ingest(event("EV1", "CUSTOMER_CALL", call, T0))).isZero();
            var claimed = s.claim("E", "S", "U1", "OS1").getFirst();
            assertThat(claimed.text()).isEqualTo("5 桌催菜");
            assertThat(claimed.eventType()).isEqualTo("CUSTOMER_CALL");
            s.saveRule("E", "S", "U1", rule("CUSTOMER_CALL", "URGE", "CASHIER", null, "{tableLabel} 催", true, 0));
            assertThat(s.ingest(event("EV2", "CUSTOMER_CALL", call, T0))).isEqualTo(1);
            assertThat(s.claim("E", "S", "U1", "OS1")).isEmpty();
            assertThat(s.claim("E", "S", "U1", "POS1")).extracting(NoticeVO::text).containsExactly("5 催");
            s.saveRule("E", "S", "U1", rule("CUSTOMER_CALL", "URGE", "CASHIER", null, "{tableLabel} 催", false, 0));
            assertThat(s.ingest(event("EV3", "CUSTOMER_CALL", call, T0))).isZero();
        });
    }

    /** 一桌的结帐取消了，默认提醒帐单又打开了；开始收款、付清不提醒，先付与外带的结帐单没有帐单可开，也不提醒。 */
    @Test void cancelledCheckoutTellsTheFloorTheBillIsOpenAgain() {
        run(c -> {
            var s = c.service();
            String type = "DINING_SETTLEMENT_CHANGED";
            String table = settled().replace("SETTLED", "CANCELLED");
            assertThat(s.ingest(event("C1", type, table, T0))).isOne();
            assertThat(s.ingest(event("C1", type, table, T0))).isZero();
            assertThat(s.ingest(event("C2", type, table.replace("CANCELLED", "STARTED"), T0))).isZero();
            assertThat(s.ingest(event("C3", type, settled(), T0))).isZero();
            assertThat(s.ingest(event("C4", type, "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"checkNo\":null,"
                    + "\"batchNo\":\"B1\",\"action\":\"CANCELLED\"}", T0))).isZero();
            assertThat(c.f().sql().queryForList("SELECT text FROM fnb_notice_delivery WHERE target_kind='WAITER'",
                    String.class)).singleElement().asString().endsWith("结帐已取消，帐单重新打开");
        });
    }

    /** 并帐、拆菜、移菜两张帐单各来一条事件，只提醒一次，说菜搬去的那桌；换桌、加桌只有一条，照常。没设过都不提醒。 */
    @Test void movingDishesBetweenTablesRemindsOnce() {
        run(c -> {
            var s = c.service();
            String type = "FOOD_CHECK_CHANGED";
            String body = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"checkNo\":\"C1\",\"action\":\"%s\",\"moved\":%s}";
            String moved = "{\"fromTableNos\":[\"T2\"],\"toTableNos\":[\"T1\"],\"dishes\":[]}";
            assertThat(s.ingest(event("M0", type, body.formatted("CHECK_MERGE", moved), T0))).isZero();
            for (String action : List.of("CHECK_MERGE", "TRANSFER"))
                s.saveRule("E", "S", "U1", rule(type, action, "WAITER", null, "{tableLabel} 桌 " + action, true, 0));
            assertThat(s.ingest(event("M1", type, body.formatted("CHECK_MERGE", "null"), T0))).isZero();
            assertThat(s.ingest(event("M2", type, body.formatted("CHECK_MERGE", moved), T0))).isOne();
            assertThat(s.ingest(event("M3", type, body.formatted("TRANSFER", "null"), T0))).isOne();
            assertThat(s.claim("E", "S", "U1", "OS1")).extracting(NoticeVO::text)
                    .containsExactly("5 桌 CHECK_MERGE", "5 桌 TRANSFER");
        });
    }

    /** 退菜申请、菜做好也有默认提醒；先付桌按批次记的桌报桌号；门店设过规则就照门店的。 */
    @Test void returnRequestsAndReadyDishesHaveDefaultsAndPrepayTablesAreNamed() {
        run(c -> {
            var s = c.service();
            c.f().sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,status,pay_mode,table_no) "
                    + "VALUES('E','PRE','S','ACCEPTED','PREPAY','T1'),('E','PICKUP','S','ACCEPTED','PREPAY',NULL)");
            String body = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"batchNo\":\"%s\",\"action\":\"%s\"}";
            String returned = "DINING_ORDER_CHANGED", kitchen = "DINING_SERVICE_EVENT";
            assertThat(s.ingest(event("R1", returned, body.formatted("PRE", "RETURN_REQUEST"), T0))).isOne();
            assertThat(s.ingest(event("R2", returned, body.formatted("PICKUP", "RETURN_REQUEST"), T0))).isOne();
            assertThat(s.ingest(event("K1", kitchen, body.formatted("PRE", "READY"), T0))).isOne();
            // 自取没有桌可上菜；开始做、批准退菜都不必叫人
            assertThat(s.ingest(event("K2", kitchen, body.formatted("PICKUP", "READY"), T0))).isZero();
            assertThat(s.ingest(event("K3", kitchen, body.formatted("PRE", "START"), T0))).isZero();
            assertThat(s.ingest(event("R3", returned, body.formatted("PRE", "RETURN_APPROVED"), T0))).isZero();
            assertThat(s.claim("E", "S", "U1", "OS1")).extracting(NoticeVO::text)
                    .containsExactly("5 桌申请退菜，请处理", "申请退菜，请处理", "5 桌有菜做好，请上菜");
            s.saveRule("E", "S", "U1", rule(kitchen, "READY", "WAITER", null, "上菜", true, 0));
            s.saveRule("E", "S", "U1", rule(kitchen, "READY", "WAITER", null, "上菜", false, 0));
            assertThat(s.ingest(event("K4", kitchen, body.formatted("PRE", "READY"), T0))).isZero();
        });
    }

    /** 订单异常：没设规则也提醒并带桌号；处理后只清同一条异常的，播完的不动；重投不多一条。 */
    @Test void orderExceptionsRemindByDefaultAndAreClearedOnceHandled() {
        run(c -> {
            var s = c.service();
            String type = "FOOD_ORDER_EXCEPTION";
            String body = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"exceptionNo\":\"%s\",\"kind\":\"%s\","
                    + "\"batchNo\":null,\"checkNo\":%s,\"tableNo\":%s,\"action\":\"%s\"}";
            String late = "KITCHEN_OVERDUE", table = "\"T1\"";
            String waiter = "SELECT status FROM fnb_notice_delivery WHERE target_kind='WAITER' ORDER BY id";
            assertThat(s.ingest(event("X1", type, body.formatted("F1", late, "null", table, "OPENED"), T0))).isEqualTo(2);
            assertThat(s.ingest(event("X1", type, body.formatted("F1", late, "null", table, "OPENED"), T0))).isZero();
            s.ingest(event("X2", type, body.formatted("F2", "SHORTAGE_UNREFUNDED", "null", table, "OPENED"), T0));
            // 预点单已经离桌，按事件里的桌号；自取没有桌
            s.ingest(event("X3", type, body.formatted("F3", "REFUNDED_ELSEWHERE", "\"GONE\"", table, "OPENED"), T0));
            s.ingest(event("X4", type, body.formatted("F4", "LATER_KIND", "null", "null", "OPENED"), T0));
            assertThat(s.ingest(event("X5", type, body.formatted("F1", late, "null", table, "HANDLED"), T0))).isZero();
            var claimed = s.claim("E", "S", "U1", "OS1");
            assertThat(claimed).extracting(NoticeVO::text).containsExactly("5 桌有缺货的菜没能退款，请处理",
                    "5 桌有单已在订单中心退款，请处理", "有订单异常，请处理");
            assertThat(claimed).extracting(NoticeVO::eventType).containsOnly(type);
            // 收银那一份各领各的，文案一样
            assertThat(s.claim("E", "S", "U1", "POS1")).extracting(NoticeVO::text)
                    .containsExactlyElementsOf(claimed.stream().map(NoticeVO::text).toList());
            var played = claimed.getFirst();
            s.acknowledge("E", "S", "U1", new AckReq(played.deliveryNo(), played.leaseToken(), "PLAYED"));
            // 播完的留着；领走还没播完的也清掉，租约到期不会再播
            s.ingest(event("X6", type, body.formatted("F2", "SHORTAGE_UNREFUNDED", "null", table, "HANDLED"), T0));
            s.ingest(event("X7", type, body.formatted("F3", "REFUNDED_ELSEWHERE", "null", table, "HANDLED"), T0));
            assertThat(c.f().sql().queryForList(waiter, String.class))
                    .containsExactly("EXPIRED", "DONE", "EXPIRED", "CLAIMED");
            assertThat(c.f().sql().queryForList(waiter.replace("WAITER", "CASHIER"), String.class))
                    .as("收银那份处理后也不再播").containsExactly("EXPIRED", "EXPIRED", "EXPIRED", "CLAIMED");
            // 转退菜又反悔：同一条异常重新打开要再响，重投不多一条；再处理时清掉的是这一次的
            String again = body.formatted("F1", late, "null", table, "OPENED").replace("}", ",\"round\":1}");
            assertThat(s.ingest(event("X10", type, again, T0))).isEqualTo(2);
            assertThat(s.ingest(event("X10", type, again, T0))).isZero();
            s.ingest(event("X11", type, again.replace("OPENED", "HANDLED"), T0));
            assertThat(c.f().sql().queryForList(waiter, String.class))
                    .containsExactly("EXPIRED", "DONE", "EXPIRED", "CLAIMED", "EXPIRED");
            // 后付整单退款只有预点单号，桌也已经离开：没有桌号照样念得通
            s.ingest(event("X9", type, body.formatted("F6", "REFUNDED_ELSEWHERE", "\"GONE\"", "null", "OPENED"), T0));
            assertThat(s.claim("E", "S", "U1", "OS1")).extracting(NoticeVO::text)
                    .containsExactly("有单已在订单中心退款，请处理");
            s.saveRule("E", "S", "U1", rule(type, "OPENED", "CASHIER", null, "{kindText}", false, 0));
            assertThat(s.ingest(event("X8", type, body.formatted("F5", late, "null", table, "OPENED"), T0))).isZero();
            c.f().sql().update("UPDATE fnb_notice_rule SET event_type='X'");
            s.saveRule("E", "S", "U1", rule(type, "OPENED", "WAITER", null, "只叫服务员", true, 0));
            assertThat(s.ingest(event("X12", type, body.formatted("F7", late, "null", table, "OPENED"), T0)))
                    .as("门店自己设过就照它的").isOne();
        });
    }

    /** 台湾的店念繁体；查不到市场时照样提醒，用简体。 */
    @Test void builtInTextsFollowTheStoreMarket() {
        run(c -> {
            var s = c.service();
            var port = mock(CatalogPriceSourcePort.class);
            s.setMarkets(() -> port);
            when(port.market(new MarketScope("E", "S"))).thenReturn(new MarketFacts(1, "CATALOG_MARKET",
                    new MarketScope("E", "S"), new Market("TW", "TWD", 2), T0, T0.plusSeconds(30), "R"));
            String call = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"tableNo\":\"T1\",\"action\":\"BILL\"}";
            String late = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"exceptionNo\":\"%s\","
                    + "\"kind\":\"KITCHEN_OVERDUE\",\"action\":\"OPENED\"}";
            s.ingest(event("L1", "CUSTOMER_CALL", call, T0));
            s.ingest(event("L2", "FOOD_ORDER_EXCEPTION", late.formatted("F1"), T0));
            when(port.market(any())).thenThrow(new IllegalStateException("down"));
            s.ingest(event("L3", "FOOD_ORDER_EXCEPTION", late.formatted("F2"), T0));
            assertThat(s.claim("E", "S", "U1", "OS1")).extracting(NoticeVO::text).containsExactly(
                    "5 桌請求結帳", "有單付款後很久沒進廚房，請處理", "有单付款后很久没进厨房，请处理");
        });
    }

    /** 门店自己写的规则，没有桌号时也不留半截的「桌」。 */
    @Test void savedRulesDropTheTablePhraseWhenThereIsNoTable() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1", rule("DINING_ORDER_CHANGED", "RETURN_REQUEST", "WAITER", null,
                    "请看 {tableLabel} 桌：要退菜", true, 0));
            String body = "{\"entityNo\":\"E\",\"storeNo\":\"S\",%s\"action\":\"RETURN_REQUEST\"}";
            s.ingest(event("N1", "DINING_ORDER_CHANGED", body.formatted("\"tableNo\":\"T1\","), T0));
            s.ingest(event("N2", "DINING_ORDER_CHANGED", body.formatted(""), T0));
            assertThat(s.claim("E", "S", "U1", "OS1")).extracting(NoticeVO::text)
                    .containsExactly("请看 5 桌：要退菜", "请看 要退菜");
            assertThat(s.rules("E", "S").getFirst().template()).isEqualTo("请看 {tableLabel} 桌：要退菜");
        });
    }

    /** 没有设备来领的门店：定时清理跨门店标过期，没到时效的、播完的不动。 */
    @Test void unclaimedDeliveriesExpireAcrossStores() {
        run(c -> {
            var s = c.service();
            String call = "{\"entityNo\":\"E\",\"storeNo\":\"%s\",\"tableNo\":\"T1\",\"action\":\"URGE\"}";
            s.ingest(event("EV1", "CUSTOMER_CALL", call.formatted("S"), T0));
            var played = s.claim("E", "S", "U1", "OS1").getFirst();
            s.acknowledge("E", "S", "U1", new AckReq(played.deliveryNo(), played.leaseToken(), "PLAYED"));
            s.ingest(event("EV2", "CUSTOMER_CALL", call.formatted("S"), T0));
            s.ingest(event("EV3", "CUSTOMER_CALL", call.formatted("QUIET"), T0));
            s.ingest(event("EV4", "CUSTOMER_CALL", call.formatted("QUIET"), T0.plusSeconds(60)));
            assertThat(s.expire(100)).isZero();
            c.clock().pass(Duration.ofMinutes(10));
            assertThat(s.expire(1)).isOne();
            assertThat(s.expire(100)).isOne();
            assertThat(s.expire(100)).isZero();
            assertThat(c.f().sql().queryForList("SELECT status FROM fnb_notice_delivery ORDER BY id", String.class))
                    .containsExactly("DONE", "EXPIRED", "EXPIRED", "PENDING");
        });
    }

    /** 叫人的受理：同桌同种 60 秒内是同一条，换一种或过了时间是新的；催菜只认这张桌自己的批次。 */
    @Test void callsFromOneTableAreMergedForSixtySeconds() {
        runner().run(context -> {
            var f = prepare(context);
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, GuestSessionMapper.class, OperationReceiptMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var entity : List.of(FnbOrderBatch.class, FnbGuestSession.class)) create(f, entity);
            if (f.sql().queryForObject("SELECT COUNT(*) FROM information_schema.tables "
                    + "WHERE table_schema=SCHEMA() AND LOWER(table_name)='fnb_operation_receipt'", Integer.class) == 0) create(f, FnbOperationReceipt.class);
            f.sql().update("INSERT INTO fnb_guest_session(entity_no,store_no,session_no,table_no) "
                    + "VALUES('E','S','G1','T1')");
            String batch = "INSERT INTO fnb_order_batch(entity_no,store_no,batch_no,status,pay_mode,fulfillment,"
                    + "frozen_request,accepted_at) VALUES('E','S',?,'ACCEPTED','PREPAY','DINE_IN',?,?)";
            var at = LocalDateTime.ofInstant(T0, ZoneOffset.UTC);
            f.sql().update(batch, "MINE", "{\"tableNo\":\"T1\"}", at);
            f.sql().update(batch, "OTHER_TABLE", "{\"tableNo\":\"T2\"}", at);
            f.sql().update(batch, "LAST_PARTY", "{\"tableNo\":\"T1\"}", at.minusHours(3));
            var views = mock(FoodTableViewService.class);
            when(views.customerAccess(any())).thenReturn(new TableAccessVO("E", "S", "G1", null, "T1"));
            var clock = new Dial();
            var sent = new ArrayList<FoodCustomerCalled>();
            OutboxPublisher publisher = (event, options) -> {
                sent.add((FoodCustomerCalled) event);
                return new PublishReceipt("EV", true);
            };
            var calls = new FoodServiceCallServiceImpl(views, sql.getMapper(GuestSessionMapper.class),
                    sql.getMapper(OrderBatchMapper.class),
                    new PrepayDiningBatches(sql.getMapper(OrderBatchMapper.class), null, clock),
                    sql.getMapper(OperationReceiptMapper.class), publisher, context.getBean(PlatformTransactionManager.class),
                    clock);
            var access = new CartAccess("G1", "token", null);
            var first = calls.call(access, new CallReq("G1", "SERVICE", null, "加水"));
            assertThat(first.acceptedAt()).isEqualTo(T0);
            clock.pass(Duration.ofSeconds(59));
            assertThat(calls.call(access, new CallReq("G1", "SERVICE", null, null))).isEqualTo(first);
            assertThat(calls.call(access, new CallReq("G1", "BILL", null, null)).callNo()).isNotEqualTo(first.callNo());
            clock.pass(Duration.ofSeconds(1));
            assertThat(calls.call(access, new CallReq("G1", "SERVICE", null, null)).callNo())
                    .isNotEqualTo(first.callNo());
            assertThat(calls.call(access, new CallReq("G1", "URGE", "MINE", null)).callNo()).isNotBlank();
            for (var other : List.of("OTHER_TABLE", "LAST_PARTY", "NOPE"))
                assertThatThrownBy(() -> calls.call(access, new CallReq("G1", "URGE", other, null)))
                        .isInstanceOfSatisfying(BizException.class,
                                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
            assertThatThrownBy(() -> calls.call(access, new CallReq("G1", "URGE", null, null)))
                    .isInstanceOf(BizException.class);
            assertThat(sent).extracting(FoodCustomerCalled::action)
                    .containsExactly("SERVICE", "BILL", "SERVICE", "URGE");
            assertThat(sent.getFirst().note()).isEqualTo("加水");
            assertThat(sent.getLast().batchNo()).isEqualTo("MINE");
        });
    }

    @Test void expiredDeliveriesAreNotClaimed() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1",
                    rule("DINING_SETTLEMENT_CHANGED", "SETTLED", "CASHIER", null, "收银", true, 0));
            s.ingest(event("EV1", "DINING_SETTLEMENT_CHANGED", settled(), T0));
            c.clock().pass(Duration.ofMinutes(10));
            assertThat(s.claim("E", "S", "U1", "POS1")).isEmpty();
            assertThat(c.f().sql().queryForObject("SELECT status FROM fnb_notice_delivery", String.class))
                    .isEqualTo("EXPIRED");
        });
    }
}

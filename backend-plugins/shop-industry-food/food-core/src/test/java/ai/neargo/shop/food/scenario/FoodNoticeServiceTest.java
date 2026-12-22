package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.OutboxEnvelope;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.dto.NoticeContracts.RuleReq;
import ai.neargo.shop.food.dto.NoticeContracts.RuleVO;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.impl.FoodNoticeServiceImpl;
import ai.neargo.shop.food.service.support.FoodNoticeConsumer;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
    private static final Instant T0 = Instant.parse("2026-12-21T04:00:00Z");

    /** 测试里拨得动的时钟。 */
    private static final class Dial extends Clock {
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

    private static void device(Fixture f, String no, String type) {
        f.sql().update("INSERT INTO ind_store_device(tenant_no,entity_no,store_no,device_no,device_type,display_name,"
                + "status,generation,deleted,version,created_at,created_by,updated_at,updated_by)"
                + " VALUES('MAIN','E','S',?,?,'设备','ACTIVE',0,0,0,CURRENT_TIMESTAMP,'T',CURRENT_TIMESTAMP,'T')",
                no, type);
    }

    private static void create(Fixture f, Class<?> entity) {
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

    private static RuleReq rule(String type, String action, String kind, String ref, String template, boolean on,
            long version) {
        return new RuleReq(type, action, kind, ref, template, true, on, version);
    }

    private static OutboxEnvelope event(String no, String type, String payload, Instant at) {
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
            var consumer = new FoodNoticeConsumer(s);
            assertThat(consumer.supports("DINING_SETTLEMENT_CHANGED")).isTrue();
            assertThat(consumer.supports("FOOD_CART_CHANGED")).isFalse();
            var settled = event("EV1", "DINING_SETTLEMENT_CHANGED", settled(), T0);
            consumer.handle(settled);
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

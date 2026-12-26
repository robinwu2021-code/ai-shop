package ai.neargo.shop.food.scenario;

import static ai.neargo.shop.food.scenario.FoodNoticeServiceTest.T0;
import static ai.neargo.shop.food.scenario.FoodNoticeServiceTest.event;
import static ai.neargo.shop.food.scenario.FoodNoticeServiceTest.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.NoticeContracts.AckReq;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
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
import ai.neargo.shop.food.service.support.NoticeInbox;
import ai.neargo.shop.realtime.RealtimeNotice;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 提醒改投通用收件箱（TDD-餐饮外带叫号与播报改用收件箱 A1–A3）：真实的收件箱与待播表，新旧两种端一起领。 */
class FoodNoticeInboxTest extends FoodWriteGuardFixture {
    private static final String CALL =
            "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"tableNo\":\"T1\",\"action\":\"URGE\"}";

    private record Context(FoodNoticeServiceImpl service, InboxFixture inbox, FoodNoticeServiceTest.Dial clock,
            Fixture f) {
        long deliveries() {
            return f.sql().queryForObject("SELECT COUNT(*) FROM fnb_notice_delivery", Long.class);
        }

        List<NoticeVO> old(String device) {
            return service.claim("E", "S", "U1", device);
        }

        NoticeVO ack(NoticeVO n, String result) {
            return service.acknowledge("E", "S", "U1", new AckReq(n.deliveryNo(), n.leaseToken(), result));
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
                FoodNoticeServiceTest.create(f, entity);
            IndustrySchema.create(f.source(), "fnb_notice_rule", "fnb_notice_delivery");
            KdsDeviceFixture.create(f.sql());
            FoodNoticeServiceTest.device(f, "POS1", "OFFLINE_POS");
            FoodNoticeServiceTest.device(f, "OS1", "ORDER_SCREEN");
            f.sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T1','S','5')");
            var clock = new FoodNoticeServiceTest.Dial();
            var service = new FoodNoticeServiceImpl(sql.getMapper(NoticeRuleMapper.class),
                    sql.getMapper(NoticeDeliveryMapper.class), new FoodKdsMapper(f.sql()),
                    new FoodNoticeServiceImpl.Places(sql.getMapper(TableOccupancyMapper.class),
                            sql.getMapper(TableMapper.class), sql.getMapper(OrderBatchMapper.class)),
                    new ObjectMapper(), context.getBean(PlatformTransactionManager.class), clock);
            var inbox = new InboxFixture(clock);
            service.setInbox(new NoticeInbox(() -> inbox.port));
            test.accept(new Context(service, inbox, clock, f));
        });
    }

    private static void conflict(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test void remindersGoToTheInboxOnceAndStillWakeOldDevices() {
        run(c -> {
            var woken = new ArrayList<RealtimeNotice>();
            c.service().setRealtime(woken::add);
            assertThat(c.service().ingest(event("EV1", "CUSTOMER_CALL", CALL, T0))).isOne();
            assertThat(c.service().ingest(event("EV1", "CUSTOMER_CALL", CALL, T0))).isZero();
            assertThat(c.deliveries()).isZero();
            assertThat(c.inbox().sent).singleElement().satisfies(n -> {
                assertThat(n.bizCode()).isEqualTo("FOOD_REMINDER");
                assertThat(n.payload()).containsEntry("text", "5 桌催菜").containsEntry("voiceText", "5 桌催菜")
                        .containsEntry("eventType", "CUSTOMER_CALL").containsEntry("action", "URGE");
            });
            assertThat(woken).singleElement().satisfies(n -> assertThat(n.bizCode()).isEqualTo("FOOD_NOTICE"));
        });
    }

    /** 同一条提醒：新端拿着时旧端领不到，反过来也一样；谁播完了另一边都不再有。 */
    @Test void newAndOldDevicesNeverPlayTheSameReminder() {
        run(c -> {
            c.service().ingest(event("EV1", "CUSTOMER_CALL", CALL, T0));
            var pushed = c.inbox().pull("WAITER_POS", "OS2", "FOOD_REMINDER").getFirst();
            assertThat(c.old("OS1")).isEmpty();
            c.inbox().played(pushed);
            c.clock().pass(Duration.ofSeconds(31));
            assertThat(c.old("OS1")).isEmpty();

            c.service().ingest(event("EV2", "CUSTOMER_CALL", CALL, c.clock().instant()));
            var claimed = c.old("OS1").getFirst();
            assertThat(c.inbox().pull("WAITER_POS", "OS2", "FOOD_REMINDER")).isEmpty();
            assertThat(c.ack(claimed, "PLAYED").status()).isEqualTo("DONE");
            c.clock().pass(Duration.ofSeconds(31));
            assertThat(c.inbox().pull("WAITER_POS", "OS2", "FOOD_REMINDER")).isEmpty();
            assertThat(c.old("OS1")).isEmpty();
        });
    }

    /** 旧接口的样子不变：字段、谁领得到、租约与凭证、重复确认。 */
    @Test void oldEndpointsKeepTheirContract() {
        run(c -> {
            var s = c.service();
            s.saveRule("E", "S", "U1", rule("CUSTOMER_CALL", "URGE", "CASHIER", null, "收银", true, 0));
            s.saveRule("E", "S", "U1", rule("CUSTOMER_CALL", "URGE", "STATION", "ST", "工位", true, 0));
            s.saveRule("E", "S", "U1", rule("CUSTOMER_CALL", "URGE", "WAITER", "OS1", "点单屏", true, 0));
            assertThat(s.ingest(event("EV1", "CUSTOMER_CALL", CALL, T0))).isEqualTo(3);
            var cashier = c.old("POS1");
            assertThat(cashier).singleElement().satisfies(n -> {
                assertThat(n.text()).isEqualTo("收银");
                assertThat(n.targetKind()).isEqualTo("CASHIER");
                assertThat(n.targetRef()).isEmpty();
                assertThat(n.voice()).isTrue();
                assertThat(n.status()).isEqualTo("CLAIMED");
                assertThat(n.eventType()).isEqualTo("CUSTOMER_CALL");
                assertThat(n.leaseUntil()).isEqualTo(T0.plusSeconds(30).toString());
                assertThat(n.expiresAt()).isEqualTo(T0.plusSeconds(600).toString());
            });
            assertThat(c.old(KdsDeviceFixture.DEVICE)).extracting(NoticeVO::text).containsExactly("工位");
            var mine = c.old("OS1").getFirst();
            assertThat(mine.text()).isEqualTo("点单屏");
            assertThat(mine.targetRef()).isEqualTo("OS1");
            conflict(() -> s.acknowledge("E", "S", "U1", new AckReq(mine.deliveryNo(), "wrong", "PLAYED")));
            assertThat(c.ack(mine, "NOT_PLAYED").status()).isEqualTo("DONE");
            assertThat(c.ack(mine, "NOT_PLAYED").status()).isEqualTo("DONE");
            conflict(() -> c.ack(mine, "PLAYED"));
            c.clock().pass(Duration.ofSeconds(31));
            conflict(() -> c.ack(cashier.getFirst(), "PLAYED"));
            assertThat(c.ack(c.old("POS1").getFirst(), "PLAYED").status()).isEqualTo("DONE");
            assertThatThrownBy(() -> s.acknowledge("E", "S", "U1", new AckReq("NOPE", "x", "PLAYED")))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
        });
    }

    /** 打开收件箱那一刻：已在待播表的照常领完，重投不多出一份；关掉时完全走待播表。 */
    @Test void switchingOverNeitherLosesNorRepeats() {
        run(c -> {
            c.inbox().properties.setEnabled(false);
            assertThat(c.service().ingest(event("EV1", "CUSTOMER_CALL", CALL, T0))).isOne();
            assertThat(c.deliveries()).isOne();
            c.inbox().properties.setEnabled(true);
            assertThat(c.service().ingest(event("EV1", "CUSTOMER_CALL", CALL, T0))).isZero();
            c.service().ingest(event("EV2", "CUSTOMER_CALL", CALL.replace("URGE", "BILL"), T0));
            assertThat(c.inbox().sent).hasSize(1);
            var both = c.old("OS1");
            assertThat(both).extracting(NoticeVO::text).containsExactly("5 桌催菜", "5 桌请求结账");
            both.forEach(n -> assertThat(c.ack(n, "PLAYED").status()).isEqualTo("DONE"));
        });
    }

    @Test void handledExceptionsAreWithdrawnFromTheInbox() {
        run(c -> {
            String body = "{\"entityNo\":\"E\",\"storeNo\":\"S\",\"exceptionNo\":\"%s\","
                    + "\"kind\":\"KITCHEN_OVERDUE\",\"action\":\"%s\"}";
            c.service().ingest(event("X1", "FOOD_ORDER_EXCEPTION", body.formatted("F1", "OPENED"), T0));
            c.service().ingest(event("X2", "FOOD_ORDER_EXCEPTION", body.formatted("F2", "OPENED"), T0));
            c.service().ingest(event("X3", "FOOD_ORDER_EXCEPTION", body.formatted("F1", "HANDLED"), T0));
            // 服务员与收银各一条，处理完两边都收回
            assertThat(c.inbox().statuses()).containsExactly("EXPIRED", "EXPIRED", "PENDING", "PENDING");
            assertThat(c.old("OS1")).hasSize(1);
            assertThat(c.old("POS1")).hasSize(1);
        });
    }
}

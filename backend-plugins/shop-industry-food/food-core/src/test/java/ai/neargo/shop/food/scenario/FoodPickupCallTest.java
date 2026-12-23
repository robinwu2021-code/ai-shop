package ai.neargo.shop.food.scenario;

import static ai.neargo.shop.food.scenario.FoodNoticeServiceTest.T0;
import static ai.neargo.shop.food.scenario.FoodNoticeServiceTest.create;
import static ai.neargo.shop.food.scenario.FoodNoticeServiceTest.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.food.dto.NoticeContracts.NoticeVO;
import ai.neargo.shop.food.entity.FnbCoreOrderBinding;
import ai.neargo.shop.food.entity.FnbKitchenEvent;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnItem;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodKdsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CoreOrderBindingMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenEventMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeDeliveryMapper;
import ai.neargo.shop.food.mapper.FoodMappers.NoticeRuleMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnItemMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.service.impl.FoodNoticeServiceImpl;
import ai.neargo.shop.food.service.impl.FoodPickupCallServiceImpl;
import ai.neargo.shop.food.service.support.NoticeInbox;
import ai.neargo.shop.food.service.support.PickupReadiness;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.Market;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.MarketFacts;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort.MarketScope;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 外带备齐叫号（TDD-餐饮外带叫号与播报改用收件箱 B1–B6）：真实的出品、退菜、批次表与收件箱（H2），
 * 从业务事件进、从设备拉取出。店员代下外带还没开放，单子是直接写进表里的替身，没有走收款。
 */
class FoodPickupCallTest extends FoodWriteGuardFixture {
    private record Context(FoodNoticeServiceImpl notices, FoodPickupCallServiceImpl calls, InboxFixture inbox,
            FoodNoticeServiceTest.Dial clock, Set<String> writtenOff, CatalogPriceSourcePort markets, Fixture f) {

        void sql(String sql, Object... args) {
            f.sql().update(sql, args);
        }

        /** 一单两道菜：L1 两份、L2 一份，各一个制作任务 */
        void order(String batch, String frozen) {
            sql("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,status,fulfillment,pay_mode,frozen_request)"
                    + " VALUES('E',?,'S','ACCEPTED','PICKUP','PREPAY',?)", batch, frozen);
            sql("INSERT INTO fnb_core_order_binding(entity_no,batch_no,store_order_no,status)"
                    + " VALUES('E',?,'SUB261223ABCDEF7K2M','BOUND')", batch);
            sql("INSERT INTO fnb_kitchen_ticket(entity_no,ticket_no,batch_no,kind,status)"
                    + " VALUES('E',?,?,'MAKE','QUEUED')", batch + "-T", batch);
            line(batch, "L1", 2);
            line(batch, "L2", 1);
        }

        private void line(String batch, String line, int qty) {
            sql("INSERT INTO fnb_order_line(entity_no,batch_no,food_line_no,qty) VALUES('E',?,?,?)", batch,
                    batch + line, qty);
            task(batch + "-T", batch + line, batch + line + "-K", batch + line, qty);
        }

        void task(String ticket, String line, String task, String part, int qty) {
            sql("INSERT INTO fnb_kitchen_task(entity_no,task_no,ticket_no,food_line_no,task_part_key,task_role,qty,"
                    + "making_qty,ready_qty,served_qty,void_qty) VALUES('E',?,?,?,?,'MAKE',?,0,0,0,0)", task, ticket,
                    line, part, qty);
        }

        /** 改一个任务的数量，再送一条出品事件 */
        void kitchen(String batch, String line, String column, int qty, String action) {
            sql("UPDATE fnb_kitchen_task SET " + column + "=" + column + "+? WHERE task_no=?", qty, batch + line + "-K");
            event("DINING_SERVICE_EVENT", batch, action);
        }

        void ready(String batch, String line, int qty) {
            kitchen(batch, line, "ready_qty", qty, "READY");
        }

        void event(String type, String batch, String action) {
            String no = "EV" + System.nanoTime();
            var event = FoodNoticeServiceTest.event(no, type, ("{\"entityNo\":\"E\",\"storeNo\":\"S\","
                    + "\"batchNo\":\"%s\",\"action\":\"%s\"}").formatted(batch, action), clock.instant());
            notices.ingest(event);
            // 发件箱是至少一次：每条都重投一遍
            notices.ingest(event);
        }

        void returned(String batch, String line, int qty, String disposition, String kitchenStatus) {
            String no = "R" + System.nanoTime();
            sql("INSERT INTO fnb_return(entity_no,return_no,store_no,batch_no,kitchen_status) VALUES('E',?,'S',?,?)",
                    no, batch, kitchenStatus);
            sql("INSERT INTO fnb_return_item(entity_no,return_item_no,return_no,food_line_no,qty,kitchen_disposition)"
                    + " VALUES('E',?,?,?,?,?)", no + "I", no, batch + line, qty, disposition);
        }

        List<Map<String, Object>> pull(String client, String device) {
            return inbox.pull(client, device, "FOOD_PICKUP_CALL");
        }

        List<Map<String, Object>> cashier() {
            return pull("CASHIER_POS", "POS1");
        }
    }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(NoticeRuleMapper.class, NoticeDeliveryMapper.class, OrderBatchMapper.class,
                    TableMapper.class, TableOccupancyMapper.class, CoreOrderBindingMapper.class,
                    KitchenTicketMapper.class, KitchenTaskMapper.class, KitchenEventMapper.class,
                    OrderLineMapper.class, OrderComponentMapper.class, ReturnItemMapper.class, ReturnMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var entity : List.of(FnbOrderBatch.class, FnbTable.class, FnbTableOccupancy.class,
                    FnbCoreOrderBinding.class, FnbKitchenTicket.class, FnbKitchenTask.class, FnbKitchenEvent.class,
                    FnbOrderLine.class, FnbOrderComponent.class, FnbReturn.class, FnbReturnItem.class))
                create(f, entity);
            IndustrySchema.create(f.source(), "fnb_notice_rule", "fnb_notice_delivery");
            KdsDeviceFixture.create(f.sql());
            FoodNoticeServiceTest.device(f, "POS1", "OFFLINE_POS");
            var clock = new FoodNoticeServiceTest.Dial();
            var inbox = new InboxFixture(clock);
            var markets = mock(CatalogPriceSourcePort.class);
            market(markets, "CN");
            var writtenOff = new HashSet<String>();
            var batches = sql.getMapper(OrderBatchMapper.class);
            var rules = sql.getMapper(NoticeRuleMapper.class);
            var calls = new FoodPickupCallServiceImpl(
                    new FoodPickupCallServiceImpl.Sources(batches, sql.getMapper(CoreOrderBindingMapper.class), rules),
                    new PickupReadiness(
                            new PickupReadiness.Kitchen(sql.getMapper(KitchenTicketMapper.class),
                                    sql.getMapper(KitchenTaskMapper.class), sql.getMapper(KitchenEventMapper.class)),
                            new PickupReadiness.Ordered(sql.getMapper(OrderLineMapper.class),
                                    sql.getMapper(OrderComponentMapper.class), sql.getMapper(ReturnItemMapper.class)),
                            batch -> writtenOff.contains(batch.getBatchNo())),
                    () -> inbox.port, () -> markets, clock);
            var notices = new FoodNoticeServiceImpl(rules, sql.getMapper(NoticeDeliveryMapper.class),
                    new FoodKdsMapper(f.sql()),
                    new FoodNoticeServiceImpl.Places(sql.getMapper(TableOccupancyMapper.class),
                            sql.getMapper(TableMapper.class), batches),
                    new ObjectMapper(), context.getBean(PlatformTransactionManager.class), clock);
            notices.setInbox(new NoticeInbox(() -> inbox.port));
            notices.setPickups(calls);
            test.accept(new Context(notices, calls, inbox, clock, writtenOff, markets, f));
        });
    }

    private static void market(CatalogPriceSourcePort port, String market) {
        when(port.market(any())).thenReturn(new MarketFacts(1, "CATALOG_MARKET", new MarketScope("E", "S"),
                new Market(market, "TWD", 2), T0, T0.plusSeconds(30), "R"));
    }

    /** 全部做好才叫，重投、之后的事件都不再叫；每台各收一份，后连上的补得到，播过的不再来。 */
    @Test void callsOnceWhenEverythingIsReadyOnEveryDevice() {
        run(c -> {
            c.order("B1", "{\"partyName\":\"王小姐\"}");
            c.ready("B1", "L1", 1);
            c.ready("B1", "L2", 1);
            assertThat(c.cashier()).isEmpty();
            c.ready("B1", "L1", 1);
            c.event("DINING_ORDER_CHANGED", "B1", "RETURN_REJECTED");
            assertThat(c.inbox().sent).hasSize(1);
            var mine = c.cashier();
            assertThat(mine).singleElement().satisfies(m -> assertThat(m)
                    .containsEntry("text", "王小姐，您的餐好了，请取餐")
                    .containsEntry("voiceText", "王小姐，您的餐好了，请取餐")
                    .containsEntry("callName", "王小姐").containsEntry("callNo", "7K2M")
                    .containsEntry("refs", List.of("BATCH:B1")));
            c.inbox().played(mine.getFirst());
            // 另一台刚才断线，五分钟后连上仍补得到；播过的那台不再来
            c.clock().pass(Duration.ofMinutes(5));
            assertThat(c.pull("WAITER_POS", "OS1")).hasSize(1);
            assertThat(c.pull("CALL_SCREEN", "CS1")).hasSize(1);
            assertThat(c.cashier()).isEmpty();
            // 没换版的端从旧接口领不到叫号
            assertThat(c.notices().claim("E", "S", "U1", "POS1")).extracting(NoticeVO::text).isEmpty();
        });
    }

    @Test void collectedOrCancelledOrdersAreNotCalled() {
        run(c -> {
            c.order("B1", "{}");
            c.ready("B1", "L1", 2);
            c.ready("B1", "L2", 1);
            assertThat(c.calls().call("E", "S", "B1", "K1").called()).isTrue();
            // 交了一部分还没取完；全部交完就是取走了，没播的撤掉
            c.kitchen("B1", "L1", "served_qty", 2, "SERVE");
            assertThat(c.calls().call("E", "S", "B1", "K2").called()).isTrue();
            c.kitchen("B1", "L2", "served_qty", 1, "SERVE");
            assertThat(c.cashier()).isEmpty();
            assertThat(c.calls().call("E", "S", "B1", "K3").reason()).isEqualTo("COLLECTED");

            // 没收到钱作废的
            c.order("B2", "{}");
            c.ready("B2", "L1", 2);
            c.writtenOff().add("B2");
            c.ready("B2", "L2", 1);
            assertThat(c.cashier()).isEmpty();
            assertThat(c.calls().call("E", "S", "B2", "K1").reason()).isEqualTo("CANCELLED");

            // 叫了还没播，整单退掉
            c.order("B3", "{}");
            c.ready("B3", "L1", 2);
            c.ready("B3", "L2", 1);
            c.returned("B3", "L1", 2, "LOSS", "PENDING");
            c.returned("B3", "L2", 1, "LOSS", "PENDING");
            c.event("DINING_SERVICE_EVENT", "B3", "LOSS");
            assertThat(c.cashier()).isEmpty();
            assertThat(c.calls().call("E", "S", "B3", "K1").reason()).isEqualTo("CANCELLED");
        });
    }

    /** 退掉没做的：停做扣在任务上；厨房开单前就取消的按这行剩几份算。退掉做坏的：报损事件先到，不等定案。 */
    @Test void theRestIsCalledAfterPartialReturns() {
        run(c -> {
            c.order("B1", "{}");
            c.ready("B1", "L1", 2);
            c.returned("B1", "L2", 1, "CANCEL", "PENDING");
            assertThat(c.cashier()).isEmpty();
            c.kitchen("B1", "L2", "void_qty", 1, "VOID");
            assertThat(c.cashier()).hasSize(1);

            c.order("B2", "{}");
            c.ready("B2", "L2", 1);
            c.ready("B2", "L1", 1);
            c.returned("B2", "L1", 1, "LOSS", "PENDING");
            c.event("DINING_SERVICE_EVENT", "B2", "LOSS");
            assertThat(c.cashier()).hasSize(1);

            // 原来两份、开单前取消一份：任务只建了一份，要做好才叫
            c.order("B3", "{}");
            c.sql("UPDATE fnb_kitchen_task SET qty=1 WHERE task_no='B3L1-K'");
            c.returned("B3", "L1", 1, "CANCEL", "HANDLED");
            c.ready("B3", "L2", 1);
            assertThat(c.cashier()).isEmpty();
            c.ready("B3", "L1", 1);
            assertThat(c.cashier()).hasSize(1);
        });
    }

    /** 做好后打翻：补做的那份做好才算齐；已经叫过的不会因为补做再自动叫一次。 */
    @Test void spoiledDishesWaitForTheRemake() {
        run(c -> {
            c.order("B1", "{}");
            c.ready("B1", "L2", 1);
            c.sql("INSERT INTO fnb_kitchen_event(entity_no,event_no,task_no,event_type,qty,ready_loss_qty)"
                    + " VALUES('E','LOSS1','B1L2-K','LOSS',1,1)");
            c.sql("INSERT INTO fnb_kitchen_ticket(entity_no,ticket_no,batch_no,kind) VALUES('E','B1-R','B1','REMAKE')");
            c.task("B1-R", "B1L2", "B1L2R-K", "B1L2-K", 1);
            c.ready("B1", "L1", 2);
            assertThat(c.cashier()).isEmpty();
            assertThat(c.calls().call("E", "S", "B1", "K1").reason()).isEqualTo("NOT_READY");
            c.ready("B1", "L2R", 1);
            c.inbox().played(c.cashier().getFirst());
            c.sql("INSERT INTO fnb_kitchen_event(entity_no,event_no,task_no,event_type,qty,ready_loss_qty)"
                    + " VALUES('E','LOSS2','B1L1-K','LOSS',1,1)");
            c.ready("B1", "L1", 1);
            assertThat(c.cashier()).isEmpty();
        });
    }

    /** 再叫一次：每台再播；同一个键只算一次；上一次没播的不留着；手动叫过就不再自动叫。 */
    @Test void staffCanCallAgain() {
        run(c -> {
            c.order("B1", "{}");
            c.ready("B1", "L1", 2);
            c.ready("B1", "L2", 1);
            var again = c.calls().call("E", "S", "B1", "K1");
            assertThat(again.called()).isTrue();
            assertThat(again.reason()).isNull();
            assertThat(again.callNo()).isEqualTo("7K2M");
            c.calls().call("E", "S", "B1", "K1");
            assertThat(c.inbox().sent).hasSize(2);
            var one = c.cashier();
            assertThat(one).hasSize(1);
            c.inbox().played(one.getFirst());
            assertThat(c.calls().call("E", "S", "B1", "K2").called()).isTrue();
            assertThat(c.cashier()).hasSize(1);

            c.order("B2", "{}");
            c.sql("UPDATE fnb_kitchen_task SET ready_qty=qty WHERE ticket_no='B2-T'");
            c.calls().call("E", "S", "B2", "K1");
            c.event("DINING_SERVICE_EVENT", "B2", "READY");
            assertThat(c.cashier()).hasSize(1);

            assertThatThrownBy(() -> c.calls().call("E", "S", "NOPE", "K")).isInstanceOf(BizException.class);
            assertThatThrownBy(() -> c.calls().call("E", "OTHER", "B1", "K")).isInstanceOf(BizException.class);
            c.sql("UPDATE fnb_order_batch SET fulfillment='DINE_IN' WHERE batch_no='B1'");
            assertThatThrownBy(() -> c.calls().call("E", "S", "B1", "K")).isInstanceOf(BizException.class);
            c.inbox().properties.setEnabled(false);
            assertThat(c.calls().call("E", "S", "B2", "K9").reason()).isEqualTo("INBOX_OFF");
        });
    }

    /** 没填称呼念取餐号、逐位念；填的像电话也不念；台湾繁体。哪个字段都没有电话。 */
    @Test void saysTheNameOrTheNumberButNeverThePhone() {
        run(c -> {
            market(c.markets(), "TW");
            for (var frozen : List.of("{}", "{\"partyName\":\"陳 0912-345 678\"}")) {
                String batch = "B" + frozen.length();
                c.order(batch, frozen);
                c.ready(batch, "L1", 2);
                c.ready(batch, "L2", 1);
                assertThat(c.cashier()).singleElement().satisfies(m -> {
                    assertThat(m).containsEntry("text", "取餐號 7K2M，您的餐點好了，請取餐")
                            .containsEntry("voiceText", "取餐號 7 K 2 M，您的餐點好了，請取餐")
                            .doesNotContainKey("callName");
                    assertThat(m.toString()).doesNotContain("0912", "345 678");
                });
            }
        });
    }

    /** 门店设过规则：只叫给收银机、用自己的文案；停用后不自动叫，店员仍叫得动。工位不能选。 */
    @Test void storeRulesDecideWhoIsCalled() {
        run(c -> {
            c.notices().saveRule("E", "S", "U1",
                    rule("PICKUP_CALL", "READY", "CASHIER", null, "{callNo} 号 {callName} 取餐", true, 0));
            c.order("B1", "{\"partyName\":\"王小姐\"}");
            c.ready("B1", "L1", 2);
            c.ready("B1", "L2", 1);
            assertThat(c.pull("WAITER_POS", "OS1")).isEmpty();
            assertThat(c.cashier()).singleElement().satisfies(m -> assertThat(m)
                    .containsEntry("text", "7K2M 号 王小姐 取餐"));
            c.notices().saveRule("E", "S", "U1",
                    rule("PICKUP_CALL", "READY", "CASHIER", null, "x", false, 0));
            c.order("B2", "{}");
            c.ready("B2", "L1", 2);
            c.ready("B2", "L2", 1);
            assertThat(c.cashier()).isEmpty();
            assertThat(c.calls().call("E", "S", "B2", "K").called()).isTrue();
            assertThat(c.pull("WAITER_POS", "OS1")).hasSize(1);
            assertThatThrownBy(() -> c.notices().saveRule("E", "S", "U1",
                    rule("PICKUP_CALL", "READY", "STATION", "ST", "x", true, 0))).isInstanceOf(BizException.class);
        });
    }
}

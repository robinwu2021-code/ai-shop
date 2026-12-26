package ai.neargo.shop.food.scenario;

import ai.neargo.shop.spi.food.DiningServiceEvent;
import ai.neargo.shop.food.entity.FnbOrderComponent;
import ai.neargo.shop.food.mapper.FoodMappers.OrderComponentMapper;
import ai.neargo.shop.common.codec.Digests;
import java.time.ZoneOffset;
import java.time.Clock;
import ai.neargo.shop.food.service.support.LinePortions;
import ai.neargo.shop.food.service.support.PrepayDiningBatches;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.event.outbox.PublishReceipt;
import ai.neargo.shop.food.entity.FnbKitchenTask;
import ai.neargo.shop.food.entity.FnbKitchenTicket;
import ai.neargo.shop.food.entity.FnbOrderBatch;
import ai.neargo.shop.food.entity.FnbOrderLine;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbSettlement;
import ai.neargo.shop.food.entity.FnbStation;
import ai.neargo.shop.food.entity.FnbStorePolicy;
import ai.neargo.shop.food.entity.FnbTable;
import ai.neargo.shop.food.entity.FnbTableOccupancy;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTaskMapper;
import ai.neargo.shop.food.mapper.FoodMappers.KitchenTicketMapper;
import ai.neargo.shop.food.mapper.FoodMappers.LineGiftMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderBatchMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLineMapper;
import ai.neargo.shop.food.mapper.FoodMappers.OrderLinePortionMapper;
import ai.neargo.shop.food.mapper.FoodMappers.PrintFactMapper;
import ai.neargo.shop.food.mapper.FoodMappers.ReturnMapper;
import ai.neargo.shop.food.mapper.FoodMappers.SettlementMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StationMapper;
import ai.neargo.shop.food.mapper.FoodMappers.StorePolicyMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableMapper;
import ai.neargo.shop.food.mapper.FoodMappers.TableOccupancyMapper;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodIndustryOperationsMapper;
import ai.neargo.shop.food.port.FoodPrintSourceFactsPortImpl;
import ai.neargo.shop.food.service.impl.FoodPrintServiceImpl;
import ai.neargo.shop.food.service.impl.ScheduledDiningDispatchServiceImpl;
import ai.neargo.shop.food.service.FoodPrintService;
import ai.neargo.shop.food.service.KitchenTaskService;
import ai.neargo.shop.food.service.ScheduledDiningDispatchService;
import ai.neargo.shop.print.api.BusinessPrintFactReady;
import ai.neargo.shop.print.api.PrintFactCursor;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintFailure;
import ai.neargo.shop.print.api.PrintScope;
import ai.neargo.shop.print.api.PrintSourceReference;
import ai.neargo.shop.spi.product.CatalogPriceSourcePort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import ai.neargo.shop.spi.food.CheckChanged.Dish;
import ai.neargo.shop.spi.food.CheckChanged.Moved;
import ai.neargo.shop.spi.food.DiningServiceEvent.Fired;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 餐饮打印（TDD-餐饮点餐事件与旁路 P2a）：真实的批次、出品单、结帐单与打印事实表（H2），商品目录与门店名是假的，
 * 发件箱换成记录器。看冻结的内容、按工位拆张、制作单与加菜单、重放不多出、出品单没建好时重试、来源端口读回同一张。
 */
class FoodPrintServiceTest extends FoodWriteGuardFixture {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LocalDateTime FIRST = LocalDateTime.of(2026, 12, 21, 4, 0);

    private record Context(FoodPrintServiceImpl service, FoodPrintSourceFactsPortImpl port, Fixture f,
            List<BusinessPrintFactReady> published, CatalogPriceSourcePort markets) {
        void taiwan() {
            when(markets.market(any())).thenReturn(marketOf("TW"));
        }

        long facts() {
            return f.sql().queryForObject("SELECT COUNT(*) FROM fnb_print_fact", Long.class);
        }

        JsonNode document(PrintFactRef ref) {
            var fact = port.snapshot(ref);
            assertThat(Digests.sha256Hex(fact.immutablePayload().canonicalJson())).isEqualTo(ref.snapshotHash());
            return JSON.readTree(fact.immutablePayload().canonicalJson());
        }
    }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(OrderBatchMapper.class, OrderLineMapper.class, SettlementMapper.class,
                    KitchenTicketMapper.class, KitchenTaskMapper.class, StationMapper.class, TableMapper.class,
                    TableOccupancyMapper.class, StorePolicyMapper.class, PrintFactMapper.class, CheckMapper.class,
                    OrderLinePortionMapper.class, LineGiftMapper.class, ReturnMapper.class, OrderComponentMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            for (var entity : List.of(FnbOrderBatch.class, FnbOrderLine.class, FnbSettlement.class,
                    FnbKitchenTicket.class, FnbKitchenTask.class, FnbStation.class, FnbTable.class,
                    FnbTableOccupancy.class, FnbStorePolicy.class, FnbReturn.class, FnbOrderComponent.class))
                create(f, entity);
            IndustrySchema.create(f.source(), "fnb_print_fact", "fnb_check_batch_membership",
                    "fnb_check_line_membership", "fnb_order_line_portion", "fnb_line_gift");
            seed(f);
            var goods = mock(GoodsCatalogQueryPort.class);
            when(goods.getGoodsBatch(any(), any(), anyList())).thenReturn(List.of(
                    new GoodsCatalogQueryPort.GoodsSummary("G1", "E", "A", "宫保鸡丁", null, true, "OK", 1),
                    new GoodsCatalogQueryPort.GoodsSummary("G2", "E", "A", "拍黄瓜", null, true, "OK", 1)));
            StoreCardQueryPort stores = numbers -> Map.of("A", new StoreDirectoryPort.StoreCard("A", "一号店", "E",
                    null, "ACTIVE", true, null, null, null, null, 0, 0));
            CatalogPriceSourcePort markets = mock(CatalogPriceSourcePort.class);
            when(markets.market(any())).thenReturn(marketOf("CN"));
            var published = new ArrayList<BusinessPrintFactReady>();
            var manager = context.getBean(PlatformTransactionManager.class);
            var service = new FoodPrintServiceImpl(sql.getMapper(PrintFactMapper.class),
                    new FoodPrintServiceImpl.Kitchen(sql.getMapper(KitchenTicketMapper.class),
                            sql.getMapper(KitchenTaskMapper.class), sql.getMapper(StationMapper.class)),
                    new FoodPrintServiceImpl.Orders(sql.getMapper(OrderBatchMapper.class),
                            sql.getMapper(OrderLineMapper.class), sql.getMapper(SettlementMapper.class),
                            sql.getMapper(CheckMapper.class), new LinePortions(sql.getMapper(OrderLinePortionMapper.class),
                                    sql.getMapper(LineGiftMapper.class), sql.getMapper(ReturnMapper.class), JSON),
                            sql.getMapper(OrderComponentMapper.class)),
                    new FoodPrintServiceImpl.Places(sql.getMapper(TableOccupancyMapper.class),
                            sql.getMapper(TableMapper.class), sql.getMapper(StorePolicyMapper.class),
                            new PrepayDiningBatches(sql.getMapper(OrderBatchMapper.class), null,
                                    Clock.fixed(FIRST.plusMinutes(30).toInstant(ZoneOffset.UTC), ZoneOffset.UTC))),
                    () -> stores, () -> goods, () -> markets, JSON, manager, manager, (event, options) -> {
                        published.add((BusinessPrintFactReady) event);
                        return new PublishReceipt("EV" + published.size(), true);
                    });
            test.accept(new Context(service, new FoodPrintSourceFactsPortImpl(sql.getMapper(PrintFactMapper.class)),
                    f, published, markets));
        });
    }

    /** 5 号桌 C1：第一批 B1 两个工位（热菜一道、凉菜两份），第二批 B2 只有热菜；B3 受理了但出品单还没建。 */
    private static void seed(Fixture f) {
        var db = f.sql();
        db.update("INSERT INTO ind_store_policy(entity_no,store_no,policy_no,industry_code,timezone,deleted) "
                + "VALUES('E','A','P1','FNB','Asia/Shanghai',0)");
        db.update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T1','A','5')");
        db.update("INSERT INTO fnb_table_occupancy(entity_no,occupancy_no,table_no,check_no) "
                + "VALUES('E','O1','T1','C1')");
        db.update("INSERT INTO fnb_station(entity_no,station_no,store_no,name) VALUES('E','ST1','A','热菜')");
        db.update("INSERT INTO fnb_station(entity_no,station_no,store_no,name) VALUES('E','ST2','A','凉菜')");
        batch(db, "B1", FIRST);
        batch(db, "B2", FIRST.plusMinutes(20));
        batch(db, "B3", FIRST.plusMinutes(30));
        line(db, "FL1", "B1", "G1", "S1", "1");
        line(db, "FL2", "B1", "G2", "S2", "2");
        line(db, "FL3", "B2", "G1", "S1", "1");
        ticket(db, "K1", "B1", "QUEUED");
        ticket(db, "K2", "B2", "QUEUED");
        task(db, "TK1", "K1", "FL1", "ST1", "1");
        task(db, "TK2", "K1", "FL2", "ST2", "2");
        task(db, "TK3", "K2", "FL3", "ST1", "1");
    }

    private static void batch(JdbcTemplate db, String no, LocalDateTime accepted) {
        db.update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,check_no,status,fulfillment,pay_mode,"
                + "accepted_at) VALUES('E',?,'A','C1','ACCEPTED','DINE_IN','POSTPAY',?)", no, accepted);
    }

    private static void line(JdbcTemplate db, String no, String batch, String goods,
            String sku, String qty) {
        db.update("INSERT INTO fnb_order_line(entity_no,food_line_no,batch_no,goods_no,sku_no,qty,unit) "
                + "VALUES('E',?,?,?,?,?,'份')", no, batch, goods, sku, new BigDecimal(qty));
    }

    private static void ticket(JdbcTemplate db, String no, String batch, String status) {
        db.update("INSERT INTO fnb_kitchen_ticket(entity_no,ticket_no,batch_no,kind,status) VALUES('E',?,?,'MAKE',?)",
                no, batch, status);
    }

    private static void task(JdbcTemplate db, String no, String ticket, String line,
            String station, String qty) {
        db.update("INSERT INTO fnb_kitchen_task(entity_no,task_no,ticket_no,food_line_no,station_no,qty,ready_qty,"
                + "served_qty,void_qty,task_role,status) VALUES('E',?,?,?,?,?,0,0,0,'MAKE','QUEUED')", no, ticket, line, station,
                new BigDecimal(qty));
    }

    private static void settlement(Fixture f, String no, String status) {
        f.sql().update("INSERT INTO fnb_settlement(entity_no,settlement_no,store_no,currency,status,quote_ref,"
                + "due_amount,core_cashier_ref,request_snapshot) VALUES('E',?,'A','CNY',?,'CHECK:C1',3000,'SO1',?)",
                no, status, "{\"checkNo\":\"C1\",\"lines\":[{\"sourceBatchNo\":\"B1\",\"skuNo\":\"S1\",\"name\":null,"
                        + "\"quantity\":1,\"amountMinor\":1000},{\"sourceBatchNo\":\"B1\",\"skuNo\":\"S2\","
                        + "\"name\":null,\"quantity\":2,\"amountMinor\":2000}]}");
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

    @Test void firstBatchPrintsOneKitchenTicketPerStationAndReplaysTheSame() {
        run(c -> {
            var refs = c.service().kitchen("E", "A", "B1");
            assertThat(refs).extracting(PrintFactRef::scene).containsExactly("KITCHEN", "KITCHEN");
            var hot = c.document(refs.get(0));
            assertThat(hot.path("source").path("type").asString()).isEqualTo("KITCHEN_RELEASE");
            assertThat(hot.path("source").path("no").asString()).isEqualTo("B1");
            assertThat(hot.path("source").path("factNo").asString()).isEqualTo(refs.get(0).factNo());
            assertThat(hot.path("store").path("name").asString()).isEqualTo("一号店");
            assertThat(hot.path("store").path("timezone").asString()).isEqualTo("Asia/Shanghai");
            var fields = hot.path("fields");
            assertThat(fields.path("tableLabel").asString()).isEqualTo("5");
            assertThat(fields.path("releaseNo").asString()).isEqualTo("K1");
            assertThat(fields.path("stationNo").asString()).isEqualTo("ST1");
            assertThat(fields.path("stationName").asString()).isEqualTo("热菜");
            assertThat(fields.path("diningMode").asString()).isEqualTo("堂食");
            assertThat(hot.path("lines")).hasSize(1);
            assertThat(hot.path("lines").get(0).path("title").asString()).isEqualTo("宫保鸡丁");
            var cold = c.document(refs.get(1));
            assertThat(cold.path("fields").path("stationName").asString()).isEqualTo("凉菜");
            assertThat(cold.path("lines").get(0).path("quantity").asString()).isEqualTo("2");
            assertThat(cold.path("lines").get(0).path("unit").asString()).isEqualTo("份");
            assertThat(c.published()).hasSize(2);
            // 重放：同一来源同一工位不再冻结，读回原来那两张，再发一次就绪（打印中心按事实去重）
            assertThat(c.service().kitchen("E", "A", "B1")).isEqualTo(refs);
            assertThat(c.facts()).isEqualTo(2);
            assertThat(c.published()).hasSize(4);
            assertThat(c.published().getFirst().factRef()).isEqualTo(refs.getFirst());
        });
    }

    /** 选项、菜的备注、整单备注都要让厨房看到；整单备注每张单只印一次。 */
    @Test void kitchenTicketShowsOptionsAndNotes() {
        run(c -> {
            c.f().sql().update("UPDATE fnb_order_line SET display_snapshot="
                    + "'{\"note\":\"不要葱\",\"options\":[\"少辣\",\"加蛋 ×2\"],\"orderNote\":\"赶时间\"}'"
                    + " WHERE batch_no='B1'");
            var line = c.document(c.service().kitchen("E", "A", "B1").get(0)).path("lines").get(0);
            assertThat(line.path("title").asString()).isEqualTo("宫保鸡丁");
            assertThat(line.path("variant").asString()).isEqualTo("少辣、加蛋 ×2");
            assertThat(line.path("preparationNote").asString()).isEqualTo("不要葱；整单：赶时间");
        });
    }

    /** 套餐：大字是本站那样，小字是同一份的其余菜；同站两样只在最后一样下面写一次。 */
    @Test void aBundlePrintsWhatThisStationMakes() {
        run(c -> {
            bundle(c.f(), "1");
            var refs = c.service().kitchen("E", "A", "B1");
            var hot = c.document(refs.get(0)).path("lines");
            assertThat(hot).hasSize(2);
            assertThat(hot.get(0).path("title").asString()).as("普通菜不变").isEqualTo("宫保鸡丁");
            assertThat(hot.get(0).has("preparationNote")).isFalse();
            assertThat(hot.get(1).path("title").asString()).isEqualTo("滷肉饭");
            assertThat(hot.get(1).path("variant").asString()).isEqualTo("少辣");
            assertThat(hot.get(1).path("preparationNote").asString()).isEqualTo("不要葱；套餐：烫青菜 · 红茶 ×2");
            var cold = c.document(refs.get(1)).path("lines");
            assertThat(cold).extracting(l -> l.path("title").asString()).containsExactly("烫青菜", "红茶");
            assertThat(cold).extracting(l -> l.path("quantity").asString()).containsExactly("1", "2");
            assertThat(cold.get(0).path("preparationNote").asString()).isEqualTo("不要葱");
            assertThat(cold.get(1).path("preparationNote").asString()).isEqualTo("不要葱；同一份套餐，还有：滷肉饭");
        });
    }

    /** 两份套餐写几份；叫起、换桌、退菜的票写法一致，退一份就写一份。 */
    @Test void everyKitchenTicketNamesTheBundleDish() {
        run(c -> {
            bundle(c.f(), "2");
            var moved = c.document(c.service().transfer("E", "A", "C1", "OP1", List.of("T1"), List.of("T2")).get(0))
                    .path("lines");
            assertThat(moved).extracting(l -> l.path("title").asString()).contains("滷肉饭");
            assertThat(moved.toString()).contains("不要葱；套餐 2 份：烫青菜 · 红茶 ×2");
            var fired = c.service().fire("E", "A", "EVF", List.of(new DiningServiceEvent.Fired("TB2", new BigDecimal("2")),
                    new DiningServiceEvent.Fired("TB3", new BigDecimal("4"))));
            var dishes = c.document(fired.getFirst()).path("lines");
            assertThat(dishes.get(1).path("preparationNote").asString())
                    .isEqualTo("不要葱；同一份套餐，共 2 份，还有：滷肉饭");
            var voided = c.document(c.service().taskEvent("E", "A", "EVV", "TB3", "VOID", new BigDecimal("2"), "客人不要")
                    .getFirst()).path("lines").get(0);
            assertThat(voided.path("title").asString()).isEqualTo("红茶");
            assertThat(voided.path("preparationNote").asString()).isEqualTo("不要葱；套餐：滷肉饭 · 烫青菜");
        });
    }

    /** 下单时没存套餐菜名的旧单照旧印套餐名与整份选项。 */
    @Test void anOldBundlePrintsAsBefore() {
        run(c -> {
            bundle(c.f(), "1");
            c.f().sql().update("UPDATE fnb_order_line SET display_snapshot='{\"options\":[\"滷肉饭\",\"红茶\"]}'"
                    + " WHERE food_line_no='FLB'");
            var cold = c.document(c.service().kitchen("E", "A", "B1").get(1)).path("lines").get(0);
            assertThat(cold.path("title").asString()).isEqualTo("拍黄瓜");
            assertThat(cold.path("variant").asString()).isEqualTo("滷肉饭、红茶");
            assertThat(cold.has("preparationNote")).isFalse();
        });
    }

    /** B1 里把凉菜那道换成一份套餐：滷肉饭在热菜站，烫青菜、红茶（一份两杯）在凉菜站。 */
    private static void bundle(Fixture f, String sets) {
        var db = f.sql();
        var count = new BigDecimal(sets);
        db.update("DELETE FROM fnb_kitchen_task WHERE task_no='TK2'");
        db.update("DELETE FROM fnb_order_line WHERE food_line_no='FL2'");
        line(db, "FLB", "B1", "G2", "SET", sets);
        db.update("UPDATE fnb_order_line SET display_snapshot='{\"selections\":[{}],\"note\":\"不要葱\",\"options\":"
                + "[\"少辣\",\"x\"],\"bundle\":[{\"skuNo\":\"R\",\"name\":\"滷肉饭\",\"qty\":1},{\"skuNo\":\"V\",\"name\":"
                + "\"烫青菜\",\"qty\":1},{\"skuNo\":\"T\",\"name\":\"红茶\",\"qty\":2}]}' WHERE food_line_no='FLB'");
        bundleDish(db, "TB1", "R", "ST1", count);
        bundleDish(db, "TB2", "V", "ST2", count);
        bundleDish(db, "TB3", "T", "ST2", count.multiply(BigDecimal.TWO));
    }

    private static void bundleDish(JdbcTemplate db, String task, String sku, String station, BigDecimal qty) {
        db.update("INSERT INTO fnb_order_component(entity_no,component_no,food_line_no,component_kind,sku_no,qty) "
                + "VALUES('E',?,'FLB','BUNDLE_INCLUDED',?,?)", "C" + task, sku, qty);
        task(db, task, "K1", "FLB", station, qty.toPlainString());
        db.update("UPDATE fnb_kitchen_task SET component_no=? WHERE task_no=?", "C" + task, task);
    }

    @Test void prepaidDineInBatchPrintsItsFrozenTable() {
        run(c -> {
            // 先付堂食（TDD-餐饮先付堂食 第 2 步）：没有预点单，桌号冻结在批次上
            c.f().sql().update("UPDATE fnb_order_batch SET check_no=NULL,pay_mode='PREPAY',"
                    + "frozen_request='{\"tableNo\":\"T1\"}' WHERE batch_no='B1'");
            var refs = c.service().kitchen("E", "A", "B1");
            var fields = c.document(refs.get(0)).path("fields");
            assertThat(fields.path("tableLabel").asString()).isEqualTo("5");
            assertThat(fields.path("releaseNo").asString()).isEqualTo("K1");
        });
    }

    @Test void laterBatchOfTheSameCheckIsAnAddition() {
        run(c -> {
            var refs = c.service().kitchen("E", "A", "B2");
            assertThat(refs).extracting(PrintFactRef::scene).containsExactly("KITCHEN_ADD");
            assertThat(refs.getFirst().sourceType()).isEqualTo("KITCHEN_ADDITION");
            var fields = c.document(refs.getFirst()).path("fields");
            assertThat(fields.path("additionNo").asString()).isEqualTo("K2");
            assertThat(fields.path("originalReleaseNo").asString()).isEqualTo("K1");
            assertThat(fields.path("diningMode").asString()).isEqualTo("堂食");
            assertThat(fields.path("batchSeq").asInt()).isEqualTo(2);
            assertThat(fields.path("batchNo").asString()).isEqualTo("B2");
        });
    }

    /** 厨房四种票要的几样：最大的那行字、用餐方式、第几批、是哪一批；台湾店写繁体，桌号照原样留着。 */
    @Test void taiwanKitchenTicketsAreWrittenInTraditionalChinese() {
        run(c -> {
            c.taiwan();
            c.f().sql().update("UPDATE fnb_order_line SET display_snapshot='{\"note\":\"不要蔥\",\"orderNote\":\"趕時間\"}'");
            var made = c.document(c.service().kitchen("E", "A", "B1").getFirst());
            var fields = made.path("fields");
            assertThat(fields.path("locale").asString()).isEqualTo("zh-Hant");
            assertThat(fields.path("placeTitle").asString()).isEqualTo("5 號桌");
            assertThat(fields.path("tableLabel").asString()).isEqualTo("5");
            assertThat(fields.path("diningMode").asString()).isEqualTo("內用");
            assertThat(fields.path("batchSeq").asInt()).isEqualTo(1);
            assertThat(fields.path("batchNo").asString()).isEqualTo("B1");
            assertThat(made.path("lines").get(0).path("preparationNote").asString()).isEqualTo("不要蔥；整單：趕時間");
            for (String action : List.of("VOID", "URGE")) {
                var event = c.document(c.service().taskEvent("E", "A", "KE-" + action, "TK3", action, BigDecimal.ONE,
                        null).getFirst()).path("fields");
                assertThat(event.path("placeTitle").asString()).isEqualTo("5 號桌");
                assertThat(event.path("diningMode").asString()).isEqualTo("內用");
                assertThat(event.path("batchSeq").asInt()).isEqualTo(2);
                assertThat(event.path("batchNo").asString()).isEqualTo("B2");
            }
            // 等叫单、结帐单还是通用版式，内容照旧
            var held = c.document(c.service().taskEvent("E", "A", "KE-HOLD", "TK3", "HOLD", BigDecimal.ONE, null)
                    .getFirst()).path("fields");
            assertThat(held.has("locale") || held.has("placeTitle")).isFalse();
        });
    }

    /** 桌码不是纯数字时怎么念：字母加「桌」，本来就是中文名的照写，并台连起来；外带是外带号，称呼另放一栏。 */
    @Test void placeTitleReadsNaturally() {
        run(c -> {
            c.taiwan();
            var expected = Map.of("A08", "A08 桌", "包廂一", "包廂一");
            expected.forEach((code, title) -> {
                c.f().sql().update("DELETE FROM fnb_print_fact");
                c.f().sql().update("UPDATE fnb_table SET code=?", code);
                assertThat(c.document(c.service().kitchen("E", "A", "B1").getFirst()).path("fields")
                        .path("placeTitle").asString()).isEqualTo(title);
            });
            c.f().sql().update("DELETE FROM fnb_print_fact");
            c.f().sql().update("UPDATE fnb_table SET code='5'");
            c.f().sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T2','A','6')");
            c.f().sql().update("INSERT INTO fnb_table_occupancy(entity_no,occupancy_no,table_no,check_no) "
                    + "VALUES('E','O2','T2','C1')");
            assertThat(c.document(c.service().kitchen("E", "A", "B1").getFirst()).path("fields")
                    .path("placeTitle").asString()).isEqualTo("5+6 號桌");
            c.f().sql().update("DELETE FROM fnb_print_fact");
            c.f().sql().update("UPDATE fnb_order_batch SET check_no=NULL,fulfillment='PICKUP',"
                    + "frozen_request='{\"partyName\":\"王小姐\"}' WHERE batch_no='B1'");
            var fields = c.document(c.service().kitchen("E", "A", "B1").getFirst()).path("fields");
            assertThat(fields.path("placeTitle").asString()).isEqualTo("外帶 B1");
            assertThat(fields.path("callName").asString()).isEqualTo("王小姐");
            assertThat(fields.path("diningMode").asString()).isEqualTo("外帶");
        });
    }

    private static CatalogPriceSourcePort.MarketFacts marketOf(String market) {
        var at = FIRST.toInstant(ZoneOffset.UTC);
        return new CatalogPriceSourcePort.MarketFacts(1, "CATALOG_MARKET",
                new CatalogPriceSourcePort.MarketScope("E", "A"), new CatalogPriceSourcePort.Market(market, "TWD", 2),
                at, at.plusSeconds(30), "R");
    }

    @Test void ticketNotBuiltYetIsRetriedAndScheduledBatchWaits() {
        run(c -> {
            assertThatThrownBy(() -> c.service().kitchen("E", "A", "B3"))
                    .isInstanceOf(FoodPrintServiceImpl.NotReady.class);
            // 消费者看的是这个返回值：false 就交回发件箱重试（FoodPrintConsumerTest）
            assertThat(c.service().freezeKitchen("E", "A", "B3")).isFalse();
            // 定时出品没到点：没有出品单也不重试
            c.f().sql().update("UPDATE fnb_order_batch SET scheduled_at=? WHERE batch_no='B3'", FIRST.plusHours(3));
            assertThat(c.service().kitchen("E", "A", "B3")).isEmpty();
            ticket(c.f().sql(), "K3", "B3", "SCHEDULED");
            assertThat(c.service().kitchen("E", "A", "B3")).isEmpty();
            assertThat(c.facts()).isZero();
        });
    }

    /** 丙7：受理时没到点不打；到点建出品任务后才登记，之后再触发、受理事件重投、登记失败后重来都还是这一张。 */
    @Test void scheduledBatchPrintsOnceWhenItIsDue() {
        run(c -> {
            var db = c.f().sql();
            LocalDateTime due = FIRST.plusHours(3);
            scheduled(c, due);
            var kitchen = mock(KitchenTaskService.class);
            when(kitchen.accepted(any(), any(), any(), any())).thenAnswer(call -> {
                // 与真的一样：第一次把定时出品单改成排队并建任务，之后只查回
                if (db.update("UPDATE fnb_kitchen_ticket SET status='QUEUED',version=version+1 "
                        + "WHERE batch_no='B3' AND status='SCHEDULED'") == 1)
                    task(db, "TK9", db.queryForObject("SELECT ticket_no FROM fnb_kitchen_ticket WHERE batch_no='B3'",
                            String.class), "FL9", "ST1", "1");
                return null;
            });
            var broken = new AtomicBoolean(true);
            var prints = mock(FoodPrintService.class);
            when(prints.freezeKitchen(any(), any(), any())).thenAnswer(call -> {
                if (broken.getAndSet(false)) throw new IllegalStateException("行业库断了一下");
                return c.service().freezeKitchen(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            });

            assertThat(c.service().freezeKitchen("E", "A", "B3")).as("受理时还没到点").isTrue();
            assertThat(dispatch(c, kitchen, prints, due.minusSeconds(1)).completed()).isZero();
            assertThat(c.facts()).isZero();

            // 到点：任务建了、登记没成，留着下一轮重来
            assertThat(dispatch(c, kitchen, prints, due).pending()).isOne();
            assertThat(c.facts()).isZero();
            assertThat(dispatch(c, kitchen, prints, due.plusMinutes(5)).completed()).isOne();
            assertThat(c.facts()).isOne();
            assertThat(c.published()).hasSize(1);
            var ref = c.published().getFirst().factRef();
            assertThat(c.document(ref).path("lines").get(0).path("title").asString()).isEqualTo("宫保鸡丁");
            // 打印设定在受理之后改过也要出：打印中心拿这个时刻跟设定的修改时刻比
            assertThat(c.port().snapshot(ref).occurredAt()).isAfter(FIRST.plusMinutes(30).toInstant(ZoneOffset.UTC));

            // 再到一轮没有待下达的；受理事件这时重投读回同一张
            assertThat(dispatch(c, kitchen, prints, due.plusMinutes(10)).completed()).isZero();
            assertThat(c.service().kitchen("E", "A", "B3")).containsExactly(ref);
            assertThat(c.facts()).isOne();
        });
    }

    /** 没开打印的店照样到点下厨。 */
    @Test void scheduledBatchStillReachesTheKitchenWithoutPrinting() {
        run(c -> {
            LocalDateTime due = FIRST.plusHours(3);
            scheduled(c, due);
            var kitchen = mock(KitchenTaskService.class);
            assertThat(dispatch(c, kitchen, null, due).completed()).isOne();
            verify(kitchen).accepted("E", "A", "B3", "SCHEDULED_DISPATCH:B3");
            assertThat(c.facts()).isZero();
        });
    }

    /** B3 改成预约取餐，按真实建表登记一张定时出品单。 */
    private static void scheduled(Context c, LocalDateTime due) {
        var db = c.f().sql();
        db.execute("DROP TABLE fnb_kitchen_ticket");
        db.execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR "
                + "'ai.neargo.shop.food.scenario.ServiceEntitlementPersistenceTest.utc'");
        IndustrySchema.create(c.f().source(), "fnb_kitchen_ticket");
        db.execute("CREATE TABLE fnb_capacity_claim(id BIGINT,entity_no VARCHAR(32),store_no VARCHAR(32),"
                + "slot_no VARCHAR(64),batch_no VARCHAR(64),status VARCHAR(24))");
        db.execute("CREATE TABLE fnb_service_slot(entity_no VARCHAR(32),slot_no VARCHAR(64),dispatch_at DATETIME(3))");
        db.update("UPDATE fnb_order_batch SET scheduled_at=?,fulfillment='TAKEAWAY',check_no=NULL WHERE batch_no='B3'",
                due.plusMinutes(30));
        line(db, "FL9", "B3", "G1", "S1", "1");
        new FoodIndustryOperationsMapper(c.f().source()).createScheduledDispatch("E", "A", "B3", due, "actor");
    }

    private static ScheduledDiningDispatchService.Report dispatch(Context c, KitchenTaskService kitchen,
            FoodPrintService prints, LocalDateTime now) {
        return new ScheduledDiningDispatchServiceImpl(new FoodBusinessOperationsMapper(c.f().source()),
                new FoodIndustryOperationsMapper(c.f().source()), new DataSourceTransactionManager(c.f().source()),
                kitchen, () -> prints, Clock.fixed(now.toInstant(ZoneOffset.UTC), ZoneOffset.UTC)).runDue(10);
    }

    @Test void settledCheckoutPrintsTheBillWithItsPayment() {
        run(c -> {
            settlement(c.f(), "FS0", "COLLECTING");
            assertThat(c.service().checkout("E", "A", "FS0")).isEmpty();
            settlement(c.f(), "FS1", "SETTLED");
            var refs = c.service().checkout("E", "A", "FS1");
            assertThat(refs).extracting(PrintFactRef::scene).containsExactly("CHECKOUT");
            var doc = c.document(refs.getFirst());
            assertThat(doc.path("currency").asString()).isEqualTo("CNY");
            assertThat(doc.path("fields").path("tableLabel").asString()).isEqualTo("5");
            assertThat(doc.path("fields").path("settlementNo").asString()).isEqualTo("FS1");
            var due = doc.path("fields").path("receivableAmount");
            assertThat(due.path("minor").asString()).isEqualTo("3000");
            assertThat(due.path("scale").asInt()).isEqualTo(2);
            assertThat(doc.path("lines")).hasSize(2);
            assertThat(doc.path("lines").get(1).path("title").asString()).isEqualTo("拍黄瓜");
            assertThat(doc.path("lines").get(1).path("lineAmount").path("minor").asString()).isEqualTo("2000");
            var payment = doc.path("payments").get(0);
            assertThat(payment.path("paymentNo").asString()).isEqualTo("SO1");
            assertThat(payment.path("methodLabel").asString()).isEqualTo("门店订单");
            assertThat(doc.path("fields").has("locale")).as("大陆的店不写，票面逐字不变").isFalse();
            assertThat(payment.path("receivedAmount").path("minor").asString()).isEqualTo("3000");
            assertThat(c.service().checkout("E", "A", "FS1")).isEqualTo(refs);
            assertThat(c.facts()).isEqualTo(1);
        });
    }

    /** 店员后付外带按批次结的帐：没有桌，小票写自取 */
    @Test void takeawayCheckoutReceiptSaysPickupInsteadOfATable() {
        run(c -> {
            settlement(c.f(), "FS5", "SETTLED");
            c.f().sql().update("UPDATE fnb_settlement SET quote_ref='BATCH:B1',"
                    + "request_snapshot=REPLACE(request_snapshot,'\"checkNo\":\"C1\"','\"checkNo\":null')");
            var doc = c.document(c.service().checkout("E", "A", "FS5").getFirst());
            assertThat(doc.path("fields").path("tableLabel").asString()).isEqualTo("自取");
            assertThat(doc.path("lines")).hasSize(2);
        });
    }

    /** 台湾的店：预结单、结帐单写明用繁体，餐饮自己写的字也是繁体；菜名照商家填的 */
    @Test void billsOfATaiwanStoreAreTraditional() {
        run(c -> {
            c.taiwan();
            settlement(c.f(), "FS1", "SETTLED");
            var doc = c.document(c.service().checkout("E", "A", "FS1").getFirst());
            assertThat(doc.path("fields").path("locale").asString()).isEqualTo("zh-Hant");
            assertThat(doc.path("fields").path("tableLabel").asString()).isEqualTo("5");
            assertThat(doc.path("payments").get(0).path("methodLabel").asString()).isEqualTo("門市訂單");
            assertThat(doc.path("lines").get(1).path("title").asString()).isEqualTo("拍黄瓜");

            settlement(c.f(), "FS2", "COLLECTING");
            var bill = c.service().preBill("E", "A", "C1");
            var ref = c.port().resolveReference(new PrintSourceReference("FOOD_BILL", "FS2", bill.factNo(), null,
                    "PRE_BILL"), new PrintScope("MAIN", "E", "A"));
            assertThat(c.document(ref).path("fields").path("locale").asString()).isEqualTo("zh-Hant");
        });
    }

    @Test void aTaiwanTakeawayAndItsGiftsAreTraditional() {
        run(c -> {
            c.taiwan();
            settlement(c.f(), "FS5", "SETTLED");
            String food = c.f().sql().queryForObject("SELECT food_line_no FROM fnb_order_line WHERE batch_no='B1'"
                    + " AND sku_no='S2'", String.class);
            c.f().sql().update("UPDATE fnb_settlement SET core_cashier_ref=NULL,due_amount=0,quote_ref='BATCH:B1',"
                    + "request_snapshot=?", "{\"checkNo\":null,\"lines\":[],\"gifts\":[{\"batchNo\":\"B1\","
                    + "\"foodLineNo\":\"" + food + "\",\"portionNo\":\"P1\",\"quantity\":1,\"amountMinor\":1000}]}");
            var doc = c.document(c.service().checkout("E", "A", "FS5").getFirst());
            assertThat(doc.path("fields").path("tableLabel").asString()).isEqualTo("外帶");
            assertThat(doc.path("lines").get(0).path("title").asString()).isEqualTo("拍黄瓜（贈送）");
            assertThat(doc.path("payments").get(0).path("methodLabel").asString()).isEqualTo("贈送");
        });
    }

    @Test void preBillNeedsACollectingCheckoutAndIsFrozenOnce() {
        run(c -> {
            assertThatThrownBy(() -> c.service().preBill("E", "A", "C1"))
                    .isInstanceOfSatisfying(BizException.class,
                            e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
            settlement(c.f(), "FS2", "COLLECTING");
            c.f().sql().update("UPDATE fnb_order_line SET display_snapshot='{\"options\":[\"少辣\"]}'");
            var bill = c.service().preBill("E", "A", "C1");
            assertThat(bill.scene()).isEqualTo("PRE_BILL");
            assertThat(bill.sourceNo()).isEqualTo("FS2");
            assertThat(c.service().preBill("E", "A", "C1")).isEqualTo(bill);
            assertThat(c.published()).isEmpty();
            // 打印中心的打印请求按单据号找回这一张
            var scope = new PrintScope("MAIN", "E", "A");
            var ref = c.port().resolveReference(
                    new PrintSourceReference("FOOD_BILL", "FS2", bill.factNo(), null, "PRE_BILL"), scope);
            var doc = c.document(ref);
            assertThat(doc.path("fields").path("billRevision").asString()).isEqualTo("FS2");
            assertThat(doc.path("lines").get(0).path("variant").asString()).isEqualTo("少辣");
            assertThat(doc.has("payments")).isFalse();
        });
    }

    @Test void sourcePortScansPagesAndRefusesAmbiguousReferences() {
        run(c -> {
            var refs = c.service().kitchen("E", "A", "B1");
            var scope = new PrintScope("MAIN", "E", "A");
            Instant now = Instant.now();
            var cursor = new PrintFactCursor(scope, "KITCHEN_RELEASE", now.minus(1, ChronoUnit.DAYS),
                    now.plus(1, ChronoUnit.DAYS), null, null);
            var first = c.port().scan(cursor, 1);
            assertThat(first.facts()).hasSize(1);
            assertThat(first.hasMore()).isTrue();
            var second = c.port().scan(first.nextCursor(), 1);
            assertThat(second.facts()).hasSize(1);
            var third = c.port().scan(second.nextCursor(), 1);
            assertThat(third.facts()).isEmpty();
            assertThat(third.hasMore()).isFalse();
            assertThat(List.of(first.facts().getFirst(), second.facts().getFirst()))
                    .containsExactlyInAnyOrderElementsOf(refs);
            // 一批拆成两个工位：只给批次号找不出是哪一张
            assertThatThrownBy(() -> c.port().resolveReference(
                    new PrintSourceReference("KITCHEN_RELEASE", "B1", null, null, "KITCHEN"), scope))
                    .isInstanceOf(PrintFailure.class);
            assertThat(c.port().resolveReference(new PrintSourceReference("KITCHEN_RELEASE", "B1",
                    refs.get(1).factNo(), null, "KITCHEN"), scope)).isEqualTo(refs.get(1));
            assertThat(c.port().executionGuard(refs.getFirst()).allowed()).isTrue();
            var other = new PrintFactRef("MAIN", "E", "OTHER", refs.getFirst().sourceType(), refs.getFirst().factNo(),
                    "1", "KITCHEN", refs.getFirst().snapshotHash());
            assertThatThrownBy(() -> c.port().snapshot(other)).isInstanceOf(PrintFailure.class);
        });
    }

    /** P2b：退菜一条任务出退菜单，原票号是同批次同工位出品单的打印事实号；催菜同理；别的动作不打；按后厨事件号去重。 */
    @Test void kitchenVoidAndUrgePointAtTheOriginalKitchenFact() {
        run(c -> {
            var released = c.service().kitchen("E", "A", "B1");
            var voided = c.service().taskEvent("E", "A", "KE1", "TK2", "VOID", new BigDecimal("1"), "顾客不要了");
            assertThat(voided).extracting(PrintFactRef::scene).containsExactly("KITCHEN_VOID");
            var doc = c.document(voided.getFirst());
            var fields = doc.path("fields");
            assertThat(fields.path("voidNo").asString()).isEqualTo("KE1");
            assertThat(fields.path("voidReason").asString()).isEqualTo("顾客不要了");
            assertThat(fields.path("originalReleaseNo").asString()).isEqualTo("K1");
            assertThat(fields.path("originalTicketNo").asString()).isEqualTo(released.get(1).factNo());
            assertThat(fields.path("stationName").asString()).isEqualTo("凉菜");
            assertThat(fields.path("tableLabel").asString()).isEqualTo("5");
            assertThat(doc.path("lines").get(0).path("title").asString()).isEqualTo("拍黄瓜");
            assertThat(doc.path("lines").get(0).path("quantity").asString()).isEqualTo("1");
            assertThat(c.service().taskEvent("E", "A", "KE1", "TK2", "VOID", BigDecimal.ONE, null))
                    .isEqualTo(voided);
            var urged = c.service().taskEvent("E", "A", "KE2", "TK3", "URGE", BigDecimal.ONE, null);
            assertThat(urged).extracting(PrintFactRef::sourceType).containsExactly("KITCHEN_URGE");
            var urge = c.document(urged.getFirst()).path("fields");
            assertThat(urge.path("urgeNo").asString()).isEqualTo("KE2");
            // B2 的出品单没冻结过：原票号退回出品单号，打印中心查不到就记「原票结果待核实」
            assertThat(urge.path("originalTicketNo").asString()).isEqualTo("K2");
            assertThat(c.service().taskEvent("E", "A", "KE3", "TK1", "START", BigDecimal.ONE, null)).isEmpty();
            assertThat(c.facts()).isEqualTo(4);
        });
    }

    /** 外带没有桌：每张厨房单都写批次号末四位，和店员手机上的外带号对得上；先付、后付一样，还没有门店订单号也写得出。 */
    @Test void takeawayKitchenTicketsCarryTheNumberStaffSee() {
        run(c -> {
            for (String mode : List.of("PREPAY", "POSTPAY")) {
                String batch = "FBAT2612240000" + ("PREPAY".equals(mode) ? "7K3M" : "9XQ2");
                String ticket = "K-" + mode, task = "TK-" + mode;
                c.f().sql().update("INSERT INTO fnb_order_batch(entity_no,batch_no,store_no,status,fulfillment,pay_mode,"
                        + "accepted_at,frozen_request) VALUES('E',?,'A','ACCEPTED','PICKUP',?,?,?)", batch, mode, FIRST,
                        "PREPAY".equals(mode) ? "{\"partyName\":\"王小姐\"}" : "{\"partyName\":\"0912-345-678\"}");
                line(c.f().sql(), "FL-" + mode, batch, "G1", "S1", "1");
                ticket(c.f().sql(), ticket, batch, "QUEUED");
                task(c.f().sql(), task, ticket, "FL-" + mode, "ST1", "1");
                // 称呼像电话的不印，和叫号同一条规则
                String expected = "PREPAY".equals(mode) ? "自取 7K3M 王小姐" : "自取 9XQ2";
                var made = c.service().kitchen("E", "A", batch);
                assertThat(made).extracting(PrintFactRef::scene).containsExactly("KITCHEN");
                assertThat(c.document(made.getFirst()).path("fields").path("tableLabel").asString()).isEqualTo(expected);
                for (String action : List.of("VOID", "URGE", "HOLD", "FIRE")) {
                    var refs = c.service().taskEvent("E", "A", "KE-" + mode + action, task, action, BigDecimal.ONE, null);
                    assertThat(c.document(refs.getFirst()).path("fields").path("tableLabel").asString())
                            .as(action).isEqualTo(expected);
                }
            }
        });
    }

    private static void hold(Context c, String... tasks) {
        for (String task : tasks)
            c.f().sql().update("UPDATE fnb_kitchen_task SET status='HELD' WHERE task_no=?", task);
    }

    /** 整单备注印在第一道菜上，不能把那道菜的「等叫」盖掉；没有整单备注的照旧。 */
    @Test void anOrderNoteKeepsTheHoldMark() {
        for (var want : Map.of("{\"orderNote\":\"赶时间\"}", "等叫；整单：赶时间",
                "{\"note\":\"不要葱\",\"orderNote\":\"赶时间\"}", "等叫；不要葱；整单：赶时间",
                "{\"note\":\"不要葱\"}", "等叫；不要葱",
                "{}", "等叫").entrySet()) {
            run(c -> {
                hold(c, "TK1");
                c.f().sql().update("UPDATE fnb_order_line SET display_snapshot=? WHERE batch_no='B1'", want.getKey());
                assertThat(c.document(c.service().kitchen("E", "A", "B1").getFirst()).path("lines").get(0)
                        .path("preparationNote").asString()).isEqualTo(want.getValue());
            });
        }
    }

    /** 一次叫起：每个工位一张，几道菜合在一起；重送读回同一张；另一次叫起是另一张。 */
    @Test void firingSeveralDishesPrintsOneTicketPerStation() {
        run(c -> {
            c.taiwan();
            var released = c.service().kitchen("E", "A", "B1");
            hold(c, "TK1", "TK2", "TK3");
            var fired = List.of(new Fired("TK1", BigDecimal.ONE), new Fired("TK2", new BigDecimal("2")),
                    new Fired("TK3", BigDecimal.ONE));
            var refs = c.service().fire("E", "A", "KE1", fired);
            assertThat(refs).extracting(PrintFactRef::scene).containsExactly("KITCHEN_FIRE", "KITCHEN_FIRE");
            var hot = c.document(refs.get(0));
            assertThat(hot.path("fields").path("placeTitle").asString()).isEqualTo("5 號桌");
            assertThat(hot.path("fields").path("stationName").asString()).isEqualTo("热菜");
            assertThat(hot.path("fields").path("locale").asString()).isEqualTo("zh-Hant");
            assertThat(hot.path("fields").path("fireNo").asString()).isEqualTo("KE1");
            assertThat(hot.path("fields").path("originalTicketNo").asString()).isEqualTo(released.getFirst().factNo());
            // 热菜这张跨两批，写不了是第几批
            assertThat(hot.path("fields").has("batchSeq") || hot.path("fields").has("batchNo")).isFalse();
            assertThat(hot.path("lines").valueStream().map(l -> l.path("lineRef").asString()))
                    .containsExactly("TK1", "TK3");
            var coldTicket = c.document(refs.get(1));
            assertThat(coldTicket.path("fields").path("batchSeq").asInt()).isEqualTo(1);
            assertThat(coldTicket.path("lines")).hasSize(1);
            assertThat(coldTicket.path("lines").get(0).path("quantity").asString()).isEqualTo("2");
            long before = c.facts();
            assertThat(c.service().fire("E", "A", "KE1", fired)).isEqualTo(refs);
            assertThat(c.facts()).isEqualTo(before);
            assertThat(c.service().fire("E", "A", "KE2", fired)).doesNotContainAnyElementsOf(refs);
        });
    }

    /** 叫起时已经退掉的不印，退了一部分的只印剩下的；整张都退完就不出票。换包前发出的旧事件也一样。 */
    @Test void returnedDishesAreNeverFired() {
        run(c -> {
            c.f().sql().update("UPDATE fnb_kitchen_task SET status='VOIDED',void_qty=1 WHERE task_no='TK1'");
            c.f().sql().update("UPDATE fnb_kitchen_task SET void_qty=1 WHERE task_no='TK2'");
            var refs = c.service().fire("E", "A", "KE1", List.of(new Fired("TK1", BigDecimal.ONE),
                    new Fired("TK2", BigDecimal.ONE)));
            assertThat(refs).hasSize(1);
            var lines = c.document(refs.getFirst()).path("lines");
            assertThat(lines).hasSize(1);
            assertThat(lines.get(0).path("lineRef").asString()).isEqualTo("TK2");
            assertThat(lines.get(0).path("quantity").asString()).isEqualTo("1");
            assertThat(c.service().fire("E", "A", "KE2", List.of(new Fired("TK1", BigDecimal.ONE)))).isEmpty();
            var old = c.service().taskEvent("E", "A", "KE3", "TK2", "FIRE", new BigDecimal("2"), null);
            assertThat(c.document(old.getFirst()).path("lines").get(0).path("quantity").asString()).isEqualTo("1");
        });
    }

    /** 换桌单最大一行：新旧桌号；台湾店用繁体，中文桌名照写，并台连起来。还没叫起的菜标「等叫」。 */
    @Test void movedTableTicketShowsBothTables() {
        run(c -> {
            c.taiwan();
            c.f().sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T2','A','8')");
            c.f().sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T3','A','包廂一')");
            hold(c, "TK3");
            var refs = c.service().transfer("E", "A", "C1", "OP1", List.of("T1"), List.of("T2"));
            var doc = c.document(refs.getFirst());
            assertThat(doc.path("fields").path("placeTitle").asString()).isEqualTo("5 → 8 號桌");
            assertThat(doc.path("fields").path("diningMode").asString()).isEqualTo("內用");
            assertThat(doc.path("fields").path("locale").asString()).isEqualTo("zh-Hant");
            assertThat(doc.path("lines").get(0).has("preparationNote")).isFalse();
            assertThat(doc.path("lines").get(1).path("preparationNote").asString()).isEqualTo("等叫");
            assertThat(c.document(c.service().transfer("E", "A", "C1", "OP2", List.of("T1", "T2"), List.of("T3"))
                    .getFirst()).path("fields").path("placeTitle").asString()).isEqualTo("5+8 → 包廂一");
        });
    }

    /** P2b：换台按工位出单，只列没上桌的量，做好没端走的也算；上完的工位不出；整桌上完一张都不出。按换台操作号去重。 */
    @Test void tableTransferListsOnlyUnservedDishesPerStation() {
        run(c -> {
            c.f().sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T2','A','8')");
            c.f().sql().update("UPDATE fnb_kitchen_task SET ready_qty=1 WHERE task_no='TK1'");
            c.f().sql().update("UPDATE fnb_kitchen_task SET ready_qty=2,served_qty=2 WHERE task_no='TK2'");
            c.f().sql().update("UPDATE fnb_kitchen_task SET void_qty=1 WHERE task_no='TK3'");
            var refs = c.service().transfer("E", "A", "C1", "OP1", List.of("T1"), List.of("T2"));
            assertThat(refs).extracting(PrintFactRef::scene).containsExactly("TABLE_TRANSFER");
            var doc = c.document(refs.getFirst());
            var fields = doc.path("fields");
            assertThat(fields.path("transferNo").asString()).isEqualTo("OP1");
            assertThat(fields.path("fromTableLabel").asString()).isEqualTo("5");
            assertThat(fields.path("toTableLabel").asString()).isEqualTo("8");
            assertThat(fields.path("stationName").asString()).isEqualTo("热菜");
            assertThat(doc.path("lines")).hasSize(1);
            assertThat(doc.path("lines").get(0).path("lineRef").asString()).isEqualTo("TK1");
            assertThat(c.service().transfer("E", "A", "C1", "OP1", List.of("T1"), List.of("T2"))).isEqualTo(refs);
            c.f().sql().update("UPDATE fnb_kitchen_task SET served_qty=qty");
            assertThat(c.service().transfer("E", "A", "C1", "OP2", List.of("T2"), List.of("T1"))).isEmpty();
            assertThat(c.facts()).isEqualTo(1);
        });
    }

    private static void secondTable(Fixture f) {
        f.sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T2','A','8')");
    }

    /** 加桌：出自己那种单，写加完的桌号；规则与换台一样。 */
    @Test void addedTablePrintsItsOwnTicket() {
        run(c -> {
            secondTable(c.f());
            c.taiwan();
            var refs = c.service().combine("E", "A", "C1", "OP1", List.of("T1"), List.of("T1", "T2"));
            assertThat(refs).extracting(PrintFactRef::scene).containsOnly("TABLE_COMBINE").hasSize(2);
            assertThat(c.document(refs.getFirst()).path("fields").path("placeTitle").asString()).isEqualTo("5 → 5+8 號桌");
            assertThat(c.port().snapshot(refs.getFirst()).triggerType()).isEqualTo("FOOD_TABLE_COMBINED");
            assertThat(c.service().combine("E", "A", "C1", "OP1", List.of("T1"), List.of("T1", "T2"))).isEqualTo(refs);
        });
    }

    /** 并帐、拆菜、移批次：只印搬走的，拆几份写几份，上过桌的不写；各是各的单，同一次操作重送不重复。 */
    @Test void movedDishesPrintOnlyWhatMoved() {
        run(c -> {
            secondTable(c.f());
            var from = List.of("T1");
            var to = List.of("T2");
            var split = c.service().moved("E", "A", "CHECK_LINE_SPLIT", "OP1",
                    new Moved(from, to, List.of(new Dish("B1", "FL2", BigDecimal.ONE))));
            assertThat(split).extracting(PrintFactRef::scene).containsExactly("DISH_MOVE");
            var doc = c.document(split.getFirst());
            assertThat(doc.path("fields").path("placeTitle").asString()).isEqualTo("5 → 8 号桌");
            assertThat(doc.path("fields").path("stationName").asString()).isEqualTo("凉菜");
            assertThat(doc.path("lines")).hasSize(1);
            assertThat(doc.path("lines").get(0).path("quantity").asString()).as("点了两份，只拆走一份").isEqualTo("1");
            assertThat(c.service().moved("E", "A", "CHECK_LINE_SPLIT", "OP1",
                    new Moved(from, to, List.of(new Dish("B1", "FL2", BigDecimal.ONE))))).isEqualTo(split);

            var batch = c.service().moved("E", "A", "MOVE_BATCH", "OP2",
                    new Moved(from, to, List.of(new Dish("B2", null, null))));
            assertThat(batch).extracting(PrintFactRef::scene).containsExactly("BATCH_MOVE");
            assertThat(c.document(batch.getFirst()).path("lines").get(0).path("lineRef").asString()).isEqualTo("TK3");

            c.f().sql().update("UPDATE fnb_kitchen_task SET served_qty=qty WHERE task_no='TK1'");
            var merged = c.service().moved("E", "A", "CHECK_MERGE", "OP3", new Moved(from, to, List.of(
                    new Dish("B1", "FL1", BigDecimal.ONE), new Dish("B1", "FL2", BigDecimal.ONE),
                    new Dish("B1", "FL2", BigDecimal.ONE))));
            assertThat(merged).extracting(PrintFactRef::scene).containsExactly("CHECK_MERGE");
            assertThat(c.document(merged.getFirst()).path("lines").get(0).path("quantity").asString())
                    .as("拆成两份的同一道菜一起搬，份数相加").isEqualTo("2");
            assertThat(c.service().moved("E", "A", "MOVE_LINES", "OP4",
                    new Moved(from, to, List.of(new Dish("B2", "FL3", null)))))
                    .extracting(PrintFactRef::scene).containsExactly("DISH_MOVE");
            assertThat(c.service().moved("E", "A", "SET_GUESTS", "OP5",
                    new Moved(from, to, List.of(new Dish("B1", null, null))))).isEmpty();
        });
    }

    /** 换台看菜现在归哪桌：并进来的要改送，已经拆走的不写。 */
    @Test void transferFollowsDishesThatChangedChecks() {
        run(c -> {
            secondTable(c.f());
            var db = c.f().sql();
            db.update("INSERT INTO fnb_check_line_membership(entity_no,store_no,membership_no,check_no,batch_no,"
                    + "food_line_no,active_line_no,qty,unit,operation_no,attached_at) "
                    + "VALUES('E','A','M1','C2','B1','FL1','FL1',1,'份','X',CURRENT_TIMESTAMP)");
            var refs = c.service().transfer("E", "A", "C1", "OP1", List.of("T1"), List.of("T2"));
            assertThat(refs.stream().flatMap(ref -> c.document(ref).path("lines").valueStream())
                    .map(line -> line.path("lineRef").asString())).containsExactlyInAnyOrder("TK2", "TK3");
            assertThat(c.service().transfer("E", "A", "C2", "OP2", List.of("T2"), List.of("T1")).stream()
                    .flatMap(ref -> c.document(ref).path("lines").valueStream())
                    .map(line -> line.path("lineRef").asString())).containsExactly("TK1");
        });
    }

    /** 重做、报损：写份数、原因、原来那张票。 */
    @Test void remakeAndLossSayWhy() {
        run(c -> {
            var released = c.service().kitchen("E", "A", "B1");
            for (String action : List.of("REMAKE", "LOSS")) {
                var refs = c.service().taskEvent("E", "A", "KE-" + action, "TK1", action, BigDecimal.ONE, "掉了");
                assertThat(refs).extracting(PrintFactRef::scene).containsExactly("KITCHEN_" + action);
                var fields = c.document(refs.getFirst()).path("fields");
                String name = action.toLowerCase();
                assertThat(fields.path(name + "No").asString()).isEqualTo("KE-" + action);
                assertThat(fields.path(name + "Reason").asString()).isEqualTo("掉了");
                assertThat(fields.path("placeTitle").asString()).isEqualTo("5 号桌");
                assertThat(fields.path("originalTicketNo").asString()).isEqualTo(released.getFirst().factNo());
            }
        });
    }

    /** 把整桌改成先付：没有预点单，B2 按新写法记桌号，B1 是只冻结在请求里的旧批次。 */
    private static void prepaid(Fixture f) {
        f.sql().update("UPDATE fnb_order_batch SET check_no=NULL,pay_mode='PREPAY',"
                + "frozen_request='{\"tableNo\":\"T1\"}'");
        f.sql().update("UPDATE fnb_order_batch SET table_no='T1' WHERE batch_no='B2'");
    }

    @Test void prepaidKitchenActionsPrintTheTable() {
        run(c -> {
            prepaid(c.f());
            var number = Map.of("VOID", "voidNo", "URGE", "urgeNo", "HOLD", "holdNo", "FIRE", "fireNo");
            var scene = Map.of("VOID", "KITCHEN_VOID", "URGE", "URGE", "HOLD", "KITCHEN_HOLD", "FIRE", "KITCHEN_FIRE");
            for (String action : number.keySet())
                for (String task : List.of("TK1", "TK3")) {
                    String event = "KE-" + action + task;
                    var refs = c.service().taskEvent("E", "A", event, task, action, BigDecimal.ONE, null);
                    assertThat(refs).extracting(PrintFactRef::scene).containsExactly(scene.get(action));
                    var fields = c.document(refs.getFirst()).path("fields");
                    assertThat(fields.path("tableLabel").asString()).as(event).isEqualTo("5");
                    assertThat(fields.path(number.get(action)).asString()).isEqualTo(event);
                }
        });
    }

    @Test void postpaidHoldAndFirePrintTheTableAndTheOriginalTicket() {
        run(c -> {
            var released = c.service().kitchen("E", "A", "B1");
            for (String action : List.of("HOLD", "FIRE")) {
                var refs = c.service().taskEvent("E", "A", "KE-" + action, "TK1", action, BigDecimal.ONE, null);
                var fields = c.document(refs.getFirst()).path("fields");
                assertThat(fields.path("tableLabel").asString()).isEqualTo("5");
                assertThat(fields.path("originalTicketNo").asString()).isEqualTo(released.getFirst().factNo());
            }
        });
    }

    @Test void prepaidSecondOrderIsAnAdditionWhileTheFirstIsStillDining() {
        run(c -> {
            prepaid(c.f());
            assertThat(c.service().kitchen("E", "A", "B1")).extracting(PrintFactRef::scene).containsOnly("KITCHEN");
            var added = c.service().kitchen("E", "A", "B2");
            assertThat(added).extracting(PrintFactRef::scene).containsExactly("KITCHEN_ADD");
            var fields = c.document(added.getFirst()).path("fields");
            assertThat(fields.path("tableLabel").asString()).isEqualTo("5");
            assertThat(fields.path("originalReleaseNo").asString()).isEqualTo("K1");
        });
    }

    /** 上一桌客人的单早过了用餐时长：新客人的第一单不能当成加菜。 */
    @Test void prepaidOrderAfterThePreviousGuestsLeftIsANewTicket() {
        run(c -> {
            prepaid(c.f());
            c.f().sql().update("UPDATE fnb_order_batch SET accepted_at=? WHERE batch_no='B1'", FIRST.minusHours(5));
            assertThat(c.service().kitchen("E", "A", "B2")).extracting(PrintFactRef::scene)
                    .containsExactly("KITCHEN");
        });
    }

    @Test void heldDishIsMarkedOnTheKitchenTicket() {
        run(c -> {
            c.f().sql().update("UPDATE fnb_kitchen_task SET status='HELD' WHERE task_no='TK1'");
            c.f().sql().update("UPDATE fnb_order_line SET display_snapshot='{\"note\":\"不要葱\"}' "
                    + "WHERE food_line_no='FL1'");
            var refs = c.service().kitchen("E", "A", "B1");
            assertThat(c.document(refs.get(0)).path("lines").get(0).path("preparationNote").asString())
                    .isEqualTo("等叫；不要葱");
            assertThat(c.document(refs.get(1)).path("lines").get(0).has("preparationNote")).isFalse();
        });
    }

    @Test void prepaidTableMovePrintsUnfinishedDishesByBatch() {
        run(c -> {
            prepaid(c.f());
            c.f().sql().update("INSERT INTO fnb_table(entity_no,table_no,store_no,code) VALUES('E','T2','A','8')");
            var refs = c.service().transferBatches("E", "A", List.of("B2"), "MV1", List.of("T1"), List.of("T2"));
            assertThat(refs).extracting(PrintFactRef::scene).containsExactly("TABLE_TRANSFER");
            var doc = c.document(refs.getFirst());
            assertThat(doc.path("fields").path("fromTableLabel").asString()).isEqualTo("5");
            assertThat(doc.path("fields").path("toTableLabel").asString()).isEqualTo("8");
            assertThat(doc.path("lines")).hasSize(1);
            assertThat(doc.path("lines").get(0).path("lineRef").asString()).isEqualTo("TK3");
            assertThat(c.service().transferBatches("E", "A", List.of("B2"), "MV1", List.of("T1"), List.of("T2")))
                    .isEqualTo(refs);
        });
    }

    /** 赠的菜在小票上单列、金额 0、写明赠送；整桌全赠没有门店订单也打得出来 */
    @Test void giftedDishesArePrintedAtZero() {
        run(c -> {
            c.f().sql().execute("ALTER TABLE fnb_settlement ALTER COLUMN request_snapshot VARCHAR(4000)");
            settlement(c.f(), "FS1", "SETTLED");
            String food = c.f().sql().queryForObject("SELECT food_line_no FROM fnb_order_line WHERE batch_no='B1'"
                    + " AND sku_no='S2'", String.class);
            String gifts = "\"gifts\":[{\"batchNo\":\"B1\",\"foodLineNo\":\"" + food
                    + "\",\"portionNo\":\"P1\",\"quantity\":1,\"amountMinor\":1000}]}";
            c.f().sql().update("UPDATE fnb_settlement SET request_snapshot=REPLACE(request_snapshot,'2000}]}',?)",
                    "2000}]," + gifts);
            var lines = c.document(c.service().checkout("E", "A", "FS1").getFirst()).path("lines");
            assertThat(lines).hasSize(3);
            assertThat(lines.get(2).path("title").asString()).isEqualTo("拍黄瓜（赠送）");
            assertThat(lines.get(2).path("quantity").asString()).isEqualTo("1");
            assertThat(lines.get(2).path("lineAmount").path("minor").asString()).isEqualTo("0");

            settlement(c.f(), "FS2", "SETTLED");
            c.f().sql().update("UPDATE fnb_settlement SET core_cashier_ref=NULL,due_amount=0,request_snapshot=?"
                    + " WHERE settlement_no='FS2'", "{\"checkNo\":\"C1\",\"lines\":[]," + gifts);
            var free = c.document(c.service().checkout("E", "A", "FS2").getFirst());
            assertThat(free.path("lines")).hasSize(1);
            assertThat(free.path("fields").path("receivableAmount").path("minor").asString()).isEqualTo("0");
            assertThat(free.path("payments").get(0).path("methodLabel").asString()).isEqualTo("赠送");
        });
    }
}

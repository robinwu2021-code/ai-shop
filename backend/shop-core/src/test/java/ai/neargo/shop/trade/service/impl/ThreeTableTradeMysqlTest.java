package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.product.mapper.StoreSnapshotSqlMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.StoreRefundListMapper;
import ai.neargo.shop.trade.order.mapper.DineBatchMapper;
import ai.neargo.shop.trade.order.mapper.StatusCasMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** 只接本机独立 V2 迁移库。复用连接，预热后每次清一级缓存，测试结束回滚。 */
@EnabledIfEnvironmentVariable(named = "TRADE_V2_MYSQL_URL",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:330[89]/cm_trade_v2_[a-z0-9_]+\\?.*")
class ThreeTableTradeMysqlTest {
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class Count implements Interceptor {
        int calls;

        public Object intercept(Invocation invocation) throws Throwable {
            calls++;
            return invocation.proceed();
        }
    }

    private final Count count = new Count();

    @Test
    void batchFacts() throws Exception {
        var ds = new DriverManagerDataSource(System.getenv("TRADE_V2_MYSQL_URL"),
                System.getenv("TRADE_PREPARE_MYSQL_USER"), System.getenv("TRADE_PREPARE_MYSQL_PASSWORD"));
        var config = new MybatisConfiguration();
        config.setEnvironment(new Environment("local", new JdbcTransactionFactory(), ds));
        config.setMapUnderscoreToCamelCase(true);
        config.addInterceptor(count);
        config.addMapper(DineBatchMapper.class);
        config.addMapper(StatusCasMapper.class);
        config.addMapper(StoreSnapshotSqlMapper.class);
        config.addMapper(StoreRefundListMapper.class);
        config.addMapper(PosActivitySaleMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(false)) {
            var db = new JdbcTemplate(new SingleConnectionDataSource(session.getConnection(), true));
            var dine = session.getMapper(DineBatchMapper.class);
            var products = session.getMapper(StoreSnapshotSqlMapper.class);
            var refunds = session.getMapper(StoreRefundListMapper.class);
            var sales = session.getMapper(PosActivitySaleMapper.class);
            try {
                db.execute("CREATE TEMPORARY TABLE sample AS WITH RECURSIVE n(i) AS "
                        + "(SELECT 1 UNION ALL SELECT i+1 FROM n WHERE i<100) SELECT i FROM n");
                db.update("""
                        INSERT INTO ord_create_intent(user_no,pay_no,endpoint,idem_key,request_hash,stock_authority,stock_needs_json,
                            status,next_attempt_at,created_at,updated_at)
                        SELECT 'U',CONCAT('P',i),'TEST',CONCAT('B',i),'h','test','[]','OK',0,NOW(),NOW() FROM sample
                        """);
                db.update("""
                        INSERT INTO ord_store_order(store_order_no,pay_group_no,store_no,entity_no,order_kind,pay_state,dine_idem_key)
                        SELECT CONCAT('A',i),CONCAT('P',i),'S','E','DINE_BATCH','UNPAID',CONCAT('B',i) FROM sample
                        """);
                db.update("""
                        INSERT INTO ord_store_order(store_order_no,store_no,entity_no,order_kind,order_channel,fulfillment,pay_state)
                        VALUES ('BILL','S','E','NORMAL','STORE','DINE_IN','REFUNDED'),
                               ('OTHER','T','E','NORMAL','STORE','DINE_IN','PAID')
                        """);
                db.update("INSERT INTO ord_item(store_order_no,source_batch_no) SELECT 'BILL',CONCAT('B',i) FROM sample");
                db.update("INSERT INTO ord_item(store_order_no,source_batch_no) VALUES ('BILL','B1'),('OTHER','B1')");
                var batchNos = IntStream.rangeClosed(1, 100).mapToObj(i -> "A" + i).toList();
                check("unpaid", session::clearCache, () -> dine.unpaidOf("BILL"), 100, 1);
                check("paid", session::clearCache, () -> dine.paidBillsOf(batchNos), 100, 1);
                db.update("INSERT INTO prd_category(category_no,name) VALUES ('C','Tea')");
                db.update("INSERT INTO prd_goods(goods_no,store_no,entity_no,category_no) VALUES ('G','S','E','C')");
                db.update("INSERT INTO prd_sku(sku_no,goods_no,market) SELECT CONCAT('K',i),'G','TW' FROM sample");
                var page = check("sku", session::clearCache, () -> products.page("MAIN","E","S","TW",null,null,
                        true,true,null,null,null,100), 100, 1);
                assertThat(page).allMatch(r -> "Tea".equals(r.categoryName()));
                assertThat(db.queryForObject("SELECT COUNT(*) FROM information_schema.triggers"
                        + " WHERE trigger_schema=DATABASE() AND trigger_name LIKE 'trg_%category%'", Integer.class))
                        .as("类目和商品之间不再互锁").isZero();
                db.update("""
                        INSERT INTO ord_refund_obligation(execution_no,store_order_no,authority_proof,kind,state,payload_json)
                        SELECT CONCAT('SRX',i),CONCAT('A',i),CONCAT('R',i),'COLLECT','FAILED','PAY' FROM sample
                        """);
                var refs = IntStream.rangeClosed(1, 100).mapToObj(i -> "R" + i).toList();
                check("refund", session::clearCache, () -> refunds.payRefunds("E", refs), 100, 1);
                check("heads", session::clearCache, () -> refunds.page("E","S",null,null,null,null,null,null,50), 50, 1);
                check("legs", session::clearCache, () -> refunds.legs("E","S",null,null,null), 100, 1);
                db.update("""
                        INSERT INTO ord_store_order(store_order_no,entity_no,store_no,admission_kind,paid_at,currency)
                        SELECT CONCAT('POS',i),'E','S','STORE_SALE',1000,'TWD' FROM sample
                        """);
                db.update("INSERT INTO ord_item(store_order_no,qty,paid_share_minor) SELECT CONCAT('POS',i),1,20 FROM sample");
                db.update("UPDATE ord_store_order SET refund_progress='FULL' WHERE store_order_no='POS1'");
                var end = LocalDateTime.of(2026,12,25,0,0);
                var lines = check("pos", session::clearCache,
                        () -> sales.canonicalLines("MAIN","E","S","ACT",0,2000,end), 100, 2);
                assertThat(lines).filteredOn(PosActivitySaleMapper.Line::missingReturn)
                        .extracting(PosActivitySaleMapper.Line::subNo).containsExactly("POS1");
                db.update("""
                        INSERT INTO ord_after_sale(after_sale_no,store_order_no,status,refunded_at,refund_mode) VALUES
                        ('F1','POS2','REFUNDED',1999,'CASH'),('F2','POS2','REFUNDED',2000,'CASH'),
                        ('F3','POS2','REFUNDED',1999,'POINTS'),('F4','POS3','REFUNDED',1999,'CASH'),
                        ('F5','POS4','REFUNDED',NULL,'CASH')
                        """);
                for (String no : List.of("F1", "F2", "F3")) {
                    db.update("""
                            INSERT INTO ord_after_sale_item(tenant_no,after_sale_no,store_order_no,item_id,qty,refund_minor)
                            SELECT 'MAIN',?,store_order_no,id,1,15 FROM ord_item WHERE store_order_no='POS2'
                            """, no);
                }
                db.update("UPDATE ord_store_order SET pay_amount=20,refund_progress='FULL' WHERE store_order_no IN ('POS5','POS6','POS7')");
                db.update("""
                        INSERT INTO ord_payment(record_no,corrects_record_no,entity_no,store_no,store_order_no,
                            currency,source,method,status,amount_minor,received_at)
                        VALUES ('P5',NULL,'E','S','POS5','TWD','OFFLINE','CASH','REVERSED',20,NULL),
                               ('P6',NULL,'E','S','POS6','TWD','OFFLINE','CASH','REVERSED',20,NULL),
                               ('R5','P5','E','S','POS5','TWD','OFFLINE','CASH','CONFIRMED',-20,?),
                               ('R6','P6','E','S','POS6','TWD','OFFLINE','CASH','CONFIRMED',-20,?)
                        """, end.minusSeconds(1), end);
                db.update("""
                        INSERT INTO ord_refund_obligation(execution_no,store_order_no,state)
                        VALUES ('SRX-POS','POS7','SUCCEEDED')
                        """);
                session.clearCache();
                var adjusted = sales.canonicalLines("MAIN","E","S","ACT",0,2000,end);
                assertThat(adjusted).filteredOn(PosActivitySaleMapper.Line::missingReturn)
                        .extracting(PosActivitySaleMapper.Line::subNo).containsExactly("POS1","POS3","POS4");
                assertThat(adjusted).filteredOn(l -> l.subNo().equals("POS2")).singleElement().satisfies(l -> {
                    assertThat(l.refundQty()).isOne();
                    assertThat(l.refundMinor()).isEqualTo(15);
                });
                assertThat(adjusted).filteredOn(PosActivitySaleMapper.Line::cashReturned)
                        .extracting(PosActivitySaleMapper.Line::subNo).containsExactly("POS5");
                checkScopeAndNames(db, refunds, dine, products, session::clearCache);
                session.clearCache();
                checkSaleBatches(db, sales, end);
                channelProof(db, session.getMapper(StatusCasMapper.class));
            } finally {
                session.rollback(true);
            }
        }
    }

    private void checkScopeAndNames(JdbcTemplate db, StoreRefundListMapper refunds, DineBatchMapper dine,
            StoreSnapshotSqlMapper products, Runnable clear) {
        assertThat(dine.paidBillsOf(List.of())).isEmpty();
        assertThat(refunds.payRefunds("E", List.of())).isEmpty();
        assertThat(dine.paidBillsOf(List.of("A2"))).containsExactly(new DineBatchMapper.Bill("A2", "BILL"));
        assertThat(dine.paidBillsOf(List.of("A1"))).containsExactly(new DineBatchMapper.Bill("A1", "BILL"));
        assertThat(refunds.payRefunds("OTHER", List.of("R1"))).isEmpty();
        assertThat(refunds.legs("E", "T", null, null, null)).isEmpty();
        db.update("""
                INSERT INTO ord_refund_obligation(execution_no,store_order_no,authority_proof,kind,state,entity_no,store_no)
                VALUES ('SRX-FOREIGN','UNKNOWN','FOREIGN','COLLECT','FAILED','E','S')
                """);
        assertThat(refunds.payRefunds("E", List.of("FOREIGN"))).isEmpty();
        assertThat(refunds.legs("E", "S", null, List.of("SRX-FOREIGN"), null)).isEmpty();
        Supplier<String> name = () -> {
            clear.run();
            return products.page("MAIN","E","S","TW",null,null,true,true,null,null,null,1)
                    .getFirst().categoryName();
        };
        db.update("UPDATE prd_category SET name='TEA' WHERE category_no='C'");
        assertThat(name.get()).isEqualTo("TEA");
        db.update("UPDATE prd_category SET deleted=1 WHERE category_no='C'");
        assertThat(name.get()).isNull();
        db.update("UPDATE prd_category SET deleted=0 WHERE category_no='C'");
        assertThat(name.get()).isEqualTo("TEA");
        db.update("UPDATE prd_goods SET category_no='C2' WHERE goods_no='G'");
        assertThat(name.get()).isNull();
        db.update("INSERT INTO prd_category(category_no,name) VALUES ('C2','Coffee')");
        assertThat(name.get()).isEqualTo("Coffee");
        db.update("INSERT INTO prd_goods(goods_no,store_no,entity_no,category_no) "
                + "VALUES ('G2','S','E','C'), ('G3','S','E',NULL)");
        db.update("INSERT INTO prd_sku(sku_no,goods_no,market,price,barcode) "
                + "VALUES ('Z2','G2','TW',99,'bar'), ('Z3','G3','TW',NULL,NULL)");
        clear.run();
        var mixed = products.page("MAIN","E","S","TW",null,List.of("G","G2","G3"),true,true,
                null,null,"K98",5);
        assertThat(mixed).extracting(StoreSnapshotSqlMapper.Row::skuNo).containsExactly("K99","Z2","Z3");
        assertThat(mixed).extracting(StoreSnapshotSqlMapper.Row::categoryName).containsExactly("Coffee","TEA",null);
        assertThat(mixed.get(1).skuPrice()).isEqualTo(99L);
        assertThat(mixed.get(1).barcode()).isEqualTo("bar");
        assertThat(mixed.get(2).skuPrice()).isNull();
        assertThat(mixed.get(2).stock()).isNull();
        assertThat(mixed.get(2).storePrice()).isNull();
        assertThat(mixed.get(2).durationMin()).isNull();
        assertThat(products.page("MAIN","E","S","TW",null,List.of("G2"),false,true,null,null,null,1)).isEmpty();
        db.update("UPDATE prd_goods SET audit_status='APPROVED',on_sale=1 WHERE goods_no='G2'");
        db.update("UPDATE prd_sku SET status='ACTIVE' WHERE sku_no='Z2'");
        clear.run();
        assertThat(products.page("MAIN","E","S","TW",null,List.of("G", "G2"),false,true,null,null,null,1))
                .extracting(StoreSnapshotSqlMapper.Row::skuNo).containsExactly("Z2");
        assertThat(products.page("MAIN","E","S","TW",null,List.of("g2"),true,true,null,null,null,1)).isEmpty();
        assertThat(products.page("MAIN","E","S","TW",null,List.of("G2"),true,true,null,null,"Z2",1)).isEmpty();
        db.update("INSERT INTO prd_store_sku(store_no,sku_no,market,price,sellable_qty) VALUES ('S','Z2','TW',0,0)");
        clear.run();
        var zero = products.page("MAIN","E","S","TW",null,List.of("G2"),true,true,
                null,null,null,1).getFirst();
        assertThat(zero.storePrice()).isZero();
        assertThat(zero.stock()).isZero();
        assertThat(zero.categoryName()).isEqualTo("TEA");
        db.update("UPDATE prd_goods SET store_no='T' WHERE goods_no='G2'");
        clear.run();
        var covered = products.page("MAIN","E","S","TW",null,List.of("G2"),true,true,null,null,null,1);
        assertThat(covered).singleElement().matches(row -> row.storePrice() == 0L && "TEA".equals(row.categoryName()));
        assertThat(products.page("MAIN","E","OTHER","TW",null,List.of("G2"),true,true,null,null,null,1)).isEmpty();
        assertThat(products.page("MAIN","OTHER","S","TW",null,null,true,true,null,null,null,1)).isEmpty();
        assertThat(products.page("OTHER","E","S","TW",null,null,true,true,null,null,null,1)).isEmpty();
        db.update("UPDATE prd_store_sku SET deleted=1 WHERE sku_no='Z2'");
        clear.run();
        assertThat(products.page("MAIN","E","S","TW",null,List.of("G2"),true,true,null,null,null,1)).isEmpty();
        var after = products.page("MAIN","E","S","TW",null,List.of("G3"),true,false,
                mixed.getLast().changedAt(), mixed.getLast().changedAt(), "Z2", 1);
        assertThat(after).containsExactly(mixed.getLast());
        db.update("DELETE FROM prd_category WHERE category_no='C2'");
        assertThat(name.get()).isNull();
    }

    private void checkSaleBatches(JdbcTemplate db, PosActivitySaleMapper sales, LocalDateTime end) {
        db.update("""
                INSERT INTO ord_store_order(store_order_no,entity_no,store_no,admission_kind,paid_at,currency)
                VALUES ('MANY','E','S','STORE_SALE',999,'TWD')
                """);
        db.update("""
                INSERT INTO ord_item(store_order_no,qty,paid_share_minor)
                SELECT 'MANY',1,10 FROM sample a CROSS JOIN (SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
                    UNION ALL SELECT 5 UNION ALL SELECT 6) b LIMIT 513
                """);
        count.calls = 0;
        var rows = sales.canonicalLines("MAIN", "E", "S", "ACT", 998, 2000, end);
        assertThat(count.calls).isEqualTo(3);
        assertThat(rows).hasSize(613);
        assertThat(rows.subList(0, 513)).allMatch(r -> "MANY".equals(r.subNo()));
        assertThat(rows).extracting(PosActivitySaleMapper.Line::itemId).doesNotHaveDuplicates();
    }

    private void channelProof(JdbcTemplate db, StatusCasMapper mapper) {
        // 未启用的渠道接单表只在此连接模拟，不写进 V2。
        db.execute("""
                CREATE TEMPORARY TABLE ord_channel_import(tenant_no VARCHAR(32), entity_no VARCHAR(32),
                    store_no VARCHAR(32), order_no VARCHAR(32), sub_order_no VARCHAR(32), source_system VARCHAR(32),
                    source_no VARCHAR(32), source_version BIGINT, status VARCHAR(32), acceptance_receipt_ref VARCHAR(32))
                """);
        db.update("""
                INSERT INTO ord_store_order(store_order_no,pay_group_no,store_no,entity_no,admission_kind,customer_kind,status)
                VALUES ('CH','GR','S','E','CHANNEL','CHANNEL','WAIT_FULFILL')
                """);
        db.update("""
                INSERT INTO ord_fulfillment(tenant_no,entity_no,store_no,pay_group_no,store_order_no,fulfillment_no,
                    fulfillment_kind,stage,inventory_receipt_json,source_system,source_type,source_no,source_version)
                VALUES ('MAIN','E','S','GR','CH','FUL','PICKUP','PROOF_VALIDATED','{}','APP','ORDER','SOURCE',2)
                """);
        assertThat(mapper.lockChannelProof("CH","FUL","PICKUP")).isNull();
        db.update("""
                INSERT INTO ord_industry_order_source(tenant_no,order_no,sub_order_no,entity_no,store_no,buyer_no,
                    actor_no,source_system,source_type,source_no,source_version,source_hash,quote_no,confirmation_digest,
                    request_hash,order_mode,status,created_at,updated_at)
                VALUES ('MAIN','GR','CH','E','S','B','ACT','APP','ORDER','SOURCE',2,'h','Q','c','r','CHANNEL','OK',NOW(),NOW())
                """);
        Long proof = mapper.lockChannelProof("CH","FUL","PICKUP");
        assertThat(proof).isNotNull();
        var now = LocalDateTime.now();
        Supplier<Integer> advance = () -> mapper.casChannelFulfillment(proof, "CH", "FUL", "PICKUP",
                "WAIT_FULFILL", "COMPLETED", now, 123L);
        db.update("INSERT INTO ord_channel_import VALUES('MAIN','E','S','GR','CH','APP','SOURCE',1,'ACCEPTED','A')");
        assertThat(advance.get()).isZero();
        db.update("UPDATE ord_channel_import SET source_version=2");
        assertThat(advance.get()).isOne();
        assertThat(advance.get()).isZero();
    }

    private <T> List<T> check(String name, Runnable clear, Supplier<List<T>> read, int size, int max) {
        var expected = read.get();
        assertThat(expected).hasSize(size);
        var times = new long[31];
        for (int i = -5; i < times.length; i++) {
            clear.run();
            count.calls = 0;
            long start = System.nanoTime();
            var rows = read.get();
            if (i >= 0) times[i] = System.nanoTime() - start;
            assertThat(rows).isEqualTo(expected);
            assertThat(count.calls).isBetween(1, max);
        }
        Arrays.sort(times);
        System.out.printf("sample %s n=%d sql=%d median=%.3fms p95=%.3fms%n", name, size,
                count.calls, times[15] / 1e6, times[29] / 1e6);
        return expected;
    }
}

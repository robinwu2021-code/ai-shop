package ai.neargo.shop.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

/** FW-1：空库从 V1 建起并跑完后续迁移；已有表、没有历史表的存量库只记基线、不执行 V1，只跑 V2 起的迁移。 */
class TradeSchemaMysqlTest {

    @Test
    void emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        JdbcTemplate root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        String fresh = "trade_fw_fresh_" + UUID.randomUUID().toString().replace("-", "");
        String existing = "trade_fw_old_" + UUID.randomUUID().toString().replace("-", "");
        root.execute("CREATE DATABASE " + fresh);
        root.execute("CREATE DATABASE " + existing);
        try {
            var freshDs = new DriverManagerDataSource(url.replace("/?", "/" + fresh + "?"), user, password);
            assertThat(TradeSchemaConfig.migrate(freshDs, "classpath:db/n_trade")).isEqualTo(scripts());
            assertThat(count(root, fresh, "ord_terminal_payment")).isEqualTo(1);
            assertThat(column(root, fresh, "ord_payment", "pay_entry")).as("V2（AS-4）").isEqualTo(1);
            assertThat(column(root, fresh, "ord_terminal_payment", "entry")).as("V3（ADR-071）").isEqualTo(1);
            assertThat(count(root, fresh, "ord_pos_hold")).as("V7（零售 T1.4）：空库建出挂单表").isEqualTo(1);
            for (String table : new String[]{"ord_cash_shift", "ord_cash_entry", "ord_cash_count", "ord_day_close"}) {
                assertThat(count(root, fresh, table)).as("V8（零售 T2.4）：空库建出 " + table).isEqualTo(1);
            }

            assertThat(count(root, fresh, "ord_payment_exception_notice")).as("V19（多收付款通知）").isEqualTo(1);
            assertThat(column(root, fresh, "prd_goods", "platform_suspended")).as("V10（零售 G07）").isEqualTo(1);

            var oldDs = new DriverManagerDataSource(url.replace("/?", "/" + existing + "?"), user, password);
            var old = new JdbcTemplate(oldDs);
            old.execute("CREATE TABLE ord_payment (id bigint PRIMARY KEY, tenant_no varchar(32), corrects_record_no varchar(32),"
                    + " biz_type varchar(16) NULL, offline_history json NULL)");
            old.execute("CREATE TABLE ord_terminal_payment (id bigint PRIMARY KEY, attempt_no varchar(32) NOT NULL,"
                    + " terminal_no varchar(64) NOT NULL, store_order_no varchar(32) NULL, product_code varchar(32) NULL, status varchar(12) NOT NULL DEFAULT 'PENDING',"
                    + " active_key varchar(32) GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING','EXCEPTION') THEN store_order_no END) STORED,"
                    + " UNIQUE KEY uk_otp_active (active_key))");
            old.execute("CREATE TABLE ord_terminal_refund (id bigint PRIMARY KEY, tenant_no varchar(32), store_order_no varchar(32))");
            old.execute("CREATE TABLE ord_refund_obligation (id bigint PRIMARY KEY, store_order_no varchar(32),"
                    + " tenant_no varchar(32), created_at datetime(3), updated_at datetime(3), kind varchar(24))");
            old.execute("CREATE TABLE ord_after_sale (id bigint PRIMARY KEY, status varchar(10) NOT NULL DEFAULT 'APPLIED')");
            old.execute("CREATE TABLE ord_pay_group (id bigint PRIMARY KEY, status varchar(24) NOT NULL DEFAULT 'WAIT_PAY')");
            old.execute("CREATE TABLE ord_store_order (id bigint PRIMARY KEY, tenant_no varchar(32), store_no varchar(32),"
                    + " store_order_no varchar(32), entity_no varchar(32), pay_group_no varchar(32) COLLATE utf8mb4_bin,"
                    + " paid_at bigint, remark varchar(255), fulfillment varchar(24), order_channel varchar(16), checkout_at datetime(3), caller varchar(16), order_kind varchar(16) NULL,"
                    + " admission_kind varchar(24) NULL, inventory_lifecycle_version int, invoice_timing varchar(16), updated_at datetime(3))");
            old.execute("CREATE TABLE ord_split_plan (id bigint PRIMARY KEY, tenant_no varchar(32) NOT NULL,"
                    + " check_no varchar(32) COLLATE utf8mb4_bin NOT NULL, plan_no varchar(32) NOT NULL, status varchar(10) NOT NULL)");
            old.execute("CREATE TABLE ord_split_share (id bigint PRIMARY KEY, share_no varchar(32) NOT NULL, plan_no varchar(32) NULL)");
            old.update("INSERT INTO ord_store_order (id, caller, inventory_lifecycle_version) VALUES (1, 'RETAIL', 1),"
                    + " (2, 'FOOD', 3), (3, 'FOOD', 2), (4, 'MEITUAN', 3), (5, NULL, NULL)");
            // 餐饮的外部渠道单同样写库存口径 3，但它是真实成交
            old.update("INSERT INTO ord_store_order (id, caller, inventory_lifecycle_version, admission_kind)"
                    + " VALUES (6, 'FOOD', 3, 'CHANNEL'), (7, 'FOOD', 3, 'INDUSTRY')");
            old.update("INSERT INTO ord_terminal_payment (id, attempt_no, terminal_no, product_code) VALUES"
                    + " (1, 'TPA1', 'P3-01', NULL), (2, 'TPA2', 'P3-01', 'WALLET_QR')");
            old.execute(baselineTable("prd_category"));
            old.execute("CREATE TABLE prd_goods (id bigint PRIMARY KEY, audit_reason varchar(512) NULL,"
                    + " category_no varchar(32) COLLATE utf8mb4_bin, updated_at datetime(3))");
            old.update("INSERT INTO prd_goods (id, audit_reason) VALUES (1, '平台强制下架：主图与实物不符')");
            // V13（零售 G01）：存量 SKU 上的条码；一个 SKU 每个市场一行，最先落的是本市场
            old.execute(baselineTable("prd_sku"));
            old.execute(baselineTable("prd_sku_barcode"));
            old.update("INSERT INTO prd_sku (id, sku_no, goods_no, entity_no, market, barcode, deleted) VALUES"
                    + " (1, 'K1', 'G1', 'E1', 'TW', ' 471001 ', 0), (2, 'K1', 'G1', 'E1', 'CN', '471999', 0),"
                    + " (3, 'K2', 'G2', 'E1', 'TW', '471001', 0), (4, 'K3', 'G3', 'E1', 'TW', NULL, 0),"
                    + " (5, 'K4', 'G4', 'E1', 'TW', '471004', 1), (6, 'K5', 'G5', 'E1', 'TW', '', 0)");
            // V14：只改订单行商品种类的取值说明，已有行原样
            old.execute(baselineTable("ord_item"));
            old.update("INSERT INTO ord_item (tenant_no, store_order_no, category_type) VALUES ('MAIN', 'SO1', 'SERVICE')");
            // V16（零售 G04）：停售与限量加生效唯一键，占用按单号查
            old.execute(baselineTable("prd_sales_quota"));
            old.execute(baselineTable("prd_stock_lock"));
            // V17（零售 G19 步骤 6）：给待交付单元加索引
            old.execute(baselineTable("ord_fulfillment_unit"));
            // V21：报价分摊表加优惠名称
            old.execute(baselineTable("ord_price_quote_allocation"));
            // V22（X22）：计价定义换键与加列，存量库的表是空的
            old.execute(baselineTable("ord_pricing_definition"));
            // V7（零售 T1.4）：存量库已按部署脚本手工建过挂单表、里面有数据
            old.execute(Files.readString(Path.of("../../deploy/ume/v2-166-release/14-pos-hold.sql")));
            old.update("INSERT INTO ord_pos_hold (tenant_no, entity_no, store_no, hold_no, request_hash, currency, amount_minor,"
                    + " items, status, expires_at, created_by) VALUES ('MAIN', 'E1', 'S1', 'H1', REPEAT('a', 64), 'TWD', 100,"
                    + " '[]', 'OPEN', NOW(3), 'U1')");
            // V23：存量库的建单记录表由部署脚本建过、还是没放宽的约束，里面有数据
            old.execute(deployedTable("ord_create_intent"));
            old.update(INTENT, "P1", "U1", null);
            // V24：存量库已按批准的建表稿建过餐饮 8 张表，里面有数据
            new ResourceDatabasePopulator(false, false, "UTF-8", new FileSystemResource(FOOD_SCRIPT)).execute(oldDs);
            old.update("INSERT INTO fnb_settlement (entity_no, store_no, settlement_no, status, currency, due_amount,"
                    + " quote_ref, scope_hash, expires_at) VALUES ('E1', 'S1', 'ST1', 'DRAFT', 'TWD', 100, 'Q1', 'H', NOW(3))");
            // V11：存量库里集单、求团的表是 V1 的结构，各放一行
            for (String table : new String[]{"cmt_period", "rfq_request", "rfq_request_interest", "rfq_quote"}) {
                old.execute(baselineTable(table));
            }
            old.update("INSERT INTO cmt_period (period_no, activity_no, entity_no, period_date, cutoff_at, pickup_date)"
                    + " VALUES ('PP1', 'A1', 'E1', '2025-12-22', 1766365323456, '2025-12-23')");
            old.update("INSERT INTO rfq_quote (tenant_no, quote_no, request_no, entity_no, unit_price_minor, min_qty,"
                    + " valid_until, revision_count, chosen, status)"
                    + " VALUES ('MAIN', 'Q1', 'R1', 'E1', 1234, 1, 1766365323456, 0, 0, 'ACTIVE')");
            // V28 迁移存量的批次、归属和类目，保留增量游标。
            old.update("UPDATE ord_create_intent SET idem_key='batch1' WHERE pay_no='P1'");
            old.update("UPDATE ord_store_order SET tenant_no='MAIN',entity_no='E1',store_no='S1',"
                    + " store_order_no='SO1',pay_group_no='P1' WHERE id=2");
            old.update("INSERT INTO ord_refund_obligation(id,tenant_no,store_order_no) VALUES(1,'MAIN','SO1')");
            old.update("INSERT INTO prd_category(category_no,name) VALUES('C','Tea')");
            old.update("UPDATE prd_goods SET category_no='C',updated_at='2026-01-01 12:00:00.123'");
            assertThat(TradeSchemaConfig.migrate(oldDs, "classpath:db/n_trade")).as("只跑 V2 起的").isEqualTo(scripts() - 1);
            assertThat(old.queryForObject("SELECT dine_idem_key FROM ord_store_order WHERE id=2", String.class))
                    .isEqualTo("batch1");
            assertThat(old.queryForObject("SELECT CONCAT(entity_no,store_no) FROM ord_refund_obligation", String.class))
                    .isEqualTo("E1S1");
            assertThat(old.queryForObject("SELECT CONCAT(category_no,MICROSECOND(updated_at)) FROM prd_goods",
                    String.class)).isEqualTo("C123000");
            assertThat(column(root, fresh, "prd_goods", "category_name")).isZero();
            assertThat(column(root, existing, "prd_goods", "category_name")).isZero();
            for (String schema : List.of(fresh, existing)) {
                assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.routines WHERE routine_schema=?"
                        + " AND routine_name='prd_snapshot_by_key' AND security_type='INVOKER'"
                        + " AND sql_data_access='READS SQL DATA'", Integer.class, schema)).isOne();
                assertThat(root.queryForObject("SELECT COUNT(*) FROM information_schema.triggers"
                        + " WHERE trigger_schema=? AND trigger_name='trg_order_batch_insert'", Integer.class, schema))
                        .isZero();
            }
            // V11（库-09）：毫秒列换成 UTC 时间、金额列改名，已有行的值不丢
            assertThat(old.queryForObject("SELECT CONCAT(DATE_FORMAT(cutoff_at, '%Y-%m-%d %H:%i:%s.%f'), '|',"
                    + " decide_deadline IS NULL) FROM cmt_period", String.class)).isEqualTo("2025-12-22 01:02:03.456000|1");
            assertThat(old.queryForObject("SELECT unit_price_amount FROM rfq_quote", Long.class)).isEqualTo(1234L);
            for (String table : new String[]{"cmt_period", "rfq_request", "rfq_request_interest", "rfq_quote",
                    "rfq_quote_revision", "prd_topic", "prd_topic_goods"}) {
                assertThat(shape(root, existing, table)).as(table).isNotEmpty().isEqualTo(shape(root, fresh, table));
            }
            assertThat(shape(root, existing, "ord_payment_exception_notice")).as("V19：存量库也建出同一张表")
                    .isNotEmpty().isEqualTo(shape(root, fresh, "ord_payment_exception_notice"));
            // V10 只加列、不补存量标记（按原因前缀补标记由人执行，见 TDD-上下架以门店层为准 §3）
            assertThat(old.queryForObject("SELECT platform_suspended FROM prd_goods", Integer.class)).isZero();
            // V13：每个 SKU 一行主码，两家店的同码商品都在；没填的、已退役的不进；换了唯一键，和空库建出来的一样
            assertThat(old.queryForList("SELECT CONCAT_WS('|', sku_no, barcode, pack_level, pack_qty, is_primary, status, tenant_no)"
                    + " FROM prd_sku_barcode ORDER BY sku_no", String.class))
                    .containsExactly("K1|471001|UNIT|1.000|1|ACTIVE|MAIN", "K2|471001|UNIT|1.000|1|ACTIVE|MAIN");
            assertThat(shape(root, fresh, "prd_sku_barcode")).isEqualTo(shape(root, existing, "prd_sku_barcode"));
            assertThat(old.queryForList("SELECT CONCAT(index_name, '|', non_unique) FROM information_schema.statistics"
                    + " WHERE table_schema = DATABASE() AND table_name = 'prd_sku_barcode' AND column_name = 'barcode'"
                    + " ORDER BY 1", String.class)).containsExactly("idx_prd_sku_barcode_entity_no_barcode|1",
                    "uk_prd_sku_barcode_sku_no_barcode|0");
            assertThat(old.queryForObject("SELECT category_type FROM ord_item", String.class)).isEqualTo("SERVICE");
            assertThat(shape(root, fresh, "ord_item")).isEqualTo(shape(root, existing, "ord_item"));
            assertThat(old.queryForObject("SELECT column_comment FROM information_schema.columns WHERE table_schema = DATABASE()"
                    + " AND table_name = 'ord_item' AND column_name = 'category_type'", String.class))
                    .contains("NORMAL", "FRESH", "SERVICE", "CARD", "VIRTUAL").doesNotContain("DISH");
            for (String table : new String[]{"prd_sales_quota", "prd_stock_lock"}) {
                assertThat(shape(root, existing, table)).as("V16 " + table).isNotEmpty().isEqualTo(shape(root, fresh, table));
            }
            assertThat(column(root, existing, "prd_sales_quota", "active_key")).as("V16（零售 G04）").isEqualTo(1);
            assertThat(column(root, existing, "prd_stock_lock", "claim_qty")).as("V20").isEqualTo(1);
            assertThat(old.queryForObject("SELECT GROUP_CONCAT(column_name ORDER BY seq_in_index) FROM information_schema.statistics"
                    + " WHERE table_schema = DATABASE() AND table_name = 'ord_fulfillment_unit' AND index_name = 'idx_seu_open'",
                    String.class)).as("V17").isEqualTo("tenant_no,entity_no,store_no,state");
            // V18（线上单店内备注）：另加一列，顾客留言那一列不动
            assertThat(column(root, fresh, "ord_store_order", "store_remark")).as("V18").isEqualTo(1);
            assertThat(column(root, existing, "ord_store_order", "store_remark")).as("V18").isEqualTo(1);
            assertThat(shape(root, existing, "ord_price_quote_allocation")).as("V21").isNotEmpty()
                    .isEqualTo(shape(root, fresh, "ord_price_quote_allocation"));
            assertThat(column(root, existing, "ord_price_quote_allocation", "benefit_name")).as("V21").isEqualTo(1);
            assertThat(shape(root, existing, "ord_pricing_definition")).as("V22").isNotEmpty()
                    .isEqualTo(shape(root, fresh, "ord_pricing_definition"));
            assertOneActiveDefinition(old);
            // V23：空库建出五张在用的表；已有的不动，列、键与部署脚本建的相同；空库收得下没有会员号的餐饮散客单
            for (String table : new String[]{"ord_create_intent", "ord_status_log", "ord_industry_order_source",
                    "ord_payment_resolution", "ful_verify_log"}) {
                assertThat(shape(root, fresh, table)).as("V23 " + table).isNotEmpty().isEqualTo(shape(root, existing, table));
            }
            // V25：操作纪录加代号与参数，都可空
            assertThat(column(root, existing, "ord_status_log", "action_code")).as("V25").isEqualTo(1);
            assertThat(column(root, existing, "ord_status_log", "action_params")).as("V25").isEqualTo(1);
            assertThat(old.queryForList("SELECT pay_no FROM ord_create_intent", String.class)).containsExactly("P1");
            var created = new JdbcTemplate(freshDs);
            assertThat(created.update(INTENT, "P2", "", "FOOD")).as("V23：餐饮散客单").isEqualTo(1);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> created.update(INTENT, "P3", "", "RETAIL"))
                    .as("只放宽餐饮").hasMessageContaining("ck_counter_intent_party");
            // V24：空库建出的 8 张与建表稿建的完全相同（含注释、检查约束）；已有的不动，数据还在
            var food = old.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = DATABASE()"
                    + " AND table_name LIKE 'fnb\\_%'", String.class);
            assertThat(food).as("V24").hasSize(8);
            for (String table : food) {
                assertThat(definition(created, table)).as("V24 " + table).isEqualTo(definition(old, table));
            }
            assertThat(old.queryForList("SELECT settlement_no FROM fnb_settlement", String.class)).containsExactly("ST1");
            // 表已在时 V7 什么都不做：数据还在；空库里 V7 建出的表与部署脚本建的列、键逐项相同（注释除外）
            assertThat(old.queryForObject("SELECT hold_no FROM ord_pos_hold", String.class)).isEqualTo("H1");
            assertThat(shape(root, fresh, "ord_pos_hold")).hasSize(30).isEqualTo(shape(root, existing, "ord_pos_hold"));
            assertThat(column(root, existing, "ord_payment", "pay_entry")).isEqualTo(1);
            // V3 回填（AC18）：空 → 终端读取，WALLET_QR → 终端钱包码；entry 不留空，terminal_no 放开可空
            assertThat(old.queryForList("SELECT entry FROM ord_terminal_payment ORDER BY id", String.class))
                    .containsExactly("TERMINAL_READER", "TERMINAL_WALLET_QR");
            assertThat(root.queryForObject("SELECT CONCAT(c1.is_nullable, '|', c2.is_nullable) FROM information_schema.columns c1"
                    + " JOIN information_schema.columns c2 ON c2.table_schema = c1.table_schema AND c2.table_name = c1.table_name"
                    + " WHERE c1.table_schema = ? AND c1.table_name = 'ord_terminal_payment' AND c1.column_name = 'entry'"
                    + " AND c2.column_name = 'terminal_no'", String.class, existing)).isEqualTo("NO|YES");
            // V4 回填（订单领域 C1）：餐饮后付点菜单 DINE_BATCH，其余 NORMAL；之后必填
            assertThat(old.queryForList("SELECT order_kind FROM ord_store_order ORDER BY id", String.class))
                    .containsExactly("NORMAL", "DINE_BATCH", "NORMAL", "NORMAL", "NORMAL", "NORMAL", "DINE_BATCH");
            assertThat(root.queryForObject("SELECT is_nullable FROM information_schema.columns WHERE table_schema = ?"
                    + " AND table_name = 'ord_store_order' AND column_name = 'order_kind'", String.class, existing)).isEqualTo("NO");
            // V5（M6）：异常收款不占唯一键，同单可以再有一笔异常、一笔在收；两笔在收仍挡住
            old.update("INSERT INTO ord_terminal_payment (id, attempt_no, entry, store_order_no, status) VALUES"
                    + " (3, 'TPA3', 'TERMINAL_READER', 'SO1', 'EXCEPTION'), (4, 'TPA4', 'TERMINAL_READER', 'SO1', 'EXCEPTION'),"
                    + " (5, 'TPA5', 'TERMINAL_READER', 'SO1', 'PENDING')");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> old.update("INSERT INTO ord_terminal_payment"
                    + " (id, attempt_no, entry, store_order_no, status) VALUES (6, 'TPA6', 'TERMINAL_READER', 'SO1', 'CREATING')"))
                    .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            // V5（R4）：售后状态最长 19 位，原来 10 位放不下
            old.update("INSERT INTO ord_after_sale (id, status) VALUES (1, 'WAIT_OFFLINE_REFUND')");
            // V6（餐饮点餐 M9 步骤 6）：一张门店订单只能有一个已确认分帐方案；草稿、取消的不占；两个单号不能都空
            old.update("INSERT INTO ord_split_plan (id, tenant_no, check_no, store_order_no, plan_no, status) VALUES"
                    + " (1, 'MAIN', NULL, 'SO1', 'P1', 'CONFIRMED'), (2, 'MAIN', NULL, 'SO1', 'P2', 'CANCELLED'),"
                    + " (3, 'MAIN', NULL, 'SO1', 'P3', 'DRAFT')");
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> old.update("UPDATE ord_split_plan"
                    + " SET status = 'CONFIRMED' WHERE id = 3"))
                    .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> old.update("INSERT INTO ord_split_plan"
                    + " (id, tenant_no, check_no, store_order_no, plan_no, status) VALUES (4, 'MAIN', NULL, NULL, 'P4', 'DRAFT')"))
                    .hasMessageContaining("ck_split_plan_owner");
            assertThat(new JdbcTemplate(oldDs).queryForObject(
                    "SELECT type FROM " + TradeSchemaConfig.HISTORY_TABLE + " WHERE version = '1'", String.class))
                    .isEqualTo("BASELINE");
        } finally {
            root.execute("DROP DATABASE IF EXISTS " + fresh);
            root.execute("DROP DATABASE IF EXISTS " + existing);
        }
    }

    private static final String INTENT = "INSERT INTO ord_create_intent (pay_no, user_no, caller, entity_no, store_no, endpoint,"
            + " request_hash, stock_authority, stock_needs_json, status, next_attempt_at, created_at, updated_at)"
            + " VALUES (?, ?, ?, 'E1', 'S1', 'E', 'H', 'A', '[]', 'PREPARED', 0, NOW(), NOW())";

    private static final String FOOD_SCRIPT = "../../deploy/ume/food-tables/03-n_trade_full-create.sql";

    /** 完整的建表语句，不含自增的当前值 */
    private static String definition(JdbcTemplate db, String table) {
        return db.queryForObject("SHOW CREATE TABLE `" + table + "`", (row, n) -> row.getString(2))
                .replaceFirst(" AUTO_INCREMENT=\\d+", "");
    }

    /** 现场手工执行的 41 号脚本里一张表的建表语句 */
    private static String deployedTable(String table) throws IOException {
        String script = Files.readString(Path.of("../../deploy/ume/v2-166-release/41-trade-missing-order-tables.sql"));
        var m = java.util.regex.Pattern.compile("CREATE TABLE IF NOT EXISTS `" + table + "` \\(.*?\\) ENGINE[^;]*;",
                java.util.regex.Pattern.DOTALL).matcher(script);
        assertThat(m.find()).as("41 号脚本里没有 %s", table).isTrue();
        return m.group();
    }

    /** V22：同一定义存得下多版；同一家店同一行业至多一版生效，换一个定义编号也不行 */
    private static void assertOneActiveDefinition(JdbcTemplate db) {
        String insert = "INSERT INTO ord_pricing_definition (template_no, version_no, revision_no, status, definition_kind,"
                + " scope_type, industry_code, entity_no, store_no, content)"
                + " VALUES (?, ?, ?, ?, 'STORE_CONFIG', 'STORE', 'FOOD', 'E1', ?, '{}')";
        db.update(insert, "D1", 1, "R1", "ACTIVE", "S1");
        db.update(insert, "D1", 2, "R2", "DRAFT", "S1");
        db.update(insert, "D2", 1, "R3", "ACTIVE", "S2");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> db.update(insert, "D3", 3, "R4", "ACTIVE", "S1"))
                .isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        db.update("DELETE FROM ord_pricing_definition");
    }

    /** 迁移脚本数：几条线同时在加，写死数字合并后会对不上 */
    private static int scripts() throws IOException {
        try (var files = Files.list(Path.of("../shop-core/src/main/resources/db/n_trade"))) {
            return (int) files.filter(f -> f.getFileName().toString().matches("V\\d+__.*\\.sql")).count();
        }
    }

    /** V1 里一张表的建表语句：存量库的样子就是它 */
    private static String baselineTable(String table) throws Exception {
        String v1 = Files.readString(Path.of("../shop-core/src/main/resources/db/n_trade/V1__trade_baseline.sql"));
        var m = java.util.regex.Pattern.compile("CREATE TABLE (IF NOT EXISTS )?`?" + table + "`? \\(.*?;", java.util.regex.Pattern.DOTALL)
                .matcher(v1);
        assertThat(m.find()).as("V1 里没有 %s", table).isTrue();
        return m.group();
    }

    /** 表的排序规则、每一列（顺序、类型、可空、默认值、自动值、排序规则）和每个索引列；不含注释 */
    private static List<Map<String, Object>> shape(JdbcTemplate root, String schema, String table) {
        // UNION ALL 子查询中的 ORDER BY 可能被优化掉。外层显式保留列序及各索引内的列序。
        return root.queryForList("""
                SELECT k,a,b,c,d,e,f FROM (
                  SELECT 'T' AS k, table_collation AS a, engine AS b, NULL AS c, NULL AS d, NULL AS e,
                         NULL AS f, 0 AS ordinal_no
                  FROM information_schema.tables WHERE table_schema = ? AND table_name = ?
                  UNION ALL
                  SELECT 'C', column_name, column_type, is_nullable, column_default, extra, collation_name, ordinal_position
                  FROM information_schema.columns WHERE table_schema = ? AND table_name = ?
                  UNION ALL
                  SELECT 'I', index_name, column_name, non_unique, seq_in_index, NULL, NULL, seq_in_index
                  FROM information_schema.statistics WHERE table_schema = ? AND table_name = ?
                ) metadata_rows
                ORDER BY k, CASE WHEN k='I' THEN a END, ordinal_no
                """, schema, table, schema, table, schema, table);
    }

    private static int column(JdbcTemplate root, String schema, String table, String column) {
        return root.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = ?"
                + " AND column_name = ?", Integer.class, schema, table, column);
    }

    private static int count(JdbcTemplate root, String schema, String table) {
        return root.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema = ? AND table_name = ?",
                Integer.class, schema, table);
    }
}

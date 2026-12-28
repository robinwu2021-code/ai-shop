package ai.neargo.shop.trade.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.spi.marketing.OrderBenefitPort;
import ai.neargo.shop.trade.entity.OrdItem;
import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper;
import ai.neargo.shop.trade.mapper.PosActivitySaleMapper.Line;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Uses the canonical DDL in a disposable, explicitly configured MySQL 9 schema. */
@EnabledIfSystemProperty(named = "pos.sale.mysql.url",
        matches = "jdbc:mysql://127\\.0\\.0\\.1:330[89]/pos_sale_[a-z0-9_]+\\?.*")
class PosSaleCanonicalMysqlTest {

    @Test
    void linksStableLinesAndReportsCommittedActivityWithPaymentTimeMembership() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getProperty("pos.sale.mysql.url"),
                System.getProperty("pos.sale.mysql.user"),
                Files.readString(Path.of(System.getProperty("pos.sale.mysql.password-file"))).trim());
        var db = new JdbcTemplate(dataSource);
        var ddl = Files.readString(Path.of("../../docs/technical/design/schema/ddl/05-n_trade.sql"));
        for (String table : List.of("ord_store_order", "ord_item", "ord_price_quote",
                "ord_price_quote_line", "ord_price_quote_allocation", "ord_payment",
                "ord_after_sale", "ord_after_sale_item", "ord_refund_obligation")) {
            String prefix = "CREATE TABLE `" + table + "` (";
            int start = ddl.indexOf(prefix);
            int end = ddl.indexOf("\n\n", start);
            db.execute(ddl.substring(start, end));
        }
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(PosActivitySaleMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(configuration);
        var facts = new SqlSessionTemplate(factory.getObject()).getMapper(PosActivitySaleMapper.class);

        // 订单改造 K3：单店零售单没有合并支付单，对外单号就是门店订单号
        db.update("""
            INSERT INTO ord_store_order(store_order_no,pay_group_no,entity_no,store_no,user_no,currency,pay_amount,admission_kind)
            VALUES ('S01',NULL,'E1','S1','U1','TWD',280,'STORE_SALE')
            """);
        db.update("INSERT INTO ord_item(id,store_order_no,qty,paid_share_minor) VALUES (1,'S01',2,230),(2,'S01',1,50)");
        var order = new OrdSubOrder();
        order.setTenantNo("MAIN");
        order.setStoreOrderNo("S01");
        order.setEntityNo("E1");
        order.setStoreNo("S1");
        order.setUserNo("U1");
        order.setCurrency("TWD");
        order.setGoodsAmount(300L);
        order.setDiscountAmount(20L);
        order.setPayAmount(280L);
        String version = "0123456789abcdef".repeat(4);
        PosSaleQuote.record(facts, order, "M1", 1, List.of(item(1, 2, 125, 230), item(2, 1, 50, 50)),
                List.of(new OrderBenefitPort.Occupied(OrderBenefitPort.Kind.ORDER_ACTIVITY, "ACT1", "AP1", version,
                        List.of(250L, 0L), List.of(20L, 0L))), List.of(), null, 1);

        assertThat(facts.canonicalFacts("MAIN", "S01", "S01")).isEqualTo(new PosActivitySaleMapper.Facts(1, "M1"));
        assertThat(db.queryForObject("""
            SELECT COUNT(*) FROM ord_item i JOIN ord_store_order s ON s.tenant_no=i.tenant_no AND s.store_order_no=i.store_order_no
            JOIN ord_price_quote_line q ON q.tenant_no=i.tenant_no AND q.quote_no=s.quote_no AND q.source_line_no=i.line_no
            """, Long.class)).isEqualTo(2);
        assertThat(db.queryForObject("""
            SELECT CONCAT(rule_version,':',JSON_VALUE(evidence_snapshot,'$.activityVersion'))
            FROM ord_price_quote_allocation
            """, String.class)).isEqualTo(version.substring(0, 32) + ":" + version);
        assertThat(facts.canonicalCoverage("MAIN", "E1", "S1", 2000)).isEmpty();

        // Payment still honors the frozen amount after the checkout member's eligibility lapses.
        assertThat(facts.recordCanonicalMembership("MAIN", "S01", "S01", false)).isEqualTo(1);
        assertThat(facts.decideAllocations("MAIN", "S01", "S01", "COMMITTED")).isEqualTo(1);
        assertThat(facts.decideAllocations("MAIN", "S01", "S01", "CANCELLED")).isZero();
        db.update("UPDATE ord_store_order SET status='COMPLETED',paid_at=1000 WHERE store_order_no='S01'");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM ord_price_quote_allocation WHERE pay_group_no IS NULL",
                Long.class)).as("单店没有合并支付单，分摊不记合并支付单号").isEqualTo(1);
        var endUtc = LocalDateTime.of(2026, 11, 28, 0, 0);
        assertThat(facts.canonicalCoverage("MAIN", "E1", "S1", 2000))
                .containsExactly(new PosActivitySaleMapper.Coverage("TWD", 1000L));
        assertThat(facts.canonicalLines("MAIN", "E1", "OTHER", "ACT1", 0, 2000, endUtc)).isEmpty();
        assertThat(facts.canonicalLines("MAIN", "E1", "S1", "OTHER", 0, 2000, endUtc)).isEmpty();
        var lines = facts.canonicalLines("MAIN", "E1", "S1", "ACT1", 0, 2000, endUtc);
        assertThat(lines).extracting(Line::memberAtPayment).containsExactly(false, false);
        assertThat(lines).extracting(Line::discount).containsExactly(20L, 0L);
        assertThat(lines).extracting(Line::paid).containsExactly(230L, 50L);
        db.update("UPDATE ord_price_quote SET retained_ref='UNRELATED' WHERE retained_ref='S01'");
        var unmatched = facts.canonicalLines("MAIN", "E1", "S1", "ACT1", 0, 2000, endUtc);
        assertThat(unmatched).extracting(Line::discount).containsExactly(0L, 0L);
        assertThat(unmatched).allMatch(line -> line.memberAtPayment() == null);
    }

    private static OrdItem item(long id, int quantity, long unitPrice, long paid) {
        var item = new OrdItem();
        item.setId(id);
        item.setGoodsNo("G1");
        item.setSkuNo("SKU1");
        item.setTitle("Item");
        item.setQty(quantity);
        item.setPrice(unitPrice);
        item.setAmount(unitPrice * quantity);
        item.setPaidShareMinor(paid);
        return item;
    }
}

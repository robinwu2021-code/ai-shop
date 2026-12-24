package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.CashStepsFixture;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.spi.trade.IndustryFulfillmentPort.Reference;
import ai.neargo.shop.spi.trade.IndustryOrderPort.Allocation;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Definition;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Method;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Rule;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Source;
import ai.neargo.shop.spi.trade.PricingSourceFacts;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.store.mapper.QuoteMappers.PricingDefinitionMapper;
import ai.neargo.shop.trade.mapper.PricingFeeRuleMapper;
import ai.neargo.shop.trade.policy.PricingDefinitions;
import ai.neargo.shop.trade.service.PricingFeeRuleService.SaveReq;
import ai.neargo.shop.trade.service.impl.PricingFeeRuleServiceImpl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Real CORE owner SQL. Tests are source-only during the single coding phase. */
public class PricingFeeScopePersistenceTest {
    private final Scope scope = new Scope("MAIN", "E", "S");
    private JdbcTemplate db;
    private Connection schemaConnection;

    @AfterEach
    void closeSchemaConnection() throws Exception {
        if (schemaConnection != null) schemaConnection.close();
    }

    private TransactionTemplate tx;
    private PricingFeeRuleServiceImpl service;
    private Rule rule;

    public static Timestamp utc(Integer precision) {
        return Timestamp.valueOf(LocalDateTime.of(2026, 10, 24, 0, 0));
    }

    @BeforeEach
    void setup() throws Exception {
        var ds =
                new DriverManagerDataSource(
                        "jdbc:h2:mem:fee_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1",
                        "sa",
                        "");
        db = new JdbcTemplate(ds);
        schemaConnection = ds.getConnection();
        var ddl = new JdbcTemplate(new SingleConnectionDataSource(schemaConnection, true));
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        ddl.execute(
                "CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR"
                        + " 'ai.neargo.shop.trade.PricingFeeScopePersistenceTest.utc'");
        ddl.execute("CREATE TABLE ord_order(id BIGINT PRIMARY KEY)");
        ddl.execute("CREATE TABLE ord_sub_order(id BIGINT PRIMARY KEY)");
        ddl.execute(
                "CREATE TABLE ord_industry_order_source(entity_no VARCHAR(32),store_no"
                    + " VARCHAR(32),order_no VARCHAR(32),sub_order_no VARCHAR(32),quote_no"
                    + " VARCHAR(32),status VARCHAR(16),deleted INT DEFAULT 0,source_system"
                    + " VARCHAR(32),source_type VARCHAR(32),source_no VARCHAR(32),source_version"
                    + " BIGINT)");
        ddl.execute(
                "ALTER TABLE ord_industry_order_source ADD tenant_no VARCHAR(32) DEFAULT 'MAIN'");
        ddl.execute("ALTER TABLE ord_industry_order_source ADD allocations_json VARCHAR(100000)");
        ddl.execute(
                "CREATE TABLE ord_price_quote(tenant_no VARCHAR(32),entity_no VARCHAR(32),store_no"
                        + " VARCHAR(32),quote_no VARCHAR(32),result_snapshot VARCHAR(100000))");
        ddl.execute(
                "CREATE TABLE ord_after_sale(tenant_no VARCHAR(32),entity_no"
                        + " VARCHAR(32),store_no VARCHAR(32),pay_group_no VARCHAR(32),store_order_no"
                        + " VARCHAR(32),after_sale_no VARCHAR(32),source_system VARCHAR(32),type"
                        + " VARCHAR(16),status VARCHAR(24))");
        ddl.execute(
                "CREATE TABLE ord_after_sale_item(after_sale_no VARCHAR(32),item_id"
                        + " BIGINT,line_kind VARCHAR(16),quantity DECIMAL(24,6))");
        ddl.execute("CREATE TABLE ord_item(id BIGINT,source_component_ref VARCHAR(64))");
        ddl.execute("INSERT INTO ord_item VALUES(1,'')");
        String sql =
                Files.readString(
                        Path.of(
                                "../shop-app/src/main/resources/db/migration/V581__pricing_fee_rules_and_scope_applications.sql"));
        sql =
                sql.replace("ENGINE=InnoDB DEFAULT CHARSET=utf8mb4", "")
                        .replace(" JSON ", " VARCHAR(100000) ");
        for (String statement : sql.split(";")) if (!statement.isBlank()) ddl.execute(statement);
        ddl.execute("DROP TABLE ord_pricing_fee_rule");
        ddl.execute("DROP TABLE ord_pricing_fee_revision");
        // 唯一键与生成列在真 MySQL 上另验（IndustryServiceOrderMysqlTest）
        ddl.execute("CREATE TABLE ord_pricing_definition(id BIGINT AUTO_INCREMENT PRIMARY KEY,tenant_no VARCHAR(32),"
                + "template_no VARCHAR(32),version_no BIGINT,revision_no VARCHAR(32),status VARCHAR(10),active_flag INT,"
                + "effective_from TIMESTAMP,effective_to TIMESTAMP,definition_kind VARCHAR(24),scope_type VARCHAR(16),"
                + "industry_code VARCHAR(32),entity_no VARCHAR(32),store_no VARCHAR(32),template_code VARCHAR(64),"
                + "name VARCHAR(128),base_definition_no VARCHAR(32),base_version_no BIGINT,content VARCHAR(100000),"
                + "schema_version INT,engine_spec_version VARCHAR(64),rule_catalog_version VARCHAR(64),currency VARCHAR(3),"
                + "is_default INT,previous_version_no BIGINT,rollback_from_version_no BIGINT,seed_version VARCHAR(64),"
                + "published_at TIMESTAMP,published_by VARCHAR(32),publish_reason VARCHAR(256),created_at TIMESTAMP,"
                + "created_by VARCHAR(32),updated_at TIMESTAMP,updated_by VARCHAR(32),version BIGINT,deleted INT)");
        ddl.execute("CREATE TABLE sys_idempotent(id BIGINT AUTO_INCREMENT PRIMARY KEY,idem_key VARCHAR(128),"
                + "endpoint VARCHAR(128),user_no VARCHAR(64),request_hash CHAR(64),result_json VARCHAR(100000),"
                + "created_at TIMESTAMP,expire_at TIMESTAMP,UNIQUE(idem_key,endpoint))");
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(PricingDefinitionMapper.class);
        config.addMapper(SysIdempotentMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(config);
        factory.setPlugins(PricingDefinitionTable.optimisticLock());
        var session = new SqlSessionTemplate(factory.getObject());
        service =
                new PricingFeeRuleServiceImpl(
                        new PricingFeeRuleMapper(ds), JsonMapper.builder().build(),
                        CashStepsFixture.taiwan(),
                        new PricingDefinitions(session.getMapper(PricingDefinitionMapper.class)),
                        new RequestIdempotencyPortImpl(session.getMapper(SysIdempotentMapper.class),
                                JsonMapper.builder().build()));
        rule =
                tx.execute(
                        t ->
                                service.save(
                                        scope,
                                        "A",
                                        "MIN",
                                        new SaveReq(
                                                -1,
                                                new Definition(
                                                        Kind.MINIMUM,
                                                        Method.MINIMUM,
                                                        "ORDER",
                                                        "CNY",
                                                        1000,
                                                        null,
                                                        TaxClass.STANDARD),
                                                "ACTIVE",
                                                "minimum policy"),
                                        "rule"));
    }

    /** 存一次一版，停用也是一版；同一个请求号重送拿回原来那版，旧页面拿旧版本号存不进去 */
    @Test
    void everySaveIsANewVersionAndTheLatestOneIsWhatTheRuleIs() {
        assertThat(rule.version()).isZero();
        var raised = save(0, minimum("ORDER", "CNY", 2000), "ACTIVE", "raise");
        assertThat(List.of(raised.version(), raised.definition().unitAmountMinor())).containsExactly(1L, 2000L);
        assertThat(save(0, minimum("ORDER", "CNY", 2000), "ACTIVE", "raise")).as("重送").isEqualTo(raised);
        assertThat(service.get(scope, "MIN")).isEqualTo(raised);
        refused(ErrorCode.CONFLICT, () -> save(0, minimum("ORDER", "CNY", 3000), "ACTIVE", "stale"));
        refused(ErrorCode.CONFLICT, () -> save(1, minimum("ORDER", "CNY", 3000), "ACTIVE", "raise"));

        var off = save(1, minimum("ORDER", "CNY", 2000), "DISABLED", "off");
        assertThat(service.get(scope, "MIN")).isEqualTo(off);
        assertThat(off.status()).isEqualTo("DISABLED");
        save(2, minimum("ORDER", "CNY", 2000), "ACTIVE", "on");
        assertThat(service.get(scope, "MIN").status()).isEqualTo("ACTIVE");
        assertThat(db.queryForList("SELECT CONCAT_WS('|',version_no,status,previous_version_no,published_by) FROM"
                + " ord_pricing_definition ORDER BY version_no", String.class))
                .containsExactly("1|DISABLED|A", "2|DISABLED|1|A", "3|DISABLED|2|A", "4|ACTIVE|3|A");
    }

    /** 换单位会让行业传的数量变成别的意思，所以种类、单位、币种都不能改 */
    @Test
    void kindUnitAndCurrencyOfARuleNeverChange() {
        refused(ErrorCode.BAD_REQUEST, () -> save(0, minimum("PERSON", "CNY", 1000), "ACTIVE", "unit"));
        refused(ErrorCode.BAD_REQUEST, () -> save(0, minimum("ORDER", "TWD", 1000), "ACTIVE", "currency"));
        refused(ErrorCode.BAD_REQUEST, () -> save(0, new Definition(Kind.TEA, Method.PER_QUANTITY, "ORDER", "CNY", 1000,
                null, TaxClass.STANDARD), "ACTIVE", "kind"));
        assertThat(service.get(scope, "MIN")).isEqualTo(rule);
    }

    private Rule save(long version, Definition definition, String status, String key) {
        return tx.execute(t -> service.save(scope, "A", "MIN", new SaveReq(version, definition, status, "policy"), key));
    }

    private static Definition minimum(String unit, String currency, long amount) {
        return new Definition(Kind.MINIMUM, Method.MINIMUM, unit, currency, amount, null, TaxClass.STANDARD);
    }

    private static void refused(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }

    private PricingSourceFactsPort.Snapshot source(String cart, long amount) {
        var unit =
                new PricingUnit(
                        "L",
                        null,
                        "G",
                        "SKU",
                        "PRICE",
                        "L",
                        BigDecimal.ZERO,
                        BigDecimal.ONE,
                        new MoneyMinor("CNY", amount),
                        new MoneyMinor("CNY", amount));
        var source =
                PricingSourceFacts.freeze(
                        scope,
                        "BUYER",
                        new PricingSourceRef("FOOD", "CART", cart, 0, null, null),
                        "POS",
                        "a".repeat(64),
                        List.of(
                                new PricingSourceFactsPort.Component(
                                        PricingSourceFactsPort.Kind.MAIN, unit)));
        return PricingSourceFacts.withFees(
                source,
                List.of(
                        new Source(
                                "MIN",
                                rule.revisionNo(),
                                "CHECK",
                                Kind.MINIMUM,
                                BigDecimal.ONE,
                                "ORDER",
                                List.of("L"),
                                null)));
    }

    @Test
    void concurrentScopeRevisionCannotDuplicateFeeAndAdviceHasOriginalOrderAuthority() {
        var first = service.resolve(source("C1", 100));
        tx.execute(
                t -> {
                    service.applyPlan(scope, "A", "O1", "S1", "Q1", first);
                    return null;
                });
        var second = service.resolve(source("C2", 1000));
        var competing = service.resolve(source("C3", 1000));
        tx.execute(
                t -> {
                    service.applyPlan(scope, "A", "O2", "S2", "Q2", second);
                    return null;
                });
        assertThatThrownBy(
                        () ->
                                tx.execute(
                                        t -> {
                                            service.applyPlan(
                                                    scope, "A", "O3", "S3", "Q3", competing);
                                            return null;
                                        }))
                .isInstanceOf(BizException.class);
        db.update(
                "INSERT INTO"
                    + " ord_industry_order_source(entity_no,store_no,order_no,sub_order_no,quote_no,status)"
                    + " VALUES ('E','S','O2','S2','Q2','BOUND')");
        var advice = service.pendingAdjustments(scope, "CHECK").getFirst();
        assertThat(advice.orderNo()).isEqualTo("O1");
        assertThat(advice.targetFeeMinor()).isZero();
        assertThatThrownBy(
                        () ->
                                service.authorizeAdjustment(
                                        scope, advice.applicationNo(), 1, advice.sourceHash()))
                .isInstanceOf(BizException.class);
        tx.execute(
                t -> {
                    service.completeAdjustment(
                            scope, advice.applicationNo(), 0, advice.sourceHash(), "A", "correct");
                    return null;
                });
        assertThat(
                        service.adjustment(
                                        scope, "CHECK", advice.applicationNo(), advice.sourceHash())
                                .targetFeeMinor())
                .isZero();
        assertThatThrownBy(
                        () ->
                                service.authorizeAdjustment(
                                        scope, advice.applicationNo(), 0, advice.sourceHash()))
                .isInstanceOf(BizException.class);
        assertThat(service.pendingAdjustments(scope, "CHECK")).isEmpty();
        assertThat(db.queryForObject("SELECT fee_minor FROM ord_pricing_fee_scope", Long.class))
                .isZero();
    }

    @Test
    void feeFreeSnapshotOmitsOptionalFieldsAndForeignStoreCannotResolveRule() {
        var withFees = source("C1", 100);
        var legacy =
                new PricingSourceFactsPort.Snapshot(
                        withFees.schemaVersion(),
                        withFees.scope(),
                        withFees.subjectNo(),
                        withFees.source(),
                        withFees.channel(),
                        withFees.prices(),
                        withFees.composition(),
                        withFees.invoiceBases(),
                        null);
        assertThat(JsonMapper.builder().build().writeValueAsString(legacy)).doesNotContain("fees");
        assertThatThrownBy(() -> service.get(new Scope("MAIN", "E", "FOREIGN"), "MIN"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void confirmedReturnReducesOriginalBasisAndCreatesIdempotentMinimumIncrease() {
        var original = source("C1", 100);
        var plan = service.resolve(original);
        tx.execute(
                t -> {
                    service.applyPlan(scope, "A", "O1", "S1", "Q1", plan);
                    return null;
                });
        var json = JsonMapper.builder().build();
        var allocations = List.of(new Allocation("L", null, 1L, 1, 1000, "CNY", "h"));
        db.update(
                "INSERT INTO"
                    + " ord_industry_order_source(entity_no,store_no,order_no,sub_order_no,quote_no,status,source_system,source_type,source_no,source_version,allocations_json)"
                    + " VALUES('E','S','O1','S1','Q1','BOUND','FOOD','CART','C1',0,?)",
                json.writeValueAsString(Map.of("allocations",allocations,"evidence",List.of())));
        db.update(
                "INSERT INTO ord_price_quote VALUES('MAIN','E','S','Q1',?)",
                json.writeValueAsString(
                        Map.of(
                                "feePlan",
                                plan,
                                "lines",
                                List.of(Map.of("source", original.prices().units().getFirst())))));
        assertThat(service.ofQuote(scope, "Q1")).isEqualTo(plan);
        assertThat(service.ofQuote(scope, "MISSING")).isNull();
        db.update(
                "INSERT INTO ord_after_sale"
                        + " VALUES('MAIN','E','S','O1','S1','AM1','FOOD','RETURN_DISH','CLOSED')");
        db.update("INSERT INTO ord_after_sale_item VALUES('AM1',1,'GOODS',1)");
        var ref =
                new Reference(
                        scope,
                        new PricingSourceRef("FOOD", "CART", "C1", 0, null, null),
                        "O1",
                        "S1");
        tx.execute(
                t -> {
                    service.reconcileOnAmendment(ref, "AM1", "HASH");
                    return null;
                });
        tx.execute(
                t -> {
                    service.reconcileOnAmendment(ref, "AM1", "HASH");
                    return null;
                });
        assertThat(
                        db.queryForObject(
                                "SELECT goods_basis_minor FROM ord_pricing_fee_scope", Long.class))
                .isZero();
        assertThat(
                        db.queryForObject(
                                "SELECT COUNT(*) FROM ord_pricing_fee_reconciliation",
                                Integer.class))
                .isEqualTo(1);
        var advice = service.pendingAdjustments(scope, "CHECK").getFirst();
        assertThat(advice.currentFeeMinor()).isEqualTo(900);
        assertThat(advice.targetFeeMinor()).isEqualTo(1000);
        tx.execute(
                t -> {
                    service.completeAdjustment(
                            scope,
                            advice.applicationNo(),
                            1000,
                            advice.sourceHash(),
                            "A",
                            "correct");
                    return null;
                });
        assertThat(db.queryForObject("SELECT fee_minor FROM ord_pricing_fee_scope", Long.class))
                .isEqualTo(1000);
    }

    /** 正式交易库没有费用累计那几张表：这张单没收过费用，退菜确认就不该去读它们 */
    @Test
    void returnOnAnOrderWithoutFeesNeverTouchesTheFeeTables() {
        db.update("INSERT INTO ord_industry_order_source(entity_no,store_no,order_no,sub_order_no,quote_no,status,"
                + "source_system,source_type,source_no,source_version,allocations_json)"
                + " VALUES('E','S','O1','S1','Q1','BOUND','FOOD','CART','C1',0,'{}')");
        db.update("INSERT INTO ord_price_quote VALUES('MAIN','E','S','Q1','{\"lines\":[]}')");
        db.update("INSERT INTO ord_after_sale VALUES('MAIN','E','S','O1','S1','AM1','FOOD','RETURN_DISH','CLOSED')");
        for (String table : List.of("ord_pricing_fee_reconciliation", "ord_pricing_fee_advice",
                "ord_pricing_fee_application", "ord_pricing_fee_scope")) {
            db.execute("DROP TABLE " + table);
        }
        var ref = new Reference(scope, new PricingSourceRef("FOOD", "CART", "C1", 0, null, null), "O1", "S1");
        assertThatCode(() -> tx.executeWithoutResult(t -> service.reconcileOnAmendment(ref, "AM1", "HASH")))
                .doesNotThrowAnyException();
    }
}

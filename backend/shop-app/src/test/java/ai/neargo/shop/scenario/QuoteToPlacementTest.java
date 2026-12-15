package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.BenefitSelection;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot;
import ai.neargo.shop.common.pricing.MerchantTaxSnapshot.Source;
import ai.neargo.shop.common.pricing.MoneyMinor;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingFacts;
import ai.neargo.shop.common.pricing.PricingPortion;
import ai.neargo.shop.common.pricing.PricingRuleFacts;
import ai.neargo.shop.common.pricing.PricingRuleFacts.UnitPolicy;
import ai.neargo.shop.common.pricing.PricingUnit;
import ai.neargo.shop.common.pricing.TaxClass;
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.trade.OrderPlacementPort;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Identity;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Line;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Place;
import ai.neargo.shop.spi.trade.OrderPlacementPort.Placement;
import ai.neargo.shop.spi.trade.OrderPlacementPort.SourceKey;
import ai.neargo.shop.spi.trade.PaymentPort;
import ai.neargo.shop.spi.trade.PaymentPort.Open;
import ai.neargo.shop.spi.trade.PaymentPort.Payable;
import ai.neargo.shop.spi.trade.PaymentPort.Record;
import ai.neargo.shop.spi.trade.PaymentPort.Settle;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.trade.VisitPort;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Amounts;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Context;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Funding;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Industry;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Intent;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.LineKind;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.Phase;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.QuoteVO;
import ai.neargo.shop.trade.dto.PricingQuoteCommands.SaveReq;
import ai.neargo.shop.trade.policy.QuoteConfirmationDigest;
import ai.neargo.shop.trade.service.PriceQuoteService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/** T0-a（TDD-T0报价接主干开单）：报价引擎写出的报价，T1 能开单、T2 能结清 —— 设计结构的交易库上。 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "shop.test.trade-db=separate")
@DisplayName("交易 · 报价 → 开单 → 收款")
class QuoteToPlacementTest {
    @Autowired PriceQuoteService quotes;
    @Autowired OrderPlacementPort placements;
    @Autowired PaymentPort payments;
    @Autowired VisitPort visits;
    @Autowired JdbcTemplate main;
    @Value("${shop.test.trade-db.schema}") String trade;

    final String entity = "E" + uid(8);
    final String store = "S" + uid(8);
    final Context context = new Context("MAIN", entity, store, "BUYER1", "U1");
    final Identity id = new Identity("MAIN", entity, store, "BUYER1", "U1");
    final PaymentPort.Scope scope = new PaymentPort.Scope("MAIN", entity, store);

    @BeforeAll
    static void mysqlOnly() {
        assumeTrue("mysql".equalsIgnoreCase(System.getenv("SHOP_TEST_DB")), "交易库单独建只在 SHOP_TEST_DB=mysql 时可用");
    }

    @BeforeEach
    void pricingConfig() {
        main.update("INSERT INTO ord_store_pricing_config(tenant_no,created_at,created_by,updated_at,updated_by,"
                + "config_no,entity_no,store_no,industry_code,template_no,status,active_revision_no,"
                + "draft_template_revision_no,draft_override,draft_schema_version,draft_version) "
                + "VALUES('MAIN',NOW(),'U1',NOW(),'U1',?,?,?,'FOOD','PT1','ACTIVE',?,'TR1','{}',3,0)",
                "PC" + store, entity, store, "PR" + store);
        main.update("INSERT INTO ord_store_pricing_revision(tenant_no,created_at,created_by,updated_at,updated_by,"
                + "revision_no,config_no,revision,entity_no,store_no,industry_code,template_revision_no,"
                + "override_snapshot,effective_snapshot,schema_version,effective_hash,engine_spec_version,"
                + "rule_catalog_version,published_at,published_by,publish_reason) "
                + "VALUES('MAIN',NOW(),'U1',NOW(),'U1',?,?,1,?,?,'FOOD','TR1','{}','{\"schemaVersion\":3}',3,?,"
                + "'ENGINE_V1','V5',NOW(),'U1','fixture')", "PR" + store, "PC" + store, entity, store, "a".repeat(64));
    }

    @Test
    void engineQuoteIsStoredActiveOnTheDesignTradeDatabaseWithItsLineNumbers() {
        QuoteVO q = quotes.save(context, draft("L1", "SKU1", 9000), "K" + uid(8));
        assertThat(q.status()).isEqualTo("READY");
        assertThat(count("ord_price_quote WHERE quote_no=? AND status='ACTIVE' AND facts_hash=? AND request_hash=?",
                q.quoteNo(), q.factsHash(), q.requestHash())).isEqualTo(1);
        assertThat(q.lineNos()).hasSize(1);
        String lineNo = q.lineNos().values().iterator().next();
        assertThat(count("ord_price_quote_line WHERE quote_no=? AND quote_line_no=? AND sku_no='SKU1'",
                q.quoteNo(), lineNo)).isEqualTo(1);
    }

    @Test
    void retainedQuoteIsConsumedButStillReadsReady() {
        QuoteVO q = quotes.save(context, draft("L1", "SKU1", 9000), "K" + uid(8));
        QuoteVO kept = quotes.retain(context, q.quoteNo(), "REF1");
        assertThat(kept.status()).isEqualTo("READY");
        assertThat(kept.retainedRef()).isEqualTo("REF1");
        assertThat(count("ord_price_quote WHERE quote_no=? AND status='CONSUMED' AND retained_ref='REF1'", q.quoteNo()))
                .isEqualTo(1);
    }

    @Test
    void postpaidDiningFromAnEngineQuoteIsPlacedOnTheVisitAndSettledOffline() {
        String checkNo = visits.open(new VisitPort.Open(new VisitPort.Scope("MAIN", entity, store), "U1", "v" + uid(6),
                "DINE", "T1", 2, "POSTPAY", LocalDate.of(2026, 12, 9), null, null, null, null, null, null, null, null, 0,
                null, null, null)).checkNo();
        QuoteVO q = quotes.save(context, draft("L1", "SKU1", 9000), "K" + uid(8));
        String lineNo = q.lineNos().values().iterator().next();
        String digest = QuoteConfirmationDigest.of(q.quoteNo(), q.economicsHash(), q.expiresAt());
        SourceKey key = new SourceKey("FOOD_BATCH", "B" + uid(8), 1);
        List<Line> lines = List.of(new Line("l1", "SKU1", BigDecimal.ONE, "EA", "GOODS", lineNo));

        assertConflict(() -> placements.place(new Place(id, key, "FOOD", "POSTPAY", checkNo, q.quoteNo(),
                q.economicsHash(), "POS", lines)));
        Placement placed = placements.place(new Place(id, key, "FOOD", "POSTPAY", checkNo, q.quoteNo(), digest,
                "POS", lines));
        assertThat(placed.payAmountMinor()).isEqualTo(9450);
        assertThat(count("ord_price_quote WHERE quote_no=? AND status='CONSUMED' AND retained_ref=?",
                q.quoteNo(), placed.subOrderNo())).isEqualTo(1);
        assertThat(count("ord_visit_line WHERE check_no=? AND batch_no=?", checkNo, placed.subOrderNo())).isEqualTo(1);

        Payable p = payments.open(new Open(scope, "U1", "OP" + uid(8), true, checkNo, List.of(placed.subOrderNo()), "POS"));
        assertThat(p.status()).isEqualTo("WAIT_OFFLINE_PAY");
        Payable full = payments.record(new Record(scope, "U1", p.orderNo(), "rk1", PaymentPort.OFFLINE, "CASH", 9450,
                null, null, null, null));
        Payable paid = payments.settle(new Settle(scope, "U1", p.orderNo(), full.version()));
        assertThat(paid.status()).isEqualTo("PAID");
        assertThat(paid.subOrders()).singleElement().satisfies(s -> assertThat(s.status()).isEqualTo("WAIT_FULFILL"));
    }

    // —— helpers ——

    SaveReq draft(String sourceLine, String sku, long price) {
        var money = new MoneyMinor("TWD", price);
        var unit = new PricingUnit(sourceLine, null, "G-" + sku, sku, "PRICE1", "INV-" + sourceLine, BigDecimal.ZERO,
                BigDecimal.ONE, money, money);
        var mode = PriceTaxMode.EXCLUSIVE;
        long tax = price / 20;
        var amounts = new Amounts(price, 0, 0, 0, 0, 0, 0, 0, price, tax, price + tax, 0);
        var snapshot = new MerchantTaxSnapshot("MAIN", entity, store, 1, Source.MERCHANT_CUSTOM, entity, 1, 500, mode,
                new TaxSettingDefinition(true, 500, mode).snapshotHash("MERCHANT_CUSTOM:" + entity, 1));
        var policy = new UnitPolicy(PricingPortion.from(unit), true, PricingRuleFacts.ScopeStatus.OPEN, null,
                PricingRuleFacts.PricingRole.NONE);
        return new SaveReq(new PricingSourceRef("FOOD", "CART", "CART" + uid(6), 1, null, null), Industry.FOOD, "POS",
                Phase.LIVE, "PR" + store, "TR1", "ENGINE_V1", new PricingFacts("TWD", "b".repeat(64), 1, List.of(unit)),
                snapshot, new Intent(new BenefitSelection(BenefitSelection.Mode.EXPLICIT, List.of(), List.of()),
                        new Funding(0, 0, 0, null)),
                List.of(new ai.neargo.shop.trade.dto.PricingQuoteCommands.Line(unit, null, LineKind.GOODS,
                        TaxClass.STANDARD, amounts, price, policy)),
                List.of(), 300);
    }

    int count(String fromWhere, Object... args) {
        return main.queryForObject("SELECT COUNT(*) FROM `" + trade + "`." + fromWhere, Integer.class, args);
    }

    static void assertConflict(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    static String uid(int n) {
        return UUID.randomUUID().toString().replace("-", "").substring(0, n);
    }
}

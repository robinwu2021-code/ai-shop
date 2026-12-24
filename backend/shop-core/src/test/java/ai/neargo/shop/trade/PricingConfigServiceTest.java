package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.LinkedHashSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.time.Instant;
import java.util.List;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.json.JsonMapper;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.spi.trade.PricingSourceRef;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import ai.neargo.shop.spi.trade.PricingConfigEvidencePort;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;
import ai.neargo.shop.trade.service.impl.PricingRuntimeConfigServiceImpl;
import ai.neargo.shop.idem.port.RequestIdempotencyPortImpl;
import ai.neargo.shop.idem.SysIdempotentMapper;
import ai.neargo.shop.trade.dto.PricingConfigCommands.Context;
import ai.neargo.shop.trade.dto.PricingConfigCommands.CreateTemplateReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.DraftSaveReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.DraftVO;
import ai.neargo.shop.trade.dto.PricingConfigCommands.InitializeReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.PublishReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.ResetReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.UpgradeReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.RevisionVO;
import ai.neargo.shop.store.mapper.QuoteMappers.PricingDefinitionMapper;
import ai.neargo.shop.trade.policy.DefaultPricingConfig;
import ai.neargo.shop.trade.policy.PricingAccessPolicy;
import ai.neargo.shop.trade.policy.PricingDefinitions;
import ai.neargo.shop.trade.policy.PricingPublicationPolicy;
import ai.neargo.shop.trade.service.PricingTemplateService;
import ai.neargo.shop.trade.service.StorePricingConfigService;
import ai.neargo.shop.trade.service.impl.PricingTemplateServiceImpl;
import ai.neargo.shop.trade.service.impl.StorePricingConfigServiceImpl;

/** Uses a real MySQL: the content column is JSON, which reorders keys on read;
 * an ordinary H2 run is not a substitute for this suite. */
@EnabledIfEnvironmentVariable(named = "PRICING_TEST_DISPOSABLE", matches = "true")
class PricingConfigServiceTest {
    private static JdbcTemplate jdbc;
    private static PricingTemplateService templates;
    private static StorePricingConfigService stores;
    private static PricingPublicationPolicy policy;
    private static String definition;
    private static DriverManagerDataSource dataSource;
    private static SqlSessionTemplate session;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 现在真实的能力凭证：券、叠加、储值都不支持 */
    private static final PricingCapabilities NO_BENEFITS = new PricingCapabilities(0, 0, false, false, false);

    @BeforeAll
    static void setup() throws Exception {
        String url = System.getenv("PRICING_TEST_JDBC_URL");
        assertThat(url).matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/pricing_test_[0-9a-f]+");
        dataSource = new DriverManagerDataSource(url, "root", "");
        jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject("SELECT VERSION()", String.class)).startsWith("8.");
        PricingDefinitionTable.create(jdbc);
        jdbc.execute("CREATE TABLE sys_idempotent(id BIGINT AUTO_INCREMENT PRIMARY KEY,idem_key VARCHAR(128),"
                + "endpoint VARCHAR(128),user_no VARCHAR(64),request_hash CHAR(64),result_json LONGTEXT,"
                + "created_at DATETIME,expire_at DATETIME,UNIQUE(idem_key,endpoint)) ENGINE=InnoDB");
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.addMapper(PricingDefinitionMapper.class);
        config.addMapper(SysIdempotentMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(dataSource);
        factory.setConfiguration(config);
        factory.setPlugins(PricingDefinitionTable.optimisticLock());
        session = new SqlSessionTemplate(factory.getObject());
        policy = buildPolicy(new RequestIdempotencyPortImpl(session.getMapper(SysIdempotentMapper.class), JSON));
        templates = new PricingTemplateServiceImpl(policy);
        stores = new StorePricingConfigServiceImpl(policy);
        definition = JSON.readTree(Files.readString(Path.of("../../docs/technical/design/schema/"
                + "pricing-initial-data.example.json"))).path("industryTemplates").get(0)
                .path("definition").toString();
    }

    @BeforeEach
    void reset() {
        for (String table : List.of("ord_pricing_definition", "sys_idempotent")) {
            jdbc.execute("DELETE FROM " + table);
        }
    }

    @Test
    void merchantTaxRevisionRecordsItsActualRegistryAndRuleVersions() throws Exception {
        String next = JSON.readTree(Files.readString(Path.of("../../docs/technical/design/schema/"
                + "pricing-merchant-tax-initial-data.example.json"))).path("industryTemplates").get(0)
                .path("definition").toString();
        var draft = templates.create(platform(), new CreateTemplateReq("FOOD", "MERCHANT_TAX", "Food", next),
                "MERCHANT_TAX_CREATE");
        assertThat(PricingDefinitionTable.workingSchema(jdbc, draft.no())).isEqualTo(3);
        var preview = templates.preview(platform(), draft.no(), 0, null);
        assertThat(preview.compilation().valid()).isTrue();
        var revision = templates.publish(platform(), draft.no(),
                new PublishReq(0, null, preview.previewHash(), "merchant tax", null), "MERCHANT_TAX_PUBLISH");
        assertThat(PricingDefinitionTable.ofRevision(jdbc, "engine_spec_version", revision.revisionNo(), String.class))
                .isEqualTo("PRICING_RULE_SPEC_V5");
        var initialized = stores.initialize(store(), new InitializeReq(revision.revisionNo(), "init"),
                "MERCHANT_TAX_INIT");
        assertThat(PricingDefinitionTable.ofRevision(jdbc, "engine_spec_version", initialized.revisionNo(),
                String.class))
                .isEqualTo("PRICING_RULE_SPEC_V5");
        assertThat(PricingDefinitionTable.ofRevision(jdbc, "schema_version", initialized.revisionNo(), Integer.class))
                .isEqualTo(3);
        String catalog = PricingDefinitionTable.ofRevision(jdbc, "rule_catalog_version", revision.revisionNo(),
                String.class);
        assertThat(PricingDefinitionTable.ofRevision(jdbc, "rule_catalog_version", initialized.revisionNo(),
                String.class))
                .isEqualTo(catalog);
        assertThat(PricingDefinitionTable.workingSchema(jdbc, initialized.parentNo())).isEqualTo(3);
        var saved = templates.saveDraft(platform(), draft.no(), new DraftSaveReq(1, definition, null),
                "MERCHANT_TAX_SAVE_LEGACY");
        assertThat(PricingDefinitionTable.workingSchema(jdbc, draft.no())).isEqualTo(2);
        var legacy = templates.publish(platform(), draft.no(), request(saved), "MERCHANT_TAX_LEGACY");
        assertThat(PricingDefinitionTable.ofRevision(jdbc, "rule_catalog_version", legacy.revisionNo(), String.class))
                .isNotEqualTo(catalog);
        var storeDraft = stores.getDraft(store(), initialized.parentNo());
        stores.upgradeTemplate(store(), storeDraft.no(), new UpgradeReq(storeDraft.draftVersion(),
                legacy.revisionNo()), "MERCHANT_TAX_UPGRADE");
        assertThat(PricingDefinitionTable.workingSchema(jdbc, initialized.parentNo())).isEqualTo(2);
    }

    @Test
    void explicitInitialOverridePublishesActualZeroCapabilityAndBindsReceipt() throws Exception {
        String merchantTax = JSON.readTree(Files.readString(Path.of("../../docs/technical/design/schema/"
                + "pricing-merchant-tax-initial-data.example.json"))).path("industryTemplates").get(0)
                .path("definition").toString();
        var definitionOnly = new Context("MAIN", "OPS", true, null, null,
                new PricingCapabilities(0, 0, false, false, false), "DEF_DEPLOYED_REGISTRY", CAP_EXPIRY, Set.of());
        var draft = templates.create(definitionOnly, new CreateTemplateReq("FOOD", "ZERO_INIT", "Food", merchantTax),
                "ZERO_CREATE");
        var preview = templates.preview(definitionOnly, draft.no(), 0, null);
        var template = templates.publish(definitionOnly, draft.no(),
                new PublishReq(0, null, preview.previewHash(), "template", null), "ZERO_TEMPLATE");
        var actualZero = new Context("MAIN", "ACTOR", false, "E1", "S1",
                new PricingCapabilities(0, 0, false, false, false), "OWNER_ZERO", CAP_EXPIRY, Set.of());
        assertThatThrownBy(() -> stores.initialize(actualZero,
                new InitializeReq(template.revisionNo(), "default"), "ZERO_DEFAULT"))
                .isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.stores(jdbc)).isZero();
        String patch = """
                {"couponLimits":{"total":0,"percent":0,"amountTotal":0,"cash":0,"deduction":0},
                 "discountCouponPolicy":{"maxUsedPerOrder":0},"allowedCouponCombinations":[],
                 "storedValueEnabled":false,"pointsEnabled":false,"manualOperations":{"enabled":false}}
                """;
        var command = new InitializeReq(template.revisionNo(), "explicit no benefits", patch);
        var initialized = stores.initialize(actualZero, command, "ZERO_INIT");
        assertThat(JSON.readTree(initialized.effectiveSnapshot()).path("couponLimits").path("total").asInt())
                .isZero();
        assertThat(JSON.readTree(initialized.overrideSnapshot())).isEqualTo(JSON.readTree(patch));
        assertThat(JSON.readTree(stores.getDraft(actualZero, initialized.parentNo()).content()))
                .isEqualTo(JSON.readTree(patch));
        // Whitespace/order normalization is applied before both receipt recovery and initial writes.
        assertThat(stores.initialize(actualZero, new InitializeReq(template.revisionNo(), "explicit no benefits",
                JSON.readTree(patch).toString()), "ZERO_INIT")).isEqualTo(initialized);
        assertThatThrownBy(() -> stores.initialize(actualZero, new InitializeReq(template.revisionNo(),
                "explicit no benefits", patch.replace("\"enabled\":false", "\"enabled\":true")), "ZERO_INIT"))
                .isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.stores(jdbc)).isEqualTo(1);
        // Native publish -> explicit initialize -> runtime resolve verifies the global defaults separately
        // and admits only the actual zero-benefit store override under negative owner proof.
        var runtime = runtimeConfig(scope -> { }, actualZero.capabilities());
        assertThat(runtime.resolve(new Scope("MAIN", "E1", "S1"), "FOOD").config()
                .definition().couponLimits().total()).isZero();
        assertThat(JSON.readTree(template.effectiveSnapshot()).path("couponLimits").path("total").asInt())
                .isEqualTo(2);
    }

    @Test
    void apiReceiptReplayDoesNotReloadUnavailablePublicationOwners() {
        var draft = create();
        var preview = templates.preview(platform(), draft.no(), 0, null);
        var req = new PublishReq(0, null, preview.previewHash(), "first", null);
        var first = templates.publish(platform(), draft.no(), req, "API_PUB");
        var expired = new Context("MAIN", platform().actorNo(), true, null, null,
                new PricingCapabilities(0, 0, false, false, false), "DRAFT_ONLY", Instant.EPOCH, Set.of());
        assertThat(assertDoesNotThrow(() -> templates.publish(expired, draft.no(), req, "API_PUB", () -> {
            throw new AssertionError("Receipt replay must not contact owner");
        }))).isEqualTo(first);
        var init = new InitializeReq(first.revisionNo(), "init");
        var original = stores.initialize(store(), init, "API_INIT");
        var identity = new Context("MAIN", store().actorNo(), false, "E1", "S1",
                new PricingCapabilities(0, 0, false, false, false), "DRAFT_ONLY", Instant.EPOCH, Set.of());
        assertThat(assertDoesNotThrow(() -> stores.initialize(identity, init, "API_INIT", () -> {
            throw new AssertionError("Initialization receipt must survive owner outage");
        }))).isEqualTo(original);
    }

    @Test
    void publicationEvidenceCannotSwitchTheTrustedOperatorIdentity() {
        var draft = create();
        var preview = templates.preview(platform(), draft.no(), 0, null);
        var req = new PublishReq(0, null, preview.previewHash(), "publish", null);
        var other = new Context("MAIN", "OTHER_OPS", true, null, null, capabilities(), "CAP1",
                Instant.now().plusSeconds(60), Set.of());
        assertThatThrownBy(() -> templates.publish(platform(), draft.no(), req, "SWITCH", () -> {
            assertThat(DataScopeContext.isSkipped()).isFalse();
            return other;
        }))
                .isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.publishedTemplates(jdbc)).isZero();
    }

    @Test
    void firstPublishAllowsNullPointerAndPreviewHasNoWrites() {
        var draft = create();
        var preview = templates.preview(platform(), draft.no(), 0, null);
        assertThat(preview.compilation().valid()).isTrue();
        assertThat(PricingDefinitionTable.publishedTemplates(jdbc)).isZero();
        var revision = templates.publish(platform(), draft.no(), new PublishReq(0, null,
                preview.previewHash(), "first", null), "PUB1");
        assertThat(revision.revision()).isEqualTo(1);
        assertThat(PricingDefinitionTable.ofRevision(jdbc, "schema_version", revision.revisionNo(), Integer.class))
                .isEqualTo(2);
        assertThat(revision.previousRevisionNo()).isNull();
    }

    @Test
    void concurrentPublishHasOneWinner() throws Exception {
        var draft = create();
        var req = request(draft);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> publishAttempt(draft.no(), req, "A", start));
            var second = executor.submit(() -> publishAttempt(draft.no(), req, "B", start));
            start.countDown();
            assertThat(first.get(10, TimeUnit.SECONDS) + second.get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(PricingDefinitionTable.publishedTemplates(jdbc)).isEqualTo(1);
        assertThat(count("sys_idempotent")).isEqualTo(2); // create plus winning publish only.
    }

    @Test
    void replayReturnsOriginalRevisionEvenAfterDraftChangesAndRejectsChangedBody() {
        var draft = create();
        var req = request(draft);
        var first = templates.publish(platform(), draft.no(), req, "PUB1");
        templates.saveDraft(platform(), draft.no(), new DraftSaveReq(1, definition, null), "SAVE1");
        assertThat(templates.publish(platform(), draft.no(), req, "PUB1")).isEqualTo(first);
        assertThatThrownBy(() -> templates.publish(platform(), draft.no(),
                new PublishReq(0, null, req.previewHash(), "different reason", null), "PUB1"))
                .isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.publishedTemplates(jdbc)).isEqualTo(1);
    }


    @Test
    void staleDraftAndPointerAndPreviewCannotPublish() {
        var draft = create();
        var stale = request(draft);
        templates.saveDraft(platform(), draft.no(), new DraftSaveReq(0, definition, null), "SAVE1");
        assertThatThrownBy(() -> templates.publish(platform(), draft.no(), stale, "PUB1"))
                .isInstanceOf(BizException.class);
        var updated = templates.getDraft(platform(), draft.no());
        var fresh = request(updated);
        assertThatThrownBy(() -> templates.publish(platform(), draft.no(), new PublishReq(1, "FOREIGN",
                fresh.previewHash(), "bad pointer", null), "PUB2")).isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.publishedTemplates(jdbc)).isZero();
    }

    @Test
    void initializationPublishesEmptyOverrideAndTemplateUpdatesDoNotMoveStore() {
        var template = publishTemplate();
        var store = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        assertThat(store.overrideSnapshot()).isEqualTo("{}");
        assertThat(store.templateRevisionNo()).isEqualTo(template.revisionNo());
        var draft = templates.getDraft(platform(), template.parentNo());
        templates.saveDraft(platform(), draft.no(), new DraftSaveReq(draft.draftVersion(), definition, null), "SAVE1");
        templates.publish(platform(), draft.no(), request(templates.getDraft(platform(), draft.no())), "PUB2");
        assertThat(stores.getDraft(store(), store.parentNo()).templateRevisionNo()).isEqualTo(template.revisionNo());
    }

    @Test
    void rollbackCopiesHistoryToANewRevisionAndRevalidatesCapabilities() {
        var template = publishTemplate();
        var first = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        var draft = stores.getDraft(store(), first.parentNo());
        stores.saveDraft(store(), draft.no(), new DraftSaveReq(draft.draftVersion(),
                "{\"couponLimits\":{\"total\":1}}", template.revisionNo()), "SAVE1");
        draft = stores.getDraft(store(), draft.no());
        var second = stores.publish(store(), draft.no(), storeRequest(draft, null), "PUB2");
        var before = stores.getDraft(store(), draft.no());
        var rollback = stores.rollback(store(), draft.no(), storeRequest(before, first.revisionNo()), "ROLL1");
        assertThat(rollback.revision()).isEqualTo(3);
        assertThat(rollback.revisionNo()).isNotEqualTo(first.revisionNo());
        assertThat(rollback.rollbackFromRevisionNo()).isEqualTo(first.revisionNo());
        assertThat(rollback.previousRevisionNo()).isEqualTo(second.revisionNo());
        assertThat(rollback.effectiveHash()).isEqualTo(first.effectiveHash());
        assertThat(stores.getRevision(store(), draft.no(), first.revisionNo())).isEqualTo(first);
    }

    @Test
    void anotherEntityOrStoreCannotReadOrReuseKeys() {
        var template = publishTemplate();
        var first = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        var other = new Context("MAIN", "ACTOR", false, "E2", "S2", capabilities(), "CAP1",
                Instant.now().plusSeconds(300), Set.of("AE_VAT_CONSUMER_V1"));
        assertThatThrownBy(() -> stores.getDraft(other, first.parentNo())).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> stores.getRevision(other, first.parentNo(), first.revisionNo()))
                .isInstanceOf(BizException.class);
        assertThatThrownBy(() -> templates.create(store(), new CreateTemplateReq("FOOD", "DEFAULT", "test",
                definition), "OTHER")).isInstanceOf(BizException.class);
    }

    @Test
    void invalidOverrideOrExpiredCapabilitiesCannotBecomeActive() {
        var template = publishTemplate();
        var first = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        var draft = stores.getDraft(store(), first.parentNo());
        stores.saveDraft(store(), draft.no(), new DraftSaveReq(draft.draftVersion(),
                "{\"taxBinding\":{\"storeMayEditRate\":true}}", template.revisionNo()), "SAVE1");
        var current = stores.getDraft(store(), draft.no());
        assertThat(stores.preview(store(), draft.no(), current.draftVersion(), null).compilation().valid()).isFalse();
        var expired = new Context("MAIN", "ACTOR", false, "E1", "S1", capabilities(), "CAP1",
                Instant.now().minusSeconds(1), Set.of("AE_VAT_CONSUMER_V1"));
        assertThatThrownBy(() -> stores.preview(expired, draft.no(), current.draftVersion(), null))
                .isInstanceOf(BizException.class);
    }

    @Test
    void realDatabaseRejectsDuplicateHeadsAndInvalidJson() {
        var draft = create();
        assertThatThrownBy(() -> templates.create(platform(), new CreateTemplateReq("FOOD", "DEFAULT", "dup",
                definition), "CREATE2")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE ord_pricing_definition SET content='broken' "
                + "WHERE template_no=?", draft.no())).isInstanceOf(RuntimeException.class);
        assertThat(PricingDefinitionTable.templates(jdbc)).isEqualTo(1);
    }

    @Test
    void previewHashDoesNotDependOnUnorderedTaxProfileSetIteration() {
        var draft = create();
        var a = new Context("MAIN", "OPS", true, null, null, capabilities(), "CAP1", CAP_EXPIRY,
                new LinkedHashSet<>(List.of("Aa", "BB", "AE_VAT_CONSUMER_V1")));
        var b = new Context("MAIN", "OPS", true, null, null, capabilities(), "CAP1", CAP_EXPIRY,
                new LinkedHashSet<>(List.of("BB", "Aa", "AE_VAT_CONSUMER_V1")));
        assertThat(a.verifiedTaxProfiles()).isEqualTo(b.verifiedTaxProfiles());
        assertThat(templates.preview(a, draft.no(), 0, null).previewHash())
                .isEqualTo(templates.preview(b, draft.no(), 0, null).previewHash());
    }

    /** 餐饮验收 X8：凭证有效期从取的那一刻起算，预览与发布取到的到期时间必然不同，内容没变就要发布得了 */
    @Test
    void previewStillPublishesWhenOnlyTheEvidenceExpiryMoved() {
        var draft = create();
        var later = new Context("MAIN", "OPS", true, null, null, capabilities(), "CAP1", CAP_EXPIRY.plusSeconds(2),
                Set.of("AE_VAT_CONSUMER_V1"));
        assertThat(templates.publish(later, draft.no(), request(draft), "LATER_PUB").revisionNo()).isNotBlank();
    }

    @Test
    void concurrentSameKeyReplaysWhenFirstCommitOccursAfterReceiptMissBeforeHeadRead() {
        var draft = create();
        var req = request(draft);
        var intercepted = new AtomicBoolean();
        var original = new AtomicReference<RevisionVO>();
        var racy = new RequestIdempotencyPortImpl(session.getMapper(SysIdempotentMapper.class), JSON) {
            @Override
            public <T> Optional<T> findCompleted(String key, String endpoint, String actor, String hash,
                    Class<T> type) {
                var beforeCommit = super.findCompleted(key, endpoint, actor, hash, type);
                if (intercepted.compareAndSet(false, true)) {
                    assertThat(beforeCommit).isEmpty();
                    original.set(templates.publish(platform(), draft.no(), req, key));
                }
                return beforeCommit;
            }
        };
        var retried = new PricingTemplateServiceImpl(buildPolicy(racy));
        var result = assertDoesNotThrow(() -> retried.publish(platform(), draft.no(), req, "RACE1"));
        assertThat(result).isEqualTo(original.get());
        assertThat(PricingDefinitionTable.publishedTemplates(jdbc)).isEqualTo(1);
    }

    @Test
    void rollbackRechecksCurrentCapabilitiesInsteadOfTrustingOldApproval() {
        var template = publishTemplate();
        var first = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        var draft = stores.getDraft(store(), first.parentNo());
        var restricted = new Context("MAIN", "ACTOR", false, "E1", "S1",
                new PricingCapabilities(0, 0, false, false, false), "CAP-REVOKED", CAP_EXPIRY,
                Set.of("AE_VAT_CONSUMER_V1"));
        var preview = stores.preview(restricted, draft.no(), draft.draftVersion(), first.revisionNo());
        assertThat(preview.compilation().valid()).isFalse();
        assertThatThrownBy(() -> stores.publish(restricted, draft.no(), new PublishReq(draft.draftVersion(),
                draft.activeRevisionNo(), preview.previewHash(), "rollback", first.revisionNo()), "ROLL1"))
                .isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.publishedStores(jdbc)).isEqualTo(1);
    }

    @Test
    void immutableRevisionServicesAndPolicyExposeNoUpdateOrDeleteOperations() throws Exception {
        for (var type : List.of(PricingTemplateService.class, StorePricingConfigService.class)) {
            assertThat(Arrays.stream(type.getDeclaredMethods()).map(method -> method.getName()).toList())
                    .noneMatch(name -> name.startsWith("updateRevision") || name.startsWith("delete")
                            || name.startsWith("archiveRevision"));
        }
        String source = Files.readString(Path.of("src/main/java/ai/neargo/shop/trade/policy/"
                + "PricingPublicationPolicy.java"));
        assertThat(source).doesNotContain("PricingDefinitionMapper", "Wrapper");
    }

    @Test
    void resetOverrideAndUpgradeOnlyChangeDraftUntilExplicitPublicationAndReplayOriginalResults() {
        var template = publishTemplate();
        var first = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        var current = stores.getDraft(store(), first.parentNo());
        var saved = stores.saveDraft(store(), current.no(), new DraftSaveReq(current.draftVersion(),
                "{\"couponLimits\":{\"total\":1}}", template.revisionNo()), "SAVE1");
        var drafts = new Context("MAIN", store().actorNo(), false, "E1", "S1",
                new PricingCapabilities(0, 0, false, false, false), "DRAFT_ONLY", Instant.EPOCH, Set.of());
        var resetReq = new ResetReq(saved.draftVersion(), List.of("couponLimits.total"));
        var reset = assertDoesNotThrow(() -> stores.resetOverrides(drafts, saved.no(), resetReq, "RESET1"));
        assertThat(reset.content()).doesNotContain("total");
        assertThat(stores.resetOverrides(drafts, saved.no(), resetReq, "RESET1")).isEqualTo(reset);
        assertThat(reset.activeRevisionNo()).isEqualTo(first.revisionNo());
        var templateHead = templates.getDraft(platform(), template.parentNo());
        var second = templates.publish(platform(), template.parentNo(), request(templateHead), "TEMPLATE2");
        var upgradeReq = new UpgradeReq(reset.draftVersion(), second.revisionNo());
        var upgraded = stores.upgradeTemplate(drafts, reset.no(), upgradeReq, "UPGRADE1");
        assertThat(upgraded.templateRevisionNo()).isEqualTo(second.revisionNo());
        assertThat(upgraded.activeRevisionNo()).isEqualTo(first.revisionNo());
        assertThat(stores.upgradeTemplate(drafts, reset.no(), upgradeReq, "UPGRADE1")).isEqualTo(upgraded);
        assertThat(PricingDefinitionTable.publishedStores(jdbc)).isEqualTo(1);
        assertThatThrownBy(() -> stores.resetOverrides(drafts, current.no(),
                new ResetReq(upgraded.draftVersion(), List.of("taxBinding.storeMayEditRate")), "PROTECTED"))
                .isInstanceOf(BizException.class);
    }


    @Test
    void draftNormalizationMustNotHideDuplicateJsonFieldsFromCompiler() {
        assertThatThrownBy(() -> templates.create(platform(), new CreateTemplateReq("FOOD", "DUPLICATE", "test",
                "{\"couponMode\":\"SINGLE\",\"couponMode\":\"MULTI\"}"), "DUPLICATE"))
                .isInstanceOf(BizException.class);
        assertThat(PricingDefinitionTable.templates(jdbc)).isZero();
    }

    @Test
    void runtimeReadsPublishedRevisionWithoutConsumingWorkingDraft() throws Exception {
        var published = initializeRuntimeConfig();
        var runtime = runtimeConfig(scope -> { });
        var before = runtime.resolve(new Scope("MAIN", "E1", "S1"), "FOOD");
        assertThat(before.revisionNo()).isEqualTo(published.revisionNo());
        var draft = stores.getDraft(store(), published.parentNo());
        stores.saveDraft(store(), draft.no(), new DraftSaveReq(draft.draftVersion(),
                "{\"couponLimits\":{\"total\":1}}", draft.templateRevisionNo()), "RUNTIME_DRAFT");
        assertThat(runtime.resolve(new Scope("MAIN", "E1", "S1"), "FOOD").snapshotHash())
                .isEqualTo(before.snapshotHash());
    }

    @Test
    void runtimeRejectsForeignStoreAndTamperedContent() throws Exception {
        var published = initializeRuntimeConfig();
        var runtime = runtimeConfig(scope -> { });
        assertThatThrownBy(() -> runtime.resolve(new Scope("MAIN", "E2", "S1"), "FOOD"))
                .isInstanceOf(BizException.class);
        jdbc.update("UPDATE ord_pricing_definition SET content=JSON_SET(content,'$.effective.couponLimits.total',1)"
                + " WHERE revision_no=?", published.revisionNo());
        assertThatThrownBy(() -> runtime.resolve(new Scope("MAIN", "E1", "S1"), "FOOD"))
                .isInstanceOf(BizException.class);
    }

    @Test
    void runtimeDetectsActiveVersionReplacedDuringOwnerRead() throws Exception {
        var published = initializeRuntimeConfig();
        var runtime = runtimeConfig(scope -> jdbc.update(
                "UPDATE ord_pricing_definition SET status='DISABLED' WHERE template_no=?", published.parentNo()));
        assertThatThrownBy(() -> runtime.resolve(new Scope("MAIN", "E1", "S1"), "FOOD"))
                .isInstanceOfSatisfying(BizException.class, error -> assertThat(error.errorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    /** 换表：同一份定义存得下多版，发布后仍能存下一版草稿；旧版停用、只有一版生效 */
    @Test
    void everyPublishedVersionStaysAndOnlyTheLatestIsActive() {
        var first = publishTemplate();
        var draft = templates.getDraft(platform(), first.parentNo());
        templates.saveDraft(platform(), draft.no(), new DraftSaveReq(draft.draftVersion(), definition, null), "S1");
        draft = templates.getDraft(platform(), draft.no());
        var second = templates.publish(platform(), draft.no(), request(draft), "P2");
        assertThat(second.revision()).isEqualTo(2);
        assertThat(second.previousRevisionNo()).isEqualTo(first.revisionNo());
        assertThat(jdbc.queryForList("SELECT CONCAT(version_no,status) FROM ord_pricing_definition ORDER BY version_no",
                String.class)).containsExactly("1DISABLED", "2ACTIVE");
        assertThat(templates.getRevision(platform(), draft.no(), first.revisionNo())).isEqualTo(first);
    }

    /** 草稿行有自己的编号，但没发布之前不能被当成已发布的版本拿去用 */
    @Test
    void anUnpublishedDraftCannotBeUsedAsARevision() {
        var draft = create();
        String no = jdbc.queryForObject("SELECT revision_no FROM ord_pricing_definition", String.class);
        assertThatThrownBy(() -> templates.getRevision(platform(), draft.no(), no)).isInstanceOf(BizException.class);
        assertThatThrownBy(() -> stores.initialize(store(), new InitializeReq(no, "init"), "INIT_DRAFT"))
                .isInstanceOf(BizException.class);
    }

    /** 两人同时存同一份草稿：一个成、一个冲突，不死锁、不多出一版 */
    @Test
    void concurrentDraftSavesOnAPublishedTemplateLeaveOneDraft() throws Exception {
        var no = publishTemplate().parentNo();
        long version = templates.getDraft(platform(), no).draftVersion();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var saves = List.of("A", "B").stream().map(key -> executor.submit(() -> {
                start.await();
                try {
                    templates.saveDraft(platform(), no, new DraftSaveReq(version, definition, null), key);
                    return 1;
                } catch (BizException conflict) {
                    return 0;
                }
            })).toList();
            start.countDown();
            assertThat(saves.get(0).get(10, TimeUnit.SECONDS) + saves.get(1).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ord_pricing_definition", Long.class)).isEqualTo(2);
    }

    /** 两个请求同时给一家店建配置：唯一键只放进一份，另一个撞键，不死锁 */
    @Test
    void concurrentInitializationCreatesOneStoreConfig() throws Exception {
        var template = publishTemplate();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var inits = List.of("A", "B").stream().map(key -> executor.submit(() -> {
                start.await();
                try {
                    stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT_" + key);
                    return 1;
                } catch (DuplicateKeyException taken) {
                    return 0;
                }
            })).toList();
            start.countDown();
            assertThat(inits.get(0).get(10, TimeUnit.SECONDS) + inits.get(1).get(10, TimeUnit.SECONDS)).isEqualTo(1);
        }
        assertThat(PricingDefinitionTable.stores(jdbc)).isEqualTo(1);
    }

    /** 同一家店同一行业第二次初始化被拦；发布新版之后再来一次也一样 */
    @Test
    void aStoreKeepsOneConfigPerIndustry() {
        var template = publishTemplate();
        var first = stores.initialize(store(), new InitializeReq(template.revisionNo(), "init"), "INIT1");
        assertThatThrownBy(() -> stores.initialize(store(), new InitializeReq(template.revisionNo(), "again"), "INIT2"))
                .isInstanceOf(RuntimeException.class);
        var draft = stores.getDraft(store(), first.parentNo());
        stores.publish(store(), draft.no(), storeRequest(draft, null), "PUB2");
        assertThatThrownBy(() -> stores.initialize(store(), new InitializeReq(template.revisionNo(), "again"), "INIT3"))
                .isInstanceOf(RuntimeException.class);
        assertThat(PricingDefinitionTable.stores(jdbc)).isEqualTo(1);
    }

    /** X22：平台发布过模板，新店第一次报价就有配置；能力凭证里没有券，模板开着的券要关掉，其余照模板 */
    @Test
    void theFirstQuoteBuildsAStoreConfigFromTheOnlyPublishedTemplate() throws Exception {
        var template = publishMerchantTaxTemplate("RUNTIME");
        defaults(Set.of("FOOD")).ensure(new Scope("MAIN", "E1", "S1"), "FOOD");
        assertThat(PricingDefinitionTable.stores(jdbc)).isEqualTo(1);
        var built = runtimeConfig(scope -> { }, NO_BENEFITS).resolve(new Scope("MAIN", "E1", "S1"), "FOOD");
        assertThat(built.revision()).isEqualTo(1);
        assertThat(built.templateRevisionNo()).isEqualTo(template.revisionNo());
        assertThat(built.config().definition().couponLimits().total()).isZero();
        assertThat(built.config().definition().manualOperations().enabled()).isTrue();
        assertThat(jdbc.queryForObject("SELECT CONCAT(status,'|',published_by,'|',publish_reason) FROM"
                + " ord_pricing_definition WHERE revision_no=?", String.class, built.revisionNo()))
                .isEqualTo("ACTIVE|SYSTEM|首次报价自动建立");
        assertThat(count("sys_idempotent")).as("建模板的两条回执，自动建不留回执").isEqualTo(2);
    }

    /** 老板建过、改过的配置一个字都不动 */
    @Test
    void anExistingStoreConfigIsNeverTouched() throws Exception {
        initializeRuntimeConfig();
        var before = jdbc.queryForList("SELECT * FROM ord_pricing_definition");
        defaults(Set.of("FOOD")).ensure(new Scope("MAIN", "E1", "S1"), "FOOD");
        assertThat(jdbc.queryForList("SELECT * FROM ord_pricing_definition")).isEqualTo(before);
    }

    /** 没有模板、只有草稿、不只一份、行业不在名单里：都不建，也不报错，由后面取配置时回 40190 */
    @Test
    void nothingIsBuiltWithoutExactlyOnePublishedTemplateOrForOtherIndustries() throws Exception {
        var scope = new Scope("MAIN", "E1", "S1");
        defaults(Set.of("FOOD")).ensure(scope, "FOOD");
        create();
        defaults(Set.of("FOOD")).ensure(scope, "FOOD");
        publishMerchantTaxTemplate("ONE");
        defaults(Set.of()).ensure(scope, "FOOD");
        defaults(Set.of("BEAUTY_SERVICE")).ensure(scope, "FOOD");
        publishMerchantTaxTemplate("TWO");
        defaults(Set.of("FOOD")).ensure(scope, "FOOD");
        assertThat(PricingDefinitionTable.stores(jdbc)).isZero();
        assertThatThrownBy(() -> runtimeConfig(ignored -> { }, NO_BENEFITS).resolve(scope, "FOOD"))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PRICING_OWNER_UNSUPPORTED));
    }

    /** 一家新店同时来两个报价：只建一份，两个都不报错、都读得到 */
    @Test
    void concurrentFirstQuotesShareOneConfig() throws Exception {
        publishMerchantTaxTemplate("RUNTIME");
        var scope = new Scope("MAIN", "E1", "S1");
        var bothFoundNone = new CyclicBarrier(2);
        var access = new PricingAccessPolicy(mock(StoreDirectoryPort.class), evidence(ignored -> {
            try {
                bothFoundNone.await(10, TimeUnit.SECONDS);
            } catch (Exception late) {
                throw new IllegalStateException(late);
            }
        }, NO_BENEFITS));
        var defaults = new DefaultPricingConfig(definitions(), policy, access, Set.of("FOOD"));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var quotes = List.of(1, 2).stream().map(i -> executor.submit(() -> {
                defaults.ensure(scope, "FOOD");
                return runtimeConfig(ignored -> { }, NO_BENEFITS).resolve(scope, "FOOD").revisionNo();
            })).toList();
            assertThat(quotes.get(0).get(20, TimeUnit.SECONDS)).isEqualTo(quotes.get(1).get(20, TimeUnit.SECONDS));
        }
        assertThat(PricingDefinitionTable.stores(jdbc)).isEqualTo(1);
    }

    private static DefaultPricingConfig defaults(Set<String> industries) {
        return new DefaultPricingConfig(definitions(), policy,
                new PricingAccessPolicy(mock(StoreDirectoryPort.class), evidence(scope -> { }, NO_BENEFITS)),
                industries);
    }

    private RevisionVO publishMerchantTaxTemplate(String code) throws Exception {
        String next = JSON.readTree(Files.readString(Path.of("../../docs/technical/design/schema/"
                + "pricing-merchant-tax-initial-data.example.json"))).path("industryTemplates").get(0)
                .path("definition").toString();
        var draft = templates.create(platform(), new CreateTemplateReq("FOOD", code, "Food", next), code + "_CREATE");
        return templates.publish(platform(), draft.no(), request(draft), code + "_PUBLISH");
    }

    private RevisionVO initializeRuntimeConfig() throws Exception {
        var revision = publishMerchantTaxTemplate("RUNTIME");
        return stores.initialize(store(), new InitializeReq(revision.revisionNo(), "runtime"), "RUNTIME_INIT");
    }

    private PricingRuntimeConfigServiceImpl runtimeConfig(
            Consumer<PricingConfigEvidencePort.Scope> duringRead) {
        return runtimeConfig(duringRead, capabilities());
    }

    private PricingRuntimeConfigServiceImpl runtimeConfig(
            Consumer<PricingConfigEvidencePort.Scope> duringRead, PricingCapabilities actualCapabilities) {
        return new PricingRuntimeConfigServiceImpl(definitions(), evidence(duringRead, actualCapabilities));
    }

    private static ObjectProvider<PricingConfigEvidencePort> evidence(
            Consumer<PricingConfigEvidencePort.Scope> duringRead, PricingCapabilities actualCapabilities) {
        var beans = new DefaultListableBeanFactory();
        var expires = Instant.now().plusSeconds(180);
        beans.registerSingleton("runtimeOwner", (PricingConfigEvidencePort) scope -> {
            duringRead.accept(scope);
            return new PricingConfigEvidencePort.Evidence(scope, actualCapabilities, "CAP_RUNTIME", expires, Set.of(),
                    List.of(new PricingSourceRef("OWNER", "CAPABILITY", "CAP_RUNTIME", 1, "S1", 1L)));
        });
        return beans.getBeanProvider(PricingConfigEvidencePort.class);
    }

    private static PricingPublicationPolicy buildPolicy(RequestIdempotencyPortImpl idempotency) {
        return new PricingPublicationPolicy(definitions(), idempotency, new DataSourceTransactionManager(dataSource),
                JSON, IndustrySourceFixture.registry());
    }

    private static PricingDefinitions definitions() {
        return new PricingDefinitions(session.getMapper(PricingDefinitionMapper.class));
    }

    private int publishAttempt(String no, PublishReq req, String key, CountDownLatch start) throws Exception {
        start.await();
        try { templates.publish(platform(), no, req, key); return 1; }
        catch (BizException conflict) { return 0; }
    }

    private DraftVO create() {
        return templates.create(platform(), new CreateTemplateReq("FOOD", "DEFAULT", "Food", definition), "CREATE1");
    }

    private RevisionVO publishTemplate() {
        var draft = create();
        return templates.publish(platform(), draft.no(), request(draft), "PUB1");
    }

    private PublishReq request(DraftVO draft) {
        return new PublishReq(draft.draftVersion(), draft.activeRevisionNo(),
                templates.preview(platform(), draft.no(), draft.draftVersion(), null).previewHash(), "publish", null);
    }

    private PublishReq storeRequest(DraftVO draft, String rollback) {
        return new PublishReq(draft.draftVersion(), draft.activeRevisionNo(),
                stores.preview(store(), draft.no(), draft.draftVersion(), rollback).previewHash(), "publish", rollback);
    }

    private static final Instant CAP_EXPIRY = Instant.now().plusSeconds(600);
    private static PricingCapabilities capabilities() { return new PricingCapabilities(8, 4, true, true, true); }
    private static Context platform() {
        return new Context("MAIN", "OPS", true, null, null, capabilities(), "CAP1", CAP_EXPIRY,
                Set.of("AE_VAT_CONSUMER_V1"));
    }
    private static Context store() {
        return new Context("MAIN", "ACTOR", false, "E1", "S1", capabilities(), "CAP1", CAP_EXPIRY,
                Set.of("AE_VAT_CONSUMER_V1"));
    }
    private static long count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class); }
}

package ai.neargo.shop.trade.policy;

import ai.neargo.shop.common.config.ModuleDataSources;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Set;
import java.util.Arrays;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.json.JsonMapper;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.function.Function;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.CompilationResult;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.common.pricing.PricingRuleCatalog;
import ai.neargo.shop.common.pricing.PricingConfigCompiler;
import ai.neargo.shop.common.pricing.SystemConstraints;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.trade.dto.PricingConfigCommands;
import ai.neargo.shop.trade.dto.PricingConfigCommands.Context;
import ai.neargo.shop.trade.dto.PricingConfigCommands.ResetReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.UpgradeReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.CreateTemplateReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.DraftSaveReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.DraftVO;
import ai.neargo.shop.trade.dto.PricingConfigCommands.InitializeReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.PreviewVO;
import ai.neargo.shop.trade.dto.PricingConfigCommands.PublishReq;
import ai.neargo.shop.trade.dto.PricingConfigCommands.RevisionVO;
import ai.neargo.shop.trade.policy.PricingDefinitions.Draft;
import ai.neargo.shop.trade.policy.PricingDefinitions.Owner;
import ai.neargo.shop.trade.policy.PricingDefinitions.Publication;
import ai.neargo.shop.trade.policy.PricingDefinitions.StoreRevision;
import ai.neargo.shop.trade.policy.PricingDefinitions.TemplateRevision;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ObjectMapper;

/** Same-store explicit SQL predicates and a short transaction own all publication writes, including receipts/events. */
@Component
public class PricingPublicationPolicy {

    private final PricingDefinitions definitions;
    private final RequestIdempotencyPort idempotency;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;
    private final IndustrySourceRegistry industries;
    private final PricingConfigCompiler compiler = new PricingConfigCompiler();
    private final JsonMapper strictJson = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    public PricingPublicationPolicy(PricingDefinitions definitions, RequestIdempotencyPort idempotency,
            @Qualifier(ModuleDataSources.TRADE_TX_MANAGER) PlatformTransactionManager manager,
            ObjectMapper json, IndustrySourceRegistry industries) {
        this.definitions = definitions;
        this.idempotency = idempotency;
        this.transactions = new TransactionTemplate(manager);
        this.json = json;
        this.industries = industries;
    }

    /** A template draft is not active until an explicit preview and publication. */
    public DraftVO create(Context c, CreateTemplateReq req, String key) {
        return authorized(c, true, () -> {
            PricingConfigCommands.identity(req.templateCode());
            if (!industries.knownIndustry(req.industryCode())) {
                throw bad();
            }
            if (req.name() == null || req.name().isBlank() || req.name().length() > 128) throw bad();
            var normalized = new CreateTemplateReq(req.industryCode(), req.templateCode(), req.name(),
                    content(req.definition()));
            return write(c, "CREATE", req.industryCode() + ":" + req.templateCode(), true,
                    normalized, key, DraftVO.class, () -> {
                        String no = definitions.createTemplate(c.tenantNo(), c.actorNo(), req.industryCode(),
                                req.templateCode(), req.name(), new Draft(normalized.definition(),
                                        draftSchemaVersion(normalized.definition()), null), null);
                        return head(c, no, true, false).draft();
                    });
        });
    }

    /** Initialization atomically publishes the explicit initial override pinned to one immutable template revision. */
    public RevisionVO initialize(Context c, InitializeReq req, String key) {
        var normalized = normalize(req);
        return authorized(c, false, () -> {
            reason(normalized.reason());
            String endpoint = endpoint(c, "INIT", normalized.templateRevisionNo(), false);
            String bodyHash = digest(canonical(normalized));
            var completed = idempotency.findCompleted(key(key), endpoint, c.actorNo(), bodyHash, RevisionVO.class);
            if (completed.isPresent()) return completed.get();
            var template = templateRevision(c, normalized.templateRevisionNo());
            var compilation = compile(c, template.definition(), normalized.initialOverride());
            requireValid(compilation);
            return write(c, "INIT", normalized.templateRevisionNo(), false, normalized, key, RevisionVO.class, () -> {
                return view(c, firstRevision(c, template, compilation, normalized));
            });
        });
    }

    /**
     * 系统替新店建第 1 版。不走防重回执：回执在主库、配置在交易库，建失败会留下一条没完成的回执；
     * 每家店每个行业只有一份，靠唯一键就够，撞键由调用方处理。
     */
    public void createDefault(Context c, InitializeReq req) {
        authorized(c, false, () -> {
            var template = templateRevision(c, req.templateRevisionNo());
            var compilation = compile(c, template.definition(), req.initialOverride());
            if (!compilation.valid()) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
            return transactions.execute(status -> firstRevision(c, template, compilation, req));
        });
    }

    private StoreRevision firstRevision(Context c, TemplateRevision template, CompilationResult compilation,
            InitializeReq req) {
        fresh(c);
        return definitions.createStore(owner(c, false), c.actorNo(),
                new Draft(req.initialOverride(), template.schemaVersion(), template),
                publication(compilation, req.reason(), null, false));
    }

    public DraftVO getDraft(Context c, String no, boolean template) {
        return authorized(c, template, () -> head(c, no, template, false).draft());
    }

    /** Store template upgrades are explicit draft changes;
    this method never moves an active pointer. */
    public DraftVO saveDraft(Context c, String no, DraftSaveReq req, String key, boolean template) {
        return authorized(c, template, () -> {
            var normalized = new DraftSaveReq(req.expectedDraftVersion(), content(req.content()),
                    req.templateRevisionNo());
            return write(c, "SAVE", no, template, normalized, key, DraftVO.class, () -> {
                var current = head(c, no, template, true);
                expected(current, req.expectedDraftVersion(), current.draft().activeRevisionNo());
                if (!template) {
                    var locked = templateRevision(c, req.templateRevisionNo());
                    if (!locked.templateNo().equals(current.templateNo())) throw bad();
                    save(c, current, normalized.content(), locked);
                } else {
                    if (req.templateRevisionNo() != null) throw bad();
                    save(c, current, normalized.content(), null);
                }
                return head(c, no, template, false).draft();
            });
        });
    }

    /** Reset deletes explicit override leaves; false and null never mean inheritance. */
    public DraftVO resetOverrides(Context c, String no, ResetReq req, String key) {
        return authorized(c, false, () -> write(c, "RESET", no, false, req, key, DraftVO.class, () -> {
            var head = head(c, no, false, true);
            expected(head, req.expectedDraftVersion(), head.draft().activeRevisionNo());
            var template = templateRevision(c, head.draft().templateRevisionNo());
            // Draft-only syntax/path validation is not an owner capability grant or a publication.
            var validation = compiler.compile(template.definition(), head.draft().content(),
                    Set.copyOf(req.paths()), SystemConstraints.standard(),
                    new PricingCapabilities(8, 4, true, true, true));
            requireValid(validation);
            var patch = (ObjectNode) json.readTree(head.draft().content());
            for (String path : req.paths()) {
                String[] segments = path.split("\\.");
                JsonNode parent = patch;
                for (int i = 0; i < segments.length - 1; i++) parent = parent.path(segments[i]);
                if (parent.isObject()) ((ObjectNode) parent).remove(segments[segments.length - 1]);
            }
            save(c, head, canonical(patch), template);
            return head(c, no, false, false).draft();
        }));
    }

    /** An upgrade pins a selected published template in the draft; it never activates it implicitly. */
    public DraftVO upgradeTemplate(Context c, String no, UpgradeReq req, String key) {
        return authorized(c, false, () -> write(c, "UPGRADE", no, false, req, key, DraftVO.class, () -> {
            var head = head(c, no, false, true);
            expected(head, req.expectedDraftVersion(), head.draft().activeRevisionNo());
            var template = templateRevision(c, req.templateRevisionNo());
            if (!template.templateNo().equals(head.templateNo())) throw bad();
            save(c, head, head.draft().content(), template);
            return head(c, no, false, false).draft();
        }));
    }

    /** API callers retain receipt recovery even if a live owner has become unavailable since success. */
    public RevisionVO publish(Context identity, String no, PublishReq req, String key, boolean template,
            Supplier<Context> evidence) {
        return resolveForCommand(identity, "PUBLISH", no, req, key, template, evidence,
                live -> publish(live, no, req, key, template));
    }

    public RevisionVO initialize(Context identity, InitializeReq req, String key, Supplier<Context> evidence) {
        var normalized = normalize(req);
        return resolveForCommand(identity, "INIT", normalized.templateRevisionNo(), normalized, key, false, evidence,
                live -> initialize(live, normalized, key));
    }

    private RevisionVO resolveForCommand(Context identity, String op, String no, Object req, String key,
            boolean template, Supplier<Context> evidence, Function<Context, RevisionVO> action) {
        var completed = authorized(identity, template, () -> idempotency.findCompleted(key(key),
                endpoint(identity, op, no, template), identity.actorNo(),
                    digest(canonical(req)), RevisionVO.class));
        if (completed.isPresent()) return completed.get();
        try {
            // Do not propagate the config SQL data-scope bypass into an external evidence owner.
            Context live = evidence.get();
            if (live == null || !Objects.equals(identity.tenantNo(), live.tenantNo())
                    || !Objects.equals(identity.actorNo(), live.actorNo())
                    || !Objects.equals(identity.entityNo(), live.entityNo())
                    || !Objects.equals(identity.storeNo(), live.storeNo())
                    || identity.platformOperator() != live.platformOperator()) {
                throw BizException.of(ErrorCode.FORBIDDEN);
            }
            return action.apply(live);
        } catch (BizException blocked) {
            var raced = authorized(identity, template, () -> idempotency.findCompleted(key,
                    endpoint(identity, op, no, template), identity.actorNo(),
                    digest(canonical(req)), RevisionVO.class));
            if (raced.isPresent()) return raced.get();
            throw blocked;
        }
    }

    public PreviewVO preview(Context c, String no, long version, String rollbackFrom, boolean template) {
        return authorized(c, template, () -> prepare(c, head(c, no, template, false), version, rollbackFrom,
                template).preview());
    }

    public RevisionVO publish(Context c, String no, PublishReq req, String key, boolean template) {
        return authorized(c, template, () -> {
            reason(req.reason());
            var complete = idempotency.findCompleted(key(key), endpoint(c, "PUBLISH", no, template),
                    c.actorNo(), digest(canonical(req)), RevisionVO.class);
            if (complete.isPresent()) return complete.get();
            try {
                var current = head(c, no, template, false);
                expected(current, req.expectedDraftVersion(), req.expectedActiveRevisionNo());
                var prepared = prepare(c, current, req.expectedDraftVersion(), req.rollbackFromRevisionNo(), template);
                requireValid(prepared.preview().compilation());
                if (!prepared.preview().previewHash().equals(req.previewHash())) throw conflict();
                return write(c, "PUBLISH", no, template, req, key, RevisionVO.class, () -> {
                    var locked = head(c, no, template, true);
                    expected(locked, req.expectedDraftVersion(), req.expectedActiveRevisionNo());
                    fresh(c);
                    return append(c, locked, prepared, req, template);
                });
            } catch (BizException changedWhilePreparing) {
                // A same-key first writer may have committed between our receipt miss and head read.
                var raced = idempotency.findCompleted(key, endpoint(c, "PUBLISH", no, template),
                        c.actorNo(), digest(canonical(req)), RevisionVO.class);
                if (raced.isPresent()) return raced.get();
                throw changedWhilePreparing;
            }
        });
    }

    public RevisionVO getRevision(Context c, String no, String revisionNo, boolean template) {
        return authorized(c, template, () -> {
            head(c, no, template, false);
            return revision(c, no, revisionNo, template);
        });
    }

    private Prepared prepare(Context c, Head head, long version, String rollback, boolean template) {
        expected(head, version, head.draft().activeRevisionNo());
        String patch = template ? "{}" : head.draft().content();
        String templateNo = head.draft().templateRevisionNo();
        String definition = head.draft().content();
        if (rollback != null) {
            if (template) throw bad();
            var old = revision(c, head.draft().no(), rollback, false);
            patch = old.overrideSnapshot();
            templateNo = old.templateRevisionNo();
        }
        if (!template) {
            var locked = templateRevision(c, templateNo);
            if (!head.templateNo().equals(locked.templateNo())) throw bad();
            definition = locked.definition();
        }
        var compilation = compile(c, definition, patch);
        String config = compilation.valid() ? compilation.config().configHash() : canonical(compilation.issues());
        var evidence = Arrays.asList(c.tenantNo(), c.actorNo(), c.platformOperator(), c.entityNo(), c.storeNo(),
                c.capabilities(), c.capabilityRef(), c.verifiedTaxProfiles().stream().sorted().toList());
        String hash = digest(canonical(Arrays.asList(evidence, head.draft(), templateNo, patch, rollback, config)));
        return new Prepared(new PreviewVO(hash, compilation), templateNo, patch);
    }

    private CompilationResult compile(Context c, String definition, String patch) {
        fresh(c);
        var result = c.platformOperator()
                ? compiler.compileDefinition(definition, SystemConstraints.standard())
                : compiler.compile(definition, patch, SystemConstraints.standard(), c.capabilities());
        if (result.valid() && !c.platformOperator()) {
            String profile = result.config().definition().taxBinding().taxProfileNo();
            if (profile != null && !c.verifiedTaxProfiles().contains(profile)) throw bad();
        }
        return result;
    }

    private RevisionVO append(Context c, Head head, Prepared prepared, PublishReq req, boolean template) {
        var compilation = prepared.preview().compilation();
        String rollback = req.rollbackFromRevisionNo();
        Long rollbackVersion = rollback == null ? null : revision(c, head.draft().no(), rollback, false).revision();
        String content = template ? compilation.config().canonicalJson() : prepared.override();
        var base = template ? null : templateRevision(c, prepared.templateRevisionNo());
        String no = definitions.publish(head.rows(), c.actorNo(),
                new Draft(content, compilation.config().definition().schemaVersion(), base),
                publication(compilation, req.reason(), rollbackVersion, template));
        return revision(c, head.draft().no(), no, template);
    }

    private Publication publication(CompilationResult compilation, String reason, Long rollback, boolean template) {
        var config = compilation.config();
        int schema = config.definition().schemaVersion();
        return new Publication(config.canonicalJson(),
                template ? digest(config.canonicalJson()) : config.configHash(), schema,
                PricingRuleCatalog.registryVersion(schema), digest(canonical(config.rules())), reason, rollback);
    }

    private int draftSchemaVersion(String definition) {
        var declared = json.readTree(definition).path("schemaVersion");
        // Incomplete drafts remain admissible; their legacy marker never grants compilation validity.
        return declared.isIntegralNumber() && declared.canConvertToInt() ? declared.asInt() : 2;
    }

    private void save(Context c, Head head, String content, TemplateRevision template) {
        definitions.saveDraft(head.rows(), c.actorNo(), new Draft(content,
                template == null ? draftSchemaVersion(content) : template.schemaVersion(), template));
    }

    private Head head(Context c, String no, boolean template, boolean lock) {
        PricingConfigCommands.identity(no);
        var rows = definitions.head(owner(c, template), no, lock);
        var row = rows.working();
        String base = template ? null : definitions.baseTemplate(row).revisionNo();
        return new Head(rows, new DraftVO(no, row.getIndustryCode(), row.getVersion(), rows.activeRevisionNo(),
                definitions.editable(row), base), template ? no : row.getBaseDefinitionNo());
    }

    private static Owner owner(Context c, boolean template) {
        return template ? Owner.platform(c.tenantNo()) : Owner.store(c.tenantNo(), c.entityNo(), c.storeNo());
    }

    private TemplateRevision templateRevision(Context c, String no) {
        PricingConfigCommands.identity(no);
        var row = definitions.template(c.tenantNo(), no);
        if (row == null) throw missing();
        var definition = compiler.compileDefinition(row.definition(), SystemConstraints.standard());
        if (!definition.valid() || !digest(definition.config().canonicalJson()).equals(row.definitionHash())
                || !PricingRuleCatalog.registryVersion(definition.config().definition().schemaVersion())
                        .equals(row.engineSpecVersion())
                || !digest(canonical(definition.config().rules())).equals(row.ruleCatalogVersion())) throw bad();
        return row;
    }

    private RevisionVO revision(Context c, String parent, String no, boolean template) {
        if (template) {
            var row = templateRevision(c, no);
            if (!row.templateNo().equals(parent)) throw missing();
            return new RevisionVO(no, parent, row.revision(), null, "{}", row.definition(), row.definitionHash(),
                    definitions.revisionNo(owner(c, true), parent, row.previousVersionNo()), null);
        }
        var row = definitions.store(owner(c, false), parent, no);
        if (row == null) throw missing();
        return view(c, row);
    }

    private RevisionVO view(Context c, StoreRevision row) {
        var owner = owner(c, false);
        return new RevisionVO(row.revisionNo(), row.configNo(), row.revision(), row.template().revisionNo(),
                row.override(), row.effective(), row.effectiveHash(),
                definitions.revisionNo(owner, row.configNo(), row.previousVersionNo()),
                definitions.revisionNo(owner, row.configNo(), row.rollbackFromVersionNo()));
    }

    private <T> T write(Context c, String op, String no, boolean template, Object req, String key,
            Class<T> type, Supplier<T> action) {
        return transactions.execute(status -> idempotency.execute(key(key), endpoint(c, op, no, template),
                c.actorNo(), digest(canonical(req)), type, action));
    }

    private <T> T authorized(Context c, boolean template, Supplier<T> action) {
        Objects.requireNonNull(c);
        if (template != c.platformOperator()) throw BizException.of(ErrorCode.FORBIDDEN);
        // Local bypass only after trusted scope validation; every config SQL still has exact tenant/store predicates.
        return DataScopeContext.executeWithoutScope(action);
    }

    private String endpoint(Context c, String op, String no, boolean template) {
        return "PRICING:" + digest(canonical(Arrays.asList(op, no, template,
                c.tenantNo(), c.entityNo(), c.storeNo())));
    }

    private InitializeReq normalize(InitializeReq request) {
        if (request == null) throw bad();
        return new InitializeReq(request.templateRevisionNo(), request.reason(), content(request.initialOverride()));
    }

    private String content(String value) {
        if (value == null || value.length() > 65536) throw bad();
        try {
            var node = strictJson.readTree(value);
            if (!node.isObject()) throw bad();
            return canonical(node);
        } catch (JacksonException invalidJson) {
            throw bad();
        }
    }

    private String canonical(Object value) {
        JsonNode node = json.valueToTree(value);
        if (node.isObject()) {
            var fields = new TreeMap<String, JsonNode>();
            node.properties().forEach(field -> fields.put(field.getKey(), field.getValue()));
            var result = json.createObjectNode();
            fields.forEach((name, item) -> result.set(name, json.readTree(canonical(item))));
            return result.toString();
        }
        if (node.isArray()) {
            var result = json.createArrayNode();
            node.forEach(item -> result.add(json.readTree(canonical(item))));
            return result.toString();
        }
        return node.toString();
    }

    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
                }
        catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error);
        }
    }
    private static void fresh(Context c) {
        if (!Instant.now().isBefore(c.expiresAt())) throw conflict();
    }
    private static void expected(Head head, long version, String pointer) {
        if (version < 0 || head.draft().draftVersion() != version
                || !Objects.equals(head.draft().activeRevisionNo(), pointer)) throw conflict();
    }
    private static String key(String value) {
        if (value == null || value.isBlank() || value.length() > 128) throw bad();
        return value;
    }
    private static void reason(String value) {
        if (value == null || value.isBlank() || value.length() > 256) throw bad();
    }
    private static void requireValid(CompilationResult result) { if (!result.valid()) throw bad();
    }
    private static BizException conflict() { return BizException.of(ErrorCode.CONFLICT);
    }
    private static BizException bad() { return BizException.of(ErrorCode.BAD_REQUEST);
    }
    private static BizException missing() { return BizException.of(ErrorCode.NOT_FOUND);
    }
    /** {@code templateNo} 是门店配置所基于的模板定义编号 */
    private record Head(PricingDefinitions.Head rows, DraftVO draft, String templateNo) { }
    private record Prepared(PreviewVO preview, String templateRevisionNo, String override) { }
}

package ai.neargo.shop.food.service.impl;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.BizKey;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.common.pricing.PricingSnapshotHash;
import ai.neargo.shop.food.config.FoodFeatures;
import ai.neargo.shop.food.dto.CartVO;
import ai.neargo.shop.food.dto.DiningPriceFacts;
import ai.neargo.shop.food.dto.FoodFeeSourceContracts.BindReq;
import ai.neargo.shop.food.dto.FoodFeeSourceContracts.BindingVO;
import ai.neargo.shop.food.dto.GetPolicyQuery;
import ai.neargo.shop.food.dto.OrderLineInput;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbFeeSourceBinding;
import ai.neargo.shop.food.lifecycle.FoodFeeSourceLifecycle;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.FeeSourceBindingMapper;
import ai.neargo.shop.food.policy.CartInputPolicy;
import ai.neargo.shop.food.policy.DiningPriceFactsPolicy;
import ai.neargo.shop.food.service.FoodFeeSourceService;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.support.BusinessCommandJournal;
import ai.neargo.shop.food.service.support.TableFees;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Source;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 附加费绑定，和逐单报价时挂附加费。两个开关分别管（TDD-餐饮附加费开关与两张表 §2）：堂食后付的整桌费用在结帐时算
 * （{@link TableFees}），这里不挂；先付、外带、打包费与锅底逐单算。
 */
@Transactional(transactionManager = ModuleDataSources.INDUSTRY_TX_MANAGER)
public class FoodFeeSourceServiceImpl implements FoodFeeSourceService, FoodFeeSourceLifecycle {
    private static final String BIND = "BIND_FOOD_FEE_SOURCE";
    private static final BigDecimal MAX_PACKAGES = new BigDecimal("10000");

    private final FeeSourceBindingMapper bindings;
    private final CheckMapper checks;
    private final StoreOperationService policies;
    private final Supplier<IndustryTableFeePort> tableFees;
    private final FoodFeatures features;
    private final ObjectMapper json;
    private final BusinessCommandJournal journal;

    public FoodFeeSourceServiceImpl(FoodBusinessOperationsMapper mapper, FeeSourceBindingMapper bindings,
            CheckMapper checks, StoreOperationService policies, Supplier<IndustryTableFeePort> tableFees,
            FoodFeatures features, ObjectMapper json) {
        this.bindings = bindings;
        this.checks = checks;
        this.policies = policies;
        this.tableFees = tableFees;
        this.features = features;
        this.json = json;
        journal = new BusinessCommandJournal(mapper, json);
    }

    @Override
    public BindingVO bind(String e, String store, String actor, BindReq req, String key) {
        if (!features.anyFees()) throw unsupported();
        validate(e, store, actor, req);
        return journal.execute(key, BIND, e, store, actor, PricingSnapshotHash.of(req), BindingVO.class,
                () -> sql(() -> save(e, store, req)));
    }

    private static void validate(String e, String store, String actor, BindReq req) {
        require(req != null && req.kind() != null && req.reason() != null && !req.reason().isBlank());
        for (String key : List.of(e, store, actor)) CartInputPolicy.key(key);
        CartInputPolicy.key(req.ruleNo());
        CartInputPolicy.key(req.revisionNo());
        CartInputPolicy.key(req.unit());
        if (req.checkNo() != null) CartInputPolicy.key(req.checkNo());
        require(req.waiverEvidence() == null
                || !req.waiverEvidence().isBlank() && req.waiverEvidence().length() <= 255);
        var packages = req.packageQuantity();
        require(req.kind() == Kind.PACKAGING
                ? packages != null && packages.signum() > 0 && packages.scale() <= 0
                        && packages.compareTo(MAX_PACKAGES) <= 0
                : packages == null);
        // 只有锅底能指定菜；服务费、茶位费、低消都照整桌算（用户 2026-12-24）
        var refs = req.basisSourceRefs();
        require(refs == null || refs.isEmpty() || req.kind() == Kind.HOTPOT && refs.size() <= 100
                && new HashSet<>(refs).size() == refs.size());
    }

    private BindingVO save(String e, String store, BindReq req) {
        var check = req.checkNo() == null ? null : checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getEntityNo, e)
                .eq(FnbCheck::getStoreNo, store)
                .eq(FnbCheck::getCheckNo, req.checkNo())
                .in(FnbCheck::getStatus, "OPEN", "SETTLING")
                .eq(FnbCheck::getServiceState, "OPEN"));
        if (req.checkNo() != null && check == null) throw BizException.of(ErrorCode.NOT_FOUND);
        // 停掉总是可以；要收的必须真的收得到，不让老板以为已经在收
        if (req.enabled() && !collectable(e, store, check, req.kind())) throw unsupported();
        String scope = check == null ? FnbFeeSourceBinding.STORE : check.getCheckNo();
        var row = bindings.selectOne(Wrappers.<FnbFeeSourceBinding>lambdaQuery()
                .eq(FnbFeeSourceBinding::getEntityNo, e)
                .eq(FnbFeeSourceBinding::getStoreNo, store)
                .eq(FnbFeeSourceBinding::getBindingScope, scope)
                .eq(FnbFeeSourceBinding::getRuleNo, req.ruleNo())
                .last("FOR UPDATE"));
        if (req.expectedVersion() != (row == null ? -1 : row.getVersion())) throw conflict();
        boolean created = row == null;
        if (created) {
            row = new FnbFeeSourceBinding();
            row.setEntityNo(e);
            row.setStoreNo(store);
            row.setBindingNo(BizKey.next("FFBD"));
            row.setBindingScope(scope);
            row.setCheckNo(req.checkNo());
            row.setRuleNo(req.ruleNo());
            row.setVersion(0L);
        }
        row.setRevisionNo(req.revisionNo());
        row.setKind(req.kind().name());
        row.setUnit(req.unit());
        row.setPackageQuantity(req.packageQuantity());
        row.setBasisSourceRefs(req.basisSourceRefs() == null || req.basisSourceRefs().isEmpty() ? null
                : json.writeValueAsString(req.basisSourceRefs()));
        row.setWaiverEvidence(req.waiverEvidence());
        row.setEnabled(req.enabled());
        try {
            if ((created ? bindings.insert(row) : bindings.updateById(row)) != 1) throw conflict();
        } catch (DuplicateKeyException another) {
            throw conflict();
        }
        return view(row);
    }

    /** 这家店（这张桌）现在收不收得到这一种 */
    private boolean collectable(String e, String store, FnbCheck check, Kind kind) {
        if (!TableFees.KINDS.contains(kind)) return features.orderFees();
        String mode = check != null ? check.getPayMode()
                : policies.getPolicy(e, store, new GetPolicyQuery(Instant.now())).payPolicy();
        if ("POSTPAY".equals(mode)) return features.fees() && tableFees.get() != null;
        // 先付没有预点单可以数人头
        return features.orderFees() && check == null && kind != Kind.TEA;
    }

    @Override
    public List<BindingVO> bindings(String e, String store, String check) {
        if (!features.anyFees()) return List.of();
        return sql(() -> bindings.selectList(Wrappers.<FnbFeeSourceBinding>lambdaQuery()
                .eq(FnbFeeSourceBinding::getEntityNo, e)
                .eq(FnbFeeSourceBinding::getStoreNo, store)
                .in(FnbFeeSourceBinding::getBindingScope,
                        check == null ? List.of(FnbFeeSourceBinding.STORE) : List.of(FnbFeeSourceBinding.STORE, check))
                .orderByAsc(FnbFeeSourceBinding::getRuleNo, FnbFeeSourceBinding::getCheckNo)))
                .stream().map(this::view).toList();
    }

    @Override
    public DiningPriceFacts attach(String e, String store, CartVO cart, DiningPriceFacts facts) {
        DiningPriceFactsPolicy.validate(facts, e, store, cart.cartNo(), cart.version(), facts.payload().subjectNo());
        if (!features.orderFees()) return facts;
        var fees = new ArrayList<Source>();
        for (var row : sql(() -> TableFees.active(bindings, e, store, cart.checkNo()))) {
            var binding = view(row);
            // 有预点单的是堂食后付：整桌的留给结帐算。没有预点单就没有人数，茶位费收不了
            if (TableFees.KINDS.contains(binding.kind()) && (cart.checkNo() != null || binding.kind() == Kind.TEA))
                continue;
            fees.add(source(binding, cart, facts));
        }
        if (fees.isEmpty()) return facts;
        var p = facts.payload();
        var payload = new DiningPriceFacts.Payload(p.entityNo(), p.subjectNo(), p.cart(), p.menus(), p.identities(),
                p.offers(), p.restrictions(), p.units(), p.composition(), p.currency(), p.amountMinor(), p.delivery(),
                fees);
        return DiningPriceFactsPolicy.validate(
                new DiningPriceFacts(facts.schemaVersion(), payload, PricingSnapshotHash.of(payload)),
                e, store, cart.cartNo(), cart.version(), p.subjectNo());
    }

    private static Source source(BindingVO binding, CartVO cart, DiningPriceFacts facts) {
        boolean chosen = binding.basisSourceRefs() != null;
        var refs = chosen ? binding.basisSourceRefs()
                : cart.lines().stream().map(OrderLineInput::sourceLineRef).distinct().sorted().toList();
        var units = facts.payload().units().stream().filter(u -> refs.contains(u.sourceLineNo())).toList();
        if (units.isEmpty() || !new HashSet<>(refs).equals(
                units.stream().map(DiningPriceFacts.Unit::sourceLineNo).collect(Collectors.toSet()))) throw conflict();
        var quantity = switch (binding.kind()) {
            case HOTPOT -> {
                if (!chosen || units.stream().anyMatch(u -> u.amountMinor() != 0)) throw conflict();
                yield units.stream().map(DiningPriceFacts.Unit::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            }
            case PACKAGING -> binding.packageQuantity();
            default -> BigDecimal.ONE;
        };
        return new Source(binding.ruleNo(), binding.revisionNo(), cart.cartNo(), binding.kind(), quantity,
                binding.unit(), refs, binding.waiverEvidence());
    }

    private BindingVO view(FnbFeeSourceBinding row) {
        return new BindingVO(row.getBindingNo(), row.getCheckNo(), row.getRuleNo(), row.getRevisionNo(),
                Kind.valueOf(row.getKind()), row.getUnit(), row.getPackageQuantity(),
                row.getBasisSourceRefs() == null ? null
                        : Arrays.asList(json.readValue(row.getBasisSourceRefs(), String[].class)),
                row.getWaiverEvidence(), Boolean.TRUE.equals(row.getEnabled()), row.getVersion());
    }

    private static void require(boolean ok) {
        if (!ok) throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    private static BizException conflict() {
        return BizException.of(ErrorCode.CONFLICT);
    }

    private static BizException unsupported() {
        return BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    private static <T> T sql(Supplier<T> body) {
        return DataScopeContext.executeWithoutScope(body);
    }
}

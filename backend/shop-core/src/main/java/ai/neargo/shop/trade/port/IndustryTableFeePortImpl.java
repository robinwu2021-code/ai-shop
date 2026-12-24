package ai.neargo.shop.trade.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PricingFeeEngine;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Rule;
import ai.neargo.shop.trade.service.PricingFeeRuleService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 整桌附加费：规则取这家店现行的，金额与报价走同一个 {@link PricingFeeEngine#target} */
@Component
public class IndustryTableFeePortImpl implements IndustryTableFeePort {
    private static final Set<Kind> TABLE_KINDS = Set.of(Kind.SERVICE, Kind.TEA, Kind.MINIMUM);
    private static final int EVIDENCE_MAX = 255;

    private final PricingFeeRuleService rules;
    private final CashSteps cashSteps;

    public IndustryTableFeePortImpl(PricingFeeRuleService rules, CashSteps cashSteps) {
        this.rules = rules;
        this.cashSteps = cashSteps;
    }

    @Override
    public Quote quote(Query query) {
        // 菜全退光的桌不收附加费，由行业侧不调用；照算会收到茶位、固定费和整份低消
        require(!query.lines().isEmpty());
        long base = 0;
        long minimumBase = 0;
        var lineRefs = new HashSet<String>();
        for (var line : query.lines()) {
            long minimum = line.minimumBaseMinor() == null ? line.baseMinor() : line.minimumBaseMinor();
            require(lineRefs.add(line.lineRef()) && line.baseMinor() >= 0 && minimum >= 0);
            base = Math.addExact(base, line.baseMinor());
            minimumBase = Math.addExact(minimumBase, minimum);
        }
        var ruleNos = new HashSet<String>();
        for (var fee : query.fees()) {
            require(ruleNos.add(fee.ruleNo()) && fee.kind() != null && TABLE_KINDS.contains(fee.kind())
                    && fee.quantity() != null && fee.quantity().signum() > 0 && fee.quantity().scale() <= 6
                    && (fee.waiverEvidence() == null || !fee.waiverEvidence().isBlank()
                            && fee.waiverEvidence().length() <= EVIDENCE_MAX));
        }
        long step = cashSteps.of(query.currency());
        long total = 0;
        var fees = new ArrayList<FeeResult>();
        for (var fee : query.fees()) {
            var result = charge(query, fee, fee.kind() == Kind.MINIMUM ? minimumBase : base, step);
            total = Math.addExact(total, result.amountMinor());
            fees.add(result);
        }
        return new Quote(query.currency(), total, fees);
    }

    private FeeResult charge(Query query, Fee fee, long basis, long step) {
        var rule = rules.get(query.scope(), fee.ruleNo());
        var definition = rule.definition();
        // 停用的按不收算，也不再核对版本与单位：行业那边还绑着也照样结得了帐
        boolean active = "ACTIVE".equals(rule.status());
        if (active && !matches(query, fee, rule)) throw BizException.of(ErrorCode.CONFLICT);
        long amount = !active || fee.waiverEvidence() != null ? 0
                : PricingFeeEngine.target(definition, fee.quantity(), basis, step);
        return new FeeResult(fee.ruleNo(), rule.revisionNo(), fee.kind(), definition.method(), basis, amount,
                definition.taxClass());
    }

    private static boolean matches(Query query, Fee fee, Rule rule) {
        var definition = rule.definition();
        return (fee.revisionNo() == null || fee.revisionNo().equals(rule.revisionNo()))
                && fee.kind() == definition.kind() && definition.unit().equals(fee.unit())
                && definition.currency().equals(query.currency());
    }

    private static void require(boolean ok) {
        if (!ok) throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

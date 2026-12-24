package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.Messages;
import ai.neargo.shop.food.entity.FnbCheck;
import ai.neargo.shop.food.entity.FnbFeeSourceBinding;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.FeeSourceBindingMapper;
import ai.neargo.shop.spi.trade.IndustryStoreOrderPort;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Fee;
import ai.neargo.shop.spi.trade.IndustryTableFeePort.Line;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;
import ai.neargo.shop.spi.trade.PricingSourceFactsPort.Scope;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

/** 堂食后付的整桌附加费（TDD-餐饮附加费开关与两张表）：收哪几条由餐饮记，金额由零售按整桌剩下的菜算一次。 */
public class TableFees {
    public static final Set<Kind> KINDS = Set.of(Kind.SERVICE, Kind.TEA, Kind.MINIMUM);
    /** 规则没了、种类或单位对不上：要去改附加费设置，重试没有用 */
    private static final Set<ErrorCode> MISCONFIGURED =
            Set.of(ErrorCode.NOT_FOUND, ErrorCode.CONFLICT, ErrorCode.BAD_REQUEST);

    private final FeeSourceBindingMapper bindings;
    private final CheckMapper checks;
    private final Supplier<IndustryTableFeePort> port;

    public TableFees(FeeSourceBindingMapper bindings, CheckMapper checks, Supplier<IndustryTableFeePort> port) {
        this.bindings = bindings;
        this.checks = checks;
        this.port = port;
    }

    /** 现在要收的绑定，按规则编号排：某张桌单独设的盖过全店的。{@code checkNo} 空 = 只看全店的 */
    public static List<FnbFeeSourceBinding> active(FeeSourceBindingMapper bindings, String entity, String store,
            String checkNo) {
        var rows = bindings.selectList(Wrappers.<FnbFeeSourceBinding>lambdaQuery()
                .eq(FnbFeeSourceBinding::getEntityNo, entity)
                .eq(FnbFeeSourceBinding::getStoreNo, store)
                .in(FnbFeeSourceBinding::getBindingScope,
                        checkNo == null ? List.of(FnbFeeSourceBinding.STORE)
                                : List.of(FnbFeeSourceBinding.STORE, checkNo)));
        var chosen = new TreeMap<String, FnbFeeSourceBinding>();
        for (var row : rows)
            chosen.merge(row.getRuleNo(), row, (one, other) -> one.getCheckNo() == null ? other : one);
        return chosen.values().stream().filter(row -> Boolean.TRUE.equals(row.getEnabled())).toList();
    }

    /**
     * 这桌该收的附加费，一项一行，0 元的不列。要问零售，只能在事务外调。
     *
     * @param charged 要收钱的菜各多少钱；没有、或全是 0 元，就不收附加费
     * @param gifted  赠掉的菜原来各多少钱：不收服务费，但算进低消
     */
    List<IndustryStoreOrderPort.Line> of(String entity, String store, String checkNo, String currency,
            List<Long> charged, List<Long> gifted) {
        if (charged.stream().allMatch(amount -> amount == 0)) return List.of();
        var fees = DataScopeContext.executeWithoutScope(() -> fees(entity, store, checkNo));
        if (fees.isEmpty()) return List.of();
        var lines = new ArrayList<Line>();
        for (long amount : charged) lines.add(new Line(String.valueOf(lines.size()), amount, null));
        for (long amount : gifted) lines.add(new Line(String.valueOf(lines.size()), 0, amount));
        return quote(new IndustryTableFeePort.Query(new Scope("MAIN", entity, store), currency, lines, fees)).stream()
                .filter(fee -> fee.amountMinor() != 0)
                .map(fee -> new IndustryStoreOrderPort.Line(null, null, name(fee.kind()), 1, fee.amountMinor(),
                        fee.taxClass()))
                .toList();
    }

    private List<Fee> fees(String entity, String store, String checkNo) {
        var rows = active(bindings, entity, store, checkNo).stream()
                .filter(row -> KINDS.contains(Kind.valueOf(row.getKind()))).toList();
        if (rows.isEmpty()) return List.of();
        var check = checks.selectOne(Wrappers.<FnbCheck>lambdaQuery()
                .eq(FnbCheck::getEntityNo, entity)
                .eq(FnbCheck::getStoreNo, store)
                .eq(FnbCheck::getCheckNo, checkNo));
        return rows.stream().map(row -> {
            var kind = Kind.valueOf(row.getKind());
            var quantity = kind == Kind.TEA ? BigDecimal.valueOf(check.getPartySize()) : BigDecimal.ONE;
            // 不带版本：老板改过费率也按现行的收，不用逐桌重绑
            return new Fee(row.getRuleNo(), null, kind, quantity, row.getUnit(), row.getWaiverEvidence());
        }).toList();
    }

    private List<IndustryTableFeePort.FeeResult> quote(IndustryTableFeePort.Query query) {
        var retail = port.get();
        if (retail == null) throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        try {
            return retail.quote(query).fees();
        } catch (BizException refused) {
            if (!MISCONFIGURED.contains(refused.errorCode())) throw refused;
            throw BizException.of(ErrorCode.FOOD_TABLE_FEE_INVALID);
        }
    }

    /** 照结帐那位店员的语言写进门店订单，之后不变 */
    private static String name(Kind kind) {
        return switch (kind) {
            case SERVICE -> Messages.get("food.fee.service");
            case TEA -> Messages.get("food.fee.tea");
            case MINIMUM -> Messages.get("food.fee.minimum");
            default -> throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
        };
    }
}

package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.trade.order.refund.policy.LineShares;
import ai.neargo.shop.trade.policy.CashStepPolicy;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import ai.neargo.shop.trade.service.StoreOrderSplitService.CreateCmd;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/**
 * 分账每份多少钱（TDD-餐饮分账收款 §2）。各份合计必定等于剩余应付；每份都落在币别能收的步长上（台币整元），
 * 不足一个步长的零头归第一份。
 */
final class SplitDivision {
    static final int MIN_SHARES = 2;
    static final int MAX_SHARES = 20;
    /** 库内金额的小数位：台币也按两位存，步长 100（同收款入口对 TWD 的整元检查） */
    private static final int SCALE = 2;

    /** 订单的一行：数量与行实付（已含优惠） */
    record Line(int quantity, long paidMinor) { }

    private SplitDivision() {
    }

    /** @param lines 订单行，按行号（从 1 起）排好；只有按菜分用到 */
    static List<Long> divide(CreateCmd cmd, long remaining, String currency, List<Line> lines) {
        return switch (cmd.mode()) {
            case StoreOrderSplitService.BY_PERSON -> byPerson(cmd, remaining, currency);
            case StoreOrderSplitService.BY_AMOUNT -> byAmount(cmd, remaining, currency);
            case StoreOrderSplitService.BY_LINE -> byLine(cmd, remaining, currency, lines);
            default -> throw bad();
        };
    }

    /** 按人均分：余数给前几份，每份多一个步长 */
    private static List<Long> byPerson(CreateCmd cmd, long remaining, String currency) {
        Integer persons = cmd.persons();
        if (persons == null || persons < MIN_SHARES || persons > MAX_SHARES || !cmd.amounts().isEmpty()
                || byLineOnly(cmd)) throw bad();
        long[] even = new long[persons];
        Arrays.fill(even, 1);
        return spread(remaining, even, currency);
    }

    /** 按金额：逐份给定，合计必须等于剩余应付 */
    private static List<Long> byAmount(CreateCmd cmd, long remaining, String currency) {
        var amounts = cmd.amounts();
        long step = CashStepPolicy.step(currency, SCALE);
        if (cmd.persons() != null || byLineOnly(cmd) || amounts.size() < MIN_SHARES || amounts.size() > MAX_SHARES
                || amounts.stream().anyMatch(a -> a <= 0 || a % step != 0)) throw bad();
        if (amounts.stream().mapToLong(Long::longValue).reduce(0, Math::addExact) != remaining)
            throw BizException.of(ErrorCode.STORE_ORDER_AMOUNT_EXCEEDS_DUE);
        return amounts;
    }

    /**
     * 按菜分：每份的权重是它点的那些行的实付；剩余应付（含服务费、已扣折扣）按权重摊。有钱的行必须刚好分完，
     * 或者列在 {@code proratedLineNos} 里（服务费这类大家一起摊的行）。
     */
    private static List<Long> byLine(CreateCmd cmd, long remaining, String currency, List<Line> lines) {
        var shares = cmd.shares();
        if (cmd.persons() != null || !cmd.amounts().isEmpty() || shares.size() < MIN_SHARES
                || shares.size() > MAX_SHARES) throw bad();
        long[][] taken = new long[lines.size()][shares.size()];
        for (int s = 0; s < shares.size(); s++) {
            if (shares.get(s).isEmpty()) throw bad();
            for (var ref : shares.get(s)) {
                if (ref.lineNo() < 1 || ref.lineNo() > lines.size() || ref.quantity() <= 0) throw bad();
                taken[ref.lineNo() - 1][s] += ref.quantity();
            }
        }
        var prorated = new HashSet<>(cmd.proratedLineNos());
        if (prorated.stream().anyMatch(no -> no < 1 || no > lines.size())) throw bad();
        long[] weights = new long[shares.size()];
        for (int i = 0; i < lines.size(); i++) {
            long assigned = Arrays.stream(taken[i]).sum();
            var line = lines.get(i);
            if (prorated.contains(i + 1)) {
                if (assigned != 0) throw bad();
                continue;
            }
            if (assigned != line.quantity() && (assigned != 0 || line.paidMinor() != 0)) throw bad();
            long[] parts = LineShares.allocate(line.paidMinor(), taken[i]);
            for (int s = 0; s < parts.length; s++) weights[s] = Math.addExact(weights[s], parts[s]);
        }
        return spread(remaining, weights, currency);
    }

    /** 按权重摊到步长上，零头归第一份；有一份摊不到钱就拒（一份零元收不了款） */
    private static List<Long> spread(long total, long[] weights, String currency) {
        long step = CashStepPolicy.step(currency, SCALE);
        long[] units = LineShares.allocate(total / step, weights);
        var dues = new ArrayList<Long>();
        for (long u : units) dues.add(u * step);
        if (dues.contains(0L)) throw bad();
        dues.set(0, dues.get(0) + total % step);
        return dues;
    }

    private static boolean byLineOnly(CreateCmd cmd) {
        return !cmd.shares().isEmpty() || !cmd.proratedLineNos().isEmpty();
    }

    private static BizException bad() {
        return BizException.of(ErrorCode.BAD_REQUEST);
    }
}

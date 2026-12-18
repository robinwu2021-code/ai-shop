package ai.neargo.shop.trade.payment;

import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.pay.CollectionRefundPort;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * 异常收款退回用的外部退款号，和换号之前的回查。自动退（{@code LTR}）与人工退（{@code ABR}）前缀不同、失败次数合着数，
 * 所以「第 n 次失败用的是哪个号」要看那次是谁退的，不能只按当前这一方的前缀推。
 */
public final class AbnormalReturns {

    private static final Logger log = LoggerFactory.getLogger(AbnormalReturns.class);

    private static final JsonMapper JSON = new JsonMapper();

    /** 自动退留在失败记录里的操作员；据此分辨那次用的是自动退的号 */
    public static final String AUTO_OPERATOR = "SYSTEM-RECON";
    /** 自动退发给 near-pay 的原因 */
    public static final String AUTO_REASON = "LATE_PAYMENT";

    private AbnormalReturns() { }

    /** 发给 near-pay 的一次退回；{@code reason} 与当初发的一致 */
    public record Attempt(String outRefundNo, String reason) { }

    /** 从 {@code offline_history} 取每次退回失败的操作员，先后为序 */
    public static List<String> failedOperators(String history) {
        if (history == null) return List.of();
        return JSON.readTree(history).valueStream().filter(h -> "RETURN_FAILED".equals(h.path("action").asString()))
                .map(h -> h.path("operatorNo").asString()).toList();
    }

    /** 自动退：没失败过的号与以前一样，换版时在途的退款接得上 */
    public static Attempt auto(String payOrderNo, int failed) {
        return new Attempt(number("LTR", "LATE_RETURN_V1", payOrderNo, failed), AUTO_REASON);
    }

    /** 人工退 */
    public static Attempt manual(String payOrderNo, int failed, String reason) {
        return new Attempt(number("ABR", "ABNORMAL_RETURN_V1", payOrderNo, failed), reason);
    }

    /** 同一次重发是同一个号，明确失败后换号 */
    private static String number(String prefix, String version, String payOrderNo, int failed) {
        String basis = failed == 0 ? payOrderNo : payOrderNo + "|" + failed;
        return prefix + IdempotencyScope.requestHash(version, basis).substring(0, 29).toUpperCase(Locale.ROOT);
    }

    /**
     * 退一笔。换号之前先把失败过的号逐个再问一遍（重发是幂等的，回 near-pay 当前的结果）：near-pay 判失败的退款，渠道后来确认已退时
     * 会改回成功。只有每一笔都仍是失败才发 {@code next}，否则返回那一笔。问不到（抛异常）也不发新的，照抛出去，下次再问。
     *
     * @param operators 之前每次失败是谁退的，先后为序
     */
    public static CollectionRefundPort.Result send(String payOrderNo, List<String> operators, Attempt next,
            Function<Attempt, CollectionRefundPort.Result> port) {
        CollectionRefundPort.Result unfinished = null;
        for (int i = 0; i < operators.size(); i++) {
            var earlier = port.apply(AUTO_OPERATOR.equals(operators.get(i)) ? auto(payOrderNo, i)
                    : manual(payOrderNo, i, next.reason()));
            if ("FAILED".equals(earlier.status())) continue;
            log.warn("[abnormal-return] {} 之前判失败的退回 {} 现在是 {}：不换号", payOrderNo, earlier.refundNo(), earlier.status());
            if ("SUCCEEDED".equals(earlier.status())) return earlier;
            unfinished = earlier;
        }
        return unfinished != null ? unfinished : port.apply(next);
    }
}

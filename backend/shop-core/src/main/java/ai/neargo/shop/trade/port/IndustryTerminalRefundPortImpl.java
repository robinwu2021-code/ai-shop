package ai.neargo.shop.trade.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.trade.IndustryTerminalRefundPort;
import ai.neargo.shop.store.entity.OrdTerminalRefund;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalRefundMapper;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 行业单退款里刷卡各笔的终端退款申请：只读退款计划与终端退款两张本地表，不问通道、不改状态。
 *
 * <p>按计划上每笔的退款键找申请，不按计划回填的申请号：申请先落库、送完通道才回填，中途断掉或被通道拒绝的计划上没有号。
 * 一次退款里的一笔收款只有一个退款键，所以至多一条；同一笔收款别次退款的、直接在终端发起的都不在内。
 */
@Component
public class IndustryTerminalRefundPortImpl implements IndustryTerminalRefundPort {
    private static final Logger log = LoggerFactory.getLogger(IndustryTerminalRefundPortImpl.class);
    /** 终端退款的全部状态，两边同名 */
    private static final Set<String> STATUSES =
            Set.of(PREPARING, UNKNOWN, PREPARED, PROCESSING, SUCCEEDED, FAILED, EXPIRED);

    private final StoreOrderRefundMapper plans;
    private final TerminalRefundMapper refunds;

    public IndustryTerminalRefundPortImpl(StoreOrderRefundMapper plans, TerminalRefundMapper refunds) {
        this.plans = plans;
        this.refunds = refunds;
    }

    @Override
    public List<Attempt> attempts(String entityNo, String storeNo, String storeOrderNo, String refundNo) {
        return DataScopeContext.executeWithoutScope(() -> {
            var keys = plans.legs(refundNo).stream()
                    .filter(leg -> StoreOrderRefundService.LEG_CARD.equals(leg.get("kind")))
                    .map(leg -> StoreOrderRefundService.legKey(refundNo, (String) leg.get("source_no"))).toList();
            if (keys.isEmpty()) return List.of();
            return refunds.selectList(Wrappers.<OrdTerminalRefund>lambdaQuery()
                    .eq(OrdTerminalRefund::getTenantNo, "MAIN").eq(OrdTerminalRefund::getEntityNo, entityNo)
                    .eq(OrdTerminalRefund::getStoreNo, storeNo).eq(OrdTerminalRefund::getStoreOrderNo, storeOrderNo)
                    .in(OrdTerminalRefund::getIdemKey, keys).orderByAsc(OrdTerminalRefund::getId)).stream()
                    .map(r -> new Attempt(r.getPayOrderNo(), r.getRefundAttemptNo(), status(r))).toList();
        });
    }

    /** 不认识的按结果不明：行业侧只会拿申请号去查，不会当成退成，也不会另建一笔 */
    private static String status(OrdTerminalRefund refund) {
        if (refund.getStatus() != null && STATUSES.contains(refund.getStatus())) return refund.getStatus();
        log.warn("[industry-refund] 终端退款 {} 的状态 {} 不认识，按结果不明给行业侧", refund.getRefundAttemptNo(),
                refund.getStatus());
        return UNKNOWN;
    }
}

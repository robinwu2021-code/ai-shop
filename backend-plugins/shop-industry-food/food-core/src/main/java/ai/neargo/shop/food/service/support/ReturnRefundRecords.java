package ai.neargo.shop.food.service.support;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BusinessReturnContracts.Frozen;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundLeg;
import ai.neargo.shop.food.dto.BusinessReturnContracts.RefundVO;
import ai.neargo.shop.food.entity.FnbReturn;
import ai.neargo.shop.food.entity.FnbReturnAmendment;
import ai.neargo.shop.food.mapper.FoodReturnAmendmentMapper;
import ai.neargo.shop.food.service.support.ReturnKitchenSettlement.Stopped;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.View;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.time.LocalDateTime;
import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** 付过钱的退菜在审批意图上记的两份进度：停做了多少（{@code command_snapshot}）、退款到哪一步（{@code receipt_snapshot}） */
public final class ReturnRefundRecords {
    /** 首次退款没受理：退菜回到待批准，可以改天再批 */
    public static final String REFUND_REFUSED = "REFUND_REFUSED";
    /** 有一部分没退成：不自动重试，等店员补退 */
    public static final String REFUND_FAILED = "REFUND_FAILED";

    /** 一次退款；{@code amountMinor} 只有补退才有，首次按菜退。{@code view} 为空是发出去了还没拿到结果 */
    public record Attempt(String key, Long amountMinor, View view) { }

    public record Progress(List<Attempt> attempts, boolean stockReleased) {
        public Attempt last() {
            return attempts.getLast();
        }
    }

    record Kitchen(List<Stopped> stopped) { }

    private final FoodReturnAmendmentMapper intents;
    private final ObjectMapper json;

    public ReturnRefundRecords(FoodReturnAmendmentMapper intents, ObjectMapper json) {
        this.intents = intents;
        this.json = json;
    }

    public FnbReturnAmendment intent(String entity, String store, String returnNo, boolean lock) {
        return DataScopeContext.executeWithoutScope(() -> intents.selectOne(Wrappers.<FnbReturnAmendment>lambdaQuery()
                .eq(FnbReturnAmendment::getEntityNo, entity)
                .eq(FnbReturnAmendment::getStoreNo, store)
                .eq(FnbReturnAmendment::getReturnNo, returnNo)
                .last(lock ? "FOR UPDATE" : "")));
    }

    /** 批准了但厨房那一步没做成：菜没停、钱没退、库存没放，可以接着做，也可以撤回 */
    public static boolean stalled(FnbReturn row, FnbReturnAmendment intent) {
        return FnbReturn.APPROVAL_PENDING.equals(row.getStatus())
                && !ReturnKitchenClaims.HANDLED.equals(row.getKitchenStatus())
                && "UNKNOWN".equals(intent.getStatus()) && intent.getReceiptSnapshot() == null;
    }

    /** 撤回停住的那次批准：恢复作业不再接着做 */
    public void withdraw(FnbReturnAmendment intent, String actor) {
        intent.setStatus(REFUND_REFUSED);
        intent.setUpdatedBy(actor);
        intent.setUpdatedAt(LocalDateTime.now());
        if (intents.updateById(intent) != 1) throw BizException.of(ErrorCode.CONFLICT);
    }

    /** 这张退菜停掉不做的数量；不是付款后的退菜、或是店员自己处理的厨房，回空 */
    public List<Stopped> stopped(FnbReturnAmendment intent) {
        return intent == null || intent.getCommandSnapshot() == null ? null
                : json.readValue(intent.getCommandSnapshot(), Kitchen.class).stopped();
    }

    public void stopped(FnbReturnAmendment intent, List<Stopped> stopped) {
        intent.setCommandSnapshot(json.writeValueAsString(new Kitchen(stopped)));
    }

    public Progress progress(FnbReturnAmendment intent) {
        return intent.getReceiptSnapshot() == null
                ? new Progress(List.of(new Attempt(intent.getApprovalNo(), null, null)), false)
                : json.readValue(intent.getReceiptSnapshot(), Progress.class);
    }

    public void progress(FnbReturnAmendment intent, Progress progress) {
        intent.setReceiptSnapshot(json.writeValueAsString(progress));
    }

    /** 没收过钱的退菜回空 */
    public RefundVO view(FnbReturnAmendment intent, Frozen frozen) {
        var target = frozen.refund();
        if (target == null) return null;
        if (intent == null || REFUND_REFUSED.equals(intent.getStatus())) {
            return new RefundVO(target.storeOrderNo(), "WAIT_APPROVAL", target.amountMinor(), 0L, target.currency(),
                    null, List.of());
        }
        var attempts = progress(intent).attempts();
        var first = attempts.getFirst().view();
        var last = attempts.getLast().view();
        return new RefundVO(target.storeOrderNo(), last == null ? "PROCESSING" : last.status(),
                first == null ? target.amountMinor() : first.amountMinor(), last == null ? 0L : last.failedMinor(),
                target.currency(), last == null ? null : last.failCode(),
                attempts.stream().filter(a -> a.view() != null).flatMap(a -> a.view().legs().stream())
                        .map(l -> new RefundLeg(l.kind(), l.paymentMethod(), l.payOrderNo(), l.amountMinor(),
                                l.outcome(), l.failCode())).toList());
    }
}

package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.pay.PaidCollectionPort.PaidCollection;
import java.util.List;

/**
 * 门店订单分帐（餐饮点餐 M9 步骤 6、TDD-餐饮分账收款）：把一张待付的门店订单的剩余应付分成几份，按份收款，付够才付清。
 *
 * <p>分帐进行中订单不加状态（D-1），仍是待付款；进度看份额。一张门店订单同时只有一个已确认方案（交易库唯一键兜底）。
 * 方案确认后订单金额不能再变；有份额收过钱、或正在收款时不能取消。
 *
 * <p>份额只是收款流水上的一个标记（{@code ord_payment.split_share_no}），已收多少由流水重算，不另记一本帐。
 */
public interface StoreOrderSplitService {

    String BY_PERSON = "BY_PERSON";
    String BY_AMOUNT = "BY_AMOUNT";
    /** 按菜分：每份列出它的订单行与数量 */
    String BY_LINE = "BY_LINE";

    /** @param operatorNo 店员；门店与主体由网关上下文给 */
    record Scope(String entityNo, String storeNo, String operatorNo) { }

    /** @param lineNo 门店订单详情里的行号（从 1 起） */
    record LineRef(int lineNo, int quantity) { }

    /**
     * @param persons         按人均分时的人数（2–20）
     * @param amounts         按金额时每份金额（分），合计必须等于剩余应付
     * @param shares          按菜分时每份承担的行
     * @param proratedLineNos 按菜分时不归任何人、按菜钱比例摊的行（服务费）
     */
    record CreateCmd(String storeOrderNo, String mode, Integer persons, List<Long> amounts,
            List<List<LineRef>> shares, List<Integer> proratedLineNos, String reason) {
        public CreateCmd {
            amounts = amounts == null ? List.of() : List.copyOf(amounts);
            shares = shares == null ? List.of() : shares.stream().map(List::copyOf).toList();
            proratedLineNos = proratedLineNos == null ? List.of() : List.copyOf(proratedLineNos);
        }

        public CreateCmd(String storeOrderNo, String mode, Integer persons, List<Long> amounts, String reason) {
            this(storeOrderNo, mode, persons, amounts, null, null, reason);
        }
    }

    /**
     * @param lines               按菜分时这一份的行；其余方式为空
     * @param collectingAttemptNo 正在收这一份的收款尝试号；没有为 null
     */
    record ShareView(String shareNo, int seq, String payerLabel, long dueMinor, long paidMinor, String status,
            List<LineRef> lines, String collectingAttemptNo) { }

    record PlanView(String planNo, String storeOrderNo, String status, String mode, String currency,
            long originalAmountMinor, long effectiveAmountMinor, List<ShareView> shares) {
        public PlanView {
            shares = List.copyOf(shares);
        }
    }

    /**
     * 同一张单已有同样分法的已确认方案就原样回覆；分法不同回 {@code CONFLICT}（先取消旧方案）。
     * 本单正在收款时不能分，回收款进行中。
     */
    PlanView create(Scope scope, CreateCmd cmd);

    /** 当前已确认的方案；没有回 null。 */
    PlanView current(Scope scope, String storeOrderNo);

    /**
     * 按份收款前算这一份还要收多少（份额应付减已收）；份额不属于这张单、方案已取消或已收齐回 {@code STORE_ORDER_STATE_INVALID}。
     */
    long shareDue(String entityNo, String storeNo, String storeOrderNo, String shareNo);

    /**
     * 一笔收款挂上门店订单后，记到份额上（调用方已在同一事务里锁住门店订单行）。没有已确认方案就什么都不做。
     *
     * @param shareNo    收款时指定的份额；为空时先认收款尝试（{@code payOrderNo}）收的那一份，再找剩余恰好等于这笔金额的
     *                   （序号小的优先），都没有就按序号往下填
     * @param collection 收款码 / 付款链接、终端收款挂单时的付款事实；现金为空。对应的收款码尝试随之收尾，下一份马上能收
     */
    void applyPayment(String storeOrderNo, String recordNo, long paidMinor, String shareNo,
            PaidCollection collection);

    /**
     * 店员手记的收款（现金、外部刷卡机）新增、作废、更正之后（同一事务、订单已锁）：有已确认方案时，已收加进行中超过应收回
     * {@code STORE_ORDER_AMOUNT_EXCEEDS_DUE}；动到分帐之前收的那部分回 {@code STORE_ORDER_STATE_INVALID}。通过则按流水重算各份已收。
     */
    void ledgerChanged(String storeOrderNo);

    /** 取消已确认的方案；有份额收过钱回 {@code STORE_ORDER_STATE_INVALID}，正在收款回收款进行中。已取消的原样回覆。 */
    PlanView cancel(Scope scope, String planNo, String reason);
}

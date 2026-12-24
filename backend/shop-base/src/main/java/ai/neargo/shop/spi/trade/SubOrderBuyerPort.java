package ai.neargo.shop.spi.trade;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * message → trade：一张子单是谁买的、属于哪一单。
 *
 * <p>物流事件只带业务单号（{@code bizRef} = 子单号）—— 物流不认识买家（ADR-032：将来独立成服务，
 * 「通知谁」是交易域的事，不该跟着运单一起登记）。通知要发给人，所以由通知这一侧回头问一次交易域。
 */
public interface SubOrderBuyerPort {

    /** 查不到子单时为空 */
    Optional<Buyer> buyerOf(String subOrderNo);

    /**
     * 这张子单买了什么 —— 一句话的摘要，不是明细。
     *
     * <p><b>为什么要它</b>：来单提醒要让人一眼看出「值不值得现在去备货」，
     * 而订单事件的 payload 只有单号与金额（{@code OrderEvents.SubOrderPaid}）——
     * 「￥12.34」看不出是一袋米还是一棵葱（TDD-商家企微群来单通知 §2.4）。
     *
     * <p><b>加在这个端口而不是新开一个</b>：这里已经是「通知侧回头问交易域一张子单的事」
     * 那条缝，调用方也已经注入了它。
     *
     * <p>查不到子单、或子单一件明细都没有时为空 —— 调用方据此省掉那一行，
     * 而不是显示「共 0 件」。
     */
    Optional<ItemsBrief> itemsOf(String subOrderNo);

    /**
     * 这张子单的收件人手机号 —— 发货短信要发给**收货人**（可能不是买家本人）。
     *
     * <p><b>加在这个端口而不是复用 {@link #buyerOf}</b>：买家是「谁下的单」，
     * 收件人是「送给谁」，发货短信发的是后者。子单号查不到、或这张单没有收件人
     * （自提单）时为空 —— 调用方据此跳过发货短信。
     */
    Optional<String> receiverPhoneOf(String subOrderNo);

    /** 收件人姓名快照，用于发货通知称呼；旧订单没有姓名时为空。 */
    Optional<String> receiverNameOf(String subOrderNo);

    /** 订单收件人称呼快照，存量为空。 */
    Optional<String> receiverSalutationOf(String subOrderNo);

    /**
     * 这些单是哪几家店的。门店单号、付款单号都认：顾客消息的事件里大多只有单号，而开关按门店存。
     *
     * @return 查不到时为空
     */
    Set<String> storesOf(Collection<String> orderNos);

    /** 这张单怎么交付，来单提醒按它选文案；查不到子单时为空。 */
    Optional<Placement> placementOf(String subOrderNo);

    /**
     * @param fulfillment 履约方式（{@code Fulfillments}）；门店收银结帐即交付的为空
     * @param alreadyAnnounced 下单时已经提醒过，这张单只是收钱（例如餐饮后付的结帐单），付清不算来了新单
     */
    record Placement(String fulfillment, boolean alreadyAnnounced) {
    }

    record Buyer(String userNo, String orderNo) {
    }

    /**
     * @param firstGoodsName 第一件商品的名字。<b>只取一件</b> —— 通道要的是摘要，
     *                       全列出来在群里是一屏；而「第一件 + 共几件」已经够判断了
     * @param itemCount      件数合计（各行 qty 之和，不是行数）。顾客买 3 袋米是 3 件，
     *                       不是 1 件 —— 备货看的是件数
     */
    record ItemsBrief(String firstGoodsName, int itemCount) {
    }
}

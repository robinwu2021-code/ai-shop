package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.entitlement.ContractChecks;
import java.util.List;
import java.util.Optional;

/**
 * 行业 → 交易：认领零售已经卖出、还没做的服务（TDD-付清后按商品种类交接 §3.4）。零售提供，行业调用；没人调就不起作用。
 *
 * <p>一份服务同一时刻只有一个负责人：没人动的归零售核销，认领了的归行业。这里只记这一份做到哪一步，
 * 能不能开工、谁来做由行业判。行业自己卖的服务不登记在这里，也就查不到、认领不了。
 *
 * <p>{@code taskNo} 是行业的任务号，也是幂等键：一个任务只占一份，同一个号重复调用不会多占、多记。
 * 两个行业可能同时认领一家店的服务，号要带行业自己的前缀；最长 32 位。放回以后再认领要换新号，
 * 否则迟到的重复请求会把刚放回的那一份又占住。
 */
public interface SoldServicePort {

    /**
     * 本店还有服务可以认领的订单，新卖的在前。
     *
     * @param cursor 上一页的 {@code nextCursor}，第一页为空
     * @param size   一页看几张订单，最多 100。退掉、核销掉的会从结果里去掉，所以一页可能不满；有没有下一页只看 {@code nextCursor}
     */
    Page list(String entityNo, String storeNo, String cursor, int size);

    /** 按核销码看这张单里还有哪些服务可以认领；没有、不在这家店，都返回空。 */
    Optional<SoldOrder> find(String entityNo, String storeNo, String verifyCode);

    /** 认领一份。同一个任务重复认领返回同一份；没有可认领的、订单有售后在处理，都拒绝（{@code ORDER_STATE_ILLEGAL}）。 */
    Claimed claim(ClaimCommand command);

    /** 开始做，记下开始时间。重复报以第一次为准；没有这个任务报 {@code NOT_FOUND}。 */
    void start(String entityNo, String taskNo);

    /** 做完了。没报过开始也可以直接报完成；重复报不变；没有这个任务报 {@code NOT_FOUND}。 */
    void complete(String entityNo, String taskNo);

    /** 不做了，放回去：又能核销或重新认领。已经放回的再放不变；做完的不能放回（{@code ORDER_STATE_ILLEGAL}），要撤按退款处理。 */
    void release(String entityNo, String taskNo);

    record Page(List<SoldOrder> orders, String nextCursor) {
    }

    /**
     * @param buyerUserNo 买家；没有会员的柜台单为空
     * @param orderedAt   下单时间，毫秒
     * @param lines       还有服务可以认领的行
     */
    record SoldOrder(String storeOrderNo, String buyerUserNo, long orderedAt, List<SoldLine> lines) {
    }

    /**
     * @param lineNo  订单行号
     * @param dueQty  这一行一共要做几份（退掉的不算）
     * @param openQty 其中还没人动、可以认领的几份
     */
    record SoldLine(String lineNo, String goodsNo, String skuNo, String title, String spec, int dueQty, int openQty) {
    }

    /**
     * @param lineNo      认领哪一行；给哪一份由零售定
     * @param taskNo      行业的任务号，见类说明
     * @param workOrderNo 任务所在的工单号，最长 32 位
     */
    record ClaimCommand(String entityNo, String storeNo, String storeOrderNo, String lineNo, String taskNo,
                        String workOrderNo) {
        public ClaimCommand {
            ContractChecks.id(taskNo);
            ContractChecks.id(workOrderNo);
            ContractChecks.require(taskNo.length() <= 32 && workOrderNo.length() <= 32);
        }
    }

    /** @param ordinal 这一份是该行的第几份 */
    record Claimed(String unitNo, String storeOrderNo, String lineNo, int ordinal, String skuNo, String title) {
    }
}

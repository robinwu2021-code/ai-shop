package ai.neargo.shop.trade.dto;

import java.util.List;

/**
 * 订单详情里一行服务的交付进度（TDD-付清后按商品种类交接 §5.1）。商家端与运营端的订单详情共用。
 *
 * <p>没有登记过交付的订单给空数组，不给 null：2026-12-23 之前的老单、行业的单、含实物的线上单、没有服务的单。
 *
 * @param orderLineNo 订单行号（LN…），不是详情里从 1 数起的行序
 * @param dueQty      一共要做几份，退掉的不算
 * @param doneQty     已经做了几份
 * @param units       登记过的每一份，按第几份排；退掉的也在里面，状态是 VOIDED
 */
public record ServiceDeliveryVO(String orderLineNo, String skuNo, String title, String spec, int dueQty, int doneQty,
                                List<Unit> units) {

    /**
     * @param state       PENDING 待使用 / DOING 行业已认领，startedAt 有值才是正在做 / DONE 已完成 / VOIDED 已作废 / BLOCKED 受阻（暂不会出现）
     * @param workOrderNo 认领它的行业工单号，没人认领为空
     * @param finishedAt  毫秒。整单核销、确认送达的单没有逐份记时间，状态是 DONE 时也可能为空
     */
    public record Unit(String unitNo, int ordinal, String state, String workOrderNo, Long startedAt, Long finishedAt) {
    }
}

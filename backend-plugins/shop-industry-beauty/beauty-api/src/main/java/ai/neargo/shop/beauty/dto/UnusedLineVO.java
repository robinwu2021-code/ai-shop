package ai.neargo.shop.beauty.dto;

import java.math.BigDecimal;

/**
 * 「已付未用」的门店订单行（TDD-美业结账改走零售门店订单 AC17）：零售门店订单已付，但这一行还有数量没绑到任何任务
 * （预约里的项目到店没做），由前台在零售那张单上退款。
 *
 * @param sourceLineNo 门店订单行引用（建单时的 {@code sourceBatchNo}：柜台「BTSL…」，预约「BTAP…」）
 * @param qty          没绑到任务的数量（行数量 − 已绑数量）
 */
public record UnusedLineVO(String sourceLineNo, BigDecimal qty) {}

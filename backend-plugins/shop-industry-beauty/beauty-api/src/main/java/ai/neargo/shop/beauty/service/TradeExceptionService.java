package ai.neargo.shop.beauty.service;

import ai.neargo.shop.beauty.dto.TradeExceptionVO;

import java.util.List;

/** 收退款异常待办（TDD-美业收退款异常待办）。 */
public interface TradeExceptionService {
    /** 当前门店的待办，新的在前，最多 100 条；要有查看订单权限。 */
    List<TradeExceptionVO> list(String entityNo, String storeNo, String actorNo);
}

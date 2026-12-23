package ai.neargo.shop.food.service;

import ai.neargo.shop.food.dto.FoodStuckContracts.StuckVO;

import java.util.List;

/** 平台支援：卡住的下单、结帐、退款与点单异常。重试都用原请求键，不会另建单、另收款。 */
public interface FoodStuckOrderService {
    List<StuckVO> pending(String entity, String store);

    StuckVO retry(String entity, String store, String actor, String kind, String sourceNo);

    /** 只能结束确认没有后果的；结帐、退款结果不明时回冲突。 */
    StuckVO close(String entity, String store, String actor, String kind, String sourceNo, String reason);
}

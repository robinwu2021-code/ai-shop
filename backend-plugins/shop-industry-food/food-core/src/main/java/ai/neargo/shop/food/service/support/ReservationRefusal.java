package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Map;

/** 建预订、改预订、到店入座为什么被拒：错误码仍是冲突，原因放 {@code data.reason}（TDD-餐饮开业后五项规则 §10.1）。只加不改。 */
public enum ReservationRefusal {
    /** 桌上有客人：建、改是 3 小时内开始的，入座是现在 */
    TABLE_IN_USE,
    /** 这段时间已有别的预订 */
    TABLE_RESERVED,
    /** 桌台资料变过，刷新再来 */
    TABLE_CHANGED,
    /** 座位不够 */
    TABLE_TOO_SMALL,
    /** 桌子待清 */
    TABLE_TO_CLEAN;

    public BizException refused() {
        return new BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", name()));
    }
}

package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Map;

/** 独立部署时桌台内部接口的错误只传得动 HTTP 状态码：两边用同一张对照表，店员看到的错误码与合并部署一致。 */
public final class TableFailures {
    private static final Map<Integer, ErrorCode> CODES = Map.of(
            400, ErrorCode.BAD_REQUEST,
            403, ErrorCode.FORBIDDEN,
            404, ErrorCode.NOT_FOUND,
            409, ErrorCode.CONFLICT,
            421, ErrorCode.FOOD_TABLE_NOT_PREPAID,
            422, ErrorCode.FOOD_TABLE_TARGET_BUSY,
            423, ErrorCode.FOOD_TABLE_PAYING,
            424, ErrorCode.FOOD_TABLE_TARGET_ORDERING,
            425, ErrorCode.FOOD_TABLE_MOVING);

    private TableFailures() { }

    /** 目标桌有预约：状态码带不了桌名和时间，按目标桌不能用回 */
    public static int status(ErrorCode code) {
        if (code == ErrorCode.FOOD_TABLE_RESERVED) return status(ErrorCode.FOOD_TABLE_TARGET_BUSY);
        return CODES.entrySet().stream().filter(e -> e.getValue() == code).map(Map.Entry::getKey).findFirst()
                .orElse(500);
    }

    /** 对照表里没有的状态码回空，由调用方原样抛出 */
    public static BizException error(int status) {
        return CODES.containsKey(status) ? BizException.of(CODES.get(status)) : null;
    }
}

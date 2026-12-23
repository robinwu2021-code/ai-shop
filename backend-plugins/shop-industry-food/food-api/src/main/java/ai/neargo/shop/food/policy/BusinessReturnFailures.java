package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Map;

/** 独立部署时退菜内部接口的错误只传得动 HTTP 状态码：两边用同一张对照表，店员、顾客看到的错误码与合并部署一致。 */
public final class BusinessReturnFailures {
    private static final Map<Integer, ErrorCode> CODES = Map.of(
            400, ErrorCode.BAD_REQUEST,
            402, ErrorCode.FOOD_RETURN_REFUND_EXCEEDS,
            403, ErrorCode.FORBIDDEN,
            404, ErrorCode.NOT_FOUND,
            409, ErrorCode.CONFLICT,
            422, ErrorCode.PRICING_OWNER_UNSUPPORTED,
            423, ErrorCode.FOOD_RETURN_DIFFERENT_BILLS,
            424, ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE,
            425, ErrorCode.FOOD_RETURN_COMPONENT_SETTLED);

    private BusinessReturnFailures() { }

    public static int status(ErrorCode code) {
        return CODES.entrySet().stream().filter(e -> e.getValue() == code).map(Map.Entry::getKey).findFirst()
                .orElse(500);
    }

    /** 对照表里没有的状态码回空，由调用方原样抛出 */
    public static BizException error(int status) {
        return CODES.containsKey(status) ? BizException.of(CODES.get(status)) : null;
    }
}

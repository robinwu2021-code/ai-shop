package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Map;

/** 独立部署时退菜内部接口的错误只传得动 HTTP 状态码：两边用同一张对照表，店员、顾客看到的错误码与合并部署一致。 */
public final class BusinessReturnFailures {
    private static final Map<Integer, ErrorCode> CODES = Map.ofEntries(
            Map.entry(400, ErrorCode.BAD_REQUEST),
            Map.entry(402, ErrorCode.FOOD_RETURN_REFUND_EXCEEDS),
            Map.entry(403, ErrorCode.FORBIDDEN),
            Map.entry(404, ErrorCode.NOT_FOUND),
            Map.entry(409, ErrorCode.CONFLICT),
            Map.entry(422, ErrorCode.PRICING_OWNER_UNSUPPORTED),
            Map.entry(423, ErrorCode.FOOD_RETURN_DIFFERENT_BILLS),
            Map.entry(424, ErrorCode.FOOD_RETURN_QTY_NOT_REFUNDABLE),
            Map.entry(425, ErrorCode.FOOD_RETURN_COMPONENT_SETTLED),
            Map.entry(428, ErrorCode.FOOD_LINE_SPLIT),
            Map.entry(406, ErrorCode.FOOD_PORTION_QTY_INVALID));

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

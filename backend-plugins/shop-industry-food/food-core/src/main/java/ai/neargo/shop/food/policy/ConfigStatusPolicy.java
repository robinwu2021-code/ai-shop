package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.SetConfigStatusReq;

/** 改状态命令的共同校验：原因要留痕，不能是空白或带控制字符。 */
public final class ConfigStatusPolicy {
    public static final String DISABLED = "DISABLED";

    private ConfigStatusPolicy() { }

    public static void require(SetConfigStatusReq req, String target) {
        if (req == null || req.configNo() == null || req.configNo().isBlank() || req.configNo().length() > 32
                || !req.configNo().equals(req.configNo().trim())
                || req.version() == null || req.version() < 0 || req.version() == Long.MAX_VALUE
                || !target.equals(req.status()) || req.reason() == null || req.reason().isBlank()
                || req.reason().length() > 255 || req.reason().codePoints().anyMatch(Character::isISOControl)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
}

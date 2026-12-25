package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 出示给顾客扫的服务单码。
 *
 * @param code 只在这里给一次，后端不存原文；放进网址要放在 {@code #} 后面
 * @param expiresAt 过了还没扫就作废
 */
public record WorkOrderPassVO(String workOrderNo, String code, OffsetDateTime expiresAt) {
    @Override public String toString() { return "WorkOrderPassVO[REDACTED]"; }
}

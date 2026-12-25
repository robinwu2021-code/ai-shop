package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 顾客扫到的服务单码。 */
public record RedeemWorkOrderPassReq(@NotBlank @Size(max = 64) String code) {
    @Override public String toString() { return "RedeemWorkOrderPassReq[REDACTED]"; }
}

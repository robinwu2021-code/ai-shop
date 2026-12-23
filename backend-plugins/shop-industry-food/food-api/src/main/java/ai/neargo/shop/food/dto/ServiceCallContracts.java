package ai.neargo.shop.food.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** 顾客在桌边叫人：呼叫服务员、催菜、请求结账。门店与桌取自扫码会话，请求体不带。 */
public final class ServiceCallContracts {
    private ServiceCallContracts() {
    }

    /**
     * @param kind SERVICE 呼叫服务员、URGE 催菜、BILL 请求结账；通知规则的动作用同样的值
     * @param batchNo 催哪一批，催菜必填，要是这张桌自己的
     */
    public record CallReq(
            @NotBlank @Size(max = 32) String sessionNo,
            @NotBlank @Pattern(regexp = "SERVICE|URGE|BILL") String kind,
            @Size(max = 32) String batchNo,
            @Size(max = 60) String note) {
    }

    public record CallVO(String callNo, Instant acceptedAt) {
    }
}

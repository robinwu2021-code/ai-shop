package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 门店设定接口新格式的请求体（写法同 {@link CheckCommands}）；{@code storeNo} 不传就是当前门店。 */
public final class PolicyCommands {
    private PolicyCommands() {
    }

    public record Get(@Size(max = 32) String storeNo) {
    }

    public record Create(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull CreatePolicyReq policy) {
    }
}

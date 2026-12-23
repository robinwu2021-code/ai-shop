package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 预点单接口新格式的请求体（09-API设计 §0.6：一律 POST，路径不放编号）。
 *
 * <p>写法同 {@link TableCommands}：原来在路径里的编号加原来的请求体，平铺在同一层；原请求对象不动，
 * 因为 Pocket 还在调旧路径。{@code storeNo} 不传就是当前门店。
 */
public final class CheckCommands {
    private CheckCommands() {
    }

    public record Open(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull OpenCheckReq check) {
    }

    public record ListAll(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid ListChecksQuery query) {
    }

    public record Get(@NotBlank @Size(max = 32) String checkNo) {
    }

    public record ActionList(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid ListCheckActionsQuery query) {
    }

    public record Clear(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid @NotNull ClearCheckReq change) {
    }

    public record Cancel(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid @NotNull CancelCheckReq change) {
    }

    public record Transfer(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid @NotNull TransferCheckReq change) {
    }

    public record CombineTables(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid @NotNull CombineTablesReq change) {
    }

    public record SeatUpdate(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid @NotNull SaveCheckSeatsReq seats) {
    }
}

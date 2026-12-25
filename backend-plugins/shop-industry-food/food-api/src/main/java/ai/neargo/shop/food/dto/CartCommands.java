package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.DiningDeliveryContracts.SaveReq;
import ai.neargo.shop.food.policy.CartInputPolicy;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 购物车接口新格式的请求体（09-API设计 §0.6：一律 POST，路径不放编号）。
 *
 * <p>写法同 {@link CheckCommands}：原来在路径里的编号加原来的请求体，平铺在同一层，原请求对象不动。
 * 商家端不传 {@code storeNo} 就是当前门店；顾客端没有「当前门店」，建车时必须给。
 * 顾客端原来放在查询参数里的 {@code sessionNo} 也挪进请求体（凭证仍走请求头）。
 */
public final class CartCommands {
    private CartCommands() {
    }

    public record Get(@NotBlank @Size(max = 32) String cartNo) {
    }

    public record Create(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull CreateCartReq cart) {
    }

    public record ReplaceLine(
            @NotBlank @Size(max = 32) String cartNo,
            @NotBlank @Size(max = CartInputPolicy.MAX_LINE_REF) String sourceLineRef,
            @JsonUnwrapped @Valid @NotNull ReplaceCartLineReq change) {
    }

    public record ArchiveLine(
            @NotBlank @Size(max = 32) String cartNo,
            @NotBlank @Size(max = 64) String sourceLineRef,
            @JsonUnwrapped @Valid @NotNull CartVersionReq change) {
    }

    public record Archive(
            @NotBlank @Size(max = 32) String cartNo, @JsonUnwrapped @Valid @NotNull CartVersionReq change) {
    }

    public record DeliverySave(
            @NotBlank @Size(max = 32) String cartNo, @JsonUnwrapped @Valid @NotNull SaveReq delivery) {
    }

    public record CustomerGet(@NotBlank @Size(max = 32) String cartNo, @Size(max = 32) String sessionNo) {
    }

    public record CustomerCreate(
            @NotBlank @Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull CreateCustomerCartReq cart) {
    }

    public record CustomerReplaceLine(
            @NotBlank @Size(max = 32) String cartNo,
            @NotBlank @Size(max = CartInputPolicy.MAX_LINE_REF) String sourceLineRef,
            @Size(max = 32) String sessionNo,
            @JsonUnwrapped @Valid @NotNull ReplaceCartLineReq change) {
    }

    public record CustomerArchiveLine(
            @NotBlank @Size(max = 32) String cartNo,
            @NotBlank @Size(max = 64) String sourceLineRef,
            @Size(max = 32) String sessionNo,
            @JsonUnwrapped @Valid @NotNull CartVersionReq change) {
    }

    public record CustomerDeliverySave(
            @NotBlank @Size(max = 32) String cartNo,
            @Size(max = 32) String sessionNo,
            @JsonUnwrapped @Valid @NotNull SaveReq delivery) {
    }
}

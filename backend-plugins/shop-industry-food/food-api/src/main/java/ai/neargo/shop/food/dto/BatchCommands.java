package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.DiningPickupContracts.VerifyPickupReq;
import ai.neargo.shop.food.dto.KitchenContracts.HandoverReq;
import ai.neargo.shop.food.dto.KitchenContracts.PackingReq;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.util.List;

/**
 * 下单（批次）接口新格式的请求体（09-API设计 §0.6：一律 POST，路径不放编号）。
 *
 * <p>写法同 {@link CheckCommands}：原来在路径里的编号加原来的请求体，平铺在同一层，原请求对象不动。
 * 商家端不传 {@code storeNo} 就是当前门店；顾客端下单必须给门店，原来在查询参数里的 {@code sessionNo} 挪进请求体。
 */
public final class BatchCommands {
    private BatchCommands() {
    }

    /** {@code grantNo}：报价带人工折扣、店员自己没有改价权限时的店长授权单，权限码 {@code biz:order:reprice} */
    public record Place(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull CreateStaffDiningOrderReq order,
            @Size(min = 1, max = 32) String grantNo) {
    }

    public record Get(@NotBlank @Size(max = 32) String batchNo) {
    }

    public record ListAll(@Size(max = 32) String storeNo, @JsonUnwrapped @Valid ListDiningBatchesQuery query) {
    }

    public record Cancel(
            @NotBlank @Size(max = 32) String batchNo, @JsonUnwrapped @Valid @NotNull CancelDiningOrderReq change) {
    }

    public record Handover(@NotBlank @Size(max = 32) String batchNo, @JsonUnwrapped @Valid @NotNull HandoverReq handover) {
    }

    public record ConfirmPacking(
            @NotBlank @Size(max = 32) String batchNo, @JsonUnwrapped @Valid @NotNull PackingReq packing) {
    }

    public record VerifyPickup(
            @NotBlank @Size(max = 32) String batchNo, @JsonUnwrapped @Valid @NotNull VerifyPickupReq pickup) {
    }

    /** 店员后付外带按批次收款；优惠、折扣与核对应收同整桌结帐 */
    public record Checkout(@NotBlank @Size(max = 32) String batchNo, @NotNull @Min(0) Long version,
            @Size(min = 1, max = 32) String memberNo, @Pattern(regexp = "AUTO|EXPLICIT|NONE") String activityMode,
            @Size(max = 20) List<@NotBlank @Size(max = 32) String> activityNos,
            @Size(min = 1, max = 32) String couponNo, @PositiveOrZero Long expectedDueMinor,
            @Valid DiningManualDiscount manual, @Size(min = 1, max = 32) String grantNo) {
    }

    /** 店员后付外带结帐前试算：同上，没有要核对的应收与授权单 */
    public record CheckoutQuote(@NotBlank @Size(max = 32) String batchNo, @NotNull @Min(0) Long version,
            @Size(min = 1, max = 32) String memberNo, @Pattern(regexp = "AUTO|EXPLICIT|NONE") String activityMode,
            @Size(max = 20) List<@NotBlank @Size(max = 32) String> activityNos,
            @Size(min = 1, max = 32) String couponNo, @Valid DiningManualDiscount manual) {
    }

    public record UnpaidPickups(@Size(max = 32) String storeNo, @Min(1) @Max(10000) Integer page,
            @Min(1) @Max(50) Integer size) {
    }

    public record CancelUnpaidPickup(@NotBlank @Size(max = 32) String batchNo, @NotNull @Min(0) Long version,
            @NotBlank @Size(max = 255) String reason) {
    }

    public record CustomerPlace(
            @NotBlank @Size(max = 32) String storeNo,
            @Size(max = 32) String sessionNo,
            @JsonUnwrapped @Valid @NotNull CreateDiningOrderReq order) {
    }

    public record CustomerGet(@NotBlank @Size(max = 32) String batchNo, @Size(max = 32) String sessionNo) {
    }

    /** 顾客看自己的先付单，跨门店，新的在前；凭登录买家。 */
    public record CustomerList(@Min(1) @Max(10000) Integer page, @Min(1) @Max(50) Integer size) {
    }

    /** 顾客撤掉自己没付的先付堂食单（TDD-餐饮先付堂食 第 3b 步）；凭登录买家，不凭桌码会话。 */
    public record CustomerCancel(@NotBlank @Size(max = 32) String batchNo) {
    }
}

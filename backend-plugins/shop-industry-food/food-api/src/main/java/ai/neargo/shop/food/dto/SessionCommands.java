package ai.neargo.shop.food.dto;

import ai.neargo.shop.food.dto.DiningIdentityContracts.DeviceSessionReq;
import ai.neargo.shop.food.dto.DiningIdentityContracts.VersionReq;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 入桌接口新格式的请求体（09-API设计 §0.6：一律 POST，路径不放编号）。
 *
 * <p>写法同 {@link CheckCommands}：原来在路径里的编号加原来的请求体，平铺在同一层，原请求对象不动。
 * 桌台码、点餐设备、个人码、店员确认入桌都作用在当前门店，所以不带 {@code storeNo}；
 * 点餐设备换会话时还没有登录身份，门店只能由请求体给。
 */
public final class SessionCommands {
    private SessionCommands() {
    }

    public record TableTokenRotate(
            @NotBlank @Size(max = 32) String tableNo, @JsonUnwrapped @Valid @NotNull RotateTableTokenReq token) {
    }

    public record TableTokenRevoke(
            @NotBlank @Size(max = 32) String tableNo, @JsonUnwrapped @Valid @NotNull RevokeTableTokenReq change) {
    }

    public record DeviceGet(@NotBlank @Size(max = 32) String deviceNo) {
    }

    public record DeviceRevoke(
            @NotBlank @Size(max = 32) String deviceNo, @JsonUnwrapped @Valid @NotNull VersionReq change) {
    }

    public record PartyGet(@NotBlank @Size(max = 32) String sessionNo) {
    }

    public record PartyRevoke(
            @NotBlank @Size(max = 32) String sessionNo, @JsonUnwrapped @Valid @NotNull VersionReq change) {
    }

    /** 店员确认入桌：会话号与会话版本在原请求里。 */
    public record Authorize(
            @NotBlank @Size(max = 32) String checkNo, @JsonUnwrapped @Valid @NotNull AuthorizeCartSessionReq grant) {
    }

    /** 等店员放行的会话。 */
    public record WaitingList(@Min(1) Integer page, @Min(1) @Max(100) Integer size) {
    }

    public record Reject(@NotBlank @Size(max = 32) String sessionNo, @NotNull @Min(0) Long version) {
    }

    public record End(@NotBlank @Size(max = 32) String sessionNo) {
    }

    /** 首位扫码者开台：人数由顾客报，其余（桌、先吃后付）由会话与门店设定决定。 */
    public record OpenCheck(
            @NotBlank @Size(max = 32) String sessionNo, @NotNull @Min(1) @Max(99) Integer partySize) {
    }

    public record DeviceSessionCreate(
            @NotBlank @Size(max = 32) String storeNo, @JsonUnwrapped @Valid @NotNull DeviceSessionReq session) {
    }
}

package ai.neargo.shop.food.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.stream.Stream;

/**
 * 门店通知（TDD-餐饮点餐事件与旁路 P4）：规则读写、设备领取待播与确认。
 *
 * <p>门店都取自登录上下文，请求体只放编号与内容（餐饮约定：POST、固定路径）。
 */
public final class NoticeContracts {
    private NoticeContracts() {}

    /** 规则能挂的事件；别的事件（购物车改行之类）太碎，不给播。 */
    public static final List<String> EVENT_TYPES = List.of(
            "FOOD_CHECK_CHANGED", "DINING_ORDER_CHANGED", "DINING_ORDER_ACCEPTED", "DINING_SETTLEMENT_CHANGED",
            "FOOD_SESSION_CHANGED", "DINING_SERVICE_EVENT", "CUSTOMER_CALL", "FOOD_ORDER_EXCEPTION");

    /** 外带做好叫顾客（动作 {@code READY}）：按出品状态判断出来的，不是一种业务事件 */
    public static final String PICKUP_CALL = "PICKUP_CALL";

    /** 规则能挂的全部种类 */
    public static final List<String> RULE_TYPES =
            Stream.concat(EVENT_TYPES.stream(), Stream.of(PICKUP_CALL)).toList();

    /** 播给谁。顾客那头的变化走桌面同步（P3），这里不另播。 */
    public static final List<String> TARGET_KINDS = List.of("CASHIER", "WAITER", "STATION");

    /**
     * 新建或修改一条规则。（事件, 动作, 目标种类, 目标）认定一条；新建 {@code version} 传 0，修改传读到的版本。
     *
     * @param targetRef 工位号（{@code STATION} 必填）或设备号；收银、服务员不填表示任一台
     * @param template 文案，{@code {字段}} 换成事件里的同名字段，另有 {@code {tableLabel}}（桌号），
     *     订单异常还有 {@code {kindText}}（是哪一种）；外带叫号（{@code PICKUP_CALL}）只有 {@code {callName}}（称呼或取餐号）
     *     与 {@code {callNo}}（取餐号），不能选工位，不填设备号是这一类每台都叫
     */
    public record RuleReq(
            @NotBlank @Size(max = 48) String eventType,
            @NotBlank @Size(max = 32) @Pattern(regexp = "[A-Z0-9_]+") String action,
            @NotBlank @Size(max = 16) String targetKind,
            @Size(max = 32) String targetRef,
            @NotBlank @Size(max = 255) String template,
            @NotNull Boolean voice,
            @NotNull Boolean enabled,
            @Min(0) long version) {}

    public record RuleVO(String eventType, String action, String targetKind, String targetRef, String template,
            boolean voice, boolean enabled, long version) {}

    /** 设备来领：本店在册、在用的设备。 */
    public record ClaimReq(@NotBlank @Size(max = 32) String deviceNo) {}

    /** 播完确认：凭领取时拿到的凭证。 */
    public record AckReq(
            @NotBlank @Size(max = 32) String deliveryNo,
            @NotBlank @Size(max = 64) String leaseToken,
            @NotBlank @Pattern(regexp = "PLAYED|NOT_PLAYED") String result) {}

    /**
     * 领到的一条待播。{@code eventType} 是来源事件，早先生成的可能为空。{@code leaseUntil} 前要确认，过了别的设备可以再领；{@code expiresAt} 之后不再播。
     */
    public record NoticeVO(String deliveryNo, String targetKind, String targetRef, String text, boolean voice,
            String status, String leaseToken, String leaseUntil, String expiresAt, String eventType) {}
}

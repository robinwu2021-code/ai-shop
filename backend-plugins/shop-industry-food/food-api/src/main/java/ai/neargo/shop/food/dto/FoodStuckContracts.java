package ai.neargo.shop.food.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;

/** 平台看一家店卡住的单，人工重试或结束（TDD-餐饮异常处理与补做收尾 §2.6）。 */
public final class FoodStuckContracts {
    private FoodStuckContracts() {}

    public static final String ORDER_BATCH = "ORDER_BATCH";
    public static final String CHECKOUT = "CHECKOUT";
    public static final String RETURN = "RETURN";
    public static final String ORDER_EXCEPTION = "ORDER_EXCEPTION";
    private static final String KINDS = "ORDER_BATCH|CHECKOUT|RETURN|ORDER_EXCEPTION";

    public record PendingReq(@NotBlank @Size(max = 32) String entityNo, @NotBlank @Size(max = 32) String storeNo) {}

    public record RetryReq(
            @NotBlank @Size(max = 32) String entityNo,
            @NotBlank @Size(max = 32) String storeNo,
            @NotBlank @Pattern(regexp = KINDS) String kind,
            @NotBlank @Size(max = 64) String sourceNo) {}

    public record CloseReq(
            @NotBlank @Size(max = 32) String entityNo,
            @NotBlank @Size(max = 32) String storeNo,
            @NotBlank @Pattern(regexp = KINDS) String kind,
            @NotBlank @Size(max = 64) String sourceNo,
            @NotBlank @Size(max = 255) String reason) {}

    /** {@code actions} 是还能做的：RETRY、CLOSE；操作之后回的那一条里为空。 */
    public record StuckVO(String kind, String sourceNo, String status, Instant createdAt, List<String> actions) {}
}

package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 了结一条接待异常。
 *
 * @param resolution {@link #RESCHEDULED} 已改约、{@link #KEPT} 照常接待、{@link #CANCELLED} 已取消、{@link #OTHER} 其他
 * @param note       备注；选「其他」必填
 */
public record ResolveReceptionExceptionReq(
        @NotBlank @Size(max = 64) String requestNo,
        @NotNull @Pattern(regexp = RESCHEDULED + "|" + KEPT + "|" + CANCELLED + "|" + OTHER) String resolution,
        @Size(max = 200) String note) {
    public static final String RESCHEDULED = "RESCHEDULED";
    public static final String KEPT = "KEPT";
    public static final String CANCELLED = "CANCELLED";
    public static final String OTHER = "OTHER";

    @JsonIgnore
    @AssertTrue
    public boolean isOtherExplained() {
        return !OTHER.equals(resolution) || note != null && !note.isBlank();
    }
}

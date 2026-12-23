package ai.neargo.shop.promotion;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** Action-specific HTTP binding keeps malformed amounts, revisions and dates out of business services. */
public final class BrandMarketingCommandInputs {
    private BrandMarketingCommandInputs() { }

    /** 每个写地址共用的外层。{@code expectedRevision} 是管理空间的授权版本号，授权变过就要重新读 */
    public record BrandCommand<T>(@NotBlank String managementNo, @NotBlank String brandNo,
                                  @NotBlank @Pattern(regexp = "[0-9]{1,18}") String expectedRevision,
                                  @NotNull @Valid T payload) { }

    public record PublishActivity(@NotBlank String activityId, @NotNull @PositiveOrZero Long activityRevision,
                                  @NotBlank String costRuleVersionNo) { }

    public record PauseActivity(@NotBlank String activityId, @NotNull @PositiveOrZero Long activityRevision) { }

    public record SaveRule(@NotBlank @Size(max = 100) String name,
                           @NotNull @Min(0) @Max(10000) Integer headquartersBasisPoints,
                           @NotNull @Min(0) @Max(10000) Integer storeBasisPoints) {
        @AssertTrue
        @JsonIgnore
        public boolean isBalanced() {
            return headquartersBasisPoints == null || storeBasisPoints == null
                    || (long) headquartersBasisPoints + storeBasisPoints == 10000;
        }
    }

    public record PublishRule(@NotBlank String ruleId, @NotNull @PositiveOrZero Long ruleRevision) { }

    public record GenerateStatement(@NotBlank String entityNo, @Pattern(regexp = "[A-Z]{3}") String currency,
                                    @NotNull @PastOrPresent Instant throughAt) { }

    public record StatementRevision(@NotBlank String entityNo, @NotBlank String statementId,
                                    @NotNull @PositiveOrZero Long statementRevision) { }
}

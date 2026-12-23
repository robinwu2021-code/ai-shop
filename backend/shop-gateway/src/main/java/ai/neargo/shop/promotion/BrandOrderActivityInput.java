package ai.neargo.shop.promotion;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Null;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;

/** The generic App command is bound once into the executable fixed-cut input at its application boundary. */
public record BrandOrderActivityInput(@NotBlank @Size(max=100) String name,
        @NotEmpty @Size(max=1000) List<@NotBlank @Size(max=64) String> storeIds,
        @NotNull @Positive Long amountMinor, @NotNull @PositiveOrZero Long thresholdMinor,
        @NotNull Instant startsAt, @NotNull Instant endsAt,
        @PositiveOrZero Long budgetMinor, @Positive Long quotaLimit, @Positive Integer perPerson,
        String activityId, @PositiveOrZero Long activityRevision,
        @Null Object advanced, @Null Object configuration) {
}

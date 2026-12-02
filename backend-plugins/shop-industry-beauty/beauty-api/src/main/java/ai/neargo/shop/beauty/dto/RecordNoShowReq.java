package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Appointment protocol projection; resource evidence stays on trusted server links. */
public record RecordNoShowReq(
        @NotNull @PositiveOrZero Long expectedRevision,
        @NotBlank @Size(max = 500) String reason,
        // 可不传；传了就不能是空白
        @Pattern(regexp = "(?s).*\\S.*") @Size(max = 128) String evidenceRef) { }

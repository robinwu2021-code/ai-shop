package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Appointment protocol projection; resource evidence stays on trusted server links. */
public record ChangeAppointmentReq(
        @NotBlank @Size(max = 32) String previewNo,
        @NotNull @PositiveOrZero Long expectedRevision,
        // 可不传；传了就不能是空白
        @Pattern(regexp = "(?s).*\\S.*") @Size(max = 500) String reason,
        @Size(max = 128) String consentRef) { }

package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Appointment protocol projection; resource evidence stays on trusted server links. */
public record CancelAppointmentReq(
        @NotNull @PositiveOrZero Long expectedRevision,
        @NotBlank @Size(max = 500) String reason) { }

package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 店里改约的试算。
 *
 * @param designationStated {@code true} 时顾客指定全按这次各项说的，没标的就是没指定；否则没标的沿用原来的
 */
public record PreviewAppointmentChangeReq(
        @NotNull @PositiveOrZero Long expectedRevision,
        @NotEmpty @Size(max = 10) List<@NotNull AppointmentItemReq> items,
        @NotNull OffsetDateTime startAt,
        @Size(max = 30) List<AppointmentAssignmentReq> assignments,
        Boolean designationStated) {
    public PreviewAppointmentChangeReq(Long expectedRevision, List<AppointmentItemReq> items, OffsetDateTime startAt,
            List<AppointmentAssignmentReq> assignments) {
        this(expectedRevision, items, startAt, assignments, null);
    }

    public PreviewAppointmentChangeReq {
        // 只做归一：没传指派按空列表处理；形状校验在注解上
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
    }
}

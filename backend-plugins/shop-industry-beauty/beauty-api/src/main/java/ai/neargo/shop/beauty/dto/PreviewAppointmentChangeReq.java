package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;
import java.util.List;

/** Appointment protocol projection; resource evidence stays on trusted server links. */
public record PreviewAppointmentChangeReq(
        @NotNull @PositiveOrZero Long expectedRevision,
        @NotEmpty @Size(max = 10) List<@NotNull AppointmentItemReq> items,
        @NotNull OffsetDateTime startAt,
        @Size(max = 30) List<AppointmentAssignmentReq> assignments) {
    public PreviewAppointmentChangeReq {
        // 只做归一：没传指派按空列表处理；形状校验在注解上
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
        // 店里改约沿用顾客原来的指定；带了就拒绝，不静静忽略
        if (items != null && items.stream().anyMatch(i -> i != null && i.requestedPersonnelNo() != null)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
}

package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.List;
import java.util.Objects;
import java.time.OffsetDateTime;

/**
 * 店里查可约时段。{@code appointmentNo} 是正在改约的预约，它自己的占用不算；{@code stepMinutes} 每隔几分钟试一次，
 * 5 的倍数，不给是 5。{@code requestedAssignments} 按项说由谁做，规则同 {@link PreviewAppointmentReq}，不给就不限。
 */
public record AvailabilityQuery(String storeNo, List<AppointmentItemReq> items, OffsetDateTime from, OffsetDateTime
        to, String requestedPersonnelNo, String appointmentNo, Integer stepMinutes,
        List<AppointmentAssignmentReq> requestedAssignments) {
    private static final int GRID = 5;

    public AvailabilityQuery(String storeNo, List<AppointmentItemReq> items, OffsetDateTime from, OffsetDateTime to,
            String requestedPersonnelNo, String appointmentNo, Integer stepMinutes) {
        this(storeNo, items, from, to, requestedPersonnelNo, appointmentNo, stepMinutes, null);
    }

    public AvailabilityQuery {
        stepMinutes = stepMinutes == null ? GRID : stepMinutes;
        if ((storeNo == null || storeNo.isBlank() || storeNo.length() > 32)
                || (items == null || items.isEmpty() || items.size() > 10 || items.stream().anyMatch(Objects::isNull))
                || (requestedPersonnelNo != null && (requestedPersonnelNo.isBlank() ||
                        requestedPersonnelNo.length() > 32))
                || (appointmentNo != null && (appointmentNo.isBlank() || appointmentNo.length() > 32))
                || stepMinutes < GRID || stepMinutes > 60 || stepMinutes % GRID != 0
                || (from == null || to == null || !to.isAfter(from))
                || (requestedAssignments != null && requestedAssignments.size() > 30)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        items = List.copyOf(items);
        requestedAssignments = requestedAssignments == null ? List.of() : List.copyOf(requestedAssignments);
    }
}

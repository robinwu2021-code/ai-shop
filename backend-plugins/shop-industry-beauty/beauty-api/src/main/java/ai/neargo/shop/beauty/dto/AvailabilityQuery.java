package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.List;
import java.util.Objects;
import java.time.OffsetDateTime;

/**
 * 店里查可约时段。{@code appointmentNo} 是正在改约的预约，它自己的占用不算；{@code stepMinutes} 每隔几分钟试一次，
 * 5 的倍数，不给是 5。
 */
public record AvailabilityQuery(String storeNo, List<AppointmentItemReq> items, OffsetDateTime from, OffsetDateTime
        to, String requestedPersonnelNo, String appointmentNo, Integer stepMinutes) {
    private static final int GRID = 5;

    public AvailabilityQuery {
        stepMinutes = stepMinutes == null ? GRID : stepMinutes;
        if ((storeNo == null || storeNo.isBlank() || storeNo.length() > 32)
                || (items == null || items.isEmpty() || items.size() > 10 || items.stream().anyMatch(Objects::isNull))
                || (requestedPersonnelNo != null && (requestedPersonnelNo.isBlank() ||
                        requestedPersonnelNo.length() > 32))
                || (appointmentNo != null && (appointmentNo.isBlank() || appointmentNo.length() > 32))
                || stepMinutes < GRID || stepMinutes > 60 || stepMinutes % GRID != 0
                || (from == null || to == null || !to.isAfter(from))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        items = List.copyOf(items);
    }
}

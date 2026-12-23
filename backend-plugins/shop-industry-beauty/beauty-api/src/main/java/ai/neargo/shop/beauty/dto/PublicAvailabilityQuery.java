package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.List;
import java.util.Objects;
import java.time.OffsetDateTime;

/**
 * 顾客查可约时段。
 *
 * @param requestedPersonnelNo 整单指定的技师；某一项自己指定了就按那一项的
 * @param stepMinutes          每隔几分钟试一次，规则同 {@link AvailabilityQuery}
 * @param appointmentNo        正在改约的本人预约，它自己占的不算；给了就要登录
 */
public record PublicAvailabilityQuery(String storeNo, List<AppointmentItemReq> items, OffsetDateTime from,
        OffsetDateTime to, String requestedPersonnelNo, Integer stepMinutes, String appointmentNo) {
    public PublicAvailabilityQuery(String storeNo, List<AppointmentItemReq> items, OffsetDateTime from,
            OffsetDateTime to) {
        this(storeNo, items, from, to, null, null, null);
    }

    public PublicAvailabilityQuery {
        if ((storeNo == null || storeNo.isBlank() || storeNo.length() > 32)
                || (items == null || items.isEmpty() || items.size() > 10 || items.stream().anyMatch(Objects::isNull))
                || (from == null || to == null || !to.isAfter(from))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        items = List.copyOf(items);
    }
}

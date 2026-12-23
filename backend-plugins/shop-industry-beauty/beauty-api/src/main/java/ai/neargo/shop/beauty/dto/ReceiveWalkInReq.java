package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A trusted store receives a verified reference; tickets never enter durable reception payloads.
 * {@code requestedPersonnelNo} 是顾客指定的技师，店员安排的不算，没指定为空。
 */
public record ReceiveWalkInReq(String storeNo, String customerRef, String guestNo,
        List<AppointmentItemReq> items, List<AppointmentAssignmentReq> assignments, OffsetDateTime startAt,
        String requestedPersonnelNo) {
    public ReceiveWalkInReq(String storeNo, String customerRef, String guestNo, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> assignments, OffsetDateTime startAt) {
        this(storeNo, customerRef, guestNo, items, assignments, startAt, null);
    }

    public ReceiveWalkInReq {
        items = items == null ? List.of() : List.copyOf(items);
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
        if (storeNo == null || storeNo.isBlank() || storeNo.length() > 32
                || (customerRef == null) == (guestNo == null)
                || customerRef != null && (customerRef.isBlank() || customerRef.length() > 256)
                || guestNo != null && (guestNo.isBlank() || guestNo.length() > 32)
                || items.isEmpty() || items.size() > 10 || items.stream().mapToInt(AppointmentItemReq::qty).sum() > 10
                || assignments.size() > 30
                || requestedPersonnelNo != null
                        && (requestedPersonnelNo.isBlank() || requestedPersonnelNo.length() > 32)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
    @Override public String toString() { return "ReceiveWalkInReq[REDACTED]"; }

    /** Unknown assertions cannot be discarded before authorization or immutable replay matching. */
    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

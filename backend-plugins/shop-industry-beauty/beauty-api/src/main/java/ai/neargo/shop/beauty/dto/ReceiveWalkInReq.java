package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * A trusted store receives a verified reference; tickets never enter durable reception payloads.
 * 顾客三选一：出示的凭据 {@code customerRef}、散客号 {@code guestNo}、会员号 {@code memberNo}（登记成会员）。
 * {@code requestedPersonnelNo} 是顾客指定的技师，店员安排的不算，没指定为空。会员号没给时不写进请求摘要，旧请求重送仍认得。
 */
public record ReceiveWalkInReq(String storeNo, String customerRef, String guestNo,
        List<AppointmentItemReq> items, List<AppointmentAssignmentReq> assignments, OffsetDateTime startAt,
        String requestedPersonnelNo, @JsonInclude(JsonInclude.Include.NON_NULL) String memberNo) {
    public ReceiveWalkInReq(String storeNo, String customerRef, String guestNo, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> assignments, OffsetDateTime startAt, String requestedPersonnelNo) {
        this(storeNo, customerRef, guestNo, items, assignments, startAt, requestedPersonnelNo, null);
    }

    public ReceiveWalkInReq(String storeNo, String customerRef, String guestNo, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> assignments, OffsetDateTime startAt) {
        this(storeNo, customerRef, guestNo, items, assignments, startAt, null);
    }

    public ReceiveWalkInReq {
        items = items == null ? List.of() : List.copyOf(items);
        assignments = assignments == null ? List.of() : List.copyOf(assignments);
        if (storeNo == null || storeNo.isBlank() || storeNo.length() > 32
                || present(customerRef) + present(guestNo) + present(memberNo) != 1
                || customerRef != null && (customerRef.isBlank() || customerRef.length() > 256)
                || guestNo != null && (guestNo.isBlank() || guestNo.length() > 32)
                || memberNo != null && (memberNo.isBlank() || memberNo.length() > 64)
                || items.isEmpty() || items.size() > 10 || items.stream().mapToInt(AppointmentItemReq::qty).sum() > 10
                || assignments.size() > 30
                || requestedPersonnelNo != null
                        && (requestedPersonnelNo.isBlank() || requestedPersonnelNo.length() > 32)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
    private static int present(String value) { return value == null ? 0 : 1; }

    @Override public String toString() { return "ReceiveWalkInReq[REDACTED]"; }

    /** Unknown assertions cannot be discarded before authorization or immutable replay matching. */
    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

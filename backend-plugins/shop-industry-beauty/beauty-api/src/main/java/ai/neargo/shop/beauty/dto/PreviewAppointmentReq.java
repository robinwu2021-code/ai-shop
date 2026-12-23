package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.List;
import java.util.Objects;
import java.time.OffsetDateTime;

/**
 * 店里代客预约的试算。{@code requestedAssignments} 说由谁做；{@code requestedPersonnelNo} 是顾客指定的技师，
 * 店员安排的不算，没指定为空（TDD-美业店里标明顾客指定）。{@code customerRef}、{@code guestNo}、{@code memberNo} 至多一个。
 */
public record PreviewAppointmentReq(String storeNo, String customerRef, List<AppointmentItemReq> items,
        List<AppointmentAssignmentReq> requestedAssignments, OffsetDateTime startAt, String guestNo,
        String requestedPersonnelNo, @JsonInclude(JsonInclude.Include.NON_NULL) String memberNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String aftersaleNo) {
    public PreviewAppointmentReq(String storeNo, String customerRef, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> requestedAssignments, OffsetDateTime startAt) {
        this(storeNo, customerRef, items, requestedAssignments, startAt, null);
    }

    public PreviewAppointmentReq(String storeNo, String customerRef, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> requestedAssignments, OffsetDateTime startAt, String guestNo) {
        this(storeNo, customerRef, items, requestedAssignments, startAt, guestNo, null);
    }

    public PreviewAppointmentReq(String storeNo, String customerRef, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> requestedAssignments, OffsetDateTime startAt, String guestNo,
            String requestedPersonnelNo) {
        this(storeNo, customerRef, items, requestedAssignments, startAt, guestNo, requestedPersonnelNo, null);
    }

    public PreviewAppointmentReq(String storeNo, String customerRef, List<AppointmentItemReq> items,
            List<AppointmentAssignmentReq> requestedAssignments, OffsetDateTime startAt, String guestNo,
            String requestedPersonnelNo, String memberNo) {
        this(storeNo, customerRef, items, requestedAssignments, startAt, guestNo, requestedPersonnelNo, memberNo, null);
    }

    public PreviewAppointmentReq {
        if (guestNo != null && (guestNo.isBlank() || guestNo.length() > 32 || customerRef != null)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if (memberNo != null && (memberNo.isBlank() || memberNo.length() > 64 || customerRef != null || guestNo != null)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        // 补做的顾客认原服务单上的，不能另给
        if (aftersaleNo != null && (aftersaleNo.isBlank() || aftersaleNo.length() > 64 || customerRef != null
                || guestNo != null || memberNo != null)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        if ((storeNo == null || storeNo.isBlank() || storeNo.length() > 32)
                || (items == null || items.isEmpty() || items.size() > 10 || items.stream().anyMatch(Objects::isNull))
                || (startAt == null)
                || requestedPersonnelNo != null
                        && (requestedPersonnelNo.isBlank() || requestedPersonnelNo.length() > 32)
                || (customerRef != null && (customerRef.isBlank() || customerRef.length() > 256))
                || (requestedAssignments != null && requestedAssignments.size() > 30)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        items = List.copyOf(items);
        requestedAssignments = requestedAssignments == null ? List.of() : List.copyOf(requestedAssignments);
    }
}

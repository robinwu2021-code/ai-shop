package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param failureCode {@code operationState} 是 REJECTED 时没约上的原因，明细码
 */
public record AppointmentVO(String appointmentNo, long revision, String status, String operationNo, String
        operationState, @JsonInclude(JsonInclude.Include.NON_NULL) String failureCode) {
    public AppointmentVO(String appointmentNo, long revision, String status, String operationNo,
            String operationState) {
        this(appointmentNo, revision, status, operationNo, operationState, null);
    }
}

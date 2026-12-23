package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;

/**
 * Reception evidence is transient and never authorizes a resource or payment effect by itself.
 * identityProof 可以不带：有预约管理权限的店员凭权限签到本店预约。带了的
 * identityProof is checked against the appointment by the service: an appointment without any
 * registered customer answers BEAUTY_IDENTITY_REQUIRED instead of a generic bad request.
 */
public record CheckInReq(String appointmentNo, ReceptionIdentityProof identityProof, Long expectedRevision) {
    public CheckInReq {
        if (appointmentNo == null || appointmentNo.isBlank() || appointmentNo.length() > 32
                || expectedRevision == null || expectedRevision < 0) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }
    @Override public String toString() { return "CheckInReq[REDACTED]"; }

    /** Unknown assertions cannot be discarded before authorization or immutable replay matching. */
    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

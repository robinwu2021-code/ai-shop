package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * 填或改过敏提醒。对象三选一：预约、会员，或技师手上的任务（{@code workOrderNo} 加 {@code taskNo}）。
 *
 * @param expectedRevision 读到的版本；还没有纪录传 0
 * @param consent          第一次填要确认已告知顾客、顾客同意
 */
public record SaveCustomerAllergyReq(
        @Size(min = 1, max = 32) String appointmentNo,
        @Size(min = 1, max = 32) String memberNo,
        @Size(min = 1, max = 32) String workOrderNo,
        @Size(min = 1, max = 32) String taskNo,
        @NotBlank @Size(max = 200) String text,
        @NotNull @PositiveOrZero Long expectedRevision,
        Boolean consent) {
    public SaveCustomerAllergyReq {
        text = text == null ? null : text.strip();
    }

    @JsonIgnore
    @AssertTrue
    public boolean isOneTarget() {
        return (appointmentNo != null ? 1 : 0) + (memberNo != null ? 1 : 0) + (workOrderNo != null ? 1 : 0) == 1
                && (workOrderNo == null) == (taskNo == null);
    }

    @JsonIgnore
    @AssertTrue
    public boolean isAgreed() {
        return expectedRevision == null || expectedRevision > 0 || Boolean.TRUE.equals(consent);
    }

    @Override public String toString() { return "SaveCustomerAllergyReq[REDACTED]"; }
}

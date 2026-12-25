package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** 删掉过敏提醒，不能恢复。{@code appointmentNo} 与 {@code memberNo} 恰好一个。 */
public record DeleteCustomerAllergyReq(
        @Size(min = 1, max = 32) String appointmentNo,
        @Size(min = 1, max = 32) String memberNo,
        @NotNull @Positive Long expectedRevision) {
    @JsonIgnore
    @AssertTrue
    public boolean isOneTarget() {
        return (appointmentNo == null) != (memberNo == null);
    }
}

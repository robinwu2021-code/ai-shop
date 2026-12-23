package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** 给没登记顾客的预约补登记（TDD-美业核心流程补齐-第二批 5.32）。{@code memberNo} 与 {@code guestNo} 恰好一个。 */
public record RegisterAppointmentCustomerReq(
        @NotBlank @Size(max = 32) String appointmentNo,
        @NotNull @PositiveOrZero Long expectedRevision,
        @Size(min = 1, max = 64) String memberNo,
        @Size(min = 1, max = 32) String guestNo) {
    @JsonIgnore
    @AssertTrue
    public boolean isOneCustomer() {
        return (memberNo == null) != (guestNo == null);
    }
}

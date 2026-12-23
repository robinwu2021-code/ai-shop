package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 撤销一条请假或停约。 */
public record CancelScheduleExceptionReq(@NotBlank @Size(max = 32) String exceptionNo) {
}

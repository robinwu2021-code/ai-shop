package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 约的一个项目。{@code requestedPersonnelNo} 是这一项指定的技师：查可约时段时只列他做得了的时间，试算与现场开单时是
 * 顾客指定、记到这一项上；没给就看整单的（TDD-美业核心流程补齐-第三批）。
 */
public record AppointmentItemReq(
        String skuNo,
        @JsonProperty(required = true)
                @JsonDeserialize(using = CountDeserializer.class)
                int qty,
        @JsonInclude(JsonInclude.Include.NON_NULL) String requestedPersonnelNo) {
    public AppointmentItemReq(String skuNo, int qty) {
        this(skuNo, qty, null);
    }

    public AppointmentItemReq {
        if ((skuNo == null || skuNo.isBlank() || skuNo.length() > 32)
                || (qty < 1 || qty > 10)
                || requestedPersonnelNo != null
                        && (requestedPersonnelNo.isBlank() || requestedPersonnelNo.length() > 32)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    /** Unexpected nested assertions must not disappear before immutable replay matching. */
    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

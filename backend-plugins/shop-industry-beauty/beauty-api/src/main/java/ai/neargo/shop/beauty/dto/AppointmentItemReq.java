package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * 要做的一项。{@code requestedPersonnelNo} 是这一项顾客指定的技师，店员安排的不算；为空时看整单的那一个。同一项目约几份、
 * 各指定一个人时拆成几行（TDD-美业核心流程补齐-第三批）。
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
                || (requestedPersonnelNo != null
                        && (requestedPersonnelNo.isBlank() || requestedPersonnelNo.length() > 32))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
    }

    /** Unexpected nested assertions must not disappear before immutable replay matching. */
    @JsonAnySetter
    public void unknown(String field, Object value) {
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * 登记的一条接待异常。了结只是记下怎么处理的，不替人改预约。
 *
 * @param state      {@link #PENDING_REVIEW} 没了结、{@link #RESOLVED} 已了结
 * @param resolution 处理方式，见 {@link ResolveReceptionExceptionReq}；没了结为空，后面三项同
 */
public record ReceptionExceptionVO(String requestNo, String appointmentNo, String state,
        List<String> affectedTaskNos, String operationNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String resolution,
        @JsonInclude(JsonInclude.Include.NON_NULL) String note,
        @JsonInclude(JsonInclude.Include.NON_NULL) String resolvedBy,
        @JsonInclude(JsonInclude.Include.NON_NULL) OffsetDateTime resolvedAt) {
    public static final String PENDING_REVIEW = "PENDING_REVIEW";
    public static final String RESOLVED = "RESOLVED";

    public ReceptionExceptionVO { affectedTaskNos = List.copyOf(affectedTaskNos); }

    /** 刚登记的。 */
    public ReceptionExceptionVO(String requestNo, String appointmentNo, String state, List<String> affectedTaskNos,
            String operationNo) {
        this(requestNo, appointmentNo, state, affectedTaskNos, operationNo, null, null, null, null);
    }

    public ReceptionExceptionVO resolved(String how, String remark, String by, OffsetDateTime at) {
        return new ReceptionExceptionVO(requestNo, appointmentNo, RESOLVED, affectedTaskNos, operationNo, how, remark,
                by, at);
    }
}

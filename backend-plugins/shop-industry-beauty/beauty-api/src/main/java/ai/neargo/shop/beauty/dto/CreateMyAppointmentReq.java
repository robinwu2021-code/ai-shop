package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import java.util.List;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param payTiming 付款时点：{@code ONLINE} 预约即建门店订单、线上付；{@code AT_STORE}（缺省）到店在柜台付
 */
public record CreateMyAppointmentReq(String previewNo, List<String> sourceRefs, String consentRef, String payTiming) {
    /** 线上付：预约确认后建一张挂在预约上的门店订单（TDD-美业结账改走零售门店订单 规则 9）。 */
    public static final String ONLINE = "ONLINE";
    /** 到店付：现在的行为。 */
    public static final String AT_STORE = "AT_STORE";

    public CreateMyAppointmentReq {
        if ((previewNo == null || previewNo.isBlank() || previewNo.length() > 32)
                || (sourceRefs != null && sourceRefs.size() > 50)
                || (consentRef != null && consentRef.length() > 128)
                || (payTiming != null && !ONLINE.equals(payTiming) && !AT_STORE.equals(payTiming))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        sourceRefs = sourceRefs == null ? List.of() : List.copyOf(sourceRefs);
        payTiming = payTiming == null ? AT_STORE : payTiming;
    }

    /** 到店付（原来的请求形状）。 */
    public CreateMyAppointmentReq(String previewNo, List<String> sourceRefs, String consentRef) {
        this(previewNo, sourceRefs, consentRef, null);
    }

    public boolean online() {
        return ONLINE.equals(payTiming);
    }
}

package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 一张服务售后（TDD-美业售后与按量退）。金额都是最小货币单位，没有看订单或处理售后的权限、也不是自己提的为空。
 *
 * @param revision      批准、不批、重试、已补做时带回的版本
 * @param refundMinor   同意退的；还没批准为 0
 * @param refundedMinor 实际已退的
 * @param failureCode   没退成的原因码
 * @param closeReason   没退成之后不再处理的原因；{@code CLOSED} 而这里为空的是没批
 * @param mine          当前登录的人自己提的（不能自己批）
 * @param canHandle     当前登录的人能不能批准、重试
 * @param approval      审批结果；{@code status} 为 PENDING 待批、APPROVED 已批准、REJECTED 没批。只有详情有，列表为空
 * @param images        列表里只有素材键，详情才带临时可看的地址
 * @param redoAppointmentNo 补做排的预约；没排过，或那笔没做成、可以重排的为空
 * @param refundLegs    退款各笔怎么退，只有详情有
 */
public record ServiceAftersaleVO(
        String aftersaleNo,
        long revision,
        String workOrderNo,
        String taskNo,
        String skuNo,
        BigDecimal qty,
        BigDecimal doneQty,
        String storeOrderNo,
        String handling,
        String status,
        String reason,
        List<Image> images,
        String currency,
        Long appliedMinor,
        Long refundMinor,
        Long refundedMinor,
        String failureCode,
        String closeReason,
        Instant appliedAt,
        boolean mine,
        boolean canHandle,
        Approval approval,
        List<RefundLeg> refundLegs,
        Instant redoneAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String redoAppointmentNo) {
    /** 处理方式：退款。 */
    public static final String REFUND = "REFUND";
    /** 处理方式：补做。 */
    public static final String REDO = "REDO";

    public ServiceAftersaleVO {
        images = List.copyOf(images);
        refundLegs = List.copyOf(refundLegs);
    }

    /** @param url 十分钟内能看；拿不到时为空 */
    public record Image(String assetKey, String url) {}

    /** @param comment 没批的原因 */
    public record Approval(String status, Instant decidedAt, String comment) {}

    /**
     * 退款按原来的收款分成几笔，一笔一条。
     *
     * @param outcome         零售的结果：CASH_TO_RETURN 请退现金、TERMINAL_REQUIRED 到刷卡机退、PROCESSING、SUCCEEDED、FAILED
     * @param payOrderNo      退的是哪一笔收款
     * @param refundAttemptNo 刷卡退款的申请号，用它接着做，不要另建一笔；不是刷卡的、暂时拿不到的为空
     * @param attemptStatus   申请走到哪一步，词见 {@code IndustryTerminalRefundPort}；没有申请号时为空
     */
    public record RefundLeg(String kind, String paymentMethod, long amountMinor, String outcome,
            @JsonInclude(JsonInclude.Include.NON_NULL) String payOrderNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String refundAttemptNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String attemptStatus) {}
}

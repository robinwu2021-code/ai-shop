package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * A null arrangementRevision denotes preserved legacy data without a verified current arrangement.
 *
 * <p>{@code customer} 起的几项只给商家（清单与详情）；顾客自己的详情里只有 {@code workOrderNo}，其余为空。
 *
 * @param customer        没有顾客资料权限、或没登记过顾客的为空，是哪一种看 {@code customerState}
 * @param items           当前安排的每一项，含到店后加的；作废的不在里面
 * @param workOrderNo     这笔预约的服务单；还没开单、或作废了为空
 * @param workOrderStatus 服务单状态（OPEN / IN_SERVICE / FINISHED / CLOSED）；还没开单为空
 * @param paymentState    {@link #UNPAID} 等三种；已取消、爽约、没排定的，或查不出来的为空。
 *                        「待关单」就是 FINISHED 且 {@link #PAID}
 * @param customerState   {@link #REGISTERED} 等三种；是 {@link #REGISTERED} 而 {@code customer} 为空的是暂时读不到
 * @param aftersaleNo     这笔预约是给哪条售后免费补做的；不是为空
 * @param onlinePaymentState 顾客线上付那张单的进度，词同 {@link AppointmentPaymentVO#tradeState()}；没有为空
 */
public record AppointmentSummaryVO(String appointmentNo, String storeNo, long revision, String status,
        OffsetDateTime startAt, OffsetDateTime endAt, Long arrangementRevision,
        @JsonInclude(JsonInclude.Include.NON_NULL) CustomerBriefVO customer,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Item> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) String workOrderNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String workOrderStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL) String paymentState,
        @JsonInclude(JsonInclude.Include.NON_NULL) String customerState,
        @JsonInclude(JsonInclude.Include.NON_NULL) String onlinePaymentState,
        @JsonInclude(JsonInclude.Include.NON_NULL) String aftersaleNo) {
    /** 一项都没付。 */
    public static final String UNPAID = "UNPAID";
    /** 付了一部分。 */
    public static final String PARTLY_PAID = "PARTLY_PAID";
    /** 该收的都收齐了；整单退掉的也算结清。 */
    public static final String PAID = "PAID";

    /** 登记了顾客，看得到。 */
    public static final String REGISTERED = "REGISTERED";
    /** 没登记过顾客；有没有权限都这么说，登记了才谈得上看。 */
    public static final String UNREGISTERED = "UNREGISTERED";
    /** 登记了，当前的人没有顾客资料权限。 */
    public static final String NO_PERMISSION = "NO_PERMISSION";

    public AppointmentSummaryVO(String appointmentNo, String storeNo, long revision, String status,
            OffsetDateTime startAt, OffsetDateTime endAt, Long arrangementRevision) {
        this(appointmentNo, storeNo, revision, status, startAt, endAt, arrangementRevision, null, null, null, null,
                null, null, null, null);
    }

    /**
     * @param serviceName 项目名；暂时查不到为空
     * @param staff       做这一项的技师；还没派为空表
     * @param requestedStaff 这一项顾客指定的技师；没指定为空
     */
    public record Item(String appointmentItemNo, String skuNo, String goodsNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String serviceName, List<Staff> staff, OffsetDateTime startAt,
            OffsetDateTime endAt, @JsonInclude(JsonInclude.Include.NON_NULL) Staff requestedStaff) { }

    /** @param name 已不在本店任职、或暂时查不到为空 */
    public record Staff(String personnelNo, @JsonInclude(JsonInclude.Include.NON_NULL) String name) { }
}

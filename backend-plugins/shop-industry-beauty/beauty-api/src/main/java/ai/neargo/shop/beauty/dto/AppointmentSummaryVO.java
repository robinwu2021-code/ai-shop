package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * A null arrangementRevision denotes preserved legacy data without a verified current arrangement.
 *
 * <p>{@code customer} 起的几项只有商家的预约清单给；详情里为空，那里已有各自的字段。
 *
 * @param customer        没有顾客资料权限、或没登记过顾客的为空
 * @param items           当前安排的每一项，含到店后加的；作废的不在里面
 * @param workOrderStatus 服务单状态（OPEN / IN_SERVICE / FINISHED / CLOSED）；还没开单为空
 * @param paymentState    {@link #UNPAID} 等三种；已取消、爽约、没排定的，或查不出来的为空。
 *                        「待关单」就是 FINISHED 且 {@link #PAID}
 */
public record AppointmentSummaryVO(String appointmentNo, String storeNo, long revision, String status,
        OffsetDateTime startAt, OffsetDateTime endAt, Long arrangementRevision,
        @JsonInclude(JsonInclude.Include.NON_NULL) CustomerBriefVO customer,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<Item> items,
        @JsonInclude(JsonInclude.Include.NON_NULL) String workOrderNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String workOrderStatus,
        @JsonInclude(JsonInclude.Include.NON_NULL) String paymentState) {
    /** 一项都没付。 */
    public static final String UNPAID = "UNPAID";
    /** 付了一部分。 */
    public static final String PARTLY_PAID = "PARTLY_PAID";
    /** 该收的都收齐了；整单退掉的也算结清。 */
    public static final String PAID = "PAID";

    public AppointmentSummaryVO(String appointmentNo, String storeNo, long revision, String status,
            OffsetDateTime startAt, OffsetDateTime endAt, Long arrangementRevision) {
        this(appointmentNo, storeNo, revision, status, startAt, endAt, arrangementRevision, null, null, null, null,
                null);
    }

    /**
     * @param serviceName 项目名；暂时查不到为空
     * @param staff       做这一项的技师；还没派为空表
     */
    public record Item(String appointmentItemNo, String skuNo, String goodsNo,
            @JsonInclude(JsonInclude.Include.NON_NULL) String serviceName, List<Staff> staff, OffsetDateTime startAt,
            OffsetDateTime endAt) { }

    /** @param name 已不在本店任职、或暂时查不到为空 */
    public record Staff(String personnelNo, @JsonInclude(JsonInclude.Include.NON_NULL) String name) { }
}

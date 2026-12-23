package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;


/**
 * One sequential service instance (qty=1), retaining observed master revisions and actual quoted facts.
 * Master revisions do not version campaign/store price overlays. Times expose padding between instances.
 *
 * @param requestedPersonnelNo 这一次在这一项上说的顾客指定；生效的指定以预约明细行为准
 */
public record AppointmentPlanItemVO(String appointmentItemNo, String skuNo, String goodsNo, String
        definitionVersionNo, int qty, long priceMinor, int durationMin, OffsetDateTime serviceStartAt,
        OffsetDateTime serviceEndAt, Long goodsRevision, Long skuRevision,
        @JsonInclude(JsonInclude.Include.NON_NULL) String requestedPersonnelNo) {
    public AppointmentPlanItemVO(String appointmentItemNo, String skuNo, String goodsNo, String definitionVersionNo,
            int qty, long priceMinor, int durationMin, OffsetDateTime serviceStartAt, OffsetDateTime serviceEndAt,
            Long goodsRevision, Long skuRevision) {
        this(appointmentItemNo, skuNo, goodsNo, definitionVersionNo, qty, priceMinor, durationMin, serviceStartAt,
                serviceEndAt, goodsRevision, skuRevision, null);
    }
}

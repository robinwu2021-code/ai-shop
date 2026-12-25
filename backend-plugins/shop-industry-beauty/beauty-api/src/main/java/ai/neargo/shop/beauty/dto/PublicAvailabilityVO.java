package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.time.OffsetDateTime;

/**
 * Public advisory search has the same 48-slot and 50-resource bounds as authenticated availability.
 * complete=false distinguishes bounded results from a definitive search; no capacity is reserved.
 *
 * @param reason 没有可约时间、又不是约满时的明细码，见 {@link AvailabilityVO}
 */
public record PublicAvailabilityVO(List<AppointmentPreviewVO> candidates, OffsetDateTime expiresAt, boolean
        complete, @JsonInclude(JsonInclude.Include.NON_NULL) String reason) { }

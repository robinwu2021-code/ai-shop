package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.time.OffsetDateTime;

/**
 * Advisory search over at most 48 slots and 50 resource candidates per slot.
 * complete=false means exhaustion cannot establish unavailability; only owner acceptance reserves capacity.
 *
 * @param reason 没有可约时间、又不是约满时的明细码：{@code OUTSIDE_SALE_HOURS} 这段时间都不在售卖时段内，
 *               {@code SERVICE_CHANGED} 查的途中项目改过，再查一次
 */
public record AvailabilityVO(List<AppointmentPreviewVO> candidates, OffsetDateTime expiresAt, boolean complete,
        @JsonInclude(JsonInclude.Include.NON_NULL) String reason) { }

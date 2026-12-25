package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param sort {@link AppointmentQuery#START_ASC} 按开始时间正序；不给就是倒序
 */
public record MyAppointmentQuery(OffsetDateTime from, OffsetDateTime to, String status, Integer page, Integer size,
        @Pattern(regexp = AppointmentQuery.START_ASC) String sort) { }

package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Pattern;
import java.time.OffsetDateTime;

/**
 * Appointment protocol projection; resource evidence stays on trusted server links.
 *
 * @param sort {@link #START_ASC} 按开始时间正序；不给就是倒序
 */
public record AppointmentQuery(String storeNo, OffsetDateTime from, OffsetDateTime to, String status, String
        personnelNo, Integer page, Integer size, String assignmentState, @Pattern(regexp = START_ASC) String sort) {
    public static final String START_ASC = "START_ASC";
}

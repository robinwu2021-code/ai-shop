package ai.neargo.shop.beauty.booking.mapper;

import java.time.LocalDateTime;

/** 还没开工的预约占着的一段：预约自己的起止，加上某一项服务在某个资源上的起止。列序即构造参数序。 */
public record HeldSpanRow(String appointmentNo, String workOrderNo, String status, LocalDateTime appointmentStartAt,
        LocalDateTime appointmentEndAt, String resourceNo, String personnelNo, LocalDateTime startAt,
        LocalDateTime endAt) {
}

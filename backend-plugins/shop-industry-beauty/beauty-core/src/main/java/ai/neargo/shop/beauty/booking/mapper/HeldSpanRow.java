package ai.neargo.shop.beauty.booking.mapper;

import java.time.LocalDateTime;

/** 还没开工的一项服务占着的一段：预约自己的起止，加上这一项在某个资源上的起止与份数。列序即构造参数序。 */
public record HeldSpanRow(String appointmentNo, String workOrderNo, String status, LocalDateTime appointmentStartAt,
        LocalDateTime appointmentEndAt, String resourceNo, String personnelNo, LocalDateTime startAt,
        LocalDateTime endAt, String skuNo, int qty) {
}

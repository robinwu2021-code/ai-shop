package ai.neargo.shop.beauty.booking.mapper;

import java.time.LocalDateTime;

/** 开了工的一项服务在某个资源上的一段；还没做完时没有 {@code actualEndAt}。列序即构造参数序。 */
public record UsedSpanRow(String appointmentNo, String workOrderNo, String resourceNo, String skuNo, int qty,
        LocalDateTime actualStartAt, LocalDateTime expectedEndAt, LocalDateTime actualEndAt) {
}

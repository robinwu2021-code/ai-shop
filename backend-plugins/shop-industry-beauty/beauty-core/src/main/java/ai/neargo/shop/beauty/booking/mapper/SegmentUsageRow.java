package ai.neargo.shop.beauty.booking.mapper;

import java.time.LocalDateTime;

/** 容量读：实际使用段（含清洁）连同所属占用的状态。列序即构造参数序。 */
public record SegmentUsageRow(String resourceNo, int qty, LocalDateTime actualStartAt, LocalDateTime actualEndAt,
        LocalDateTime expectedEndAt, LocalDateTime cleaningFrom, LocalDateTime cleaningCompletedAt, String holdNo,
        String bookingStatus) {
}

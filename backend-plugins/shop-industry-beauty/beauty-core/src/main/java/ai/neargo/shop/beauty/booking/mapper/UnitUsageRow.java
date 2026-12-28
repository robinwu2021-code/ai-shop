package ai.neargo.shop.beauty.booking.mapper;

import java.time.LocalDateTime;

/** 容量读：单元连同所属占用的状态（LEFT JOIN，占用缺失为空）。列序即构造参数序。 */
public record UnitUsageRow(String resourceNo, String bucketNo, LocalDateTime startAt, LocalDateTime endAt,
        String status, int qty, String holdNo, LocalDateTime releasedAt, LocalDateTime consumedAt,
        String bookingStatus, String storeNo, String sourceLineRef) {
}

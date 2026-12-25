package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 扫码后能看的服务单。
 *
 * @param accessUntil 最晚能看到什么时候；关单更早就到关单为止
 */
public record RedeemedWorkOrderVO(String workOrderNo, OffsetDateTime accessUntil) {}

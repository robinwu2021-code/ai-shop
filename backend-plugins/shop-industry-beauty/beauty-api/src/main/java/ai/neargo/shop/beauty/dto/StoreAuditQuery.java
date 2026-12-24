package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 查本店的操作记录（TDD-店内操作记录查询）。
 *
 * @param action 动作码，不给就是全部
 * @param refNo 服务单号、预约号或售后号，不给就不筛
 * @param from 含；不给是 {@code to} 之前 31 天
 * @param to 不含；不给是现在。两头最多隔 31 天
 */
public record StoreAuditQuery(String action, String refNo, OffsetDateTime from, OffsetDateTime to) {
}

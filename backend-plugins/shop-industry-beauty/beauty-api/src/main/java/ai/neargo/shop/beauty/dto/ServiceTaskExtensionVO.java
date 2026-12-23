package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 延长一项正在做的服务之前要看的（TDD-美业全店排程与超时）。技师没有看预约的权限，下一位只给时间。
 *
 * @param expectedEndAt 现在预计几点做完
 * @param overrun 已经过了预计时间
 * @param nextBookedAt 同一位技师或同一间房，下一位别的客人几点开始；四小时内没有为空
 */
public record ServiceTaskExtensionVO(OffsetDateTime expectedEndAt, boolean overrun, OffsetDateTime nextBookedAt) {}

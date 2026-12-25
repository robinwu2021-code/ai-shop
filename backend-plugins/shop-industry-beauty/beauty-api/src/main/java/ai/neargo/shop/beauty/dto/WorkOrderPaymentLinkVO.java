package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 服务单的付款链接；同一请求键、同一张单回同一条。
 *
 * @param payMinor 这条链接收多少
 * @param remainingMinor 付完这一张，还剩多少要付
 */
public record WorkOrderPaymentLinkVO(String storeOrderNo, String payUrl, OffsetDateTime expireAt, long payMinor,
        long remainingMinor) {}

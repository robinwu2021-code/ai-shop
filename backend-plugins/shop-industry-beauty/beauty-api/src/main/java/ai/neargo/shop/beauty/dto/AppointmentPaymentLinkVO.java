package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/** 预约门店订单的 near-pay 付款链接（TDD-美业结账改走零售门店订单 AC13）；同一请求键回同一条。 */
public record AppointmentPaymentLinkVO(String storeOrderNo, String payUrl, OffsetDateTime expireAt) {}

package ai.neargo.shop.beauty.dto;

import java.time.OffsetDateTime;

/**
 * 接待异常清单的一行。
 *
 * @param kind              出了什么事，词同 {@link ReceptionExceptionReq}
 * @param proposal          登记的人想怎么办，词同上
 * @param reason            登记时写的原因，只给店里看
 * @param appointmentStatus 那笔预约此刻的状态
 */
public record ReceptionExceptionItemVO(ReceptionExceptionVO exception, String kind, String proposal, String reason,
        String createdBy, OffsetDateTime createdAt, String appointmentStatus) {}

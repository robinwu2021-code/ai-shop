package ai.neargo.shop.realtime.core.inbox;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/** 实时通知收件箱（{@code rt_inbox}，TDD-实时通知模块SSE §2.5）：MESSAGE 类的至少一次。 */
@Getter
@Setter
@TableName("rt_inbox")
public class RtInbox extends BaseEntity {
    private String inboxNo;
    private String noticeId;
    /** 同一通知同一目标只一行：{@code DEVICE:<no>}、{@code USER:<no>}、{@code STATION:<no>}、{@code ANY}、{@code STORE}（模板）、{@code RECV:<收件人>} */
    private String targetKey;
    private String bizCode;
    private String entityNo;
    private String storeNo;
    /** {@code DEVICE}、{@code USER}、{@code STATION}、{@code STORE_ANY}、{@code STORE}（模板，不直接推）、{@code RECEIVER}（模板展开的一份） */
    private String targetKind;
    private String targetRef;
    /** 只投这些端，逗号分隔；空 = 该业务允许的全部端 */
    private String clientCodes;
    private String payload;
    private String level;
    private LocalDateTime occurredAt;
    /** {@code PENDING} → {@code DELIVERED} → {@code ACKED} / {@code EXPIRED} */
    private String status;
    private String deliveredTo;
    private LocalDateTime leaseUntil;
    private Integer attempts;
    private String result;
    private LocalDateTime ackedAt;
    private LocalDateTime expiresAt;
}

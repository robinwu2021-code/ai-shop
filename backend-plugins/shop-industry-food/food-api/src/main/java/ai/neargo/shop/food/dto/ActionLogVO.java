package ai.neargo.shop.food.dto;

import java.time.Instant;

/**
 * Dining reception contract; monetary authority remains outside this resource.
 *
 * @param unpaidMinor 作废帐单时没收的钱（最小货币单位）；其他动作为空
 */
public record ActionLogVO(String actionNo, String action, String actorRef, Instant occurredAt, String reason,
        Long unpaidMinor, String currency) {}

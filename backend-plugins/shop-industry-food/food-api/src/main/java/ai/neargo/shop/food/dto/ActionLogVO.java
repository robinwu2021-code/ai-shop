package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Dining reception contract; monetary authority remains outside this resource.
 *
 * @param unpaidMinor 作废帐单时没收的钱（最小货币单位）；其他动作为空
 * @param feesUnknown 作废时整桌附加费算不出来，{@code unpaidMinor} 只有菜钱；其余不带
 */
public record ActionLogVO(String actionNo, String action, String actorRef, Instant occurredAt, String reason,
        Long unpaidMinor, String currency,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean feesUnknown) {}

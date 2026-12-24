package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 帐单作废的结果。
 *
 * @param unpaidMinor 作废时没收的钱（最小货币单位）；没有欠款为 0
 * @param currency    没有欠款时可空
 * @param feesUnknown 整桌附加费算不出来，{@code unpaidMinor} 只有菜钱；算得出来时不带
 */
public record CheckCancelVO(String checkNo, long version, String operationNo, long unpaidMinor, String currency,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean feesUnknown) {
}

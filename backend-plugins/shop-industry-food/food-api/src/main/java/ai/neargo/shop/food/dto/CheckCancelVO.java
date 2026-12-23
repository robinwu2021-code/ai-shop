package ai.neargo.shop.food.dto;

/**
 * 帐单作废的结果。
 *
 * @param unpaidMinor 作废时没收的钱（最小货币单位）；没有欠款为 0
 * @param currency    没有欠款时可空
 */
public record CheckCancelVO(String checkNo, long version, String operationNo, long unpaidMinor, String currency) {
}

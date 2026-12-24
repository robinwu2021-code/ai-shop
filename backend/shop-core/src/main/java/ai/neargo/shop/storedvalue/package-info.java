/**
 * 会员储值：方案、充值、余额、付款、退回（TDD-会员储值账本迁入会员营销库）。
 *
 * <p>{@code sv_*} 只有本包能读写。真钱在门店交易库，经 {@code spi.trade.StoredValueTenderPort} 记；
 * 交易侧退款经 {@code spi.marketing.StoredValueReturnPort} 把余额加回来。
 *
 * <p>金额是最小货币单位，时间存 UTC。余额和冻结都不小于 0，冻结不大于余额，账户 = 各批之和 = 凭证净额。
 */
package ai.neargo.shop.storedvalue;

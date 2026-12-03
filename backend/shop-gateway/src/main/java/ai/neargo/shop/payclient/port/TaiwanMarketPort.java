package ai.neargo.shop.payclient.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.pay.MarketPort;

import java.util.List;
import java.util.Optional;

/**
 * 独立支付形态下的市场：固定台湾（用户 2026-12-03：「暂不考虑市场，默认台湾」）。
 *
 * <p>市场主数据 {@code sys_market} 在支付库，主应用不再连它；near-pay 也还没有市场接口。于是这里给一份固定的台湾市场，
 * 数值取自代码里的种子（V294__sys_market.sql：TWD、2 位小数、Asia/Taipei、展示汇率 4.4），并视为已启用。
 *
 * <p><b>任何非空市场码都按台湾回答</b>，回出来的 {@code market} 也是 {@code TW}：存量商家、门店、SKU 上的市场码
 * 未必是 TW（种子默认 CN），按码查不到会让定价、下单、储值一路报「市场不可用」。这是「默认台湾」的本意，
 * 也意味着本形态下币种一律 TWD。空码仍回空（调用方据此判「没有市场」）。改汇率与启停不提供。
 */
public class TaiwanMarketPort implements MarketPort {

    static final MarketBrief TAIWAN = new MarketBrief("TW", "中国台湾", "TWD", 2, "Asia/Taipei", 4.4, true);

    @Override
    public List<MarketBrief> all() {
        return List.of(TAIWAN);
    }

    @Override
    public Optional<MarketBrief> find(String market) {
        return market == null || market.isBlank() ? Optional.empty() : Optional.of(TAIWAN);
    }

    @Override
    public void saveRate(String market, double displayRate, boolean enabled, String operatorNo) {
        throw BizException.of(ErrorCode.PAY_STANDALONE_UNAVAILABLE, "市场汇率与启停");
    }
}

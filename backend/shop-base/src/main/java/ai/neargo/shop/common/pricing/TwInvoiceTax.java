package ai.neargo.shop.common.pricing;

import ai.neargo.shop.common.CashStepPolicy;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * 台湾营业税怎么从含税价里拆出来（TDD-试算与报价统一 §3.5）：一张单的应税合计只算一次，税额四舍五入到元
 * （营业税法第 14 条第 1 项）。试算与开票都调 {@link #taxIn}，报价上的税额才会等于发票上的税额。
 */
public final class TwInvoiceTax {
    /** 按整张单算到元。报价里冻结的税设置写着这个名字；没写名字的是以前的报价和其他地区，每个发票行各算一次、算到分 */
    public static final String ALGORITHM = "TW_INVOICE_HALF_UP_V1";
    /** 门店主体登记的市场是它，就按台湾规定算 */
    public static final String MARKET = "TW";
    /** 一般税额的税率 5% */
    public static final int RATE_BP = 500;
    static final String CURRENCY = "TWD";
    /** 一元是多少最小单位；试算只收库里两位小数的币种（{@code PricingMarketPolicy}） */
    static final long DOLLAR = CashStepPolicy.step(CURRENCY, 2);

    private TwInvoiceTax() {}

    /** 台湾门店只能标含税价（营业税法第 32 条第 2 项）；税率 5%，或 0（免用统一发票的小规模营业人） */
    public static boolean accepts(int rateBp, PriceTaxMode mode) {
        return mode == PriceTaxMode.INCLUSIVE && (rateBp == RATE_BP || rateBp == 0);
    }

    /**
     * 含税合计里的税额，四舍五入到 {@code dollar}。合计是整元时与「合计 − 四舍五入(合计 ÷ 1.05)」相等。
     *
     * @param dollar 一元是多少个 {@code gross} 的单位：金额按元传就是 1
     */
    public static long taxIn(long gross, int rateBp, long dollar) {
        return BigDecimal.valueOf(gross).multiply(BigDecimal.valueOf(rateBp))
                .divide(BigDecimal.valueOf(10_000L + rateBp).multiply(BigDecimal.valueOf(dollar)), 0, RoundingMode.HALF_UP)
                .longValueExact() * dollar;
    }
}

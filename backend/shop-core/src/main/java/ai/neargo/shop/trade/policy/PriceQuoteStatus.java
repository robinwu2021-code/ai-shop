package ai.neargo.shop.trade.policy;

/**
 * {@code ord_price_quote.status} 的存储取值（设计 DDL：ACTIVE、CONSUMED、SUPERSEDED、EXPIRED）。
 * 对外 {@code QuoteVO.status} 仍是 READY / EXPIRED / SUPERSEDED，换算只在 {@code PriceQuoteServiceImpl}。
 */
public final class PriceQuoteStatus {
    private PriceQuoteStatus() {}

    public static final String ACTIVE = "ACTIVE";
    public static final String CONSUMED = "CONSUMED";
    public static final String SUPERSEDED = "SUPERSEDED";

    /** 对外视图里「可用（含已留用）」的取值。 */
    public static final String READY = "READY";
    public static final String EXPIRED = "EXPIRED";
}

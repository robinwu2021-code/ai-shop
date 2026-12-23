package ai.neargo.shop.trade.order.aftersale;

import ai.neargo.shop.idem.IdempotencyScope;
import ai.neargo.shop.spi.product.StockPort.SkuQty;
import ai.neargo.shop.trade.mapper.StoreOrderRefundMapper;
import ai.neargo.shop.trade.order.refund.model.RefundPlan;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

/**
 * 一张售后定下来的退款方案，同意那一刻冻结。
 *
 * @param payGroupNo   合并付款单号；柜台单没有
 * @param cashMinor    实际退的现金；台币只到元
 * @param restoreNeeds 要归还的库存；空 = 不还
 */
public record AfterSaleRefundPlan(String payGroupNo, RefundPlan plan, long cashMinor, List<SkuQty> restoreNeeds,
        String stockAuthority) {

    private static final String PREFIX = "ASR-";
    private static final int HASH_LENGTH = 29;

    static String planNo(String afterSaleNo) {
        return PREFIX + afterSaleNo;
    }

    /** 第几次退款的退款号：同一次重算还是同一个 */
    static String refundNo(String afterSaleNo, int attempt) {
        return StoreOrderRefundMapper.PREFIX + IdempotencyScope
                .requestHash("AFTER_SALE", afterSaleNo, String.valueOf(attempt))
                .substring(0, HASH_LENGTH).toUpperCase(Locale.ROOT);
    }

    static List<String> refundNos(String afterSaleNo, int attempts) {
        return IntStream.rangeClosed(1, attempts).mapToObj(n -> refundNo(afterSaleNo, n)).toList();
    }
}

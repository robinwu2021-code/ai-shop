package ai.neargo.shop.trade.service.impl;

import ai.neargo.shop.common.codec.Digests;
import ai.neargo.shop.store.entity.OrdTerminalPayment;
import ai.neargo.shop.trade.service.CollectionEntry;
import java.util.Collection;

/**
 * 一笔收款尝试收的是哪一份（TDD-餐饮分账收款 §2）。
 *
 * <p>份额号是收款请求的一部分，并在请求体摘要 {@code request_sha256} 里；要知道是哪一份，就用方案的每个份额号重算摘要来比。
 * 没有份额号时摘要与加份额之前逐字相同，已落库的尝试照常重放。
 */
final class CollectionShares {

    private CollectionShares() {
    }

    /** 收款码、付款链接的请求摘要 */
    static String collectDigest(String entry, long amountMinor, String currency, String shareNo) {
        return Digests.sha256Hex(entry + "|" + amountMinor + "|" + currency + suffix(shareNo));
    }

    /** 指定终端收款的请求摘要；{@code amountMinor} 按请求原样，没给就是空 */
    static String terminalDigest(String terminalNo, Long amountMinor, String currency, String productCode,
            String shareNo) {
        return Digests.sha256Hex(terminalNo + "|" + (amountMinor == null ? "" : amountMinor) + "|"
                + currency + "|" + productCode + suffix(shareNo));
    }

    /** 这笔尝试收的是 {@code shareNos} 里的哪一份；不是按份收的返回 null */
    static String shareOf(OrdTerminalPayment row, Collection<String> shareNos) {
        return shareNos.stream().filter(no -> matches(row, no)).findFirst().orElse(null);
    }

    /** 这笔尝试是不是收这一份的；{@code shareNo} 为 null = 是不是没按份收 */
    static boolean matches(OrdTerminalPayment row, String shareNo) {
        // 储值付款不按份收
        if (CollectionEntry.STORED_VALUE.equals(row.getEntry())) return shareNo == null;
        String digest = row.getRequestSha256();
        if (CollectionEntry.COLLECT.contains(row.getEntry())) {
            return collectDigest(row.getEntry(), row.getAmountMinor(), row.getCurrency(), shareNo).equals(digest);
        }
        String product = StoreTerminalPaymentServiceImpl.productCode(CollectionEntry.terminalMethod(row.getEntry()));
        // 发起时金额可以不给（= 应收），摘要按请求原样算，两种写法都要认
        return java.util.stream.Stream.of(row.getAmountMinor(), (Long) null).anyMatch(amount ->
                terminalDigest(row.getTerminalNo(), amount, row.getCurrency(), product, shareNo).equals(digest));
    }

    private static String suffix(String shareNo) {
        return shareNo == null ? "" : "|SHARE:" + shareNo;
    }
}

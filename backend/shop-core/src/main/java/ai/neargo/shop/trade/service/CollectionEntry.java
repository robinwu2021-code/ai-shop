package ai.neargo.shop.trade.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.settle.StoreTerminalPaymentPort;
import java.util.Set;

/**
 * 门店收款尝试的入口（{@code ord_terminal_payment.entry}，ADR-071）：终端两种、出码两种，四种共用同一张表、同一个占用键。
 * 「实际怎么付」看 {@code payment_method}，这里只记从哪里发起。
 */
public final class CollectionEntry {

    /** 终端读取：P3 刷卡，或店员扫顾客付款码（ADR-070 下同一入口） */
    public static final String TERMINAL_READER = "TERMINAL_READER";
    /** 终端出示钱包码，顾客在 near-pay H5 收银台付 */
    public static final String TERMINAL_WALLET_QR = "TERMINAL_WALLET_QR";
    /** 门店订单收款码 */
    public static final String COLLECT_QR = "COLLECT_QR";
    /** 门店订单付款链接 */
    public static final String COLLECT_LINK = "COLLECT_LINK";
    /** 顾客扫门店立牌，自己输金额付 */
    public static final String COLLECT_STANDEE = "COLLECT_STANDEE";

    /** 用储值余额付，等顾客本人确认；不经 near-pay */
    public static final String STORED_VALUE = "STORED_VALUE";

    public static final Set<String> TERMINAL = Set.of(TERMINAL_READER, TERMINAL_WALLET_QR);
    public static final Set<String> COLLECT = Set.of(COLLECT_QR, COLLECT_LINK, COLLECT_STANDEE);

    /** 出码的出示形式（{@code present_as}） */
    public static final String QR = "QR", LINK = "LINK", STANDEE = "STANDEE";

    /**
     * 收款尝试的发起人（{@code operator_no}）不是员工时记的标记：顾客扫立牌自己付、没有店员在场的付款链接
     */
    public static final String BY_STANDEE = "STANDEE", UNATTENDED = "SYSTEM";
    private static final Set<String> NOT_STAFF = Set.of(BY_STANDEE, UNATTENDED);

    /** 发起收款的店员；不是店员发起的为空 */
    public static String staffOf(String startedBy) {
        return startedBy == null || NOT_STAFF.contains(startedBy) ? null : startedBy;
    }

    private CollectionEntry() {
    }

    /** 终端建单的 {@code method}（06 号契约 §7.2）→ 入口 */
    public static String ofTerminalMethod(String method) {
        if (StoreTerminalPaymentPort.CARD.equals(method)) return TERMINAL_READER;
        if (StoreTerminalPaymentPort.WALLET_QR.equals(method)) return TERMINAL_WALLET_QR;
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }

    /** 入口 → 终端建单的 {@code method}；出码入口没有 */
    public static String terminalMethod(String entry) {
        return TERMINAL_WALLET_QR.equals(entry) ? StoreTerminalPaymentPort.WALLET_QR
                : TERMINAL_READER.equals(entry) ? StoreTerminalPaymentPort.CARD : null;
    }

    /** 出示形式 → 入口 */
    public static String ofPresentAs(String presentAs) {
        if (QR.equals(presentAs)) return COLLECT_QR;
        if (LINK.equals(presentAs)) return COLLECT_LINK;
        if (STANDEE.equals(presentAs)) return COLLECT_STANDEE;
        throw BizException.of(ErrorCode.BAD_REQUEST);
    }
}

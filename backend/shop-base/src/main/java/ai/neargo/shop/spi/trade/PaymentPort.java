package ai.neargo.shop.spi.trade;

import java.util.List;
import java.util.Optional;

/**
 * 收款（TDD-主干挂接端口 §2.7，T2）。与行业无关：{@code source}、{@code method} 是调用方传入的数据，基座只校验长度。
 *
 * <p>一次结账 = 一张支付单（{@code ord_order}）。先付单由 T1 开单时建好；后付的子订单在结账时由 {@link #open} 合成一张，
 * 线下收款为待当面收（{@code WAIT_OFFLINE_PAY}；D3 之前写的是短写 {@code TO_OFF_PAY}）。{@code open} 同时封存应付，之后 T1 不能再往这些子订单追加行。
 * 收款逐笔记在 {@code ord_payment}，{@link #settle} 在收齐时把支付单推到已付、子订单推到待履约或履约中。
 * 状态只经 {@code PaymentMachine}/{@code OrderMachine} 迁移（T7）。每次调用在交易库的一个事务里完成。
 */
public interface PaymentPort {

    /** 收款来源（{@code ord_payment.source}）中基座认得的两种；其他取值原样保存。 */
    String ONLINE = "ONLINE";
    String OFFLINE = "OFFLINE";

    /** 开支付单并封存应付。{@code operationNo} 是本次结账的幂等键；子订单已在同一张支付单上时直接返回它。 */
    Payable open(Open command);

    Optional<Payable> find(Scope scope, String orderNo);

    /** 记一笔已收到的钱。{@code requestKey} 在一张支付单内幂等；同键不同内容报 {@code CONFLICT}；不许超收。 */
    Payable record(Record command);

    /** 结清前作废一笔记错的收款（{@code REVERSED}）；已作废时重放。 */
    Payable reverse(Reverse command);

    /** 收齐后结清：支付单 → 已付，子订单 → 待履约（含服务行的 → 履约中）。已付时重放。 */
    Payable settle(Settle command);

    record Scope(String tenantNo, String entityNo, String storeNo) {}

    record Open(Scope scope, String actorNo, String operationNo, boolean offline, String checkNo,
            List<String> subOrderNos, String payScene) {}

    record Record(Scope scope, String actorNo, String orderNo, String requestKey, String source, String method,
            long amountMinor, String payOrderNo, String tradeNo, String cashShiftNo, String note) {}

    record Reverse(Scope scope, String actorNo, String orderNo, String recordNo, String reason) {}

    record Settle(Scope scope, String actorNo, String orderNo, long expectedVersion) {}

    record Payable(String orderNo, String status, String currency, long payAmountMinor, long paidMinor, long version,
            List<SubOrder> subOrders, List<Receipt> receipts) {}

    record SubOrder(String subOrderNo, String status, long payAmountMinor) {}

    record Receipt(String recordNo, String source, String method, long amountMinor, String status) {}
}

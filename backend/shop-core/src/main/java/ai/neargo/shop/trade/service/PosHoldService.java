package ai.neargo.shop.trade.service;

import ai.neargo.shop.trade.service.StoreOrderService.CreateCmd;
import ai.neargo.shop.trade.service.StoreOrderService.Scope;
import ai.neargo.shop.trade.service.StoreOrderService.StoreSaleView;
import java.time.Instant;
import java.util.List;

public interface PosHoldService {
    record Counter(String entity, String store, String actor) {}
    record Item(String skuNo, int quantity, long unitPriceMinor) {}
    record Line(String skuNo, String title, int quantity, long unitPriceMinor) {}
    /**
     * @param expiresAt      整张挂单的失效时刻
     * @param leaseExpiresAt 当前认领的租约到期时刻；待取时为空
     * @param parkedBy       挂单的人的操作人号
     * @param parkedByName   挂单的人在店里的显示名；没填过为空
     * @param parkedAt       挂单的时刻
     * @param shortNo        挂单号末四位，给人对单用，不保证唯一；认领仍用 {@code holdNo}
     */
    record Ticket(String holdNo, String currency, long amountMinor, List<Line> lines, String status,
                  Instant expiresAt, Instant leaseExpiresAt, String parkedBy, String parkedByName, Instant parkedAt,
                  String shortNo) {}
    record Receipt(String storeOrderNo, String recordNo, long amountMinor) {}
    /** 某一次认领：{@code claimHash} 是令牌摘要。报价记着它，确认时据此认出还是不是同一次认领 */
    record Claim(String holdNo, String claimHash) {}
    record Claimed(Claim claim, List<Line> lines) {}

    Ticket park(Counter counter, String key, String currency, List<Item> items);
    List<Ticket> list(Counter counter);
    Ticket claim(Counter counter, String holdNo, String token);
    void release(Counter counter, String holdNo, String token);

    /** 按报价结账用：核对是本人还在租约内的认领，给出行。只读，不改挂单；对不上回 {@code CONFLICT}，原因见 {@link PosHoldRefusal} */
    Claimed claimed(Counter counter, String holdNo, String token, String currency);

    /**
     * 按报价建单，同一事务把挂单标成 {@link PosHoldStatus#ORDERED}；建单没成，挂单仍是已认领。
     * 一张挂单只成一张单：同一次认领、同一个 {@code clientOrderNo} 重发回原单，其余回 {@code CONFLICT}。
     */
    StoreSaleView order(Scope scope, Claim claim, CreateCmd cmd);

    /**
     * 旧路：按挂单时的价格建单并收现金，一次做完，带不了会员、活动、券。Pocket 现行版本在用；
     * 新接的走报价（{@link CounterQuoteService}），等 Pocket 都改完再删。
     */
    Receipt pay(Counter counter, String holdNo, String token, long amountMinor, String currency);
}

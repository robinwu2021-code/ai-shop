package ai.neargo.shop.spi.trade;

import java.time.Instant;
import java.util.Optional;

/**
 * 收银机断网时收了整桌的钱，联网补传时找回这桌还没结的帐：收款要记在结帐建的门店订单上，付清后才会关桌。
 * 由餐饮实现（嵌入部署）；没有实现时补传照旧另记一张单。
 */
public interface OfflineTableBillPort {

    /**
     * @param tableCode     桌台编码（收银机上的桌号）；没有编码的桌用桌台号
     * @param clientOrderNo 离线单号，重送时据此回同一张单
     * @param orderedAt     离线收款时间：这之后才开的桌是下一拨客人
     */
    record PaidTable(String entityNo, String storeNo, String operatorNo, String tableCode, String clientOrderNo,
            Instant orderedAt, String currency, long totalMinor) { }

    /** 这桌结帐建的门店订单号；空 = 对不上（桌已结或已换客人、金额不同、已收过一部分），由调用方另记一张单 */
    Optional<String> storeOrderOf(PaidTable paid);
}

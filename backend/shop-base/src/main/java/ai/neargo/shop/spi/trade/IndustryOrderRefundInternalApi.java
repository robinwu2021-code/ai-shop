package ai.neargo.shop.spi.trade;

import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Command;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Item;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.Release;
import ai.neargo.shop.spi.trade.IndustryOrderRefundPort.View;
import java.util.List;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 独立部署的行业服务经这里退款、放回库存（单号放请求体） */
public interface IndustryOrderRefundInternalApi {
    String ROOT = "/internal/trade/order-refunds";

    record Reference(String entityNo, String storeNo, String storeOrderNo, String refundNo) { }

    record StockRelease(String entityNo, String storeNo, String orderNo, String operationNo, List<Release> releases) { }

    record Waiver(String entityNo, String storeNo, String orderNo, String operatorNo, List<Release> waived) { }

    @PostExchange(ROOT + "/items") List<Item> items(@RequestBody Reference request);

    @PostExchange(ROOT + "/preview") View preview(@RequestBody Command command);

    @PostExchange(ROOT + "/refund") View refund(@RequestBody Command command);

    @PostExchange(ROOT + "/get") View get(@RequestBody Reference request);

    @PostExchange(ROOT + "/release-stock") void releaseStock(@RequestBody StockRelease request);

    @PostExchange(ROOT + "/waive") void waive(@RequestBody Waiver request);
}

package ai.neargo.shop.trade.service;

import ai.neargo.shop.spi.trade.IndustryStoreOrderPort.Closing;
import java.util.List;

/** 门店订单是怎么结束的：谁收清、每笔谁收、谁取消（零售-门店订单收款与取消记录只读接口）。只读。 */
public interface StoreOrderClosingService {

    /** 只认这家门店的单；还没付清也没取消的不在结果里。查询次数不随张数增长 */
    List<Closing> closings(String entityNo, String storeNo, List<String> storeOrderNos);
}

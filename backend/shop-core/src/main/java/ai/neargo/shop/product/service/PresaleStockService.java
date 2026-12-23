package ai.neargo.shop.product.service;

import ai.neargo.shop.spi.product.StockPort.SkuQty;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 以进销存服务为准时的预售占用（TDD-进销存为准时预售先入库再出库）。
 *
 * <p>一件预售对应 {@code prd_stock_lock} 里一行（{@code presale=1}），状态依次是：
 * LOCKED 下单占了预售额度；ALLOCATED 已付款，等货入库；CONFIRMED 货已入库，服务上替它占好了；RELEASED 取消或退款。
 */
public interface PresaleStockService {

    /**
     * @param open 预售还能卖几件；没开、已截单、不是商品所属门店都是 0
     * @param owed 已经卖出、货还没占到的件数：入库的货先归它们，线上现货要先扣掉这些
     */
    record Facts(int open, int owed) {
    }

    /**
     * 部分退款按原来的占法分开。
     *
     * @param onOrder   下单时就占了现货的
     * @param onArrival 预售且货已占好的；件数已减去入库前退掉的
     */
    record Split(List<SkuQty> onOrder, List<SkuQty> onArrival) {
    }

    /** 一件等货的预售：{@code orderNo} 是门店订单号 */
    record Waiting(long id, String orderNo, String storeNo, String skuNo, int qty) {
    }

    Facts facts(String storeNo, String skuNo);

    /** 占预售额度；有一件不够就抛 {@code StockPort.ShortageException}，由调用方的事务整单撤回 */
    void hold(String lockNo, String entityNo, List<SkuQty> items);

    /** 付清：开始等货 */
    void paid(String lockNo);

    /** 这张门店订单还有预售的货没入库 */
    boolean awaiting(String fulfillmentRef);

    /** 等货的行，先下单的在前 */
    List<Waiting> waitingFor(Collection<String> skuNos);

    List<Waiting> waitingOf(String fulfillmentRef);

    /** 货到了：锁住这一行，占货成功才转成已占好；{@code reserve} 抛错就保持等货。这一行已不在等货时什么都不做 */
    void receive(Waiting row, Consumer<Waiting> reserve);

    /** 这张门店订单里货已占好的预售 SKU */
    Set<String> receivedSkus(String fulfillmentRef);

    /** 整单退款：还在等货的退回预售额度 */
    void releaseWaiting(String fulfillmentRef);

    /** 部分退款：{@code targets} 是累计要退到的件数，重复调用不多退。等货的就地退回额度，其余按占法分开返回 */
    Split releaseTo(String fulfillmentRef, List<SkuQty> targets);
}

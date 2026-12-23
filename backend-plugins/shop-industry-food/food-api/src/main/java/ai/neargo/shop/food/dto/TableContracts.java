package ai.neargo.shop.food.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 桌面视图与推送连接（TDD-餐饮点餐事件与旁路 P3）。
 *
 * <p>视图只给摘要（编号、状态、版本），明细照旧走购物车、批次、结帐单各自的查询：顾客收到刷新信号后
 * 先拉这一份，看哪样变了再拉哪样，不必每次全量拉。
 */
public final class TableContracts {
    private TableContracts() {}

    /** 顾客的推送连接与桌面视图都只认这一项；会话凭证走 {@code X-Food-Session} 头。 */
    public record SessionReq(@NotBlank @Size(max = 32) String sessionNo) {}

    /** 会话核验通过后认出的桌与预点单；没开单时 {@code checkNo} 为空。 */
    public record TableAccessVO(String entityNo, String storeNo, String sessionNo, String checkNo, String tableNo) {}

    public record CartRef(String cartNo, long version) {}

    /**
     * @param amountMinor 下单时冻结的应收，最小货币单位；只有先付批次有，挂预点单的看结帐单
     * @param currency 上面金额的币种，没有金额时为空
     */
    public record BatchRef(String batchNo, String status, int lineCount, Long amountMinor, String currency) {}

    public record SettlementRef(String settlementNo, String status) {}

    /**
     * @param sessionCount 同一张预点单（没开单时同一张桌）上还有效的会话数
     * @param carts 这个会话看得到的、还开着的购物车：桌上共用的车，加上只挂在自己会话上的车
     * @param batches 这张预点单的批次；没开单的先付桌是同桌还在用餐的先付批次（待付的与已受理的）
     * @param settlement 正在收款或已付清的那一张；没有为空
     */
    public record TableViewVO(
            String tableNo,
            String tableLabel,
            String checkNo,
            String checkStatus,
            Long checkVersion,
            int sessionCount,
            List<CartRef> carts,
            List<BatchRef> batches,
            SettlementRef settlement) {
        public TableViewVO {
            carts = carts == null ? List.of() : List.copyOf(carts);
            batches = batches == null ? List.of() : List.copyOf(batches);
        }
    }
}

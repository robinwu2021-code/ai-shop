package ai.neargo.shop.spi.product;

import ai.neargo.shop.common.ErrorCode;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * 门店给一个 SKU 设的临时停售与限量（TDD-限量与临时停售 §2.3）。四条建单路径都在写单的事务里登记一次，
 * 停售的拒、限量不够的拒，扣数与写单同进退。
 *
 * <p>停售回 {@code GOODS_SALE_PAUSED}，限量不足回 {@code GOODS_SALE_LIMIT_SHORT}，都带商品名，后者带剩余数。几件都卖不了时，
 * 错误码与文案说第一件（停售在前），{@code data.unsellable} 列全（TDD-收银读端补字段与小修 §2.9）。
 */
public interface SaleRestrictionPort {

    /** 被拒时错误 {@code data} 里的键：全部卖不了的商品，{@link Unsellable} 的列表 */
    String UNSELLABLE = "unsellable";

    /** 登记一张门店订单卖了什么；必须在写单的事务里调 */
    void sell(Sale sale);

    /** 只读检查：此刻停售或限量不够就抛，与 {@link #sell} 同一个判断，不占限量。柜台试算、渠道单在答应之前用 */
    void requireSellable(String storeNo, List<Line> lines);

    /** 没付款就取消的单，把占的限量还回去；重复调用不重复还 */
    void release(String storeOrderNo);

    /** 本店这些 SKU 此刻的停售与限量；没设的不在结果里 */
    Map<String, State> states(String storeNo, Collection<String> skuNos);

    /**
     * @param storeNo 哪家店卖的；空 = 没有落到店，规则按店设，这张单不受限
     * @param soldAt  成交时刻：停售与限量按这一刻判；离线单是当时，不是上传时
     */
    record Sale(String entityNo, String storeNo, String storeOrderNo, Instant soldAt, List<Line> lines) {

        /** 还没成交，每一行都拦得住 */
        public static Sale enforced(String entityNo, String storeNo, String storeOrderNo, List<Line> lines) {
            return new Sale(entityNo, storeNo, storeOrderNo, Instant.now(), lines);
        }

        /** 已经成交，每一行都只计数 */
        public static Sale counted(String entityNo, String storeNo, String storeOrderNo, Instant soldAt,
                                   List<Line> lines) {
            return new Sale(entityNo, storeNo, storeOrderNo, soldAt, lines.stream().map(Line::counted).toList());
        }
    }

    /**
     * @param qty     几件；称重的按一件
     * @param enforce 真 = 停售、不够就拒；假 = 已经给出去了（离线卖的、做完的服务），只计数，可以超过限量
     */
    record Line(String skuNo, String title, int qty, boolean enforce) {

        public Line(String skuNo, String title, int qty) {
            this(skuNo, title, qty, true);
        }

        Line counted() {
            return new Line(skuNo, title, qty, false);
        }
    }

    /**
     * @param pausedUntil 停到什么时候；没停售或没定到期时为空
     * @param left        限量还剩几件，卖超了也是 0；没设限量为空
     */
    record State(boolean paused, Instant pausedUntil, Integer left) {
    }

    /**
     * 一件卖不了的商品；同一 SKU 分成几行时合成一件，按合计件数判。
     *
     * @param reason 停售 {@code GOODS_SALE_PAUSED} / 限量不够 {@code GOODS_SALE_LIMIT_SHORT}；又停售又超限的只说停售
     * @param left   限量还能卖几件；停售时为空
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Unsellable(String skuNo, String title, ErrorCode reason, Integer left) {
    }
}

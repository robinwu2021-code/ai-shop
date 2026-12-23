package ai.neargo.shop.trade.delivery;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsTypes;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * 没人能交付的就不许卖（TDD-付清后按商品种类交接 §2.5）：每种商品能从哪条路卖，只在这一张表里写。
 *
 * <p>表里只回答「卖了有没有人交付」。卡还要另外问营销停没停售、要不要会员（{@code TimesCardSalePort}）。
 */
public final class SellableKinds {

    /** 订单从哪里来 */
    public enum Route {
        /** 顾客线上下单，含代客下单 */
        ONLINE,
        /** 柜台收银，含行业在门店开的销售单 */
        COUNTER,
        /** 收银机断网时卖的，事后补传 */
        OFFLINE,
        /** 行业带来源建单，交付的是货 */
        INDUSTRY_GOODS,
        /** 行业带来源建单，到店做服务 */
        INDUSTRY_SERVICE,
        /** 外部平台成交后接进来 */
        CHANNEL
    }

    private static final Set<Route> GOODS =
            EnumSet.of(Route.ONLINE, Route.COUNTER, Route.OFFLINE, Route.INDUSTRY_GOODS, Route.CHANNEL);

    private static final Map<String, Set<Route>> ROUTES = Map.of(
            GoodsTypes.NORMAL, GOODS,
            GoodsTypes.FRESH, GOODS,
            GoodsTypes.SERVICE, EnumSet.of(Route.ONLINE, Route.COUNTER, Route.OFFLINE, Route.INDUSTRY_SERVICE),
            // 卡付清后由营销发到会员名下；断网时没法开卡
            GoodsTypes.CARD, EnumSet.of(Route.ONLINE, Route.COUNTER),
            // 没有任何供货方
            GoodsTypes.VIRTUAL, EnumSet.noneOf(Route.class));

    /** 自行录入的行没有商品，也就没有种类：门店当面卖的东西，按实物处理。行业与渠道的单一定带商品，不适用 */
    private static final Set<Route> WITHOUT_KIND = EnumSet.of(Route.ONLINE, Route.COUNTER, Route.OFFLINE);

    private SellableKinds() {
    }

    /** 这种商品能不能从这条路卖；没登记的取值一律不能。 */
    public static boolean sellable(Route route, String goodsType) {
        return (goodsType == null || goodsType.isEmpty() ? WITHOUT_KIND
                : ROUTES.getOrDefault(goodsType, Set.of())).contains(route);
    }

    /** 不能卖就拒绝，并告诉对方是哪一件。 */
    public static void require(Route route, String goodsType, String title) {
        if (!sellable(route, goodsType)) {
            throw BizException.of(ErrorCode.GOODS_KIND_NOT_SELLABLE, title);
        }
    }

    static Set<String> registered() {
        return ROUTES.keySet();
    }
}

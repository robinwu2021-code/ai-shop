package ai.neargo.shop.trade.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.product.GoodsTypes;
import ai.neargo.shop.trade.delivery.SellableKinds.Route;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 没人能交付的就不许卖（TDD-付清后按商品种类交接 §2.5）：种类 × 来路一张表。 */
class SellableKindsTest {

    @Test
    @DisplayName("★★ 每种商品种类都有去处：新增种类没登记就红")
    void everyKindIsRegistered() throws IllegalAccessException {
        List<String> kinds = new ArrayList<>();
        for (Field field : GoodsTypes.class.getFields()) {
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
                kinds.add((String) field.get(null));
            }
        }
        assertThat(kinds).hasSizeGreaterThanOrEqualTo(5);
        assertThat(SellableKinds.registered()).containsExactlyInAnyOrderElementsOf(kinds);
    }

    @Test
    @DisplayName("★★ 实物哪条路都能卖；服务不进渠道单；卡不能离线卖、不进渠道和行业单；虚拟商品一律不卖")
    void table() {
        for (String goods : List.of(GoodsTypes.NORMAL, GoodsTypes.FRESH)) {
            assertThat(routes(goods)).as(goods).containsExactly(
                    Route.ONLINE, Route.COUNTER, Route.OFFLINE, Route.INDUSTRY_GOODS, Route.CHANNEL);
        }
        assertThat(routes(GoodsTypes.SERVICE))
                .containsExactly(Route.ONLINE, Route.COUNTER, Route.OFFLINE, Route.INDUSTRY_SERVICE);
        assertThat(routes(GoodsTypes.CARD)).containsExactly(Route.ONLINE, Route.COUNTER);
        assertThat(routes(GoodsTypes.VIRTUAL)).isEmpty();
    }

    @Test
    @DisplayName("★ 没有种类的行（自行录入）按实物卖，行业与渠道必须认得种类；不认得的取值一律拒绝")
    void kindMissingOrUnknown() {
        for (String missing : new String[] {null, ""}) {
            assertThat(routes(missing)).containsExactly(Route.ONLINE, Route.COUNTER, Route.OFFLINE);
        }
        assertThat(routes("LOTTERY")).isEmpty();
    }

    @Test
    @DisplayName("★ 拒绝时带上商品名，收银员知道是哪一件")
    void refusalNamesTheGoods() {
        SellableKinds.require(Route.COUNTER, GoodsTypes.SERVICE, "剪发");
        assertThatThrownBy(() -> SellableKinds.require(Route.COUNTER, GoodsTypes.VIRTUAL, "话费充值"))
                .isInstanceOfSatisfying(BizException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(ErrorCode.GOODS_KIND_NOT_SELLABLE);
                    assertThat(e.args()).containsExactly("话费充值");
                });
    }

    private static List<Route> routes(String goodsType) {
        return List.of(Route.values()).stream().filter(r -> SellableKinds.sellable(r, goodsType)).toList();
    }
}

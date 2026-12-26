package ai.neargo.shop.food.service.support;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import java.util.Map;

/** 取消开桌、作废帐单为什么被拒：错误码仍是冲突，原因放 {@code data.reason}（TDD-餐饮关台放台作废与改人数 §3）。只加不改。 */
public enum ClearRefusal {
    /** 有点菜还不知道送成没有，刚补查过也没结果 */
    ORDER_UNSETTLED,
    /** 别人动过这桌，刷新再来 */
    CHECK_CHANGED,
    /** 已经有菜，还有钱没收 */
    ORDERED,
    /** 购物车里还有没送的菜 */
    CART_NOT_EMPTY,
    /** 正在结帐，或收过钱 */
    CHECKOUT,
    /** 已经结束或放台 */
    CHECK_CLOSED,
    /** 整桌附加费算不出来 */
    FEES_UNKNOWN,
    /** 放题还没结束 */
    SERVICE_ACTIVE,
    /** 换桌、并桌还没做完 */
    TABLE_OPERATING;

    public BizException refused() {
        return new BizDetailedException(ErrorCode.CONFLICT, Map.of("reason", name()));
    }
}

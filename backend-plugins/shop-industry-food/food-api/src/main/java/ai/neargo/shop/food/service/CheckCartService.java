package ai.neargo.shop.food.service;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.CartAccess;
import ai.neargo.shop.food.dto.CartResultVO;
import ai.neargo.shop.food.dto.CartVersionReq;
import ai.neargo.shop.food.dto.CartVersionVO;
import ai.neargo.shop.food.dto.CreateCartReq;
import ai.neargo.shop.food.dto.CreateCustomerCartReq;
import ai.neargo.shop.food.dto.OperationResultVO;
import ai.neargo.shop.food.dto.ReplaceCartLineReq;

/** Draft ownership and CAS are independent of retail order, payment and stock transaction authority. */
public interface CheckCartService {
    CartResultVO createCart(String entity, String store, String actor, CreateCartReq req, String key);
    CartResultVO getCart(String entity, String store, String cart);
    /** Local placement authority joins the owning primary transaction and locks the live original check before its cart. */
    default void requireDiningRoomCart(String entity, String store, String cart) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
    /**
     * 关掉一张预点单名下还开着的购物车，返回关了几个。预点单放台后由协作服务在提交后调用；
     * 只动还开着的，可以重复调用。只有和预点单同进程的本地实现提供。
     */
    default int closeCheckCarts(String entity, String store, String check, String actor) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }
    /**
     * 送厨第一步：把车从「开着」锁成「提交中」，之后改车一律被拒，直到 {@link #closePlaced} 或 {@link #unlockPlacement}。
     * 版本号不变（批次冻结的是锁车时的版本）。同一个键重复调用算同一次送厨；别的键再来锁会冲突。
     * 下面四个都只有和下单同进程的本地实现提供。
     */
    default void lockForPlacement(String entity, String store, String cart, long version, String actor, String key) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 送厨受理后把车关掉；已经关了的再调一次无事发生。返回这次关了几辆（0 或 1）。 */
    default int closePlaced(String entity, String store, String cart, String actor) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 送厨没成（批次作废、取消）：把「提交中」的车退回「开着」。不在提交中的不动。 */
    default int unlockPlacement(String entity, String store, String cart, String actor) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * 送去零售之后又作废的：退回「开着」，版本加一。零售按车号加版本只认一次送单，版本不动的话，
     * 一样的菜再送会被拒。端上拿送单时的版本仍可以归档这辆车。
     */
    default int reopenPlacement(String entity, String store, String cart, String actor) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /**
     * 补做：停在「提交中」超过给定时刻的车，按它名下批次的情况收尾——已受理的关掉，还在途的不动，
     * 一个批次都没有的退回「开着」。返回处理了几辆。
     */
    default int settleStaleSubmissions(java.time.Instant before, int limit) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 先付桌车（TDD-餐饮先付堂食 §2.1）挂在哪张桌；别的车返回空。只读。 */
    default String prepayTable(String entity, String store, String cart) {
        return null;
    }

    /** 关掉这张桌没下单、或已下单没付的先付桌车，返回关了几辆；正在送厨的不动。只在餐饮服务内部用。 */
    default int closeTableCarts(String entity, String store, String tableNo, String operator) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 这张桌没下单的先付桌车里有几道菜；没有车是 0。{@code submitting} 为真时只看正在下单的车。只读。 */
    default long tableCartLines(String entity, String store, String tableNo, boolean submitting) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 先付换桌：原桌没下单的车改到新桌，新桌留下的车先关掉；原桌没有车就什么都不做。可以重复调。 */
    default void moveTableCart(String entity, String store, String fromTableNo, String toTableNo, String operator) {
        throw BizException.of(ErrorCode.PRICING_OWNER_UNSUPPORTED);
    }

    /** 顾客凭登录身份看自己的订单时，手上的扫码会话还有效就顺带续期；失效的不管。 */
    default void keepSession(CartAccess access) {
    }

    /** 本店有这张在用（ACTIVE）的桌：员工代客先付堂食选桌时核对（TDD-餐饮先付堂食 第 5 步）。只读。 */
    default boolean activeTable(String entity, String store, String tableNo) {
        return false;
    }

    CartVersionVO replaceLine(String entity, String store, String cart, String source, String actor,
            ReplaceCartLineReq req, String key);
    CartVersionVO archiveLine(String entity, String store, String cart, String source, String actor,
            CartVersionReq req, String key);
    OperationResultVO archiveCart(String entity, String store, String cart, String actor,
            CartVersionReq req, String key);
    CartResultVO customerCreateCart(String store, CartAccess access, CreateCustomerCartReq req, String key);
    CartResultVO customerGetCart(String cart, CartAccess access);
    CartVersionVO customerReplaceLine(String cart, String source, CartAccess access,
            ReplaceCartLineReq req, String key);
    CartVersionVO customerArchiveLine(String cart, String source, CartAccess access, CartVersionReq req, String key);
}

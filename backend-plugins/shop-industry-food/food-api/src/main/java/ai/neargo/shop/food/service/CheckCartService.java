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

package ai.neargo.shop.food.api;

import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizContextFilter;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;

/** Same trusted platform context and directory ownership guard as table configuration. */
public final class FoodBizStoreScope {
    private final StoreDirectoryPort stores;
    private final FoodRequestScopeValidator validator;
    public FoodBizStoreScope(StoreDirectoryPort stores,FoodRequestScopeValidator validator) {
        this.stores=stores;this.validator=validator;
    }
    public BizContext current(HttpServletRequest request) { return path(BizContext.current().currentStoreNo(),request); }
    /**
     * 新格式接口（路径不放编号，09-API设计 §0.6）：门店编号在请求体里，可以不传。
     * 不传就是当前门店（{@code X-Store-No}）；传了以传的为准，照常校验归属。
     */
    public BizContext body(String store,HttpServletRequest request) {
        return store==null||store.isBlank()?current(request):path(store,request);
    }
    public BizContext path(String store,HttpServletRequest request) {
        var context=BizContext.current();
        validator.requireStoreTarget(context.merchantNo(),context.currentStoreNo(),context.merchantNo(),store,
                request.getHeader(BizContextFilter.STORE_HEADER),context.storeNos());
        var card=stores.cards(List.of(store)).get(store);
        if(card==null) throw BizException.of(ErrorCode.NOT_FOUND);
        validator.requireStoreTarget(context.merchantNo(),context.currentStoreNo(),card.entityNo(),card.storeNo(),
                request.getHeader(BizContextFilter.STORE_HEADER),context.storeNos());
        return context;
    }

    /**
     * 开店前要先做好的设定（桌台、出品站、菜单、配方……），不传就是当前门店。
     *
     * <p>不要求门店在顾客看得到的目录里：待补证照的店查不到目录，但店主要能先把店设好，和商品设定一样。
     * 能进哪些门店以登录身份为准，主体被封的在那一步就进不来；目录里查得到时照样核对归属。
     * 开台、点单、收款不走这里。
     */
    public BizContext settings(String store,HttpServletRequest request) {
        var context=BizContext.current();
        String target=store==null||store.isBlank()?context.currentStoreNo():store;
        validator.requireStoreTarget(context.merchantNo(),context.currentStoreNo(),context.merchantNo(),target,
                request.getHeader(BizContextFilter.STORE_HEADER),context.storeNos());
        var card=stores.cards(List.of(target)).get(target);
        if(card!=null) validator.requireStoreTarget(context.merchantNo(),context.currentStoreNo(),card.entityNo(),
                card.storeNo(),request.getHeader(BizContextFilter.STORE_HEADER),context.storeNos());
        return context;
    }
}

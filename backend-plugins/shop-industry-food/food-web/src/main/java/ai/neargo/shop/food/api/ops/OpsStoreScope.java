package ai.neargo.shop.food.api.ops;

import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.ScopeDim;
import ai.neargo.shop.auth.SecurityUtils;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.StoreDirectoryPort;
import java.util.List;

/** 平台人员按「商家 + 门店」操作一家店：数据范围要含这个商家，门店也要真是它的。 */
final class OpsStoreScope {
    private OpsStoreScope() {
    }

    static void require(StoreDirectoryPort stores, String entityNo, String storeNo) {
        var user = SecurityUtils.currentUser().orElseThrow(() -> BizException.of(ErrorCode.FORBIDDEN));
        if (user.realm() != Realm.OPERATOR || entityNo == null || entityNo.isBlank()
                || storeNo == null || storeNo.isBlank()) throw BizException.of(ErrorCode.FORBIDDEN);
        DataScopeSpec scope = user.dataScope();
        if (scope == null || !scope.all() && scope.rules().stream().noneMatch(rule ->
                ScopeDim.MERCHANT.equals(rule.dim()) && rule.refs() != null && rule.refs().contains(entityNo)))
            throw BizException.of(ErrorCode.FORBIDDEN);
        var store = stores.cards(List.of(storeNo)).get(storeNo);
        if (store == null || !entityNo.equals(store.entityNo()) || !storeNo.equals(store.storeNo()))
            throw BizException.of(ErrorCode.FORBIDDEN);
    }
}

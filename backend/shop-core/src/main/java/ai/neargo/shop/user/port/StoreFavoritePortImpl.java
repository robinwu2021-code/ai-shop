package ai.neargo.shop.user.port;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.user.StoreFavoritePort;
import ai.neargo.shop.user.entity.UsrStoreFavorite;
import ai.neargo.shop.user.mapper.UserMappers.StoreFavoriteMapper;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class StoreFavoritePortImpl implements StoreFavoritePort {

    private final StoreFavoriteMapper favoriteMapper;

    public StoreFavoritePortImpl(StoreFavoriteMapper favoriteMapper) {
        this.favoriteMapper = favoriteMapper;
    }

    /**
     * <p><b>必须解域</b>：{@code mbr_favorite} 按 {@code SELF → user_no} 登记了数据域，
     * 不解的话名单里只剩「当前登录的那个人」。
     *
     * <p>这是一条<b>跨所有用户</b>的查询，
     * 其余收藏查询都按 {@code SecurityUtils.currentUserNo()} 过滤。
     * 谁顺手给它加一个 userNo 条件，上新通知就会只发给「当前登录的那个人」——
     * 而在 Outbox 投递线程里没有登录的人，于是一条都不发，零报错。
     * {@code NewGoodsNotifyFlowTest#followersVisibleRegardlessOfCaller} 钉着这一条。
     */
    @Override
    public List<String> followerUserNos(String merchantNo) {
        if (merchantNo == null || merchantNo.isBlank()) {
            return List.of();
        }
        return DataScopeContext.executeWithoutScope(() -> favoriteMapper.selectList(
                        StoreFavoriteMapper.storesOfEntity(merchantNo).select(UsrStoreFavorite::getUserNo)))
                .stream().map(UsrStoreFavorite::getUserNo).distinct().toList();
    }
}

package ai.neargo.shop.trade.port;

import ai.neargo.shop.common.BizKey;
import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.spi.trade.CartWritePort;
import ai.neargo.shop.trade.entity.OrdCartItem;
import ai.neargo.shop.trade.mapper.TradeMappers.CartItemMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Component;

@Component
public class CartWritePortImpl implements CartWritePort {

    private final CartItemMapper cartMapper;

    public CartWritePortImpl(CartItemMapper cartMapper) {
        this.cartMapper = cartMapper;
    }

    @Override
    public void add(String userNo, String goodsNo, String skuNo, int qty) {
        OrdCartItem existing = DataScopeContext.executeWithoutScope(() ->
                cartMapper.selectOne(Wrappers.<OrdCartItem>lambdaQuery()
                        .eq(OrdCartItem::getUserNo, userNo)
                        .eq(OrdCartItem::getSkuNo, skuNo).last("limit 1")));
        if (existing != null) {
            // 已在车里就累加：一键复购不该把用户手动加的数量冲掉
            existing.setQty(existing.getQty() + Math.max(qty, 1));
            DataScopeContext.executeWithoutScope(() -> cartMapper.updateById(existing));
            return;
        }
        OrdCartItem row = new OrdCartItem();
        row.setCartItemNo(BizKey.next(BizKey.CART_ITEM));
        row.setUserNo(userNo);
        row.setGoodsNo(goodsNo);
        row.setSkuNo(skuNo);
        row.setQty(Math.max(qty, 1));
        row.setSelected(true);
        DataScopeContext.executeWithoutScope(() -> cartMapper.insert(row));
    }
}

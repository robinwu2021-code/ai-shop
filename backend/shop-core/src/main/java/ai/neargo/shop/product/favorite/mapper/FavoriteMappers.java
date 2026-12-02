package ai.neargo.shop.product.favorite.mapper;

import ai.neargo.shop.common.config.MemberMarketingTableMapper;
import ai.neargo.shop.product.favorite.entity.PrdGoodsFavorite;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Param;

/** 商品收藏的 Mapper（表在会员营销库 n_member，收会员营销句柄；原 {@code ProductMappers} 里那一条，原样搬来）。 */
public final class FavoriteMappers {

    private FavoriteMappers() {
    }

    /**
     * 商品收藏（V343；第 3 批起在会员营销库的通用收藏 {@code mbr_favorite}，收会员营销句柄）。
     * 取消要真删，理由同 SpecUsageMapper#purgeScope：软删行占着唯一键，再收藏就撞。
     */
    public interface GoodsFavoriteMapper extends MemberMarketingTableMapper<PrdGoodsFavorite> {

        /** 这个人收藏的商品（只碰 GOODS 那一类，门店收藏不在这里） */
        static LambdaQueryWrapper<PrdGoodsFavorite> goodsOf(String userNo) {
            return Wrappers.<PrdGoodsFavorite>lambdaQuery()
                    .eq(PrdGoodsFavorite::getFavoriteType, PrdGoodsFavorite.TYPE_GOODS)
                    .eq(PrdGoodsFavorite::getUserNo, userNo);
        }

        @Delete("DELETE FROM mbr_favorite WHERE user_no = #{userNo} AND favorite_type = '"
                + PrdGoodsFavorite.TYPE_GOODS + "' AND goods_no = #{goodsNo}")
        int purge(@Param("userNo") String userNo, @Param("goodsNo") String goodsNo);
    }
}

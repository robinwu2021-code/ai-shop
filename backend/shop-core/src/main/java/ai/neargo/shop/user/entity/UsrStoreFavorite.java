package ai.neargo.shop.user.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 收藏的店（C-ST-07）。
 *
 * <p>表在会员营销库的通用收藏 {@code mbr_favorite}（TDD-会员营销通用能力-旧包拆分 §2.3），同表还有商品收藏
 * {@code PrdGoodsFavorite}；这里是 {@code favorite_type = STORE} 的那一类。读从
 * {@code StoreFavoriteMapper.storesOf} / {@code storesOfEntity} 起手，免得把商品收藏读进来。
 */
@Getter
@Setter
@TableName("mbr_favorite")
public class UsrStoreFavorite extends BaseEntity {

    /** 收藏对象类型：门店 */
    public static final String TYPE_STORE = "STORE";

    private String userNo;
    private String favoriteType = TYPE_STORE;
    private String entityNo;
    /** 历史按主体收藏的为空，读取时按旧链接规则解析到默认门店 */
    private String storeNo;

    /** 新表的 tenant_no 没有默认值，不填就是 NULL */
    public UsrStoreFavorite() {
        setTenantNo("MAIN");
    }
}

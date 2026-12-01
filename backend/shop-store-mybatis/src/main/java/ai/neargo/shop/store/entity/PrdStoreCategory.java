package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 门店展示分类：门店自己定义的分组、名称和排序
 *
 * <p>表 {@code prd_store_category}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_store_category")
public class PrdStoreCategory extends BaseEntity {

    /** 所属经营主体 */
    private String entityNo;

    /** 所属门店 */
    private String storeNo;

    /** 门店展示分类编号 */
    private String categoryNo;

    /** 所属门店目录（原 menu_no）；空表示门店通用分类，不挂具体目录 */
    private String catalogNo;

    /** 对应的平台类目编号；纯自定义分组可为空 */
    private String platformCategoryNo;

    /** 分类展示名；挂平台类目且为空时用平台类目名 */
    private String name;

    /** 在门店页或菜单里的顺序，商家拖动修改 */
    private Integer sortNo;

    /** 是否启用：1 展示 / 0 隐藏 */
    private Integer enabled;

    /** 这一类商品记不记库存：1 记 / 0 不记 / 空 跟随平台默认 */
    private Integer invManaged;
}

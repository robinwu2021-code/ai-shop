package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

/**
 * 购物车行：商品、SKU、数量、选配取值
 *
 * <p>表 {@code ord_cart_item}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_cart_item")
public class OrdCartItem extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 购物车行号，业务唯一 */
    private String cartItemNo;

    /** 所属购物车号；零售车行无车头时为空 */
    private String cartNo;

    /** 车行所属买家编号（零售按买家归属的车行用它定位） */
    private String userNo;

    /** 商品编号 */
    private String goodsNo;

    /** SKU 编号 */
    private String skuNo;

    /** 数量 */
    private Integer qty;

    /** 是否勾选参与结算：1 勾选 / 0 未勾选 */
    private Integer selected;

    /** 座位号，堂食按座点单时填 */
    private String seatNo;

    /** 道次（第几道上菜），堂食分道上菜时填 */
    private String courseNo;

    /** 选配取值：所选选项组、选项、数量及其版本 */
    private String selection;

    /** 实际添加人（买家本人、同桌他人或服务员） */
    private String addedBy;
}

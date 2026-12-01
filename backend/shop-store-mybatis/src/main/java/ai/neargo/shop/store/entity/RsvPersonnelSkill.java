package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 服务资格：这位人员能做哪个商品、什么级别
 *
 * <p>表 {@code rsv_personnel_skill}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("rsv_personnel_skill")
public class RsvPersonnelSkill extends BaseEntity {

    /** 商家经营主体编号 */
    private String entityNo;

    /** 服务资格编号，业务唯一 */
    private String skillNo;

    /** 人员编号 */
    private String personnelNo;

    /** 限定可服务的门店；为空表示不限门店 */
    private String storeNo;

    /** 可服务的项目（商品）编号 */
    private String goodsNo;

    /** 限定的规格（SKU）编号；为空表示该商品全部规格 */
    private String skuNo;

    /** 技能级别编码（如初级、高级、首席） */
    private String levelCode;

    /** 资格生效时间 */
    private LocalDateTime validFrom;

    /** 资格到期时间 */
    private LocalDateTime validTo;

    /** 资格状态：PENDING 待核验 / VERIFIED 已核验 / REVOKED 已撤销 */
    private String status;

    /** 核验人编号 */
    private String verifiedBy;
}

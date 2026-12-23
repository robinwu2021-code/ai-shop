package ai.neargo.shop.beauty.booking.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 人员技能：STAFF 资源按项目（goods/sku）核验。 */
@Getter
@Setter
@TableName("rsv_personnel_skill")
public class RsvPersonnelSkill extends BaseEntity {
    /** 技能状态：只有核验过的才能接这个项目。 */
    public static final String VERIFIED = "VERIFIED";
    public static final String REVOKED = "REVOKED";
    private String entityNo;
    private String skillNo;
    private String personnelNo;
    private String storeNo;
    private String goodsNo;
    private String skuNo;
    private String levelCode;
    private LocalDateTime validFrom;
    private LocalDateTime validTo;
    private String status;
    private String verifiedBy;
}

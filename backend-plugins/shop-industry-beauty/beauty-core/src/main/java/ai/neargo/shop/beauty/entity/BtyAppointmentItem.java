package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.beauty.BeautyTenant;
import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.Setter;

/** 预约项目行；保存本域事实，公共人员/资源/资金仅保存引用。 */
@Getter
@Setter
@TableName("bty_appointment_item")
public class BtyAppointmentItem extends BaseEntity {
    /** 存在行业库 {@code bty_appointment_item}（TDD-美业预约收口行业库 §2.1）；行类型固定 SERVICE（餐饮预点菜品是 PREORDER_DISH）。共用表的 {@code tenant_no} 没有库默认值，平台审计也不填它：在这里带上。 */
    public BtyAppointmentItem() {
        setTenantNo(BeautyTenant.NO);
    }
    /** 行类型：服务项目（同表的餐饮预点菜品是 PREORDER_DISH）。 */
    private String itemKind = "SERVICE";
    /** 行状态：随所在版本生效时插入为已确认；被改约取代、预约取消或爽约时取消（美业-预约功能 Y5）。 */
    private String status = CONFIRMED;
    public static final String CONFIRMED = "CONFIRMED";
    public static final String CANCELLED = "CANCELLED";
    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 项目行号。 */
    private String appointmentItemNo;
    /** 预约。 */
    private String appointmentNo;
    /** 项目规格。 */
    private String skuNo;
    /** 执行版本。 */
    private String definitionVersionNo;
    /** 数量。 */
    private BigDecimal qty;
    /** 单位。 */
    private String uom;
    /** 顺序。 */
    private Integer sequenceNo;
    /** 顾客指定的技师；没指定、由系统排，或分不出是不是顾客指定的，都为空。店里换人不改它。 */
    private String requestedPersonnelNo;
    /** 受理项目与时长快照。 */
    private String executionSnapshot;
}

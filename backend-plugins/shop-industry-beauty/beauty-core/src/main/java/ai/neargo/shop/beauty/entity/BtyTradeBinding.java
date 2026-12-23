package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** 服务来源行数量分配；保存本域意图与引用，不复制外部资产权威。 */
@Getter
@Setter
@TableName("bty_trade_binding")
public class BtyTradeBinding extends BaseEntity {
    /**
     * 准入类型：零售门店订单送审（TDD-美业结账改走零售门店订单 R1）。绑定与仲裁行共用这一取值；美业迁移 V9 起库表约束只收它。
     */
    public static final String ADMISSION_STORE_SALE = "STORE_SALE";
    /** 来源类型：零售门店订单（STORE_SALE 绑定只用它）。 */
    public static final String SOURCE_STORE_ORDER = "STORE_ORDER";

    /** 可信经营主体数据域。 */
    private String entityNo;
    /** 绑定号。 */
    private String bindingNo;
    /** 拥有此分配的提交。 */
    private String submissionNo;
    /** 任务。 */
    private String taskNo;
    /** 绑定版本。 */
    private Long bindingRevision;
    /** 来源类型：只有 {@link #SOURCE_STORE_ORDER}。 */
    private String sourceKind;
    /** 类型化源业务号。 */
    private String sourceNo;
    /** 稳定源行引用。 */
    private String sourceLineRef;
    /** 分配数量。 */
    private BigDecimal qty;
    /** 单位。 */
    private String uom;
    /** 来源行数量仲裁。 */
    private String guardNo;

    /** 准入类型：只有 {@link #ADMISSION_STORE_SALE}。 */
    private String admissionKind;
}

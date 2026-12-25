package ai.neargo.shop.beauty.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 服务单码；只存摘要，时刻都是 UTC（TDD-美业顾客自助付款与加项确认 §2.5）。 */
@Getter
@Setter
@TableName("bty_work_order_pass")
public class BtyWorkOrderPass extends BaseEntity {
    private String entityNo;
    private String storeNo;
    private String passNo;
    private String workOrderNo;
    private String codeHash;
    private String issuedBy;
    private LocalDateTime issuedAt;
    /** 过了还没兑换就作废。 */
    private LocalDateTime expiresAt;
    /** 兑换的账号；没兑换为空，后两项同。 */
    private String redeemedBy;
    private LocalDateTime redeemedAt;
    private LocalDateTime accessUntil;
    private LocalDateTime revokedAt;
}

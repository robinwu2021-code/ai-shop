package ai.neargo.shop.storedvalue.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 一笔储值付款的意图：{@code ent_use_intent} 里 {@code source_type=STORED_VALUE_PAY} 的行。时间列一律 UTC。 */
@Getter
@Setter
@TableName("ent_use_intent")
public class SvUseIntent extends BaseEntity {
    /** 不能用 {@code ORDER}：券的恢复任务会扫 {@code ORDER} 的占用 */
    public static final String SOURCE_TYPE = "STORED_VALUE_PAY";
    public static final String USE = "USE";
    public static final String PREVIEWED = "PREVIEWED";
    public static final String HELD = "HELD";
    public static final String COMMITTED = "COMMITTED";
    public static final String RELEASED = "RELEASED";

    /** 收款尝试号，也就是接口里的 paymentNo */
    private String operationNo;
    private String intentType;
    private String sourceType;
    /** 门店订单号 */
    private String sourceNo;
    /** 确认的登录用户，确认前为空 */
    private String userNo;
    private String entityNo;
    private String storeNo;
    private String assetKind;
    /** 储值账户号 */
    private String instanceNo;
    private String currency;
    private Long payAmount;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime committedAt;
    private String usageNo;
}

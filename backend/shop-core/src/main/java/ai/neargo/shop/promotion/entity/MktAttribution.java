package ai.neargo.shop.promotion.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;
import java.time.LocalDateTime;

/**
 * 归因关系（当前）。<b>一个人在每个主体下一条</b>，覆盖式更新 —— 历史在 {@link MktAttributionLog} 里。
 *
 * <p>用户 2026-12-22 定：一个顾客可以同时归因给多家店。此前全平台一人一条，扫了 B 店的码
 * A 店的归因就没了，A 店自带的老客在 A 店下单被当成平台客流收佣金。
 *
 * <p>{@code source} 的优先级 {@code STORE_CODE > INVITER > CHANNEL} 是全局唯一口径（B1）：
 * 三种来源同时出现时高优先级胜出；同一主体内已有高优先级归属时，低优先级不覆盖。
 */
@Getter
@Setter
@TableName("mkt_attribution")
public class MktAttribution extends BaseEntity {

    public static final String STORE_CODE = "STORE_CODE";
    public static final String INVITER = "INVITER";
    public static final String CHANNEL = "CHANNEL";

    /** 线索里没有商家（只带邀请人或渠道）时的主体号：平台级归因，一人一条。唯一键里不能是空值。 */
    public static final String NO_ENTITY = "";

    private String userNo;
    /** 归因所属的主体；{@link #NO_ENTITY} = 不属于任何一家店。 */
    private String entityNo;
    private String inviterNo;
    private String channel;
    private String source;

    /** 窗口期结束（默认 30 天）。过期后新的归因可以覆盖任何来源。 */
    private LocalDateTime expireAt;

    /** 优先级数值：越大越强。 */
    public static int weightOf(String source) {
        return switch (source == null ? "" : source) {
            case STORE_CODE -> 3;
            case INVITER -> 2;
            case CHANNEL -> 1;
            default -> 0;
        };
    }
}

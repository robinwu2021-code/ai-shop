package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 专题与运营位：主题专题、榜单、首页楼层、轮播、频道
 *
 * <p>表 {@code prd_topic}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prd_topic")
public class PrdTopic extends BaseEntity {

    /** 专题 / 运营位编号 */
    private String topicNo;

    /** 类型：TOPIC 主题专题 / RANKING 榜单 / HOME_FLOOR 首页楼层 / BANNER 轮播 / CHANNEL 频道 */
    private String topicType;

    /** RANKING：MANUAL 人工挑选 / 其余为按规则计算的榜单类型 */
    private String rankKind;

    /** RANKING：榜单容量，人工条目数不能超过它；空表示不限 */
    private Integer capacity;

    /** 名称；专题在 C 端直接展示，运营位只给运营自己认 */
    private String title;

    /** 一句话说明，如「7 点前送到」 */
    private String subtitle;

    /** 封面图 */
    private String cover;

    /** 投放社区编号 JSON 数组，空 = 全部社区 */
    private String communityNos;

    /** 同类型内展示顺序，小的在前 */
    private Integer sort;

    /** 上线时间，空 = 立即 */
    private LocalDateTime startAt;

    /** 下线时间，空 = 长期 */
    private LocalDateTime endAt;

    /** 开关；关掉立即下线，不等 end_at */
    private Integer enabled;

    /** 状态：ACTIVE 使用中 / ARCHIVED 已归档（C 端历史链接仍指向它） */
    private String status;

    /** 归档时间，未归档为空 */
    private LocalDateTime archivedAt;
}

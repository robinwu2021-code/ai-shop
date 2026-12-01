package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 同步范围：哪些商品同步到渠道、何时同步、选品结果
 *
 * <p>表 {@code chn_catalog_scope}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("chn_catalog_scope")
public class ChnCatalogScope extends BaseEntity {

    /** 同步范围编号，业务唯一 */
    private String scopeNo;

    /** 商家经营主体编号 */
    private String entityNo;

    /** 本地门店编号 */
    private String storeNo;

    /** 所属渠道连接编号 */
    private String connectionNo;

    /** 渠道侧对应的目录或菜单键 */
    private String remoteScopeKey;

    /** 同步范围名称 */
    private String name;

    /** 商品来源归属：FOOD 餐饮餐牌 / RETAIL 零售目录 等 */
    private String sourceOwner;

    /** 商品来源对象编号（餐牌号或零售目录号） */
    private String sourceRef;

    /** 当前生效的选品结果：选中的商品、SKU 及渠道侧覆写（价格、上下架） */
    private String selectionJson;

    /** 当前生效选品的版本号 */
    private String selectionRevisionNo;

    /** 商家正在编辑、尚未发布的选品草稿 */
    private String draftSelectionJson;

    /** 期望同步到渠道的商品快照编号 */
    private String desiredSnapshotNo;

    /** 渠道已确认的最近一次商品快照编号 */
    private String lastConfirmedSnapshotNo;

    /** 与渠道侧一致性：CONSISTENT 一致 / PENDING 同步中 / DRIFTED 有差异 / UNKNOWN 未核对 */
    private String remoteConsistency;

    /** 是否启用自动同步：1 启用 / 0 仅手动 */
    private Integer syncEnabled;

    /** 商品发布时是否自动同步 */
    private Integer onPublish;

    /** 售罄或恢复供应时是否自动同步 */
    private Integer onAvailability;

    /** 是否定时核对渠道侧与本地一致 */
    private Integer scheduledCheck;

    /** 变更合并等待秒数，期间的多次变更合成一次同步 */
    private Integer debounceSeconds;

    /** 下次定时核对时间 */
    private LocalDateTime nextCheckAt;

    /** 同步范围状态：DRAFT 草稿 / ACTIVE 生效 / PAUSED 暂停 / ARCHIVED 归档 */
    private String status;
}

package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 自提点：小区下的提货点
 *
 * <p>表 {@code cmt_pickup_point}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("cmt_pickup_point")
public class CmtPickupPoint extends BaseEntity {

    /** 自提点编号，业务唯一 */
    private String pickupNo;

    /** 所属小区（社区）编号 */
    private String communityNo;

    /** 自提点名称 */
    private String name;

    /** 详细地址 */
    private String address;

    /** 行政区划代码 */
    private String adcode;

    /** 纬度，乘以 10^6 的整数 */
    private Integer latE6;

    /** 经度，乘以 10^6 的整数 */
    private Integer lngE6;

    /** 地址是否经地理编码校验：1 已校验 / 0 未校验 */
    private Integer addressVerified;

    /** 自提点类型：STORE 商家自有门店（不收费）/ NEIGHBOR 邻居家（零报酬）/ PLATFORM 平台提供（线下协商费率） */
    private String type;

    /** 使用范围：PERMANENT 长期 / GROUP_INSTANCE 仅某一团临时使用 */
    private String scope;

    /** 提供方编号：STORE 为门店号 / NEIGHBOR 为用户号 / PLATFORM 为空 */
    private String ownerRef;

    /** GROUP_INSTANCE 时所属的团编号 */
    private String groupNo;

    /** 营业或可取货时间描述 */
    private String openHours;

    /** 约定取货时段，邻居家不能长期堆货 */
    private String timeSlot;

    /** 到达指引（如几栋几单元、门口标识） */
    private String arrivalDesc;

    /** 计费口径：NONE 不收费 / PER_ITEM 按件 / RATE 按比例；STORE 与 NEIGHBOR 恒为 NONE */
    private String feeMode;

    /** 按比例服务费率，万分比；NEIGHBOR 必须为 0 */
    private Integer serviceFeeRate;

    /** 按件履约服务费（分）；邻里自提必须为 0 */
    private Long serviceFeePerItemMinor;

    /** 自提点状态：PENDING 待审核 / ACTIVE 启用 / REJECTED 被驳回 / DISABLED 停用 */
    private String status;

    /** 自建点被驳回的理由，原样回给商家 */
    private String rejectReason;

    /** 归档时间，有值即从默认列表消失，与状态正交 */
    private LocalDateTime archivedAt;
}

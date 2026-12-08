package ai.neargo.shop.print.core.persistence.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 打印机：门店里的一台物理打印机，云打印或本地连接、纸宽、能力、健康状态；现在也带投递状态——当前在打哪个任务、谁持有投递权、租约到何时。云打印的凭据在密钥库，这里只存引用；本地连接的代理登记在本库 `prn_agent`，这里只存代理号
 *
 * <p>表 {@code prn_printer}（平台服务库 n_service）。由 {@code backend/scripts/gen-print-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("prn_printer")
public class PrnPrinter {

    /** 主键，自增 */
    @TableId(type = IdType.AUTO)
    private Long id;

    /** 租户号 */
    private String tenantNo;

    /** 所属经营主体号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String entityNo;

    /** 所在门店号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String storeNo;

    /** 打印机编号，业务主键 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String printerNo;

    /** 打印机名称，如“后厨 80 打印机” */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String name;

    /** 服务端规范化后的物理身份（厂商 + 序列号等），不能用连接地址代替，同一台机器只登记一次 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String physicalKey;

    /** 连接方式：CLOUD 云打印 / LOCAL 经门店设备本地连接 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String connectionType;

    /** 适配器编码，即对接哪家云打印或哪种本地协议 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String adapterCode;

    /** 云打印厂商账号引用 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String vendorAccountRef;

    /** 打印机序列号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String deviceSn;

    /** 本地连接时代理它的打印代理号（本库 prn_agent） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String agentNo;

    /** 本地队列名或受限连接参数，不含密钥 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String connectionConfig;

    /** 云打印凭据在密钥库中的版本号，不存明文 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String credentialRef;

    /** 连接配置版本号，每次改连接方式或凭据加一，投递记录据此判断用的是哪套连接 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long connectionRevision;

    /** 纸宽（毫米），如 58、80 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer paperWidthMm;

    /** 能力声明（是否支持切刀、钱箱、二维码、回执等），带版本，由适配器校验 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String capabilities;

    /** 管理状态：DISCOVERED 已发现待确认（不参与路由）/ ACTIVE 使用中 / PAUSED 暂停 / RETIRED 已停用（含被吊销授权、被忽略的候选机） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String status;

    /** 停用或吊销授权的原因；忽略的候选机为 IGNORED */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String revokeReason;

    /** 怎么来的：MANUAL 手动登记 / AGENT_SCAN 代理扫描 / CLOUD_BIND 云打印绑定 / BUILTIN 手持内建 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String discoverySource;

    /** 首次发现时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime discoveredAt;

    /** 健康状态：ONLINE 在线 / OFFLINE 离线 / PAPER_OUT 缺纸 / ERROR 故障 / UNKNOWN 未知 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String healthStatus;

    /** 健康异常原因码 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String healthReason;

    /** 最近一次观测到健康状态的时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime healthObservedAt;

    /** 最近一次与打印机或其代理通信成功的时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime lastSeenAt;

    /** 当前正在投递的打印任务号；空闲为空 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String activeJobNo;

    /** 当前正在进行的投递记录号 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String activeAttemptNo;

    /** 当前持有投递权的执行方（服务实例或门店代理） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String leaseOwner;

    /** 投递权租约到期时刻，过期后其他执行方可接手 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime leaseUntil;

    /** 投递被挡住的原因，如有未决任务需人工确认；空表示可投递 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String blockedReason;

    /** 最近一次开始投递的时刻 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime lastDispatchAt;

    /** 本机已分配的最大任务顺序号，新任务按此递增排队 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long lastSequence;

    /** 乐观锁版本号，每次修改加 1；接口契约里的 expectedRevision 比的就是它 */
    @Version
    private Long version;

    /** 创建时间 */
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    /** 创建人 */
    @TableField(fill = FieldFill.INSERT)
    private String createdBy;

    /** 更新时间，每次修改自动更新 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;

    /** 更新人 */
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private String updatedBy;
}

package ai.neargo.inventory.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 在库周期：入库开、出库关；回仓永远开新的（TDD §2.6）。
 *
 * <p>库里还有一列生成列 {@code open_serial_id}（只在 OPEN 时有值、带唯一索引）——
 * 实体只读该列，插入和更新交由数据库计算。
 */
@Getter
@Setter
@TableName("inv_stock_episode")
public class InvStockEpisode extends InvMutableEntity {
    private String episodeId;
    private String ownerId;
    private String serialId;
    private String itemId;
    private String locationId;
    /** OPEN / CLOSED */
    private String status;
    /** 这一轮入库所凭的放行凭证 */
    private String gateRef;
    private String openDocNo;
    private String closeDocNo;
    private LocalDateTime openedAt;
    private LocalDateTime closedAt;

    /** 数据库生成的在库唯一键，只允许读取。 */
    @JsonIgnore
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private String openSerialId;
}

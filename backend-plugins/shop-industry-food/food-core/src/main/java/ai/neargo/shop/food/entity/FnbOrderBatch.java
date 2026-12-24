package ai.neargo.shop.food.entity;

import ai.neargo.shop.common.BaseEntity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;

import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** Original restaurant transaction table; monetary authority remains in core and PAY. */
@Getter
@Setter
@TableName("fnb_order_batch")
public class FnbOrderBatch extends BaseEntity {
    /** Recovery lease; only the recovery scanner moves it, entity write-back never does (C2). */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime nextRecoveryAt;
    /** 餐饮自己占库存走到哪一步；由零售占库存的批次为空。这三列只由 BatchStock 按条件更新，整行写回不带。 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private String stockStatus;
    /** 出库、放回的变动次数 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Long stockChangeNo;
    /** 下次补做库存的时间 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime stockNextAt;
    private String entityNo;
    private String batchNo;
    private String storeNo;
    private String checkNo;
    /** 桌台编号；外带、外送为空 */
    private String tableNo;
    private String requestKey;
    private String requestHash;
    private String source;
    private String buyerNo;
    private String partyNo;
    private String operatorNo;
    private String status;
    private String frozenRequest;
    private LocalDateTime acceptedAt;
    private String cartNo;
    private Long cartVersion;
    private String quoteRef;
    private String quoteHash;
    private LocalDate businessDate;
    private String policyNo;
    private String fulfillment;
    private String payMode;
    private LocalDateTime scheduledAt;
    private String actorRealm;
    private String payerRef;
    private String quotaClaimRefs;
}

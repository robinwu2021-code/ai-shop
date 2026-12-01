package ai.neargo.shop.store.entity;

import ai.neargo.shop.common.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/**
 * 营业日：订单归属哪一天（跨零点营业按门店的切日时间算）
 *
 * <p>表 {@code ord_business_day}（门店交易库 n_trade_full）。由 {@code backend/scripts/gen-trade-entities.py} 从设计 DDL 生成，不要手改。
 */
@Getter
@Setter
@TableName("ord_business_day")
public class OrdBusinessDay extends BaseEntity {

    /** 商家主体编号（业务发生时的主体快照，不等于账号或支付商户号） */
    private String entityNo;

    /** 营业日编号 */
    private String dayNo;

    /** 门店编号 */
    private String storeNo;

    /** 营业日期 */
    private LocalDate businessDate;

    /** 切日规则编号（门店几点切日） */
    private String policyNo;

    /** 营业日开始时刻（UTC） */
    private LocalDateTime startsAt;

    /** 营业日结束时刻（UTC） */
    private LocalDateTime endsAt;

    /** 状态：OPEN 营业中、CLOSING 日结中、CLOSED 已日结 */
    private String status;

    /** 各币种当前有效的日结单号映射，仅作指针 */
    private String currentCloseRefs;
}

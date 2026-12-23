package ai.neargo.shop.beauty.dto;

import java.math.BigDecimal;

/**
 * 提售后之前看一眼：这一项付了多少、最多还能退多少、默认退多少（TDD-美业售后与按量退 规则 1–4）。金额都是最小货币单位。
 *
 * @param currency        没付过款的为空，只能补做
 * @param paidMinor       这一项实付
 * @param refundableMinor 还能退的上限
 * @param suggestedMinor  按没做的比例算出的默认金额；做完的为 0
 * @param autoApproved    当前登录的人提了就生效
 * @param openAftersaleNo 这一项已有没了结的售后；有就不能再提
 */
public record ServiceAftersaleQuoteVO(
        String workOrderNo,
        String taskNo,
        String skuNo,
        BigDecimal qty,
        BigDecimal doneQty,
        String currency,
        long paidMinor,
        long refundableMinor,
        long suggestedMinor,
        boolean autoApproved,
        String openAftersaleNo) {}

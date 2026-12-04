package ai.neargo.inventory.domain.service;

import java.util.List;

/**
 * 原单处置（TDD-进销存独立服务与多业态 §2.30）：宿主按冻结的原单清单（订单号 + 生命周期版本 + 清单哈希）
 * 问「这笔预留还占着没有 / 释放干净没有 / 处置确认到哪一步了」，并在占着时认领确认号、v1 转实扣。
 *
 * <p>规则与商城内嵌 {@code ReservationDispositionServiceImpl} 逐条相同，只是业主由调用方给定（独立服务按凭证 + 业主头），
 * 不再按商家号反查；证据（哈希、观测时间）由宿主按自己的契约记录拼。
 */
public interface OriginalDispositionService {

    /** 占着且没确认过 → 取消（释放）；回 RELEASED / REJECTED / UNKNOWN（没有这张原单） */
    Verdict releaseOriginal(String ownerId, Original original);

    /** 回 RESERVED（全部占着、没过期、没确认、余额护得住）/ REJECTED / UNKNOWN */
    Verdict observeReservation(String ownerId, Original original);

    /** 认领确认号（只认领一次）；v1 随即转实扣出库，v2 只认领、分配由宿主的付款分配命令完成 */
    Verdict confirmOriginal(String ownerId, Original original, String operationNo);

    /** 只读：PENDING（占着）/ APPLIED（v1 已出库或 v2 已分配，且是这个确认号）/ REJECTED / UNKNOWN */
    Verdict observeOriginal(String ownerId, Original original, String operationNo);

    /** 宿主冻结的原单：订单号就是预留单号 */
    record Original(String orderNo, int lifecycleVersion, String manifestHash) {
    }

    /**
     * @param outcome 释放：RELEASED / REJECTED / UNKNOWN；预留：RESERVED / REJECTED / UNKNOWN；
     *                处置：PENDING / APPLIED / REJECTED / UNKNOWN
     * @param state   RESERVED / ALLOCATED / CONSUMED / RELEASED / EXPIRED / MISSING / INCONSISTENT
     * @param reason  不是正常结局时的原因码（与内嵌同一套：STOCK_ORIGINAL_MISSING、STOCK_NOT_HELD …）
     */
    record Verdict(String outcome, String state, String reason, List<Line> lines) {
    }

    /** 原单的一行实际预留（与宿主 {@code StockDispositionPort.OwnerLine} 同形，状态用字符串） */
    record Line(String ownerRowNo, String skuNo, String sourceStoreNo, String fulfillmentRef, String ownerNo,
                String itemNo, String locationNo, int originalQuantity, int allocatedQuantity,
                int consumedQuantity, int releasedQuantity, long revision, String state) {
    }
}

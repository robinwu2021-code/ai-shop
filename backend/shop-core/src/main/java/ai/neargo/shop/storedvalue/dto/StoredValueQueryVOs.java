package ai.neargo.shop.storedvalue.dto;

import java.util.List;

/** 储值余额与流水的出参。金额是最小货币单位，时间是毫秒时间戳。 */
public final class StoredValueQueryVOs {

    private StoredValueQueryVOs() {
    }

    /**
     * 店员看的账户。
     *
     * @param accountNo      没办过储值的顾客为空，余额全是 0
     * @param balanceMinor   本金加赠金，含正在付款冻结的
     * @param availableMinor 现在能付的
     */
    public record AccountVO(String accountNo, String phoneMasked, String status, String currency, long balanceMinor,
                            long availableMinor, long principalMinor, long bonusMinor) {
    }

    public record AccountPageVO(List<AccountVO> items, String nextCursor) {
    }

    /**
     * 店员看的流水。
     *
     * @param type        {@code RECHARGE} 充值 / {@code RECHARGE_REVERSE} 撤销充值 / {@code CONSUME} 付款 /
     *                    {@code REFUND} 退回 / {@code TRANSFER} 手机号合并转入转出
     * @param amountMinor 余额变化，扣减为负
     */
    public record RecordVO(String recordNo, String accountNo, String type, String title, String bizNo,
                           String storeOrderNo, String operatorNo, String currency, long amountMinor,
                           long principalMinor, long bonusMinor, long balanceAfterMinor, Long occurredAt) {
    }

    public record RecordPageVO(List<RecordVO> items, String nextCursor) {
    }

    /** 顾客在一家店的余额；不分本金和赠金 */
    public record MyStoreVO(String storeNo, String storeName, String currency, long balanceMinor) {
    }

    /** 顾客看的流水；不分本金和赠金 */
    public record MyRecordVO(String recordNo, String type, String title, String storeNo, String storeName,
                             String storeOrderNo, String currency, long amountMinor, long balanceAfterMinor,
                             Long occurredAt) {
    }

    public record MyRecordPageVO(List<MyRecordVO> items, String nextCursor) {
    }
}

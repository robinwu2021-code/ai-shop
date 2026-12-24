package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 顾客看的整桌帐单（TDD-餐饮整桌帐单），先吃后付的桌才有。金额与店员结帐同一段计算；不带顾客资料，也不带改价、退菜的
 * 原因和操作人。没有单独的税额：{@code payableMinor} 就是顾客要付的总数。
 *
 * @param status         {@code OPEN} 用餐中 / {@code COLLECTING} 店员正在收款 / {@code SETTLED} 刚付清
 * @param currency       还没有算进来的菜时为空
 * @param updatedAt      金额算到什么时候
 * @param estimated      活动和券到结帐才选：没开始收款前优惠、应付、还要付都只是预估
 * @param batches        按下单先后；取消的、已单独付清的不列
 * @param pendingBatches 还没确认好、没算进金额的批次数
 * @param goodsMinor     各行金额合计；{@code payableMinor = goodsMinor + feeMinor − discountMinor}
 * @param feeMinor       没有列成菜的费用（服务费等）
 * @param feesUnknown    附加费这时算不出来，上面的金额都没含它；能算时不带
 */
public record TableBillVO(String status, String currency, Instant updatedAt, boolean estimated,
        List<BatchVO> batches, int pendingBatches, long goodsMinor, long discountMinor, long feeMinor,
        long payableMinor, long paidMinor, long dueMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean feesUnknown) {
    public TableBillVO {
        batches = batches == null ? List.of() : List.copyOf(batches);
    }

    public record BatchVO(String batchNo, Instant placedAt, List<LineVO> lines) {
        public BatchVO {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    /**
     * @param title       现在的菜名（下单时没有存）；查不到为空
     * @param options     下单时存的规格、口味、套餐子项
     * @param qty         下单份数
     * @param returnedQty 其中已退的份数
     * @param amountMinor 退掉以后这一行的金额；全退为 0
     * @param giftQty     其中赠送的份数，不收钱；没赠不带
     */
    public record LineVO(String lineNo, String title, List<String> options, BigDecimal qty, BigDecimal returnedQty,
            long amountMinor, @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal giftQty) {
        public LineVO {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }
}

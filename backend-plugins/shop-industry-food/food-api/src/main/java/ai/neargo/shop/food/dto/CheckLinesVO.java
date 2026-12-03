package ai.neargo.shop.food.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 帐单下当前归属的菜品行（TDD-餐饮帐单菜品行）。菜名取商品标题，查不到为空；出品状态按该行全部制作任务汇总。
 * 只读视图，不含金额。
 */
public record CheckLinesVO(String checkNo, long checkVersion, List<CheckLineVO> lines) {
    public CheckLinesVO {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** kitchenStatus：NOT_SENT / HELD / QUEUED / MAKING / READY / SERVED / VOIDED。 */
    public record CheckLineVO(
            String foodLineNo,
            String batchNo,
            String batchStatus,
            String goodsNo,
            String skuNo,
            String name,
            BigDecimal qty,
            String unit,
            String seatNo,
            String courseNo,
            String kitchenStatus,
            Instant orderedAt) {}
}

package ai.neargo.shop.food.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 帐单下当前归属的菜品行（TDD-餐饮帐单菜品行）。菜名取商品标题，查不到为空；出品状态按该行全部制作任务汇总。
 * 只读视图，不含金额。每行带全部制作任务（G-1b），手持对菜做动作时按 taskNo、version 调任务端点。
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
            Instant orderedAt,
            List<KitchenTaskVO> tasks) {
        public CheckLineVO {
            tasks = tasks == null ? List.of() : List.copyOf(tasks);
        }
    }

    /** 菜品行下的一个制作任务（含已作废）。taskRole：MAKE / ASSEMBLE / PACK；status 同 kitchenStatus 去掉 NOT_SENT。 */
    public record KitchenTaskVO(String taskNo, String stationNo, String taskRole, String status, long version) {}
}

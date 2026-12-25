package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * 帐单下当前归属的菜品行（TDD-餐饮帐单菜品行）。菜名取商品标题，查不到为空；出品状态按该行全部制作任务汇总。
 * 只读视图。每行带全部制作任务（G-1b），手持对菜做动作时按 taskNo、version 调任务端点。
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
            List<KitchenTaskVO> tasks,
            /** 选了什么：口味、加料、套餐的菜，下单时的名称；没有或旧单为空数组。 */
            List<String> options,
            /** 这道菜的备注。 */
            String note,
            /** 所在批次的整单备注。 */
            String orderNote,
            /** 分过份的菜在这桌的几份；没分过为空数组。分到几桌时 {@code qty} 只算这桌的。 */
            List<PortionVO> portions,
            /** 点菜时的单价，含口味、加料加价，不含赠送与优惠；最小货币单位。取不到不带。 */
            @JsonInclude(JsonInclude.Include.NON_NULL) Long unitPriceMinor,
            /** 已核准退掉的份数，没退过是 0；分到几桌时只算这桌的。 */
            BigDecimal returnedQty) {
        public CheckLineVO {
            portions = portions == null ? List.of() : List.copyOf(portions);
            options = options == null ? List.of() : List.copyOf(options);
            tasks = tasks == null ? List.of() : List.copyOf(tasks);
        }
    }

    /** @param giftNo 赠送中的赠菜编号，撤销时用；没赠不带 */
    public record PortionVO(String portionNo, BigDecimal qty, BigDecimal returnedQty,
            @JsonInclude(JsonInclude.Include.NON_NULL) String giftNo) {}

    /** 菜品行下的一个制作任务（含已作废）。taskRole：MAKE / ASSEMBLE / PACK；status 同 kitchenStatus 去掉 NOT_SENT。 */
    public record KitchenTaskVO(String taskNo, String stationNo, String taskRole, String status, long version,
            /** 催过几次；没催过是 0，{@code lastUrgedAt} 为空。 */
            int urgeCount,
            Instant lastUrgedAt,
            /** 套餐里的一样：这个任务做的那样菜名；不是套餐的以下几项都不带。 */
            @JsonInclude(JsonInclude.Include.NON_NULL) String componentTitle,
            /** 整份套餐选的口味与加料，没有不带。 */
            @JsonInclude(JsonInclude.Include.NON_NULL) String componentOptionText,
            /** 同一份套餐的全部菜名，含这一样；一份里有几个就列几次。 */
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> bundleItems,
            /** 几份套餐：照这桌的份数，重做的照重做的份数。 */
            @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal bundleQty,
            /** 这一样共几个，与 {@code bundleQty} 同一口径。 */
            @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal qty) {
        public KitchenTaskVO(String taskNo, String stationNo, String taskRole, String status, long version,
                int urgeCount, Instant lastUrgedAt) {
            this(taskNo, stationNo, taskRole, status, version, urgeCount, lastUrgedAt, null, null, null, null, null);
        }

        public KitchenTaskVO bundled(String dish, String tastes, List<String> items, BigDecimal sets, BigDecimal count) {
            return new KitchenTaskVO(taskNo, stationNo, taskRole, status, version, urgeCount, lastUrgedAt, dish,
                    tastes, items, sets, count);
        }
    }
}

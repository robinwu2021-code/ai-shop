package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Stable table configuration; payment status and physical database identifiers are not table state.
 *
 * <p>{@code prepayDining}：先付门店这张桌估计有人在用餐（TDD-餐饮先付堂食 §2.3 甲）。只有新路径
 * {@code POST /biz/x/food/table/list} 填；其余地方为空、不出现在响应里，旧路径的形状不变。
 *
 * <p>{@code hasTableCode}：有没有客人扫得动的桌码（没吊销、没到期）；只说有没有，不带桌码内容。
 * 同样只在新路径上出现。
 */
public record TableVO(String tableNo, String storeNo, String areaNo, String code, String name, int capacity,
        int sortNo, String status, String turnoverState, String resourceNo, long version,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean prepayDining,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean hasTableCode) {
    public TableVO(String tableNo, String storeNo, String areaNo, String code, String name, int capacity,
            int sortNo, String status, String turnoverState, String resourceNo, long version) {
        this(tableNo, storeNo, areaNo, code, name, capacity, sortNo, status, turnoverState, resourceNo, version,
                null, null);
    }

    public TableVO withPrepayDining(boolean dining) {
        return new TableVO(tableNo, storeNo, areaNo, code, name, capacity, sortNo, status, turnoverState, resourceNo,
                version, dining, hasTableCode);
    }

    /** exists 为空表示不对外给出这一项。 */
    public TableVO withTableCode(Boolean exists) {
        return new TableVO(tableNo, storeNo, areaNo, code, name, capacity, sortNo, status, turnoverState, resourceNo,
                version, prepayDining, exists);
    }
}

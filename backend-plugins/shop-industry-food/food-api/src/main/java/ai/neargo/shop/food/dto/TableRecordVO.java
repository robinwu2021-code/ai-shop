package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 一桌从开台到收款的一条操作记录（TDD-餐饮整桌操作记录与取消结帐提醒 §2）。
 *
 * @param recordNo 来源加原编号；翻页时有新记录进来，后一页可能重出已看过的行，按它去重
 * @param action 动作码，会增加；不认识的照原文显示
 * @param actorKind STAFF 店员、CUSTOMER 顾客、SYSTEM 系统；不知道是谁为空
 * @param actorNo 员工号；只有店员才给
 * @param actorName 员工姓名；查不到为空
 * @param items 涉及的菜；没有为空
 * @param fromCheckNo 移来的：原来那张预点单；本来就在这张上的为空
 * @param fromTable 换桌、移菜是原桌；移来的菜早先的记录是当时那张桌；其余为空
 * @param toTable 换桌、移菜的新桌；其余为空
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record TableRecordVO(String recordNo, String action, Instant occurredAt, String actorKind, String actorNo,
        String actorName, String reason, List<Item> items, Long amountMinor, String currency, String fromCheckNo,
        String fromTable, String toTable) {
    public static final String STAFF = "STAFF";
    public static final String CUSTOMER = "CUSTOMER";
    public static final String SYSTEM = "SYSTEM";

    /** 补上员工姓名；查不到的留空。 */
    public TableRecordVO withNames(Map<String, String> names) {
        return actorNo == null ? this : new TableRecordVO(recordNo, action, occurredAt, actorKind, actorNo,
                names.get(actorNo), reason, items, amountMinor, currency, fromCheckNo, fromTable, toTable);
    }

    /** @param name 菜名；早先的单没冻结菜名时为空 */
    public record Item(String name, BigDecimal quantity) {
    }
}

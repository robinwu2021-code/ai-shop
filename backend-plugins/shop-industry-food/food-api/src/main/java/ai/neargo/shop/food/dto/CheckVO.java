package ai.neargo.shop.food.dto;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Dining reception contract; monetary authority remains outside this resource.
 *
 * @param serviceState {@code OPEN} 客人还在桌上 / {@code RELEASED} 已放台；{@code status} 仍是开着而已放台的，就是没结的帐单
 */
public record CheckVO(String checkNo, String storeNo, LocalDate businessDate, String status, String payMode,
        int partySize, List<String> tableNos, long version, String serviceState) {
    public CheckVO(String checkNo, String storeNo, LocalDate businessDate, String status, String payMode,
            int partySize, List<String> tableNos, long version) {
        this(checkNo, storeNo, businessDate, status, payMode, partySize, tableNos, version, null);
    }

    public CheckVO {
        tableNos=tableNos==null ? null:Collections.unmodifiableList(new ArrayList<>(tableNos));
    }
}

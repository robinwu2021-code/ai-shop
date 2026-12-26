package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Dining reception contract; monetary authority remains outside this resource.
 *
 * @param serviceState {@code OPEN} 客人还在桌上 / {@code RELEASED} 已放台；{@code status} 仍是开着而已放台的，就是没结的帐单
 * @param releasedTableNos 放台前坐的桌，拼桌的全给。这个和下面几个只在「已放台、没结」时有，{@code check/list} 与
 *                         {@code check/get} 才带，其他状态不出现
 * @param releasedAt       放台时间
 * @param releaseReason    放台原因
 * @param owedMinor        目前欠多少，和结帐同一口径、已取整；0 = 不欠。没有 = 现在说不清（退菜没批完、批次没落定等），不是不欠
 * @param owedCurrency     欠款的币种；不欠或说不清时没有
 * @param orderUnsettled   {@code true} = 桌上有点菜还不知道送成没有，菜品列表里看不到它，不能当成没点菜。没有这种点菜时不出现；
 *                         只有 {@code check/list} 与 {@code check/get} 带
 */
public record CheckVO(String checkNo, String storeNo, LocalDate businessDate, String status, String payMode,
        int partySize, List<String> tableNos, long version, String serviceState,
        @JsonInclude(JsonInclude.Include.NON_NULL) List<String> releasedTableNos,
        @JsonInclude(JsonInclude.Include.NON_NULL) Instant releasedAt,
        @JsonInclude(JsonInclude.Include.NON_NULL) String releaseReason,
        @JsonInclude(JsonInclude.Include.NON_NULL) Long owedMinor,
        @JsonInclude(JsonInclude.Include.NON_NULL) String owedCurrency,
        @JsonInclude(JsonInclude.Include.NON_NULL) Boolean orderUnsettled) {
    public CheckVO(String checkNo, String storeNo, LocalDate businessDate, String status, String payMode,
            int partySize, List<String> tableNos, long version, String serviceState) {
        this(checkNo, storeNo, businessDate, status, payMode, partySize, tableNos, version, serviceState,
                null, null, null, null, null, null);
    }

    public CheckVO(String checkNo, String storeNo, LocalDate businessDate, String status, String payMode,
            int partySize, List<String> tableNos, long version) {
        this(checkNo, storeNo, businessDate, status, payMode, partySize, tableNos, version, null);
    }

    public CheckVO {
        tableNos=tableNos==null ? null:Collections.unmodifiableList(new ArrayList<>(tableNos));
        releasedTableNos=releasedTableNos==null ? null:List.copyOf(releasedTableNos);
    }

    /** 只换状态，别的照旧 */
    public CheckVO withStatus(String shown) {
        return new CheckVO(checkNo, storeNo, businessDate, shown, payMode, partySize, tableNos, version, serviceState,
                releasedTableNos, releasedAt, releaseReason, owedMinor, owedCurrency, orderUnsettled);
    }

    /** 补上放台时的桌、时间、原因和欠款 */
    public CheckVO withRelease(List<String> tables, Instant at, String reason, Long owed, String currency) {
        return new CheckVO(checkNo, storeNo, businessDate, status, payMode, partySize, tableNos, version, serviceState,
                tables, at, reason, owed, currency, orderUnsettled);
    }

    /** 标上有没落定的点菜 */
    public CheckVO withUnsettledOrder() {
        return new CheckVO(checkNo, storeNo, businessDate, status, payMode, partySize, tableNos, version, serviceState,
                releasedTableNos, releasedAt, releaseReason, owedMinor, owedCurrency, true);
    }
}

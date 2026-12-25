package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;

/**
 * Typed response; credential contents are deliberately absent from diagnostic strings.
 *
 * <p>{@code scene}：门店是先吃后付（POSTPAY）还是先付后吃（PREPAY），门店没有设定时为空。
 * {@code joinResult}（只在先吃后付时有值）：JOINED 已加入桌上的预点单；WAITING_STAFF 桌上有预点单，等店员确认；
 * NO_CHECK 空桌，没有预点单；TABLE_BUSY 桌子还占着但没有开着的预点单（正在结账，或付清了还没清台），请顾客稍等或找店员。
 * {@code canOpenCheck}：NO_CHECK 且门店允许顾客开台。
 * 三项都可以为空：滚动发布期间，旧版本服务端的应答里没有它们。
 *
 * <p>{@code tableLabel} 给客人看的桌名，没起名就是桌台编码；{@code storeName} 由顾客接口补上。
 */
public record DiningSessionVO(String sessionNo, String accessToken, Instant expiresAt, String checkNo,
        String scene, String joinResult, Boolean canOpenCheck,
        @JsonInclude(JsonInclude.Include.NON_NULL) String storeNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String storeName,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableNo,
        @JsonInclude(JsonInclude.Include.NON_NULL) String tableLabel) {
    public DiningSessionVO(String sessionNo, String accessToken, Instant expiresAt, String checkNo) {
        this(sessionNo, accessToken, expiresAt, checkNo, null, null, false, null, null, null, null);
    }
    public DiningSessionVO withStoreName(String name) {
        return new DiningSessionVO(sessionNo, accessToken, expiresAt, checkNo, scene, joinResult, canOpenCheck,
                storeNo, name, tableNo, tableLabel);
    }
    @Override public String toString() { return "DiningSessionVO[REDACTED]"; }
}

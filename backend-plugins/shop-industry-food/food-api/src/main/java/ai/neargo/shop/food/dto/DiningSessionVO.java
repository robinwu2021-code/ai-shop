package ai.neargo.shop.food.dto;

import java.time.Instant;

/**
 * Typed response; credential contents are deliberately absent from diagnostic strings.
 *
 * <p>{@code scene}：门店是先吃后付（POSTPAY）还是先付后吃（PREPAY），门店没有设定时为空。
 * {@code joinResult}（只在先吃后付时有值）：JOINED 已加入桌上的预点单；WAITING_STAFF 桌上有预点单，等店员确认；
 * NO_CHECK 桌上没有预点单。{@code canOpenCheck}：NO_CHECK 且门店允许顾客开台。
 * 三项都可以为空：滚动发布期间，旧版本服务端的应答里没有它们。
 */
public record DiningSessionVO(String sessionNo, String accessToken, Instant expiresAt, String checkNo,
        String scene, String joinResult, Boolean canOpenCheck) {
    public DiningSessionVO(String sessionNo, String accessToken, Instant expiresAt, String checkNo) {
        this(sessionNo, accessToken, expiresAt, checkNo, null, null, false);
    }
    @Override public String toString() { return "DiningSessionVO[REDACTED]"; }
}

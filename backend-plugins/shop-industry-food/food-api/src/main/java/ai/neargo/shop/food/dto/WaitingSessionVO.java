package ai.neargo.shop.food.dto;

import java.time.Instant;

/** 一位扫了桌码、等店员放行的顾客；{@code version} 授权或拒绝时原样带回。 */
public record WaitingSessionVO(String sessionNo, long version, String tableNo, Instant waitingSince) {
}

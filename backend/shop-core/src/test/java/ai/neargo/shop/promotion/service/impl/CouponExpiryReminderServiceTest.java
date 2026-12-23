package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.promotion.service.CouponExpiryReminderService.Progress;
import ai.neargo.shop.spi.member.MemberReachPort;
import ai.neargo.shop.spi.pay.MarketPort;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 到期日按平台市场的日历算；一批失败不拦后面的；一轮有上限；上一轮没发完的先补。 */
class CouponExpiryReminderServiceTest {

    /** 台北 12-23 01:00，UTC 还是 12-22 */
    private static final Instant NOW = Instant.parse("2026-12-22T17:00:00Z");
    private static final LocalDateTime AT = LocalDateTime.parse("2026-12-22T17:00:00");

    private final EntInstanceMapper instances = mock(EntInstanceMapper.class);
    private final MemberReachPort reach = mock(MemberReachPort.class);
    private final PromotionFeatureProperties features = new PromotionFeatureProperties();
    private final StoreMarkets markets = mock(StoreMarkets.class);
    private final MarketPort marketFacts = mock(MarketPort.class);
    private final CouponExpiryReminderServiceImpl service =
            new CouponExpiryReminderServiceImpl(instances, reach, features, markets, marketFacts);

    @BeforeEach
    void setUp() {
        when(markets.platform()).thenReturn("TW");
        when(marketFacts.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台湾", "TWD", 2, "Asia/Taipei", 1, true)));
        when(reach.couponNotice(anyString(), any(), any(), anyString())).thenReturn(true);
        when(instances.unfinishedReminders(anyString(), anyInt())).thenReturn(List.of());
        when(instances.reminderEntities(any(), any(), anyInt(), any(), any(), any())).thenReturn(List.of());
        when(instances.claimReminder(any(), any(), anyInt(), any())).thenReturn(1);
    }

    @SafeVarargs
    private final void due(int days, String from, String to, List<Long> first, List<Long>... then) {
        LocalDateTime start = LocalDateTime.parse(from);
        LocalDateTime end = LocalDateTime.parse(to);
        when(instances.reminderEntities("MAIN", "PLATFORM", days, AT, start, end)).thenReturn(List.of("E1"));
        when(instances.reminderDue("MAIN", "E1", days, AT, start, end, 200)).thenReturn(first, then);
    }

    @Test
    @DisplayName("每个到期日归到够得着的最近一档：1、7 两档时今明两天是 1 天档，后天是 7 天档")
    void everyDayBelongsToTheNearestTier() {
        features.getCouponExpiryReminder().setDaysBefore(List.of(7, 1));
        due(1, "2026-12-23T16:00:00", "2026-12-24T16:00:00", List.of(1L), List.of());
        due(7, "2026-12-24T16:00:00", "2026-12-25T16:00:00", List.of(2L), List.of());
        when(instances.reminderBatch(any(), any())).thenReturn(List.of(coupon(1, "2026-12-24T04:00:00")));

        assertThat(service.remind(NOW)).isEqualTo(new Progress(2, 0, false));

        verify(instances).reminderEntities("MAIN", "PLATFORM", 1, AT, AT, LocalDateTime.parse("2026-12-23T16:00:00"));
        verify(instances, times(8)).reminderEntities(any(), any(), anyInt(), any(), any(), any());
        verify(instances).claimReminder(eq("MAIN"), eq(List.of(1L)), eq(1), anyString());
        verify(instances).claimReminder(eq("MAIN"), eq(List.of(2L)), eq(7), anyString());
    }

    @Test
    @DisplayName("上一轮没发完的批次先补：同一个防重键，发完清掉；券都用掉了就直接清")
    void unfinishedBatchesGoFirst() {
        when(instances.unfinishedReminders("MAIN", 50)).thenReturn(List.of("B1", "B2"));
        EntInstance used = coupon(2, "2026-12-26T04:00:00");
        used.setStatus(EntInstance.EXHAUSTED);
        when(instances.reminderBatch("MAIN", "B1")).thenReturn(List.of(coupon(1, "2026-12-26T04:00:00")));
        when(instances.reminderBatch("MAIN", "B2")).thenReturn(List.of(used));

        assertThat(service.remind(NOW)).isEqualTo(new Progress(1, 0, false));

        verify(reach).couponNotice(eq("E1"), eq(List.of("U1")), any(), eq("coupon-expiry:B1"));
        verify(instances).finishReminder("MAIN", "B1");
        verify(instances).finishReminder("MAIN", "B2");
    }

    @Test
    @DisplayName("一批发失败：批次号留着下一轮重试，不拦后面的")
    void failedBatchStaysForTheNextRound() {
        when(instances.unfinishedReminders("MAIN", 50)).thenReturn(List.of("B1", "B2"));
        when(instances.reminderBatch(any(), any())).thenReturn(List.of(coupon(1, "2026-12-26T04:00:00")));
        when(reach.couponNotice(any(), any(), any(), eq("coupon-expiry:B1"))).thenThrow(new IllegalStateException());

        assertThat(service.remind(NOW)).isEqualTo(new Progress(1, 1, false));

        verify(instances, never()).finishReminder("MAIN", "B1");
        verify(instances).finishReminder("MAIN", "B2");
    }

    @Test
    @DisplayName("一轮最多 50 批，剩下的留给下一轮")
    void oneRoundIsBounded() {
        due(3, "2026-12-25T16:00:00", "2026-12-26T16:00:00", List.of(1L));
        when(instances.reminderBatch(any(), any())).thenReturn(List.of(coupon(1, "2026-12-26T04:00:00")));

        assertThat(service.remind(NOW)).isEqualTo(new Progress(50, 0, true));

        verify(instances, times(50)).claimReminder(any(), any(), anyInt(), any());
    }

    private static EntInstance coupon(long id, String until) {
        var row = new EntInstance();
        row.setId(id);
        row.setEntityNo("E1");
        row.setUserNo("U" + id);
        row.setStatus(EntInstance.ACTIVE);
        row.setRemainingUnits(1);
        row.setReservedUnits(0);
        row.setEffectiveFrom(LocalDateTime.parse("2026-12-01T00:00:00"));
        row.setEffectiveUntil(LocalDateTime.parse(until));
        return row;
    }
}

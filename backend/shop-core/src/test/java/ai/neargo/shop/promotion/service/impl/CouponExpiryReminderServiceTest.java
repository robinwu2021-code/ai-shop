package ai.neargo.shop.promotion.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.StoreMarkets;
import ai.neargo.shop.promotion.config.PromotionFeatureProperties;
import ai.neargo.shop.promotion.entity.EntInstance;
import ai.neargo.shop.promotion.mapper.EntInstanceMapper;
import ai.neargo.shop.spi.member.MemberReachPort;
import ai.neargo.shop.spi.pay.MarketPort;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 到期日按平台市场的日历算；一页一个任务，页号不随券被用掉而变。 */
class CouponExpiryReminderServiceTest {

    /** 台北 12-23 01:00，UTC 还是 12-22 */
    private static final Instant NOW = Instant.parse("2026-12-22T17:00:00Z");

    private final EntInstanceMapper instances = mock(EntInstanceMapper.class);
    private final MemberReachPort reach = mock(MemberReachPort.class);
    private final PromotionFeatureProperties features = new PromotionFeatureProperties();
    private final StoreMarkets markets = mock(StoreMarkets.class);
    private final MarketPort marketFacts = mock(MarketPort.class);
    private final CouponExpiryReminderServiceImpl service =
            new CouponExpiryReminderServiceImpl(instances, reach, features, markets, marketFacts);

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "coupon-expiry-test"),
                EntInstance.class);
        when(markets.platform()).thenReturn("TW");
        when(marketFacts.find("TW")).thenReturn(Optional.of(
                new MarketPort.MarketBrief("TW", "台湾", "TWD", 2, "Asia/Taipei", 1, true)));
        when(reach.couponNotice(anyString(), any(), any(), anyString())).thenReturn(true);
        when(instances.entitiesWithExpiring(any(), any(), any(), any())).thenReturn(List.of("E1"));
    }

    @Test
    @DisplayName("一档一个日历日，多档各发各的")
    void eachTierCoversOneLocalDay() {
        features.getCouponExpiryReminder().setDaysBefore(List.of(1, 7));
        when(instances.selectList(any())).thenReturn(List.of(coupon(1, EntInstance.ACTIVE)));

        assertThat(service.remind(NOW)).isEqualTo(2);

        verify(instances).entitiesWithExpiring("MAIN", "PLATFORM",
                LocalDateTime.parse("2026-12-23T16:00:00"), LocalDateTime.parse("2026-12-24T16:00:00"));
        verify(reach).couponNotice(eq("E1"), eq(List.of("U1")), any(), eq("coupon-expiry:1:20261224:0"));
        verify(reach).couponNotice(eq("E1"), eq(List.of("U1")), any(), eq("coupon-expiry:7:20261230:0"));
    }

    @Test
    @DisplayName("第一页全用掉了，第二页的键仍是第二页")
    void usedCouponsKeepTheirPlaceInThePage() {
        when(instances.selectList(any()))
                .thenReturn(IntStream.rangeClosed(1, 200).mapToObj(i -> coupon(i, EntInstance.EXHAUSTED)).toList())
                .thenReturn(List.of(coupon(201, EntInstance.ACTIVE), coupon(202, EntInstance.REVOKED)));

        assertThat(service.remind(NOW)).isOne();

        verify(reach, never()).couponNotice(any(), any(), any(), eq("coupon-expiry:3:20261226:0"));
        verify(reach).couponNotice(eq("E1"), eq(List.of("U201")), any(), eq("coupon-expiry:3:20261226:1"));
    }

    private static EntInstance coupon(long id, String status) {
        var row = new EntInstance();
        row.setId(id);
        row.setUserNo("U" + id);
        row.setStatus(status);
        row.setRemainingUnits(1);
        row.setReservedUnits(0);
        row.setEffectiveFrom(LocalDateTime.parse("2026-12-01T00:00:00"));
        row.setEffectiveUntil(LocalDateTime.parse("2026-12-31T00:00:00"));
        return row;
    }
}

package ai.neargo.shop.fulfillment.service.impl;

import ai.neargo.auth.store.SubjectKind;
import ai.neargo.shop.auth.BizContext;
import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.common.ratelimit.InMemoryRateLimiter;
import ai.neargo.shop.fulfillment.dto.VerifyResultVO;
import ai.neargo.shop.fulfillment.entity.FulVerifyLog;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.ShortageReportMapper;
import ai.neargo.shop.fulfillment.mapper.FulfillmentMappers.VerifyLogMapper;
import ai.neargo.shop.spi.trade.FulfillmentQueryPort;
import ai.neargo.shop.spi.trade.FulfillmentQueryPort.PickupOrder;
import ai.neargo.shop.spi.trade.OrderLogAction;
import ai.neargo.shop.spi.trade.StatusNote;
import ai.neargo.shop.spi.user.PickupQueryPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 一张单归谁核（TDD-服务单核销权限 §2「判定」）：到店核销单看所属门店与那家店的核销权限，自提单看自提点。
 */
class ServiceOrderVerifyScopeTest {

    private static final String CODE = "246810";

    private final FulfillmentQueryPort orders = mock(FulfillmentQueryPort.class);
    private final VerifyLogMapper logs = mock(VerifyLogMapper.class);
    private PickupServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PickupServiceImpl(orders, mock(PickupQueryPort.class), logs, mock(ShortageReportMapper.class),
                new InMemoryRateLimiter());
        var user = new LoginUser(Realm.MERCHANT, SubjectKind.MCH, "STAFF", "STAFF", List.of(), List.of(), "MAIN", null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, "", List.of()));
        when(orders.complete(anyString(), anyString(), any(StatusNote.class))).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        BizContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("★★★ 单子所属门店有核销权限的店员能核，没有自提点也能核")
    void staffOfTheSellingStore() {
        staff("S1", Map.of("S1", Set.of(BizPerms.VERIFY)));
        given(serviceOrder("S1", null));

        assertThat(service.verify(CODE, false)).isEqualTo(VerifyResultVO.ok("SO1"));
        verify(orders).complete("SO1", "STAFF", OrderLogAction.VERIFIED.note());
    }

    @Test
    @DisplayName("★★★ 权限按单子的门店判：站在有权限的店，核不了只当理货员的那家店的单；反过来站哪家都行")
    void permissionFollowsTheOrdersStore() {
        given(serviceOrder("S1", null));

        staff("S2", Map.of("S1", Set.of(BizPerms.RECEIVE), "S2", Set.of(BizPerms.VERIFY)));
        assertRefusedLikeMissing();

        staff("S2", Map.of("S1", Set.of(BizPerms.VERIFY), "S2", Set.of(BizPerms.VERIFY)));
        assertThat(service.verify(CODE, false).success()).isTrue();
    }

    @Test
    @DisplayName("★★★ 没被授权到这家店的店员、别家店主都核不了，回包与码不存在相同")
    void outsidersAreRefused() {
        given(serviceOrder("S1", null));

        staff("S2", Map.of("S2", Set.of(BizPerms.VERIFY)));
        assertRefusedLikeMissing();

        // 店主的权限是通配的，挡住他的只能是「这家店不是他的」
        owner(Set.of("S9"), Set.of());
        assertRefusedLikeMissing();
    }

    @Test
    @DisplayName("★★★ 买家给服务单随手带的自提点不算数：那个点的店主核不了，卖服务的店照样能核")
    void pickupPointOnAServiceOrderGrantsNothing() {
        given(serviceOrder("S1", "PP9"));

        owner(Set.of("S9"), Set.of("PP9"));
        assertRefusedLikeMissing();

        owner(Set.of("S1"), Set.of());
        assertThat(service.verify(CODE, false).success()).isTrue();
    }

    @Test
    @DisplayName("★★★ 自提单仍只认自提点：卖货的店核不了送到别人点上的货，承接点能核")
    void pickupOrderStillFollowsThePoint() {
        given(new PickupOrder("SO1", CODE, "FULFILLING", "PP9", "M1", "本店", "买家", "1234", null, null, List.of()));

        owner(Set.of("S1"), Set.of("PP1"));
        assertRefusedLikeMissing();

        owner(Set.of("S9"), Set.of("PP9"));
        assertThat(service.verify(CODE, false).success()).isTrue();
        verify(orders).complete("SO1", "STAFF", OrderLogAction.PICKED_UP.note());
    }

    @Test
    @DisplayName("★★ 既没有服务门店也没有自提点的单（快递、行业单）谁都核不了，不报错")
    void orderWithoutAnyPlaceIsNotFound() {
        given(new PickupOrder("SO1", CODE, "FULFILLING", null, "M1", "本店", "买家", "1234", null, null, List.of()));
        // 不可变空集的 contains(null) 会抛空指针：没有自提点的店员恰好是这种上下文
        owner(Set.of("S1"), Set.of());
        assertRefusedLikeMissing();
    }

    @Test
    @DisplayName("★★ 服务单的核销记录不挂自提点：操作人名下有点也不写上去")
    void serviceVerifyLogCarriesNoPickup() {
        owner(Set.of("S1"), Set.of("PP1"));
        given(serviceOrder("S1", null));
        service.verify(CODE, false);

        var entry = ArgumentCaptor.forClass(FulVerifyLog.class);
        verify(logs).insert(entry.capture());
        assertThat(entry.getValue().getPickupNo()).isEmpty();
        assertThat(entry.getValue().getSubOrderNo()).isEqualTo("SO1");
        assertThat(entry.getValue().getResult()).isEqualTo("SUCCESS");
    }

    private void assertRefusedLikeMissing() {
        assertThat(service.verify(CODE, false)).isEqualTo(VerifyResultVO.fail(VerifyResultVO.NOT_FOUND));
        verify(orders, never()).complete(eq("SO1"), any(), any());
    }

    private void given(PickupOrder order) {
        when(orders.findByVerifyCode(CODE)).thenReturn(Optional.of(order));
    }

    private static PickupOrder serviceOrder(String storeNo, String pickupNo) {
        return new PickupOrder("SO1", CODE, "FULFILLING", pickupNo, "M1", "本店", "买家", "1234", null, storeNo, List.of());
    }

    private static void staff(String currentStore, Map<String, Set<String>> permsByStore) {
        BizContext.set(new BizContext("M1", Set.of(), Set.of(), permsByStore.keySet(), currentStore, false,
                Map.of(), permsByStore));
    }

    private static void owner(Set<String> stores, Set<String> pickups) {
        BizContext.set(new BizContext("M1", pickups, Set.of(), stores, stores.iterator().next(), true));
    }
}

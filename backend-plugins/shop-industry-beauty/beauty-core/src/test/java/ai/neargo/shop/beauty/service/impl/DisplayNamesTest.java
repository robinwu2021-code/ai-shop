package ai.neargo.shop.beauty.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.beauty.dto.CustomerBriefVO;
import ai.neargo.shop.beauty.policy.GuestRegistrationStore;
import ai.neargo.shop.beauty.policy.ReceptionIdentity.VerifiedIdentity;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 清单上的名字（TDD-美业核心流程补齐 AC7、AC13）：批量取、电话按显示类配置（默认完整；只存了尾号的仍只给尾号）、查不到不影响清单。 */
class DisplayNamesTest {
    private static final VerifiedIdentity USER = new VerifiedIdentity("USER", "U1");
    private static final VerifiedIdentity GUEST = new VerifiedIdentity("GUEST", "GST1");
    private static final VerifiedIdentity CLAIMED = new VerifiedIdentity("GUEST", "GST2");
    private static final VerifiedIdentity ANONYMOUS = new VerifiedIdentity("GUEST", "BTG0000000000000001");

    private final GoodsCatalogQueryPort goods = mock(GoodsCatalogQueryPort.class);
    private final PersonnelFactsPort personnel = mock(PersonnelFactsPort.class);
    private final UserQueryPort users = mock(UserQueryPort.class);
    private final MemberQueryPort members = mock(MemberQueryPort.class);
    private final GuestRegistrationStore guests = mock(GuestRegistrationStore.class);
    private final DisplayNames names = new DisplayNames(provider(GoodsCatalogQueryPort.class, goods),
            provider(PersonnelFactsPort.class, personnel), provider(UserQueryPort.class, users),
            provider(MemberQueryPort.class, members), new StaticListableBeanFactory().getBeanProvider(
                    ai.neargo.shop.spi.user.StoreDirectoryPort.class), guests, Clock.systemUTC());

    private static <T> ObjectProvider<T> provider(Class<T> type, T bean) {
        return new StaticListableBeanFactory(Map.of("bean", bean)).getBeanProvider(type);
    }

    @Test
    void customersAreReadInOneGoAndPhonesFollowDisplaySetting() {
        when(guests.registered(eq("E"), eq("S"), any())).thenReturn(List.of(
                new GuestRegistrationStore.Registered("GST1", "王小姐", "+886912345678", null),
                new GuestRegistrationStore.Registered("GST2", "", "0911222333", "U2")));
        when(users.findAll(Set.of("U1", "U2"))).thenReturn(Map.of(
                "U1", new UserQueryPort.UserBrief("U1", "Amy", "5678", null),
                "U2", new UserQueryPort.UserBrief("U2", "Ben", null, null)));
        when(members.membersAmong("E", Set.of("U1", "U2"))).thenReturn(
                Map.of("U2", new MemberQueryPort.MemberBrief(null)));

        var found = names.customers("E", "S", List.of(USER, GUEST, CLAIMED, ANONYMOUS, USER));

        assertThat(found).containsOnlyKeys(USER, GUEST, CLAIMED);
        assertThat(found.get(USER).name()).isEqualTo("Amy");
        assertThat(found.get(USER).phoneMasked()).endsWith("5678").contains("*");
        assertThat(found.get(USER).member()).isFalse();
        assertThat(found.get(GUEST).name()).isEqualTo("王小姐");
        assertThat(found.get(GUEST).phoneMasked()).isEqualTo("+886912345678");
        assertThat(found.get(GUEST).member()).isFalse();
        assertThat(found.get(CLAIMED).name()).isEqualTo("Ben");
        assertThat(found.get(CLAIMED).member()).isTrue();
        verify(users, times(1)).findAll(any());
        verify(members, times(1)).membersAmong(any(), any());
    }

    /** 5.55：会员显示本店登记的名字，不显示账号的默认昵称；散客这次登记的称呼仍然最先。 */
    @Test
    void membersGoByTheNameTheStoreGaveThem() {
        var named = new VerifiedIdentity("GUEST", "GST3");
        when(guests.registered(eq("E"), eq("S"), any())).thenReturn(List.of(
                new GuestRegistrationStore.Registered("GST2", "", "0911222333", "U2"),
                new GuestRegistrationStore.Registered("GST3", "王小姐", "0911222444", "U1")));
        when(users.findAll(Set.of("U1", "U2"))).thenReturn(Map.of(
                "U1", new UserQueryPort.UserBrief("U1", "微信用户", "5678", null),
                "U2", new UserQueryPort.UserBrief("U2", "微信用户", null, null)));
        when(members.membersAmong("E", Set.of("U1", "U2"))).thenReturn(Map.of(
                "U1", new MemberQueryPort.MemberBrief("Carl"), "U2", new MemberQueryPort.MemberBrief("陳小姐")));

        var found = names.customers("E", "S", List.of(USER, CLAIMED, named));

        assertThat(found.get(USER)).isEqualTo(new CustomerBriefVO("Carl", found.get(USER).phoneMasked(), true));
        assertThat(found.get(CLAIMED).name()).isEqualTo("陳小姐");
        assertThat(found.get(named).name()).isEqualTo("王小姐");
        verify(members, times(1)).membersAmong(any(), any());
    }

    /** 账号资料查不到时，会员登记的名字照样显示。 */
    @Test
    void memberNameSurvivesAMissingAccount() {
        when(users.findAll(any())).thenThrow(new IllegalStateException("down"));
        when(members.membersAmong(any(), any())).thenReturn(Map.of("U1", new MemberQueryPort.MemberBrief("Carl")));
        assertThat(names.customers("E", "S", List.of(USER)))
                .containsExactly(Map.entry(USER, new CustomerBriefVO("Carl", null, true)));
    }

    /** 会员那边查不到：不说成「不是会员」，其余照给。 */
    @Test
    void unreachableMemberServiceLeavesMembershipOpen() {
        when(users.findAll(any())).thenReturn(Map.of("U1", new UserQueryPort.UserBrief("U1", "Amy", null, null)));
        when(members.membersAmong(any(), any())).thenThrow(new IllegalStateException("down"));
        assertThat(names.customers("E", "S", List.of(USER)))
                .containsExactly(Map.entry(USER, new CustomerBriefVO("Amy", null, null)));
    }

    /** 项目名一次最多问 200 个；这一批查不到就空着。 */
    @Test
    void serviceNamesAreBatchedAndMayBeMissing() {
        when(goods.getGoodsBatch(eq("E"), eq("S"), anyList())).thenAnswer(call -> {
            List<String> asked = call.getArgument(2);
            assertThat(asked).hasSizeLessThanOrEqualTo(200).doesNotHaveDuplicates();
            if (asked.contains("G250")) throw new IllegalStateException("down");
            return asked.stream().map(no -> new GoodsCatalogQueryPort.GoodsSummary(no, "E", "S", "名" + no, null, true,
                    "APPROVED", 1)).toList();
        });
        var found = names.services("E", "S", IntStream.range(0, 300).mapToObj(i -> "G" + i % 260).toList());
        assertThat(found).hasSize(200).containsEntry("G0", "名G0").doesNotContainKey("G250");
    }

    @Test
    void maskedNameKeepsOneWholeCharacter() {
        assertThat(DisplayNames.maskedName("王小姐")).isEqualTo("王**");
        assertThat(DisplayNames.maskedName("𠮷田")).isEqualTo("𠮷**");
        assertThat(DisplayNames.maskedName(" ")).isNull();
    }
}

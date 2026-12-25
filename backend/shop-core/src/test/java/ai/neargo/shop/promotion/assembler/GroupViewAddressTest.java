package ai.neargo.shop.promotion.assembler;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.promotion.entity.MktGroupBuy;
import ai.neargo.shop.promotion.mapper.GroupBuyMappers.GroupMemberMapper;
import ai.neargo.shop.spi.fulfillment.GroupPickupPort;
import ai.neargo.shop.spi.marketing.GroupRulePort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PickupQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 送到发起人家的团：成团前别人看不到门牌，地址怎么写都一样（B13）。 */
class GroupViewAddressTest {

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @CsvSource({
            "阳光里小区 3 幢 101,        阳光里小区 3 幢",
            "阳光里小区3栋2单元501,      阳光里小区3栋",
            "阳光里3号楼101,             阳光里3号楼",
            "陽光社區 12 號樓 5 樓,      陽光社區 12 號樓",
            "国贸公寓A座1201,            国贸公寓A座",
            "幸福里三栋二单元,           幸福里三栋",
            "栋梁花园5栋101 找栋哥,      栋梁花园5栋",
    })
    @DisplayName("★ 认得出楼栋的只给到楼栋")
    void stopsAtTheBuilding(String address, String shown) {
        assertThat(seenBy("U-NEIGHBOR", MktGroupBuy.OPEN, address)).isEqualTo(shown + "（成团后显示门牌）");
    }

    @ParameterizedTest
    @ValueSource(strings = {"中山路100號5樓之2", "幸福里12号3室", "栋梁花园门口左手第二家", "Flat 1203, Marina Tower", "桂澜新村"})
    @DisplayName("★ 认不出楼栋的整段不给")
    void hidesWhatItCannotCut(String address) {
        assertThat(seenBy("U-NEIGHBOR", MktGroupBuy.OPEN, address)).isEqualTo("成团后显示地址");
        assertThat(seenBy(null, MktGroupBuy.OPEN, address)).isEqualTo("成团后显示地址");
    }

    @Test
    @DisplayName("成团后给完整地址；发起人随时看得到自己填的")
    void fullAddressOnceFormedOrForTheOwner() {
        assertThat(seenBy("U-NEIGHBOR", MktGroupBuy.FORMED, "中山路100號5樓之2")).isEqualTo("中山路100號5樓之2");
        assertThat(seenBy("U-OWNER", MktGroupBuy.OPEN, "中山路100號5樓之2")).isEqualTo("中山路100號5樓之2");
        assertThat(seenBy("U-NEIGHBOR", MktGroupBuy.OPEN, " ")).isEmpty();
    }

    private static String seenBy(String userNo, String status, String address) {
        SecurityContextHolder.clearContext();
        if (userNo != null) {
            var user = LoginUser.consumer(userNo, "x");
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(user, null, List.of()));
        }
        var pickups = mock(GroupPickupPort.class);
        when(pickups.findByGroup("G1")).thenReturn(Optional.of(
                new GroupPickupPort.GroupPickup("P1", "G1", "U-OWNER", "老王家", address, "18:00-20:00", null)));
        var group = new MktGroupBuy();
        group.setGroupNo("G1");
        group.setInitiatorUserNo("U-OWNER");
        group.setStatus(status);
        return new GroupViewAssembler(mock(GroupMemberMapper.class), mock(MerchantQueryPort.class),
                mock(UserQueryPort.class), mock(PickupQueryPort.class), pickups, mock(GroupRulePort.class))
                .toGroupBuyVO(group, false).neighborPickup().address();
    }
}

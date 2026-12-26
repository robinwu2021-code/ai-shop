package ai.neargo.shop.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.spi.marketing.FissionPort;
import ai.neargo.shop.user.IdentityType;
import ai.neargo.shop.user.entity.UsrAccount;
import ai.neargo.shop.user.entity.UsrIdentity;
import ai.neargo.shop.user.mapper.UserMappers.IdentityMapper;
import ai.neargo.shop.user.mapper.UserMappers.UserMapper;
import ai.neargo.shop.user.service.impl.AuthServiceImpl;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 同一个手机号换一种写法，登录与代客下单都要落到同一个账号；号码存成什么样不因此改变。 */
class PhoneSpellingAccountTest {

    private final UserMapper users = mock(UserMapper.class);
    private final IdentityMapper identities = mock(IdentityMapper.class);
    private final Map<String, UsrAccount> accounts = new HashMap<>();
    /** 手机号 → 账号号 */
    private final Map<String, String> phones = new HashMap<>();
    private AuthService auth;

    @BeforeEach
    void setUp() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "phone-spelling-test");
        TableInfoHelper.initTableInfo(assistant, UsrIdentity.class);
        TableInfoHelper.initTableInfo(assistant, UsrAccount.class);
        when(users.insert(any(UsrAccount.class))).thenAnswer(call -> {
            UsrAccount account = call.getArgument(0);
            accounts.put(account.getUserNo(), account);
            return 1;
        });
        when(identities.insert(any(UsrIdentity.class))).thenAnswer(call -> {
            UsrIdentity identity = call.getArgument(0);
            phones.put(identity.getIdentityValue(), identity.getUserNo());
            return 1;
        });
        when(users.selectOne(any())).thenAnswer(call -> parameters(call.getArgument(0)).stream()
                .map(accounts::get).filter(Objects::nonNull).findFirst().orElse(null));
        when(identities.selectOne(any())).thenAnswer(call -> parameters(call.getArgument(0)).stream()
                .filter(phones::containsKey).findFirst().map(phone -> {
                    var identity = new UsrIdentity();
                    identity.setIdentityType(IdentityType.PHONE);
                    identity.setIdentityValue(phone.toString());
                    identity.setUserNo(phones.get(phone));
                    return identity;
                }).orElse(null));
        auth = new AuthServiceImpl(users, identities, null, null, null, null, null, mock(PersonService.class),
                mock(FissionPort.class), null);
    }

    private static java.util.Collection<Object> parameters(AbstractWrapper<?, ?, ?> query) {
        query.getSqlSegment();
        return query.getParamNameValuePairs().values();
    }

    /** 验证码通过之后的那一步 */
    private String login(String phone) {
        return auth.enterVerified(new VerifiedPrincipal(IdentityType.PHONE, phone, null), true, null).getUserNo();
    }

    @ParameterizedTest(name = "登录 {0}，客服填 {1}")
    @CsvSource({"+886912345678, 0912345678", "0912345678, +886912345678", "+886912345678, 0912-345-678",
            "+886912345678, 886912345678", "13800138000, +8613800138000", "+8613800138000, 13800138000",
            "13800138000, 13800138000"})
    @DisplayName("★ 登录过的人，客服换一种写法代下单还是他")
    void proxyOrderFindsTheOneWhoLoggedIn(String login, String typed) {
        String userNo = login(login);
        assertThat(auth.ensureAccountByPhone(typed)).isEqualTo(userNo);
        assertThat(phones).containsOnlyKeys(login);
    }

    @ParameterizedTest(name = "客服填 {0}，登录 {1}")
    @CsvSource({"0912345678, +886912345678", "0912345678, 0912345678", "+886912345678, 0912345678",
            "13800138000, 13800138000", "+8613800138000, 13800138000"})
    @DisplayName("★ 客服先建的号，本人日后登录就是它")
    void loginFindsTheAccountOpenedByStaff(String typed, String login) {
        String userNo = auth.ensureAccountByPhone(typed);
        assertThat(login(login)).isEqualTo(userNo);
        assertThat(accounts).hasSize(1);
    }

    @Test
    @DisplayName("换一种写法登录还是同一个账号")
    void loginWithAnotherSpelling() {
        assertThat(login("0912345678")).isEqualTo(login("+886912345678"));
    }

    @Test
    @DisplayName("以前两种写法各开过账号的，各自登录仍进原来那个")
    void anExactMatchWins() {
        for (String phone : new String[] {"+886912345678", "0912345678"}) {
            var account = new UsrAccount();
            account.setUserNo("U" + phone);
            account.setStatus("NORMAL");
            accounts.put(account.getUserNo(), account);
            phones.put(phone, account.getUserNo());
        }
        assertThat(login("0912345678")).isEqualTo("U0912345678");
        assertThat(login("+886912345678")).isEqualTo("U+886912345678");
    }

    @Test
    @DisplayName("客服建的号按登录那一种写法存：大陆 11 位，台湾 +886")
    void storedTheWayLoginStoresIt() {
        auth.ensureAccountByPhone("+8613800138000");
        auth.ensureAccountByPhone("0912 345 678");
        assertThat(phones).containsOnlyKeys("13800138000", "+886912345678");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "12345", "0912", "明天再说"})
    @DisplayName("不是手机号的照旧拒绝")
    void notAPhone(String typed) {
        assertThatThrownBy(() -> auth.ensureAccountByPhone(typed)).isInstanceOf(BizException.class);
        assertThat(accounts).isEmpty();
    }
}

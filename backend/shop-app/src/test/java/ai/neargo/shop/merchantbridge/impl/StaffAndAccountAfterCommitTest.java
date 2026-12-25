package ai.neargo.shop.merchantbridge.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.auth.Realm;
import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.otp.service.OtpSendService;
import ai.neargo.shop.merchant.entity.MchLogin;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchAccountMapper;
import ai.neargo.shop.merchant.service.MerchantLoginService;
import ai.neargo.shop.merchant.service.MerchantStaffService;
import ai.neargo.shop.merchant.service.impl.TempPasswords;
import ai.neargo.shop.merchantbridge.MerchantDeregisterChecks;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** 商家帐号改动后登出会话、重发临时密码后记住重放：都只在提交之后发生。 */
class StaffAndAccountAfterCommitTest {

    private final DriverManagerDataSource data =
            new DriverManagerDataSource("jdbc:h2:mem:account-after-commit;DB_CLOSE_DELAY=-1", "sa", "");
    private final TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(data));
    private final MerchantLoginService logins = mock(MerchantLoginService.class);
    private final MerchantStaffService staff = mock(MerchantStaffService.class);
    private final OtpSendService otp = mock(OtpSendService.class);
    private final TokenStore sessions = mock(TokenStore.class);
    private final LoginUser owner = LoginUser.merchantByUser("LG1", "");
    private MerchantAccountServiceImpl accounts;
    private StoreOnlyStaffService storeStaff;

    @BeforeEach
    void setUp() {
        new JdbcTemplate(data).execute("CREATE TABLE IF NOT EXISTS mch_login_log (at TIMESTAMP, event VARCHAR(32), "
                + "user_no VARCHAR(32), success INT, reason VARCHAR(64), client_ip VARCHAR(64))");
        var tokens = mock(TokenStores.class);
        when(tokens.of(Realm.MERCHANT)).thenReturn(sessions);
        when(logins.view("LG1")).thenReturn(new MerchantLoginService.View("LG1", MchLogin.ACTIVE, null, false,
                "a@example.com", true, true, false));
        when(otp.verifyAndConsume(any(), any())).thenReturn(true);
        var checks = mock(MerchantDeregisterChecks.class);
        when(checks.blockers("LG1")).thenReturn(List.of());
        accounts = new MerchantAccountServiceImpl(logins, staff, checks, otp, tokens, mock(MchAccountMapper.class),
                data, "", false, false);
        when(staff.tempPasswordTarget(any(), any(), anyBoolean(), any())).thenReturn("P1");
        when(logins.isCurrentPassword(anyString(), anyString())).thenReturn(true);
        storeStaff = new StoreOnlyStaffService(logins, staff, new TempPasswords(), otp);
    }

    @Test
    @DisplayName("注销：提交后才登出；回滚不登出；没有事务时立刻登出")
    void sessionsAreRevokedOnlyAfterCommit() {
        assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
            accounts.deregister(owner, "123456", "ip");
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");
        verify(sessions, never()).revokeUser(any());

        tx.executeWithoutResult(status -> {
            accounts.deregister(owner, "123456", "ip");
            verify(sessions, never()).revokeUser(any());
        });
        verify(sessions).revokeUser("LG1");

        accounts.deregister(owner, "123456", "ip");
        verify(sessions, times(2)).revokeUser("LG1");
    }

    @Test
    @DisplayName("登出失败：注销已提交，不报失败")
    void revocationFailureDoesNotFailTheChange() {
        doThrow(new IllegalStateException("store down")).when(sessions).revokeUser(any());
        assertThatCode(() -> tx.executeWithoutResult(status -> accounts.deregister(owner, "123456", "ip")))
                .doesNotThrowAnyException();
        assertThatCode(() -> accounts.deregister(owner, "123456", "ip")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("重发临时密码：回滚的不留重放，提交的同键重放同一个")
    void reissueIsRememberedOnlyAfterCommit() {
        tx.executeWithoutResult(status -> {
            reissue("k1");
            reissue("k1");
            status.setRollbackOnly();
        });
        // 没提交就不记住：同一个键两次都真的换了密码
        verify(logins, times(2)).setPassword(any(), any(), any(),
                anyBoolean(), any());

        var committed = tx.execute(status -> reissue("k1"));
        assertThat(reissue("k1")).isEqualTo(committed);
        var direct = reissue("k2");
        assertThat(reissue("k2")).isEqualTo(direct);
        verify(logins, times(4)).setPassword(any(), any(), any(),
                anyBoolean(), any());
    }

    private StoreOnlyStaffService.TempPassword reissue(String key) {
        return storeStaff.reissue("E1", key, "A1", true, null, "boss");
    }
}

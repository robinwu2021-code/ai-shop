package ai.neargo.shop.merchant.service;

import ai.neargo.shop.auth.TokenStore;
import ai.neargo.shop.auth.TokenStores;
import ai.neargo.shop.common.OtpStore;
import ai.neargo.shop.merchant.entity.MchAccount;
import ai.neargo.shop.merchant.mapper.MerchantMappers;
import ai.neargo.shop.merchant.service.impl.MerchantStaffServiceImpl;
import ai.neargo.shop.merchant.service.impl.StaffAuditLogger;
import ai.neargo.shop.merchant.service.impl.StoreRoleGrants;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 员工改手机号的审计文案不留完整号码，旧号码再短也一样。 */
class StaffContactAuditTest {

    @ParameterizedTest
    @CsvSource(value = {
            "1234,         ****",
            "123456,       ****3456",
            "1234567,      ****4567",
            "13800138000,  138****8000",
            "NULL,         NULL",
    }, nullValues = "NULL")
    void previousPhoneIsMasked(String before, String masked) {
        var accounts = mock(MerchantMappers.MchAccountMapper.class);
        var logins = mock(MerchantLoginService.class);
        var audit = mock(StaffAuditLogger.class);
        var service = new MerchantStaffServiceImpl(accounts, mock(TokenStores.class, RETURNS_DEEP_STUBS),
                mock(MerchantMappers.MchStoreMapper.class), mock(StoreRoleGrants.class),
                mock(MerchantMappers.MchRoleMapper.class), audit, mock(TokenStore.class), mock(OtpStore.class));
        service.setLogins(logins);
        service.setOwnership(mock(StoreOwnershipWritePort.class));
        var account = new MchAccount();
        account.setMchAccountNo("MA-1");
        account.setEntityNo("E-1");
        account.setLoginNo("L-1");
        account.setStatus(MchAccount.ACTIVE);
        when(accounts.selectOne(any())).thenReturn(account);
        when(accounts.selectList(any())).thenReturn(List.of(account));
        when(logins.view("L-1")).thenReturn(
                new MerchantLoginService.View("L-1", "ACTIVE", before, true, null, false, true, false));

        service.setOwnContact("MA-1", "13900139000", null, "KEEP");

        var detail = ArgumentCaptor.forClass(String.class);
        verify(audit).staff(eq("E-1"), eq("MA-1"), eq(StaffAuditLogger.STAFF_CONTACT_CHANGE), isNull(), isNull(),
                detail.capture());
        assertThat(detail.getValue()).startsWith("員工自行修改手机号 " + masked + " → ").endsWith("****9000")
                .doesNotContain("13900139000");
    }
}

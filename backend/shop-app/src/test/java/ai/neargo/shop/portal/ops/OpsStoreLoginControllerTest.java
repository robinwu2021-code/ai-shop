package ai.neargo.shop.portal.ops;

import ai.neargo.shop.merchant.service.DeviceBindingService;
import ai.neargo.shop.spi.platform.AuditLogPort;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.ResultSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 登录记录里的员工帐号只留末四位，四位及以下全掩。 */
class OpsStoreLoginControllerTest {

    @ParameterizedTest
    @CsvSource(value = {"SF20261234, ****1234", "1234, ****", "7, ****", "NULL, NULL"}, nullValues = "NULL")
    void accountNoIsMasked(String accountNo, String masked) throws Exception {
        var row = mock(ResultSet.class);
        when(row.getString("mch_account_no")).thenReturn(accountNo);
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Long.class), any(Object[].class))).thenReturn(1L);
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(call -> List.of(call.<RowMapper<?>>getArgument(1).mapRow(row, 0)));
        var controller = new OpsStoreLoginController(jdbc, mock(DeviceBindingService.class), mock(AuditLogPort.class));

        var page = controller.loginLogs(new OpsStoreLoginController.LoginLogQuery(null, null, null, null, null));

        assertThat(page.records()).singleElement()
                .extracting(OpsStoreLoginController.LoginLogVO::mchAccountNo).isEqualTo(masked);
    }
}

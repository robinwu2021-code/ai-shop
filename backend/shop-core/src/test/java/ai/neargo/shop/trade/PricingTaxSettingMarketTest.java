package ai.neargo.shop.trade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.pricing.PriceTaxMode;
import ai.neargo.shop.common.pricing.PricingCapabilities;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.platform.SettingPort;
import ai.neargo.shop.trade.dto.PricingConfigCommands.Context;
import ai.neargo.shop.trade.dto.PricingTaxSettingCommands.SaveReq;
import ai.neargo.shop.trade.service.impl.PricingTaxSettingServiceImpl;
import java.time.Instant;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** 台湾的门店保存时就挡住未税与别的税率（TDD-试算与报价统一 §3.5），不等到试算才报；不要数据库。 */
class PricingTaxSettingMarketTest {
    @Test
    void taiwanMerchantsMayOnlySaveInclusiveFivePercentOrZero() {
        assertThat(rejected("TW", "TWD", 500, PriceTaxMode.EXCLUSIVE)).isTrue();
        assertThat(rejected("TW", "TWD", 600, PriceTaxMode.INCLUSIVE)).isTrue();
        assertThat(rejected("TW", "TWD", 500, PriceTaxMode.INCLUSIVE)).isFalse();
        assertThat(rejected("TW", "TWD", 0, PriceTaxMode.INCLUSIVE)).isFalse();
        assertThat(rejected("CN", "CNY", 600, PriceTaxMode.EXCLUSIVE)).isFalse();
    }

    /** 挡下的在开事务之前就回 BAD_REQUEST；放行的走到开事务为止 */
    private static boolean rejected(String market, String currency, int rate, PriceTaxMode mode) {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenThrow(new IllegalStateException("reached the write"));
        var service = new PricingTaxSettingServiceImpl(mock(SettingPort.class), mock(AuditLogPort.class),
                mock(RequestIdempotencyPort.class), manager, JsonMapper.builder().build(), IndustrySourceFixture.market(market, currency));
        var context = new Context("MAIN", "STAFF", false, "M1", "S1",
                new PricingCapabilities(0, 0, false, false, false), "DRAFT_ONLY", Instant.EPOCH, Set.of());
        var thrown = catchThrowable(() -> service.saveMerchant(context, new SaveReq(0, rate, mode), "K"));
        if (thrown instanceof BizException refused && refused.errorCode() == ErrorCode.BAD_REQUEST) {
            verifyNoInteractions(manager);
            return true;
        }
        verify(manager).getTransaction(any());
        return false;
    }
}

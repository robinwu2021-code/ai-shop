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
import ai.neargo.shop.common.pricing.TaxSettingDefinition;
import ai.neargo.shop.spi.idempotency.RequestIdempotencyPort;
import ai.neargo.shop.spi.platform.AuditLogPort;
import ai.neargo.shop.spi.platform.SettingPort;
import ai.neargo.shop.spi.platform.SettingPort.VersionedValue;
import ai.neargo.shop.trade.dto.PricingConfigCommands.Context;
import ai.neargo.shop.trade.dto.PricingTaxSettingCommands.SaveReq;
import ai.neargo.shop.trade.dto.PricingTaxSettingCommands.Snapshot;
import ai.neargo.shop.trade.dto.PricingTaxSettingCommands.Source;
import ai.neargo.shop.trade.service.impl.PricingTaxSettingServiceImpl;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/** 台湾的门店保存时就挡住未税与别的税率（TDD-试算与报价统一 §3.5），不等到试算才报；不要数据库。 */
class PricingTaxSettingMarketTest {
    private static final Context CONTEXT = new Context("MAIN", "STAFF", false, "M1", "S1",
            new PricingCapabilities(0, 0, false, false, false), "DRAFT_ONLY", Instant.EPOCH, Set.of());

    @Test
    void taiwanMerchantsMayOnlySaveInclusiveFivePercentOrZero() {
        assertThat(rejected("TW", "TWD", 500, PriceTaxMode.EXCLUSIVE)).isTrue();
        assertThat(rejected("TW", "TWD", 600, PriceTaxMode.INCLUSIVE)).isTrue();
        assertThat(rejected("TW", "TWD", 500, PriceTaxMode.INCLUSIVE)).isFalse();
        assertThat(rejected("TW", "TWD", 0, PriceTaxMode.INCLUSIVE)).isFalse();
        assertThat(rejected("CN", "CNY", 600, PriceTaxMode.EXCLUSIVE)).isFalse();
    }

    /** 台湾商家没设过税就按含税 5%（X22）：平台没设过、平台设成未税 6% 都一样，老板不用先去设税 */
    @Test
    void taiwanMerchantsWithoutTheirOwnSettingUseInclusiveFivePercent() {
        for (var platform : List.of(Optional.<VersionedValue>empty(), value(4, 600, PriceTaxMode.EXCLUSIVE))) {
            var setting = service("TW", "TWD", platform, Optional.empty()).getMerchant(CONTEXT);
            assertThat(setting.custom()).isFalse();
            assertThat(setting.version()).isZero();
            assertThat(setting.effective()).isEqualTo(new Snapshot(Source.PLATFORM_DEFAULT, "PLATFORM", 0, 500,
                    PriceTaxMode.INCLUSIVE, new TaxSettingDefinition(true, 500, PriceTaxMode.INCLUSIVE)
                            .snapshotHash("PLATFORM_DEFAULT:PLATFORM", 0)));
        }
    }

    /** 免用统一发票的店自己设成 0，照他设的；恢复默认后回到 5%，设置的版本号不倒退 */
    @Test
    void taiwanMerchantsKeepTheirOwnSettingUntilTheyResetIt() {
        var own = service("TW", "TWD", Optional.empty(), value(3, 0, PriceTaxMode.INCLUSIVE)).getMerchant(CONTEXT);
        assertThat(own.custom()).isTrue();
        assertThat(own.effective().rateBp()).isZero();
        var reset = Optional.of(new VersionedValue(new TaxSettingDefinition(false, null, null).canonicalJson(), 5));
        var restored = service("TW", "TWD", Optional.empty(), reset).getMerchant(CONTEXT);
        assertThat(restored.version()).isEqualTo(5);
        assertThat(restored.effective().rateBp()).isEqualTo(500);
    }

    /** 台湾以外仍继承平台默认；平台没设过就没有生效值，报价会回 40190，要平台先设 */
    @Test
    void otherMarketsStillInheritThePlatformDefault() {
        var inherited = service("AE", "AED", value(4, 600, PriceTaxMode.EXCLUSIVE), Optional.empty());
        assertThat(inherited.getMerchant(CONTEXT).effective().rateBp()).isEqualTo(600);
        assertThat(service("AE", "AED", Optional.empty(), Optional.empty()).getMerchant(CONTEXT).effective()).isNull();
    }

    private static Optional<VersionedValue> value(long version, int rate, PriceTaxMode mode) {
        return Optional.of(new VersionedValue(new TaxSettingDefinition(true, rate, mode).canonicalJson(), version));
    }

    private static PricingTaxSettingServiceImpl service(String market, String currency,
            Optional<VersionedValue> platform, Optional<VersionedValue> merchant) {
        var settings = mock(SettingPort.class);
        when(settings.getVersioned("pricing.tax.default")).thenReturn(platform);
        when(settings.getVersioned("pricing.tax.merchant.M1")).thenReturn(merchant);
        return new PricingTaxSettingServiceImpl(settings, mock(AuditLogPort.class), mock(RequestIdempotencyPort.class),
                mock(PlatformTransactionManager.class), JsonMapper.builder().build(),
                IndustrySourceFixture.market(market, currency));
    }

    /** 挡下的在开事务之前就回 BAD_REQUEST；放行的走到开事务为止 */
    private static boolean rejected(String market, String currency, int rate, PriceTaxMode mode) {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenThrow(new IllegalStateException("reached the write"));
        var service = new PricingTaxSettingServiceImpl(mock(SettingPort.class), mock(AuditLogPort.class),
                mock(RequestIdempotencyPort.class), manager, JsonMapper.builder().build(), IndustrySourceFixture.market(market, currency));
        var thrown = catchThrowable(() -> service.saveMerchant(CONTEXT, new SaveReq(0, rate, mode), "K"));
        if (thrown instanceof BizException refused && refused.errorCode() == ErrorCode.BAD_REQUEST) {
            verifyNoInteractions(manager);
            return true;
        }
        verify(manager).getTransaction(any());
        return false;
    }
}

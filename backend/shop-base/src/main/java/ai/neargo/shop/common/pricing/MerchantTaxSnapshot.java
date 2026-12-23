package ai.neargo.shop.common.pricing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonInclude.Include;
import java.util.Objects;

/**
 * Frozen configuration identity, not permission to read a merchant or issue an invoice.
 *
 * @param algorithm 税怎么算。空 = 每个发票行各算一次、算到分：以前的报价，和台湾以外的门店。
 *                  空的不写进 JSON，已存报价的正文与指纹不变。另一个取值见 {@link TwInvoiceTax#ALGORITHM}
 */
public record MerchantTaxSnapshot(String tenantNo, String entityNo, String storeNo, long managedVersion,
        Source source, String ownerNo, long sourceVersion, int rateBp, PriceTaxMode priceTaxMode,
        String contentHash, @JsonInclude(Include.NON_NULL) String algorithm) {
    public enum Source { PLATFORM_DEFAULT, MERCHANT_CUSTOM }

    public MerchantTaxSnapshot {
        PricingPortion.requireIdentity(tenantNo, 32);
        PricingPortion.requireIdentity(entityNo, 32);
        PricingPortion.requireIdentity(storeNo, 32);
        Objects.requireNonNull(source);
        if (managedVersion < 0 || managedVersion > 9007199254740991L
                || source == Source.MERCHANT_CUSTOM
                    && (!entityNo.equals(ownerNo) || managedVersion != sourceVersion)
                || source == Source.PLATFORM_DEFAULT && !"PLATFORM".equals(ownerNo)) {
            throw new IllegalArgumentException("Scoped managed and selected source versions required");
        }
        var definition = new TaxSettingDefinition(true, rateBp, priceTaxMode);
        if (!definition.snapshotHash(source + ":" + ownerNo, sourceVersion).equals(contentHash)) {
            throw new IllegalArgumentException("Tax source hash does not match its frozen definition");
        }
        if (algorithm != null && !(TwInvoiceTax.ALGORITHM.equals(algorithm)
                && TwInvoiceTax.accepts(rateBp, priceTaxMode))) {
            throw new IllegalArgumentException("Unsupported tax algorithm for this rate and price mode");
        }
    }

    public MerchantTaxSnapshot(String tenantNo, String entityNo, String storeNo, long managedVersion,
            Source source, String ownerNo, long sourceVersion, int rateBp, PriceTaxMode priceTaxMode,
            String contentHash) {
        this(tenantNo, entityNo, storeNo, managedVersion, source, ownerNo, sourceVersion, rateBp, priceTaxMode,
                contentHash, null);
    }

    /** 同一份税设置，按台湾规定算；设成未税或别的税率的不收 */
    public MerchantTaxSnapshot forTaiwan() {
        return new MerchantTaxSnapshot(tenantNo, entityNo, storeNo, managedVersion, source, ownerNo, sourceVersion,
                rateBp, priceTaxMode, contentHash, TwInvoiceTax.ALGORITHM);
    }

    /** 整张单算一次税时，税额落在多大的步长上；每行各算的是 1 */
    long taxStep() {
        return algorithm == null ? 1 : TwInvoiceTax.DOLLAR;
    }
}

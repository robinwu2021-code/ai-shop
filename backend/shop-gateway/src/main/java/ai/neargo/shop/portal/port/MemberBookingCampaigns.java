package ai.neargo.shop.portal.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** An absence check on the migrated marketing owner preserves the store SKU price without inventing an offer. */
@Component
@ConditionalOnProperty(name = "shop.beauty.booking.canonical-marketing", havingValue = "true")
public class MemberBookingCampaigns {
    private final JdbcTemplate jdbc;

    public MemberBookingCampaigns(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource source) {
        jdbc = new JdbcTemplate(source);
    }

    /** Unknown scope and non-store-owned activities are potential matches, not evidence that the SKU has no offer. */
    public void requireNoApplicablePrices(String entity, String store) {
        Boolean possible;
        try {
            possible = jdbc.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM pmt_activity WHERE tenant_no='MAIN' AND deleted=0
                      AND benefit_type='PRICE'
                      AND (status IS NULL OR status NOT IN ('DRAFT','ENDED','ARCHIVED','CANCELLED'))
                      AND (owner IS NULL OR entity_no IS NULL OR owner<>'MERCHANT'
                        OR (entity_no=? AND (store_no IS NULL OR store_no='' OR store_no=?))))
                    """, Boolean.class, entity, store);
        } catch (DataAccessException unavailable) {
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
        if (!Boolean.FALSE.equals(possible)) {
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
    }
}

package ai.neargo.shop.portal.port;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/** An absence check on the migrated marketing owner preserves the store SKU price without inventing an offer. */
@Component
@ConditionalOnProperty(name = "shop.beauty.booking.canonical-marketing", havingValue = "true")
public class MemberBookingCampaigns {
    private static final String POSSIBLE_PRICE = """
            SELECT EXISTS(SELECT 1 FROM pmt_activity WHERE tenant_no='MAIN' AND deleted=0
              AND (benefit_type='PRICE' OR benefit_type IS NULL)
              AND (status IS NULL OR status NOT IN ('DRAFT','ENDED','ARCHIVED','CANCELLED'))
              AND (owner IS NULL OR entity_no IS NULL OR entity_no='' OR owner<>'MERCHANT'
                OR (entity_no IN (:entities)
                  AND (:store IS NULL OR store_no IS NULL OR store_no='' OR store_no=:store))))
            """;
    private final NamedParameterJdbcTemplate jdbc;

    public MemberBookingCampaigns(@Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource source) {
        jdbc = new NamedParameterJdbcTemplate(source);
    }

    /** Unknown scope and non-store-owned activities are potential matches, not evidence that the SKU has no offer. */
    public void requireNoApplicablePrices(String entity, String store) {
        requireNoPrices(entity == null ? List.of() : List.of(entity), store);
    }

    /** A generic catalog list has no single store. Any store for a returned entity can affect the displayed price. */
    public void requireNoCatalogPrices(Collection<String> entities) {
        requireNoPrices(entities, null);
    }

    private void requireNoPrices(Collection<String> entities, String store) {
        if (entities == null || entities.isEmpty() || entities.stream().anyMatch(e -> e == null || e.isBlank())) {
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
        Boolean possible;
        try {
            var scope = new MapSqlParameterSource("entities", Set.copyOf(entities)).addValue("store", store);
            possible = jdbc.queryForObject(POSSIBLE_PRICE, scope, Boolean.class);
        } catch (DataAccessException unavailable) {
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
        if (!Boolean.FALSE.equals(possible)) {
            throw BizException.of(ErrorCode.CHECKOUT_DEPENDENCY_UNAVAILABLE);
        }
    }
}

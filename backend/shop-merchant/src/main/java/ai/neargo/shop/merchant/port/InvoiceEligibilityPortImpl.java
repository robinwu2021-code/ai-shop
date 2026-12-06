package ai.neargo.shop.merchant.port;

import ai.neargo.shop.common.config.PlatformJdbcConfiguration;
import ai.neargo.shop.spi.invoice.InvoiceEligibilityPort;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * {@link InvoiceEligibilityPort} 的实现：读主体档案的支付副本列。与 {@code pay_*} 列同一约定，只经 JDBC 读，不进
 * {@code MchEntity}（列由 EntityRegistrationProjectionImpl 写）。
 *
 * <p>「核准过」看 {@code pay_approved_revision}：主体改资料送审期间 {@code pay_onboarding_state} 会回到 PENDING，
 * 但上一次核准的资料仍然有效，不能因此停开发票；投影判定冲突（BLOCKED）时才算未核准。
 */
@Component
public class InvoiceEligibilityPortImpl implements InvoiceEligibilityPort {

    private static final String BLOCKED = "BLOCKED";

    private final JdbcTemplate jdbc;

    public InvoiceEligibilityPortImpl(@Qualifier(PlatformJdbcConfiguration.PLATFORM_JDBC_TEMPLATE) JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Eligibility of(String tenantNo, String entityNo) {
        var rows = jdbc.queryForList("SELECT name,invoice_usage,pay_registration_no,pay_onboarding_state,"
                + "pay_approved_revision FROM mch_entity WHERE tenant_no=? AND entity_no=? AND deleted=0",
                tenantNo, entityNo);
        if (rows.isEmpty()) return Eligibility.notApproved();
        var row = rows.getFirst();
        String name = (String) row.get("name");
        String taxId = (String) row.get("pay_registration_no");
        String usage = known((String) row.get("invoice_usage"));
        boolean approved = row.get("pay_approved_revision") != null
                && !BLOCKED.equals(row.get("pay_onboarding_state"));
        String reason = !approved ? NOT_APPROVED
                : usage == null ? NOT_DECLARED
                : EXEMPT_SMALL.equals(usage) ? EXEMPT_SMALL
                : NONE_NATURAL_PERSON.equals(usage) ? NATURAL_PERSON
                : null;
        return new Eligibility(usage, taxId, name, reason == null, reason);
    }

    /** 库里只认三种取值；别的值当未申报。 */
    static String known(String usage) {
        return UNIFORM_INVOICE.equals(usage) || EXEMPT_SMALL.equals(usage) || NONE_NATURAL_PERSON.equals(usage)
                ? usage : null;
    }
}

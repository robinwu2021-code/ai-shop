package ai.neargo.shop.invoice.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.invoice.dto.InvoiceDtos.RegimeProfileVO;
import ai.neargo.shop.invoice.service.InvoiceChannelService;
import ai.neargo.shop.invoice.service.InvoiceSetupService;
import ai.neargo.shop.invoice.service.impl.InvoiceEligibilityGuard;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import ai.neargo.shop.spi.invoice.InvoiceStoreFactsPort;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 发票设置优化 S11、S12：只读，不开事务、不锁行。 */
@Component
public class InvoiceStoreFactsPortImpl implements InvoiceStoreFactsPort {

    private static final String SHARED_STORE = "*";

    private final JdbcTemplate jdbc;
    private final InvoiceSetupService setup;
    private final InvoiceChannelService channels;
    private final InvoiceEligibilityGuard eligibility;

    public InvoiceStoreFactsPortImpl(@Qualifier(ModuleDataSources.INVOICE_DATA_SOURCE) DataSource dataSource,
            InvoiceSetupService setup, InvoiceChannelService channels, InvoiceEligibilityGuard eligibility) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.setup = setup;
        this.channels = channels;
        this.eligibility = eligibility;
    }

    @Override
    public long unsent(String tenantNo, String entityNo, String storeNo) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM ivc_transmission WHERE tenant_no=? AND entity_no=?"
                + " AND store_no=? AND status<>'SENT'", Long.class, tenantNo, entityNo, storeNo);
        return n == null ? 0 : n;
    }

    @Override
    public EntityInvoice entityStatus(String tenantNo, String entityNo) {
        var scope = new Scope(tenantNo, entityNo, SHARED_STORE, null);
        boolean eligible = eligibility.facts(scope).map(e -> e.canIssue()).orElse(false);
        boolean active = setup.profile(scope).map(p -> hasAccount(scope, p)).orElse(false);
        return new EntityInvoice(eligible, active);
    }

    @Override
    public Boolean issuable(String tenantNo, String entityNo, String storeNo) {
        var scope = new Scope(tenantNo, entityNo, storeNo, null);
        var profile = setup.profile(scope);
        if (profile.isEmpty()) return null;
        var p = profile.get();
        return hasAccount(scope, p) && p.providerHoldReason() == null && p.storeCurrentRemaining() > 0;
    }

    /** 有使用中通道账户；没有路由的旧主体看营业人凭据 */
    private boolean hasAccount(Scope scope, RegimeProfileVO p) {
        var shared = new Scope(scope.tenantNo(), scope.entityNo(), SHARED_STORE, null);
        boolean routed = channels.routes(shared).stream()
                .anyMatch(r -> p.regimeCode().equals(r.regimeCode()) && r.activeAccountNo() != null);
        return routed || p.providerCredentialConfigured();
    }
}

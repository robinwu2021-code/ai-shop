package ai.neargo.shop.invoice.service.impl;

import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.invoice.InvoiceEligibilityPort;
import ai.neargo.shop.spi.invoice.InvoiceEligibilityPort.Eligibility;
import ai.neargo.shop.spi.invoice.InvoicePort.Scope;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 发票资格拦截（台湾发票 P1 S8，IV1）：核定免用、未办税籍的个人、未申报、未核准的主体不能开通、不能新开或重开，也不能向厂商领号（手动与巡检自动领号，评审 CR-07）。
 * 作废、折让、查询不经过这里（方案 IQ3）。
 *
 * <p>开关 {@code shop.invoice.eligibility.enforce}（默认 false）：存量主体的 {@code invoice_usage} 补齐前不拦。
 * 打开后，拿不到主体资料（没有 {@link InvoiceEligibilityPort} 实现）一律按未核准拒绝 —— 宁可拦错，不可放错。
 *
 * <p>拒绝：{@code code=10400}，{@code data.reason=INVOICE_NOT_ELIGIBLE}，{@code data.detail} 为资格原因。
 */
@Component
public class InvoiceEligibilityGuard {

    public static final String REASON = "INVOICE_NOT_ELIGIBLE";

    private final ObjectProvider<InvoiceEligibilityPort> port;
    private final boolean enforce;

    public InvoiceEligibilityGuard(ObjectProvider<InvoiceEligibilityPort> port,
            @Value("${shop.invoice.eligibility.enforce:false}") boolean enforce) {
        this.port = port;
        this.enforce = enforce;
    }

    /** 开关关闭时不查库。 */
    public boolean permits(Scope scope) {
        return !enforce || eligibility(scope).canIssue();
    }

    public void require(Scope scope) {
        if (!enforce) return;
        var e = eligibility(scope);
        if (!e.canIssue())
            throw new BizDetailedException(ErrorCode.BAD_REQUEST, Map.of("reason", REASON, "detail", e.reason()));
    }

    /** 拦截开关是否打开。 */
    public boolean enforcing() {
        return enforce;
    }

    /** 主体登记资料（统编、名称、使用类型）；没有端口实现时为空。不受开关影响。 */
    public Optional<Eligibility> facts(Scope scope) {
        var p = port.getIfAvailable();
        return p == null ? Optional.empty() : Optional.ofNullable(p.of(scope.tenantNo(), scope.entityNo()));
    }

    private Eligibility eligibility(Scope scope) {
        var p = port.getIfAvailable();
        return p == null ? Eligibility.notApproved() : p.of(scope.tenantNo(), scope.entityNo());
    }
}

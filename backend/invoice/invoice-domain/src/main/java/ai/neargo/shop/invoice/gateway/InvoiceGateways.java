package ai.neargo.shop.invoice.gateway;

import ai.neargo.shop.invoice.gateway.InvoiceGateway.ProviderAccount;
import ai.neargo.shop.spi.platform.AuditLogPort;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * 已装配的供应商（TDD-发票模块 §19）。领域只经这里找供应商、按能力取用，不认具体厂商类。
 * 编码重复时启动失败（toMap 遇重复键抛异常），不静默覆盖。
 */
@Component
public class InvoiceGateways {

    static final String CALL_ACTION = "INVOICE_PROVIDER_CALL";

    private final Map<String, InvoiceGateway> byCode;
    private final ObjectProvider<AuditLogPort> audit;

    public InvoiceGateways(List<InvoiceGateway> gateways) {
        this(gateways, null);
    }

    @Autowired
    public InvoiceGateways(List<InvoiceGateway> gateways, ObjectProvider<AuditLogPort> audit) {
        byCode = gateways.stream().collect(Collectors.toMap(InvoiceGateway::code, Function.identity()));
        this.audit = audit;
    }

    public Optional<InvoiceGateway> find(String code) {
        return Optional.ofNullable(code == null ? null : byCode.get(code));
    }

    /**
     * 供应商有这项能力才返回；没装或没有该能力为空。
     *
     * <p>上传之外的厂商调用都经这里取，所以留痕也放这里（TDD-发票中等项 §2.2）：返回的实例每次调用后在统一审计记一条
     * {@value #CALL_ACTION}，只记厂商、操作、账号代号、结果种类、耗时，不记参数与回包。
     */
    public <T> Optional<T> capability(String code, Class<T> type) {
        return find(code).filter(type::isInstance).map(g -> traced(code, type, type.cast(g)));
    }

    private <T> T traced(String code, Class<T> type, T target) {
        var port = audit == null ? null : audit.getIfAvailable();
        if (port == null || !type.isInterface()) return target;
        Object proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            if (method.getDeclaringClass() == Object.class) return method.invoke(target, args);
            long started = System.nanoTime();
            String outcome = "OK";
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException e) {
                Throwable cause = e.getCause();
                outcome = cause instanceof ProviderException p ? "PROVIDER_" + p.kind() : cause.getClass().getSimpleName();
                throw cause;
            } finally {
                String account = null;
                if (args != null)
                    for (Object a : args) if (a instanceof ProviderAccount pa) account = pa.accountCode();
                try {
                    port.record(CALL_ACTION, "INVOICE_PROVIDER:" + code, "op=" + type.getSimpleName() + "."
                            + method.getName() + " account=" + account + " outcome=" + outcome
                            + " ms=" + (System.nanoTime() - started) / 1_000_000);
                } catch (RuntimeException ignored) {
                    // 审计按约定不抛；万一抛了也不能盖住厂商调用本身的结果
                }
            }
        });
        return type.cast(proxy);
    }

    /**
     * 能给回执的供应商（TDD-发票中等项 §2.3）。回执是对方给我们的结果，不是我们对厂商的调用，所以不走 {@link #capability} 的留痕；
     * Turnkey 每分钟扫一次目录，记进审计只会淹没真正的厂商调用。
     */
    public Optional<ReceiptCapability> receipts(String code) {
        return find(code).filter(ReceiptCapability.class::isInstance).map(ReceiptCapability.class::cast);
    }

    /** 全部能给回执的供应商，按编码。 */
    public Map<String, ReceiptCapability> receiptSources() {
        var out = new TreeMap<String, ReceiptCapability>();
        byCode.forEach((code, g) -> {
            if (g instanceof ReceiptCapability r) out.put(code, r);
        });
        return out;
    }

    /**
     * 供应商的能力集合（TDD-发票-供应商能力定义完善 D1）：由实现的能力接口与声明的上传报文推导；没装为空。
     * 注销要两样都有：收 REVOKE 上传报文、能查注销进度。
     */
    public Set<ProviderCapability> capabilities(String code) {
        return find(code).map(InvoiceGateways::capabilitiesOf).orElse(Set.of());
    }

    public boolean has(String code, ProviderCapability capability) {
        return capabilities(code).contains(capability);
    }

    static Set<ProviderCapability> capabilitiesOf(InvoiceGateway g) {
        var out = EnumSet.noneOf(ProviderCapability.class);
        if (g instanceof AccountCapability) out.add(ProviderCapability.VERIFY_ACCOUNT);
        if (g instanceof RangeCapability) out.add(ProviderCapability.ALLOCATE_RANGE);
        if (g instanceof QueryCapability) out.add(ProviderCapability.QUERY_STATUS);
        if (g instanceof TrackCapability) out.add(ProviderCapability.MANAGE_TRACKS);
        if (g instanceof BlankRangeCapability) out.add(ProviderCapability.REPORT_BLANK);
        if (g instanceof RevokeStatusCapability && g.profile().accepts(ProviderOperation.REVOKE))
            out.add(ProviderCapability.REVOKE);
        return Set.copyOf(out);
    }

    public boolean requiresAccount(String code) {
        return find(code).map(g -> g.profile().requiresAccount()).orElse(false);
    }

    /** 声明服务某税制（地区）的供应商，按编码排序 —— 供系统指定 / 商家选择时列出候选，不做强制校验。 */
    public List<InvoiceGateway> forRegime(String regimeCode) {
        return byCode.values().stream().filter(g -> g.profile().supports(regimeCode))
                .sorted(Comparator.comparing(InvoiceGateway::code)).toList();
    }
}

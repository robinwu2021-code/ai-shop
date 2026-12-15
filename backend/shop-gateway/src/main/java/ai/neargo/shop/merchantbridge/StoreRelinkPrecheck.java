package ai.neargo.shop.merchantbridge;

import ai.neargo.shop.merchant.paysync.NearPayStoreProfile;
import ai.neargo.shop.merchant.paysync.StoreSnapshotReader;
import ai.neargo.shop.merchant.paysync.StoreSyncProperties;
import ai.neargo.shop.payclient.PaySourceLinkApi;
import ai.neargo.shop.spi.invoice.InvoiceStoreFactsPort;
import ai.neargo.shop.spi.invoice.InvoiceStoreFactsPort.EntityInvoice;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCallException;
import ai.neargo.svc.client.ServiceCalls;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** A current diagnostic; execution rechecks local facts and obtains a durable Pay reservation. */
@Component
public class StoreRelinkPrecheck {
    static final String STORE_HAS_CHANNELS="STORE_HAS_CHANNELS";
    static final String CHANNEL_STATE_UNKNOWN="CHANNEL_STATE_UNKNOWN";
    /** @param targetInvoice 新主体的电子发票状态（发票设置优化 S11）；发票模块没装时为空 */
    public record Inspection(boolean allowed,List<String> blockers,int revokedStaff,boolean executionReady,long storeVersion,
            EntityInvoice targetInvoice) {
        public Inspection(boolean allowed,List<String> blockers,int revokedStaff,boolean executionReady,long storeVersion) {
            this(allowed,blockers,revokedStaff,executionReady,storeVersion,null);
        }
    }
    @Autowired(required = false)
    private ObjectProvider<InvoiceStoreFactsPort> invoices;
    private final StoreRelinkLocalPolicy local;
    private final ObjectProvider<PaySourceLinkApi> payments;
    private final StoreSyncProperties properties;
    private final StoreSnapshotReader snapshots;
    private final boolean enabled;
    public StoreRelinkPrecheck(StoreRelinkLocalPolicy local,ObjectProvider<PaySourceLinkApi> payments,
            StoreSyncProperties properties,StoreSnapshotReader snapshots,
            @Value("${shop.merchant.store-claim.enabled:false}") boolean enabled) {
        this.local=local;this.payments=payments;this.properties=properties;this.snapshots=snapshots;this.enabled=enabled;
    }
    public Inspection inspect(String tenant,String user,String source,String store,String target) {
        var checked=local.inspect(tenant,user,source,store,target,null);
        var blockers=new ArrayList<>(checked.blockers());
        var api=payments.getIfAvailable();
        boolean complete=false;
        if(api==null) blockers.add("PAY_SERVICE_UNKNOWN");
        else {
            var snapshot=snapshots.read(store).orElseThrow();
            try {
                // 经 ServiceCalls 把连不上 / 超时转成 ServiceCallException，才落到下面「支付服务状态未知」那条
                var pay=ServiceCalls.call(ServiceName.PAY,
                        () -> api.relinkCheck(properties.sourceScope(),source,Long.toString(snapshot.storeId()),store));
                complete=pay.complete();
                if(!pay.complete()) blockers.add("FINANCIAL_HISTORY_UNKNOWN");
                if(pay.sourceApplied()) blockers.add("PAY_SERVICE_APPLIED");
                if(pay.associationEver()||pay.paymentHistory()||pay.storedValueHistory()) blockers.add("HAS_TRADES");
                blockers.addAll(pay.blockers());
                // 台湾 P0 S9b：店上还挂着渠道或有在途进件时不能换主体（换了收款就落到别人的商户上）。
                // near-pay 没报这两项时按未知拦住，不当成「没有」
                if(Boolean.TRUE.equals(pay.channelBound())||Boolean.TRUE.equals(pay.onboardingInFlight()))
                    blockers.add(STORE_HAS_CHANNELS);
                else if(pay.channelBound()==null||pay.onboardingInFlight()==null) blockers.add(CHANNEL_STATE_UNKNOWN);
            } catch(ServiceCallException unavailable) {blockers.add("PAY_SERVICE_UNKNOWN");}
        }
        if(!enabled) blockers.add("RELINK_CONCURRENCY_UNAVAILABLE");
        var unique=blockers.stream().distinct().toList();
        return new Inspection(enabled&&complete&&unique.isEmpty(),unique,checked.revokedStaff(),enabled&&complete,
                ((Number)checked.store().get("version")).longValue(),targetInvoice(tenant,target));
    }
    /** 新主体的电子发票状态只是给人看的：查不到就不带，不影响预检结论 */
    private EntityInvoice targetInvoice(String tenant,String target) {
        var invoice=invoices==null?null:invoices.getIfAvailable();
        if(invoice==null||target==null) return null;
        try { return invoice.entityStatus(tenant,target); }
        catch(RuntimeException unknown) { return null; }
    }
}

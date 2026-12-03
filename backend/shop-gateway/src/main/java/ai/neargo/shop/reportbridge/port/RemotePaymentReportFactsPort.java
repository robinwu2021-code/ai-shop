package ai.neargo.shop.reportbridge.port;

import ai.neargo.shop.spi.report.ReportContracts.Owner;
import ai.neargo.shop.spi.report.ReportContracts.SourceKey;
import ai.neargo.shop.spi.report.ReportContracts.SourceQuery;
import ai.neargo.shop.spi.report.ReportContracts.SourceSnapshot;
import ai.neargo.shop.spi.report.ReportPaymentFactsInternalApi;
import ai.neargo.shop.spi.report.ReportSourceFactsPort;
import ai.neargo.shop.svc.ServiceName;
import ai.neargo.svc.client.ServiceCalls;
import org.springframework.beans.factory.ObjectProvider;

public final class RemotePaymentReportFactsPort implements ReportSourceFactsPort {
    private final ObjectProvider<ReportPaymentFactsInternalApi> api;
    public RemotePaymentReportFactsPort(ObjectProvider<ReportPaymentFactsInternalApi> api) { this.api=api; }
    @Override public SourceKey source() { return new SourceKey(Owner.PAY,"PAYMENT"); }
    @Override public SourceSnapshot readSnapshot(SourceQuery query) {
        var client=api.getObject();
        return ServiceCalls.call(ServiceName.PAY,()->client.snapshot(query));
    }
}

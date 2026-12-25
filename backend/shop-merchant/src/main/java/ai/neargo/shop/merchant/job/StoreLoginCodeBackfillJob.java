package ai.neargo.shop.merchant.job;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.job.RecoveryBatch;
import ai.neargo.shop.job.RecoveryBatch.Outcome;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.StoreLoginCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 门店代码补偿（19 号方案 §2.4）：没发码、没关店的门店按建店先后逐个发，每轮最多 {@value #BATCH} 家。
 * 承担三件事：上线后给现有门店补发（补发当月的 yymm，计数器从 1000 起）；某条建店路径漏调 ensure 时补上；当月用尽后下月补上。
 * 由 {@link LoginCodeBackfillTimer} 每 5 分钟触发；可重复执行。
 */
@Component
public class StoreLoginCodeBackfillJob {

    private static final Logger log = LoggerFactory.getLogger(StoreLoginCodeBackfillJob.class);
    static final int BATCH = 500;

    private final MchStoreMapper stores;
    private final StoreLoginCodes codes;

    public StoreLoginCodeBackfillJob(MchStoreMapper stores, StoreLoginCodes codes) {
        this.stores = stores;
        this.codes = codes;
    }

    /** @return 本轮发出的门店代码数 */
    public int runOnce() {
        int issued = RecoveryBatch.run(DataScopeContext.executeWithoutScope(() -> stores.storesWithoutLoginCode(BATCH)),
                storeNo -> Outcome.of(codes.ensure(storeNo).isPresent()),
                (storeNo, e) -> log.warn("[store-login-code] 补发门店 {} 失败，下轮再试：{}", storeNo, e.toString())).done();
        if (issued > 0) log.info("[store-login-code] 本轮补发 {} 家门店代码", issued);
        return issued;
    }
}

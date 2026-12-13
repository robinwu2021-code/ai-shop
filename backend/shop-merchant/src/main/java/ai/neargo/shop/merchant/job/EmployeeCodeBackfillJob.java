package ai.neargo.shop.merchant.job;

import ai.neargo.shop.merchant.service.impl.EmployeeCodes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * 员工编号补偿（19 号方案 §12.7）：老板补成 1001、占用 1001 的员工挪到新号、在职员工没编号的补发。
 * 逐个主体处理，每个主体一个事务、先锁主体行（{@link EmployeeCodes#normalize}）；可重复执行，重跑不变。
 * 由 {@link LoginCodeBackfillTimer} 与门店代码补偿同一调度。
 */
@Component
public class EmployeeCodeBackfillJob {

    private static final Logger log = LoggerFactory.getLogger(EmployeeCodeBackfillJob.class);
    static final int BATCH = 500;

    private final EmployeeCodes codes;

    public EmployeeCodeBackfillJob(EmployeeCodes codes) {
        this.codes = codes;
    }

    /** @return 本轮改动的帐号行数 */
    public int runOnce() {
        int changed = 0;
        for (String entityNo : codes.entitiesToNormalize(BATCH)) {
            try {
                changed += codes.normalize(entityNo);
            } catch (RuntimeException e) {
                log.warn("[employee-code] 主体 {} 补编号失败，下轮再试：{}", entityNo, e.toString());
            }
        }
        if (changed > 0) log.info("[employee-code] 本轮调整 {} 个员工编号", changed);
        return changed;
    }
}

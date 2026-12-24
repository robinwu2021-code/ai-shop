package ai.neargo.shop.promotion.job;

import ai.neargo.job.api.JobResult;
import ai.neargo.shop.promotion.service.AutoCouponService.Progress;

/** 两个自动发券任务共用的结果说明。 */
final class AutoCouponRun {

    private AutoCouponRun() {
    }

    static JobResult result(Progress done) {
        String detail = "发了 " + done.issued() + " 张" + (done.more() ? "，没处理完，下一轮接着发" : "");
        if (done.failed() > 0) {
            return JobResult.failed(detail + "，" + done.failed() + " 条规则没跑完，下一轮接着来",
                    "AUTO_COUPON_INCOMPLETE");
        }
        return JobResult.ok(done.issued() == 0 && !done.more() ? null : detail);
    }
}

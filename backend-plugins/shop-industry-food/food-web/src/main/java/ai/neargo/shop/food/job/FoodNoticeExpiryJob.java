package ai.neargo.shop.food.job;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.job.api.JobHandler;
import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.shop.food.service.FoodNoticeService;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/** 没有设备来领的提醒，过了时效由这里标成过期；设备来领时本来就领不到过期的，所以间隔不必短。 */
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class FoodNoticeExpiryJob implements JobHandler {
    private static final String NAME = "food-notice-expiry";
    private static final int LIMIT = 1000;
    private final ObjectProvider<FoodNoticeService> notices;

    public FoodNoticeExpiryJob(ObjectProvider<FoodNoticeService> notices) {
        this.notices = notices;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public JobResult run(JobInvocation invocation) {
        var service = notices.getIfAvailable();
        if (service == null) return JobResult.failed("Food notices unavailable", "FOOD_NOTICE_UNAVAILABLE");
        try {
            return JobResult.ok("Food notices expired=" + service.expire(LIMIT));
        } catch (RuntimeException unavailable) {
            return JobResult.failed("Food notices unavailable", unavailable.getClass().getSimpleName());
        }
    }

    @Bean
    public JobDeclaration foodNoticeExpiryDeclaration() {
        return new JobDeclaration(NAME, "餐饮提醒过期清理", "把过了 10 分钟时效还没播完的门店提醒标成过期，不生成也不重播提醒",
                "food-core", "0 */10 * * * *", true, 60, 120, true, false);
    }
}

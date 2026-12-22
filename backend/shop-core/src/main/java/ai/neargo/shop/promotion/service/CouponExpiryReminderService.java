package ai.neargo.shop.promotion.service;

import java.time.Instant;

/** 券到期前提醒持券会员。提前几天看配置 {@code shop.promotion.coupon-expiry-reminder.days-before}。 */
public interface CouponExpiryReminderService {

    /**
     * 给每一档「{@code now} 之后第 N 天到期」的券建提醒任务。同一天重跑、多实例同时跑都不会重复提醒。
     *
     * @return 涉及的触达任务数
     */
    int remind(Instant now);
}

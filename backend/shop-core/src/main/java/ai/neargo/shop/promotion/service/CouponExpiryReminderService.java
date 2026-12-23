package ai.neargo.shop.promotion.service;

import java.time.Instant;

/** 券到期前提醒持券会员。提前几天看配置 {@code shop.promotion.coupon-expiry-reminder.days-before}。 */
public interface CouponExpiryReminderService {

    /**
     * 提醒 {@code now} 之后 N 天内到期、还没提醒过这一档的券。进度记在券上：重跑、补跑、多实例同时跑都不会重复提醒，
     * 漏跑的和一次没处理完的，下一轮接着发。
     */
    Progress remind(Instant now);

    /**
     * @param tasks  涉及的触达任务数
     * @param failed 没发成的批次数，下一轮重试
     * @param more   到了一次处理的上限，还有没处理的
     */
    record Progress(int tasks, int failed, boolean more) {
    }
}

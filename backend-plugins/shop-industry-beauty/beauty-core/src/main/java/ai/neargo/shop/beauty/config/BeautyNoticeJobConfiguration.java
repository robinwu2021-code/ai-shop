package ai.neargo.shop.beauty.config;

import ai.neargo.job.api.JobDeclaration;
import ai.neargo.shop.beauty.job.BeautyNoticeJob;
import ai.neargo.shop.beauty.service.impl.BeautyNoticeScan;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** 美业三个定时通知任务与它们的登记（TDD-美业通知提醒与单据打印）；间隔在任务系统里可改。 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
@Profile("api")
@ConditionalOnProperty(name = "shop.job.enabled", havingValue = "true")
public class BeautyNoticeJobConfiguration {
    @Bean
    BeautyNoticeJob beautyAppointmentReminderJob(BeautyNoticeScan scan) {
        return new BeautyNoticeJob(BeautyNoticeJob.APPOINTMENT_REMINDER, scan::appointments);
    }

    @Bean
    JobDeclaration beautyAppointmentReminderDeclaration() {
        return declaration(BeautyNoticeJob.APPOINTMENT_REMINDER, "美业到店提醒", "开始前一天提醒顾客，每张预约每个开始时间一次",
                "0 */10 * * * *");
    }

    @Bean
    BeautyNoticeJob beautyServiceOverdueJob(BeautyNoticeScan scan) {
        return new BeautyNoticeJob(BeautyNoticeJob.SERVICE_OVERDUE, scan::overdue);
    }

    @Bean
    JobDeclaration beautyServiceOverdueDeclaration() {
        return declaration(BeautyNoticeJob.SERVICE_OVERDUE, "美业服务超时提醒", "过了预计结束还没做完的提醒技师，压到下一位的提醒前台",
                "0 * * * * *");
    }

    @Bean
    BeautyNoticeJob beautyTradeExceptionNoticeJob(BeautyNoticeScan scan) {
        return new BeautyNoticeJob(BeautyNoticeJob.TRADE_EXCEPTION, scan::tradeExceptions);
    }

    @Bean
    JobDeclaration beautyTradeExceptionNoticeDeclaration() {
        return declaration(BeautyNoticeJob.TRADE_EXCEPTION, "美业收退款异常通知", "收了款没用上、退了款没收尾的提醒店长，每条一次",
                "20 */10 * * * *");
    }

    private static JobDeclaration declaration(String name, String title, String description, String cron) {
        return new JobDeclaration(name, title, description, "beauty-core", cron, true, 60, 120, true, false);
    }
}

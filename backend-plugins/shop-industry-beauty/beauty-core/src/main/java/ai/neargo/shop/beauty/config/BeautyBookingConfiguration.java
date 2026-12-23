package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.booking.BeautyBooking;
import ai.neargo.shop.beauty.booking.mapper.BookingMappers;
import ai.neargo.shop.beauty.booking.policy.RsvPlatformJoin;
import ai.neargo.shop.beauty.booking.service.impl.BeautyBookingServiceImpl;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.personnel.StaffEmploymentFactsPort;
import java.time.Clock;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/**
 * 美业资源预约引擎（TDD-美业预约收口行业库 §2.5 B2）：表在行业库 {@code rsv_*}，写跑在调用方的行业事务里。
 * 平台人员任职读接口按调用解析，宿主没有它时引擎照样装配，用到 STAFF 时才失败。
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnBeautyEnabled
public class BeautyBookingConfiguration {
    @Bean
    BeautyBooking beautyBooking(BookingMappers.ResourceMapper resources, BookingMappers.ScheduleRuleMapper rules,
            BookingMappers.PersonnelSkillMapper skills, BookingMappers.BucketMapper buckets,
            BookingMappers.BookingMapper bookings, BookingMappers.UnitMapper units,
            BookingMappers.SegmentMapper segments, ObjectProvider<StaffEmploymentFactsPort> platform,
            @Qualifier(ModuleDataSources.INDUSTRY_DATA_SOURCE) DataSource industry,
            @Qualifier(ModuleDataSources.INDUSTRY_TX_MANAGER) PlatformTransactionManager transactions,
            ObjectMapper json, ObjectProvider<Clock> clocks) {
        return new BeautyBookingServiceImpl(new BeautyBookingServiceImpl.BookingTables(resources, rules, skills, buckets,
                bookings, units, segments), new RsvPlatformJoin(platform::getObject), industry, transactions, json,
                clocks.getIfAvailable(Clock::systemUTC));
    }
}

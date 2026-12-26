package ai.neargo.shop.beauty.config;

import ai.neargo.shop.beauty.mapper.BeautyMappers;
import ai.neargo.shop.beauty.policy.ServiceExecutionAccess;
import ai.neargo.shop.beauty.port.BeautyPrintSourceFactsPortImpl;
import ai.neargo.shop.beauty.service.impl.AppointmentPersistence;
import ai.neargo.shop.beauty.service.impl.ServiceTaskTicketServiceImpl;
import ai.neargo.shop.beauty.service.impl.StorePrices;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.print.api.PrintTicketService;
import ai.neargo.shop.spi.member.MemberQueryPort;
import ai.neargo.shop.spi.personnel.PersonnelFactsPort;
import ai.neargo.shop.spi.product.GoodsCatalogQueryPort;
import ai.neargo.shop.spi.user.StoreCardQueryPort;
import ai.neargo.shop.spi.user.UserQueryPort;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** 美业单据接打印中心（TDD-美业通知提醒与单据打印 §2）：与打印中心同进程、开了打印中心时才装配。 */
@AutoConfiguration(after = BeautyBusinessAutoConfiguration.class)
@ConditionalOnBeautyEnabled
@ConditionalOnBean(AppointmentPersistence.class)
@ConditionalOnProperty(name = "shop.print.enabled", havingValue = "true")
public class BeautyPrintAutoConfiguration {
    @Bean
    BeautyPrintSourceFactsPortImpl beautyPrintSourceFactsPort(AppointmentPersistence db,
            BeautyMappers.WorkOrderMapper orders, BeautyMappers.ServiceTaskMapper tasks,
            BeautyMappers.ServiceParticipationMapper participations, ObjectProvider<StoreCardQueryPort> stores,
            ObjectProvider<UserQueryPort> users, ObjectProvider<PersonnelFactsPort> personnel,
            ObjectProvider<GoodsCatalogQueryPort> goods,
            ObjectProvider<MemberQueryPort> members, StorePrices market, ObjectMapper json,
            @Qualifier(ModuleDataSources.PRINT_TX_MANAGER) ObjectProvider<PlatformTransactionManager> printing,
            @Qualifier("beautyReceptionClock") Clock clock) {
        return new BeautyPrintSourceFactsPortImpl(db, orders, tasks, participations,
                new BeautyPrintSourceFactsPortImpl.Lookups(stores, users, personnel, goods, members,
                        market), json,
                printing::getObject, clock);
    }

    /** 技师印自己的任务单（TDD-美业核心流程补齐-第三批）。 */
    @Bean
    ServiceTaskTicketServiceImpl beautyServiceTaskTicketService(AppointmentPersistence db,
            ServiceExecutionAccess execution, BeautyMappers.ServiceTaskMapper tasks, PrintTicketService tickets) {
        return new ServiceTaskTicketServiceImpl(db, execution, tasks, tickets);
    }
}

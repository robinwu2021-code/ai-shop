package ai.neargo.shop.platform.perm;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.risk.mapper.RiskMappers;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/** 表已在交易库、服务库的 Mapper 必须挂在对应句柄上；没绑库时看不出区别，所以比的是注册时点名的工厂。 */
@SpringBootTest
@ActiveProfiles("test")
class ModuleMapperHandleTest {

    @Autowired
    private ConfigurableListableBeanFactory beans;

    @Test
    @DisplayName("建单意向的 Mapper 在交易句柄上，与服务用的交易事务同库")
    void createIntentIsOnTheTradeHandle() {
        onHandle(ModuleDataSources.TRADE_SQL_SESSION_FACTORY, List.of(CreateIntentMapper.class));
    }

    @Test
    @DisplayName("风控的 Mapper 在风控句柄上")
    void riskIsOnTheRiskHandle() {
        onHandle(ModuleDataSources.RISK_SQL_SESSION_FACTORY, List.of(RiskMappers.RiskEventMapper.class,
                RiskMappers.RiskSignalHitMapper.class, RiskMappers.RiskBlacklistMapper.class, RiskMappers.RiskRuleMapper.class));
    }

    @Test
    @DisplayName("运单、轨迹、承运商编码的 Mapper 在物流句柄上")
    void logisticsIsOnTheLogisticsHandle() {
        onHandle(ModuleDataSources.LOGISTICS_SQL_SESSION_FACTORY,
                List.of(ai.neargo.shop.logistics.mapper.LogisticsMappers.class.getDeclaredClasses()));
    }

    private void onHandle(String handle, List<Class<?>> mappers) {
        for (Class<?> type : mappers) {
            String[] names = beans.getBeanNamesForType(type);
            assertThat(names).as(type.getSimpleName()).hasSize(1);
            Object ref = beans.getBeanDefinition(names[0]).getPropertyValues().get("sqlSessionFactory");
            assertThat(ref).as(names[0]).isInstanceOf(RuntimeBeanReference.class);
            assertThat(((RuntimeBeanReference) ref).getBeanName()).as(names[0]).isEqualTo(handle);
        }
    }
}

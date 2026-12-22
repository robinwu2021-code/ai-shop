package ai.neargo.shop.platform.perm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.risk.mapper.RiskMappers;
import ai.neargo.shop.trade.mapper.CheckoutMappers;
import ai.neargo.shop.trade.mapper.ManualAdmissionMapper;
import ai.neargo.shop.trade.mapper.ServiceExecutionMapper;
import ai.neargo.shop.trade.order.mapper.CreateIntentMapper;
import java.util.List;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.config.RuntimeBeanReference;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 表已在交易库、服务库的 Mapper 必须挂在对应句柄上；没绑库时看不出区别，所以比的是注册时点名的工厂。 */
@SpringBootTest
@ActiveProfiles("test")
class ModuleMapperHandleTest {

    @Autowired
    private ConfigurableListableBeanFactory beans;
    @Autowired
    @Qualifier("sqlSessionFactory")
    private SqlSessionFactory factory;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    @DisplayName("结账与建单意向的 Mapper 在交易句柄上，与服务用的交易事务同库")
    void checkoutAndCreateIntentAreOnTheTradeHandle() {
        onHandle(ModuleDataSources.TRADE_SQL_SESSION_FACTORY, List.of(CreateIntentMapper.class,
                CheckoutMappers.PaymentRequestMapper.class, CheckoutMappers.OperationMapper.class,
                CheckoutMappers.QuoteMapper.class, CheckoutMappers.ConfirmationMapper.class,
                CheckoutMappers.LineMapper.class));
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

    @ParameterizedTest
    @ValueSource(strings = {"lockExecutionSourceLines", "lockLine"})
    @DisplayName("锁结账行的语句只用表里有的列：结账行没有 order_no，订单号从操作头核对")
    void sourceLineLocksUseExistingColumns(String method) {
        Class<?> mapper = method.equals("lockLine") ? ServiceExecutionMapper.class : ManualAdmissionMapper.class;
        String sql = factory.getConfiguration().hasStatement(mapper.getName() + "." + method)
                ? sql(factory, mapper, method) : sql(beans.getBean(ModuleDataSources.TRADE_SQL_SESSION_FACTORY,
                        SqlSessionFactory.class), mapper, method);
        Object[] none = new Object[(int) sql.chars().filter(c -> c == '?').count()];
        assertThatCode(() -> jdbc.queryForList(sql, none)).doesNotThrowAnyException();
    }

    private static String sql(SqlSessionFactory factory, Class<?> mapper, String method) {
        return factory.getConfiguration().getMappedStatement(mapper.getName() + "." + method)
                .getBoundSql(mock(Object.class, RETURNS_DEEP_STUBS)).getSql();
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

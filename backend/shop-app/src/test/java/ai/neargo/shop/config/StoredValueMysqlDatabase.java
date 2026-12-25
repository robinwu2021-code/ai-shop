package ai.neargo.shop.config;

import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;

import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.numbering.CountingNumbers;
import ai.neargo.shop.spi.user.StoreOwnershipWritePort;
import ai.neargo.shop.storedvalue.entity.SvPlan;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.AccountMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.EntryMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.HoldAllocationMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.LotMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.PlanMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.RechargeMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UsageMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.UseIntentMapper;
import ai.neargo.shop.storedvalue.mapper.StoredValueMappers.VoucherMapper;
import ai.neargo.shop.storedvalue.service.StoredValueCurrency;
import ai.neargo.shop.storedvalue.service.StoredValueCustomers;
import ai.neargo.shop.storedvalue.service.StoredValueLedger;
import ai.neargo.shop.storedvalue.service.StoredValuePaymentService;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.CreateCmd;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.ReceiveCmd;
import ai.neargo.shop.storedvalue.service.StoredValueSettings;
import ai.neargo.shop.storedvalue.service.impl.StoredValuePaymentServiceImpl;
import ai.neargo.shop.storedvalue.service.impl.StoredValueRechargeServiceImpl;
import ai.neargo.shop.spi.trade.StoredValueTenderPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.user.PersonPort.PersonView;
import ai.neargo.shop.store.mapper.PaymentMappers.TerminalPaymentMapper;
import ai.neargo.shop.trade.order.printing.BusinessPrintFactService;
import ai.neargo.shop.trade.mapper.StoredValueTenderMapper;
import ai.neargo.shop.trade.mapper.TradeMappers.SubOrderMapper;
import ai.neargo.shop.trade.port.StoredValueTenderPortImpl;
import ai.neargo.shop.trade.service.CollectionAttempts;
import ai.neargo.shop.trade.service.StoreOrderRefundService;
import ai.neargo.shop.trade.service.StoreOrderSettlementService;
import ai.neargo.shop.trade.service.StoreOrderSplitService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.mockito.Mockito;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** 储值的 MySQL 测试共用：按迁移从零建会员营销库和交易库各一个，配上真实 Mapper。用完 {@link #close()} 删库。 */
public final class StoredValueMysqlDatabase implements AutoCloseable {

    public static final String ENTITY = "E1";
    public static final String STORE = "S1";

    private final JdbcTemplate root;
    private final String suffix = UUID.randomUUID().toString().replace("-", "");
    private final SqlSessionTemplate member;
    public final JdbcTemplate memberDb;
    public final JdbcTemplate tradeDb;
    public final DataSourceTransactionManager memberTx;
    public final StoredValueTenderPort tender;
    public final StoredValueLedger ledger;
    public final StoredValueCustomers customers = mock(StoredValueCustomers.class);

    public StoredValueMysqlDatabase() throws Exception {
        String url = System.getenv("COMMERCE_MYSQL_URL");
        assumeTrue(url != null && url.matches("jdbc:mysql://127\\.0\\.0\\.1:[0-9]+/\\?.*"));
        String user = System.getenv("COMMERCE_MYSQL_USER");
        String password = System.getenv("COMMERCE_MYSQL_PASSWORD");
        root = new JdbcTemplate(new DriverManagerDataSource(url, user, password));
        root.execute("CREATE DATABASE trade_fw_svm_" + suffix);
        root.execute("CREATE DATABASE trade_fw_svt_" + suffix);
        DataSource memberDs = new DriverManagerDataSource(url.replace("/?", "/trade_fw_svm_" + suffix + "?"), user,
                password);
        DataSource tradeDs = new DriverManagerDataSource(url.replace("/?", "/trade_fw_svt_" + suffix + "?"), user,
                password);
        MemberSchemaConfig.migrate(memberDs);
        TradeSchemaConfig.migrate(tradeDs, "classpath:db/n_trade");
        memberDb = new JdbcTemplate(memberDs);
        tradeDb = new JdbcTemplate(tradeDs);
        member = session(memberDs, PlanMapper.class, AccountMapper.class, LotMapper.class, RechargeMapper.class,
                VoucherMapper.class, EntryMapper.class, HoldAllocationMapper.class, UseIntentMapper.class,
                UsageMapper.class);
        memberTx = new DataSourceTransactionManager(memberDs);
        ledger = new StoredValueLedger(mapper(AccountMapper.class), mapper(LotMapper.class),
                mapper(VoucherMapper.class), mapper(EntryMapper.class));
        var receipts = new StoredValueTenderPortImpl(session(tradeDs, StoredValueTenderMapper.class)
                .getMapper(StoredValueTenderMapper.class), mock(StoreOwnershipWritePort.class),
                mock(TerminalPaymentMapper.class), mock(SubOrderMapper.class), mock(StoreOrderSettlementService.class),
                mock(CollectionAttempts.class), mock(StoreOrderSplitService.class),
                mock(StoreOrderRefundService.class),
                mock(BusinessPrintFactService.class), new DataSourceTransactionManager(tradeDs));
        receipts.setSequenceNumbers(new CountingNumbers());
        tender = receipts;
    }

    public <T> T mapper(Class<T> type) {
        return member.getMapper(type);
    }

    /** 方案固定是充 10000 送 1000 */
    public StoredValueRechargeService recharges(StoredValueTenderPort port) {
        SvPlan plan = new SvPlan();
        plan.setTemplateNo("PLAN1");
        plan.setTitle("充一百送十块");
        plan.setCurrency("TWD");
        plan.setPaidAmount(10000L);
        plan.setBonusAmount(1000L);
        var plans = mock(StoredValuePlanService.class);
        Mockito.when(plans.requireActive(any(), any(), any())).thenReturn(plan);
        return new StoredValueRechargeServiceImpl(mapper(RechargeMapper.class), mapper(LotMapper.class), plans,
                customers, ledger, port, mock(MerchantQueryPort.class), new StoredValueSettings(true, true, 5, ""),
                memberTx);
    }

    /** 门店订单那一侧由 {@code port} 决定；登录用户号就是人档号 */
    @SuppressWarnings("unchecked")
    public StoredValuePaymentService payments(StoredValueTenderPort port) {
        var people = mock(PersonPort.class);
        Mockito.when(people.findByUser(any())).thenAnswer(a -> Optional.of(new PersonView(a.getArgument(0), "8000",
                a.getArgument(0), "138****8000")));
        var currencies = mock(StoredValueCurrency.class);
        Mockito.when(currencies.of(any())).thenReturn(new StoredValueCurrency.Money("TWD", 2));
        return new StoredValuePaymentServiceImpl(mapper(UseIntentMapper.class), mapper(HoldAllocationMapper.class),
                mapper(UsageMapper.class), mapper(AccountMapper.class), ledger, customers, currencies, port, people,
                mock(MerchantQueryPort.class), new StoredValueSettings(true, true, 5, ""), mock(ObjectProvider.class),
                memberTx);
    }

    /** 给这个人建一张待收款的充值单 */
    public String createRecharge(StoredValueRechargeService service, String person) {
        Mockito.when(customers.require(any(), any(), any(), any(), any())).thenReturn(person);
        return service.create(new CreateCmd(ENTITY, STORE, "U1", UUID.randomUUID().toString(), "PLAN1", null, "MB1"))
                .rechargeNo();
    }

    public static ReceiveCmd receive(String rechargeNo) {
        return new ReceiveCmd(ENTITY, STORE, "U1", rechargeNo, "CASH", 10000, null, null);
    }

    /** 同时跑，等全部结束；抛的异常原样放在 {@link Future} 里 */
    public static <T> List<Future<T>> together(List<Callable<T>> actions) throws Exception {
        var barrier = new CyclicBarrier(actions.size());
        List<Callable<T>> gated = new ArrayList<>();
        for (Callable<T> action : actions) {
            gated.add(() -> {
                barrier.await();
                return action.call();
            });
        }
        try (var pool = Executors.newFixedThreadPool(actions.size())) {
            return pool.invokeAll(gated);
        }
    }

    @Override
    public void close() {
        root.execute("DROP DATABASE IF EXISTS trade_fw_svm_" + suffix);
        root.execute("DROP DATABASE IF EXISTS trade_fw_svt_" + suffix);
    }

    private static SqlSessionTemplate session(DataSource ds, Class<?>... mappers) throws Exception {
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(ds);
        factory.setConfiguration(configuration);
        // 与正式的会话工厂一致（ModuleDataSourceRegistrar）：时间、操作人、版本由它填
        factory.setGlobalConfig(new GlobalConfig().setMetaObjectHandler(new AuditMetaObjectHandler())
                .setDbConfig(new GlobalConfig.DbConfig()));
        var sessions = new SqlSessionTemplate(factory.getObject());
        // Mapper 要在全局配置生效之后再加，先加的话认不到上面的填充器
        for (Class<?> m : mappers) configuration.addMapper(m);
        return sessions;
    }
}

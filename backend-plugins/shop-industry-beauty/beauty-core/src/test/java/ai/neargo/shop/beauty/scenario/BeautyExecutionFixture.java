package ai.neargo.shop.beauty.scenario;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.shop.auth.LoginUser;
import ai.neargo.shop.common.AuditMetaObjectHandler;
import ai.neargo.shop.common.CashSteps;
import ai.neargo.shop.common.config.PrimaryPersistenceConfiguration;
import ai.neargo.shop.spi.pay.MarketPort;
import ai.neargo.shop.spi.user.MerchantQueryPort;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/** Every suite owns a disposable database; fixture seeds do not masquerade as a business or resource service. */
abstract class BeautyExecutionFixture {
    BeautySchemaMigrationIT database;
    JdbcTemplate sql;
    static final LocalDateTime T0 = LocalDateTime.of(2026, 10, 20, 10, 0);

    Class<?> required(String name) {
        return assertDoesNotThrow(() -> Class.forName("ai.neargo.shop.beauty." + name));
    }
    void initialize(String... entities) throws Exception {
        for (String name : entities) {
            required("entity." + name);
        }
        database = new BeautySchemaMigrationIT();
        database.isolatedDatabase();
        database.initialize("migrate");
        sql = database.sql();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                LoginUser.merchant("ACTOR", "operator"), null, List.of()));
    }
    /** 门店 S 归主体 E，在台湾市场（币种 TWD、库内两位小数、时区台北），与上线的市场配置一样。 */
    ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withUserConfiguration(
                        PrimaryPersistenceConfiguration.class, BeautyModuleHandles.class,
                        required("config.BeautyPersistenceConfiguration"))
                .withBean(AuditMetaObjectHandler.class)
                .withBean(ai.neargo.shop.spi.product.ServiceDefinitionPort.class,
                        () -> new TestServiceDefinitionPort(sql))
                .withBean(MerchantQueryPort.class, () -> (MerchantQueryPort) Proxy.newProxyInstance(
                        MerchantQueryPort.class.getClassLoader(), new Class<?>[] {MerchantQueryPort.class},
                        (proxy, method, args) -> {
                            if ("staffDisplayNames".equals(method.getName())) return java.util.Map.of("A", "王店長");
                            if (!"marketOf".equals(method.getName())) throw new AssertionError(method.getName());
                            return "E".equals(args[0]) ? "TW" : null;
                        }))
                .withBean(MarketPort.class, () -> (MarketPort) Proxy.newProxyInstance(
                        MarketPort.class.getClassLoader(), new Class<?>[] {MarketPort.class},
                        (proxy, method, args) -> {
                            var taiwan = new MarketPort.MarketBrief("TW", "台灣", "TWD", 2, "Asia/Taipei", 1, true);
                            return switch (method.getName()) {
                                case "all" -> List.of(taiwan);
                                case "find" -> Optional.of(taiwan).filter(m -> m.market().equals(args[0]));
                                default -> throw new AssertionError(method.getName());
                            };
                        }))
                .withBean(CashSteps.class)
                .withPropertyValues(database.dataSourceProperties())
                .withPropertyValues("shop.beauty.enabled=true");
    }
    @SuppressWarnings("unchecked")
    BaseMapper<Object> mapper(ApplicationContext context, String name) {
        return (BaseMapper<Object>) context.getBean(required("mapper.BeautyMappers$" + name));
    }
    Object call(ApplicationContext context, String mapperName, String method, Object... args) {
        Object mapper = mapper(context, mapperName);
        var target = Arrays.stream(mapper.getClass().getMethods())
                .filter(item -> item.getName().equals(method) && item.getParameterCount() == args.length)
                .findFirst().orElseThrow();
        try {
            return target.invoke(mapper, args);
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw new AssertionError(ex.getCause());
        } catch (ReflectiveOperationException ex) {
            throw new AssertionError(ex);
        }
    }
    Object row(String entity, Object... fields) {
        var bean = new BeanWrapperImpl(required("entity." + entity));
        for (int i = 0; i < fields.length; i += 2) {
            bean.setPropertyValue((String) fields[i], fields[i + 1]);
        }
        return bean.getWrappedInstance();
    }
    <V> V tx(ApplicationContext context, Supplier<V> body) {
        return DataScopeContext.executeWithoutScope(() ->
                new TransactionTemplate(context.getBean(PlatformTransactionManager.class))
                        .execute(status -> body.get()));
    }
    /** 行业表上的 Mapper 用行业句柄的事务（独立行业库时它和主库事务是两回事）。 */
    <V> V industryTx(ApplicationContext context, Supplier<V> body) {
        return DataScopeContext.executeWithoutScope(() ->
                new TransactionTemplate(context.getBean(
                        ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY_TX_MANAGER,
                        PlatformTransactionManager.class)).execute(status -> body.get()));
    }
    /**
     * 服务定义种子（TDD §2.8 P5）：商品 G 在门店 S 的下一版（第一次是 1），发布于 {@code T0} 前一年；
     * 每个要求编号一条「MAIN 角色、STAFF 资源、技能 G、时长同服务」的要求。返回版本号（美业字段里的版本号就是它的字符串）。
     */
    int definition(int duration, int before, int after, List<String> notes, String... requirementNos) {
        return TestServiceDefinitionPort.seed(sql, "E", "S", "G", duration, before, after, notes,
                java.util.Arrays.stream(requirementNos).map(no -> new ai.neargo.shop.spi.product.ServiceDefinitionPort
                        .Requirement(no, "MAIN", "STAFF", "G", 1, 0, 0, duration, "ANY_QUALIFIED")).toList(),
                T0.minusYears(1).toInstant(java.time.ZoneOffset.UTC));
    }
    void seed(String table, Object... fields) {
        var values = new LinkedHashMap<String, Object>();
        values.put("tenant_no", "MAIN");
        values.put("entity_no", "E");
        values.put("created_at", T0);
        values.put("updated_at", T0);
        values.put("created_by", "SEED");
        values.put("updated_by", "SEED");
        values.put("version", 0L);
        values.put("deleted", 0);
        for (int i = 0; i < fields.length; i += 2) {
            values.put((String) fields[i], fields[i + 1]);
        }
        sql.update(
                "INSERT INTO "
                        + table
                        + " ("
                        + String.join(",", values.keySet())
                        + ") VALUES ("
                        + String.join(",", Collections.nCopies(values.size(), "?"))
                        + ")",
                values.values().toArray());
    }
    /** 门店 S 的一位散客，令牌是 43 个 t。 */
    void guest(String guestNo) {
        seed("ind_guest_registration", "store_no", "S", "guest_no", guestNo, "status", "REGISTERED",
                "claim_token_hash", ai.neargo.shop.beauty.policy.GuestCredentialCrypto.hash("t".repeat(43)),
                "actor_no", "A", "actor_kind", "USR", "version", 1L);
    }
    /** 把散客认到账号上。 */
    void claimed(String guestNo, String user) {
        sql.update("UPDATE ind_guest_registration SET status='CLAIMED',claimed_user_no=?,claimed_at=NOW(3),"
                + "claim_actor_no='A',claim_actor_kind='USR',version=2 WHERE guest_no=?", user, guestNo);
    }
    void appointment(String number, String store) {
        seed("bty_appointment", "appointment_no", number, "store_no", store, "source", "PHONE",
                "status", "CONFIRMED", "start_at", T0, "end_at", T0.plusHours(1), "timezone", "UTC",
                "hold_no", "HOLD", "policy_version_no", "PV");
    }
    void workOrder(String number, String store) {
        seed("bty_work_order", "work_order_no", number, "store_no", store, "customer_ref", "C",
                "status", "IN_SERVICE", "scope_revision", 1L, "scope_frozen", 0, "started_at", T0);
    }
    void task(String number, String order) {
        seed("bty_service_task", "task_no", number, "work_order_no", order, "scope_revision", 1L,
                "sku_no", "SKU", "definition_version_no", "DV", "qty", 2, "done_qty", 0,
                "voided_qty", 0, "uom", "COUNT", "status", "IN_SERVICE", "binding_revision", 1L,
                "started_at", T0, "execution_snapshot", "{}");
    }
    @AfterEach
    void clear() {
        DataScopeContext.clear();
        SecurityContextHolder.clearContext();
        if (database != null) database.dropDatabases();
    }
}

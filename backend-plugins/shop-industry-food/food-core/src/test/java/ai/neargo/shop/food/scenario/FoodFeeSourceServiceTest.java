package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.config.FoodFeatures;
import ai.neargo.shop.food.dto.FoodFeeSourceContracts.BindReq;
import ai.neargo.shop.food.dto.FoodFeeSourceContracts.BindingVO;
import ai.neargo.shop.food.dto.StoreOperationPolicyResultVO;
import ai.neargo.shop.food.mapper.FoodBusinessOperationsMapper;
import ai.neargo.shop.food.mapper.FoodMappers.CheckMapper;
import ai.neargo.shop.food.mapper.FoodMappers.FeeSourceBindingMapper;
import ai.neargo.shop.food.service.StoreOperationService;
import ai.neargo.shop.food.service.impl.FoodFeeSourceServiceImpl;
import ai.neargo.shop.spi.trade.IndustryTableFeePort;
import ai.neargo.shop.spi.trade.PricingFeeFacts.Kind;

import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Consumer;

/** 附加费绑定（TDD-餐饮附加费开关与两张表 §2）：收不到的不让绑，保存与防重记录同成同败。 */
class FoodFeeSourceServiceTest extends FoodWriteGuardFixture {
    private record Context(Fixture f, SqlSessionTemplate sql) {
        /** @param on 打开的开关 */
        FoodFeeSourceServiceImpl service(String payPolicy, boolean retail, String... on) {
            var environment = new MockEnvironment();
            for (String name : on) environment.setProperty("shop.food." + name + ".enabled", "true");
            var policies = mock(StoreOperationService.class);
            when(policies.getPolicy(any(), any(), any()))
                    .thenReturn(new StoreOperationPolicyResultVO("P", "UTC", 0, payPolicy, List.of(), 1));
            var port = retail ? mock(IndustryTableFeePort.class) : null;
            return new FoodFeeSourceServiceImpl(new FoodBusinessOperationsMapper(f.source()),
                    sql.getMapper(FeeSourceBindingMapper.class), sql.getMapper(CheckMapper.class), policies, () -> port,
                    FoodFeatures.of(environment), new ObjectMapper());
        }

        BindingVO bind(FoodFeeSourceServiceImpl service, BindReq req, String key) {
            return f.tx().execute(t -> service.bind("E", "A", "BOSS", req, key));
        }

        ErrorCode refused(FoodFeeSourceServiceImpl service, BindReq req) {
            try {
                bind(service, req, "refused");
            } catch (BizException e) {
                return e.errorCode();
            }
            return null;
        }

        int count(String table) {
            return f.sql().queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        }
    }

    private void run(Consumer<Context> test) {
        runner().run(context -> {
            var f = prepare(context);
            f.sql().execute("CREATE ALIAS IF NOT EXISTS UTC_TIMESTAMP FOR"
                    + " 'ai.neargo.shop.food.scenario.OrderOperationsAcceptanceTest.utc'");
            ReceiptTable.create(f.sql());
            IndustrySchema.create(f.source(), "fnb_fee_source_binding", "fnb_check");
            f.sql().update("INSERT INTO fnb_check(entity_no,check_no,store_no,business_date,policy_no,party_size,"
                    + "pay_mode,status,opened_at,service_state,created_by,updated_by) VALUES('E','C1','A',CURRENT_DATE,'P',2,"
                    + "'POSTPAY','OPEN',CURRENT_TIMESTAMP(3),'OPEN','S','S')");
            var sql = context.getBean(SqlSessionTemplate.class);
            for (var type : List.of(FeeSourceBindingMapper.class, CheckMapper.class))
                if (!sql.getConfiguration().hasMapper(type)) sql.getConfiguration().addMapper(type);
            test.accept(new Context(f, sql));
        });
    }

    private static BindReq request(long version, String check, Kind kind, List<String> refs, boolean enabled) {
        return new BindReq(version, check, "R-" + kind, "0", kind, "TABLE",
                kind == Kind.PACKAGING ? BigDecimal.ONE : null, refs, null, "设附加费", enabled);
    }

    @Test
    void aBindingIsSavedChangedAndReplayed() {
        run(c -> {
            var service = c.service("POSTPAY", true, "fees");
            var first = c.bind(service, request(-1, null, Kind.SERVICE, null, true), "k1");
            assertThat(first.version()).isZero();
            assertThat(first.contractScopeNo()).isNull();
            assertThat(c.bind(service, request(-1, null, Kind.SERVICE, null, true), "k1")).isEqualTo(first);
            c.bind(service, request(-1, "C1", Kind.SERVICE, null, false), "k2");
            assertThat(c.bind(service, request(0, null, Kind.SERVICE, null, false), "k3").version()).isEqualTo(1);
            assertThat(c.refused(service, request(0, null, Kind.SERVICE, null, true))).isEqualTo(ErrorCode.CONFLICT);

            assertThat(service.bindings("E", "A", null)).extracting(BindingVO::checkNo).containsOnlyNulls().hasSize(1);
            assertThat(service.bindings("E", "A", "C1")).extracting(BindingVO::checkNo).containsExactly(null, "C1");
        });
    }

    /** 收不到的不让绑，停掉总是可以 */
    @Test
    void onlyFeesThatWillBeCollectedCanBeBound() {
        run(c -> {
            var refused = ErrorCode.PRICING_OWNER_UNSUPPORTED;
            var table = c.service("POSTPAY", true, "fees");
            for (var kind : List.of(Kind.PACKAGING, Kind.HOTPOT))
                assertThat(c.refused(table, request(-1, null, kind, null, true))).as("%s", kind).isEqualTo(refused);
            assertThat(c.refused(table, request(-1, null, Kind.SERVICE, List.of("A"), true)))
                    .isEqualTo(ErrorCode.BAD_REQUEST);
            assertThat(c.refused(table, request(-1, "C9", Kind.SERVICE, null, true))).isEqualTo(ErrorCode.NOT_FOUND);

            var prepay = c.service("PREPAY", true, "fees");
            for (var kind : List.of(Kind.SERVICE, Kind.TEA, Kind.MINIMUM, Kind.PACKAGING))
                assertThat(c.refused(prepay, request(-1, null, kind, null, true))).as("%s", kind).isEqualTo(refused);

            assertThat(c.refused(c.service("POSTPAY", false, "fees"), request(-1, null, Kind.TEA, null, true)))
                    .as("零售没接上").isEqualTo(refused);
            assertThat(c.refused(c.service("POSTPAY", true, "order-fees"), request(-1, null, Kind.TEA, null, true)))
                    .isEqualTo(refused);
            var closed = c.service("POSTPAY", true);
            assertThat(c.refused(closed, request(-1, null, Kind.TEA, null, true))).isEqualTo(refused);
            assertThat(closed.bindings("E", "A", null)).isEmpty();
            assertThat(c.count("fnb_fee_source_binding")).isZero();

            var orders = c.service("PREPAY", true, "order-fees");
            assertThat(c.refused(orders, request(-1, null, Kind.TEA, null, true))).isEqualTo(refused);
            c.bind(orders, request(-1, null, Kind.SERVICE, null, true), "k1");
            c.bind(orders, request(-1, null, Kind.PACKAGING, null, true), "k2");
            assertThat(c.bind(prepay, request(0, null, Kind.SERVICE, null, false), "k3").enabled()).isFalse();
        });
    }

    /** 绑定没存成，防重记录也不留下；同一个键修好后还能再存 */
    @Test
    void theBindingAndItsReceiptStandOrFallTogether() {
        run(c -> {
            var service = c.service("POSTPAY", true, "fees");
            c.f().sql().execute("ALTER TABLE fnb_fee_source_binding RENAME TO away");
            assertThatThrownBy(() -> c.bind(service, request(-1, null, Kind.SERVICE, null, true), "k1"));
            assertThat(c.count("fnb_operation_receipt")).isZero();
            c.f().sql().execute("ALTER TABLE away RENAME TO fnb_fee_source_binding");
            c.bind(service, request(-1, null, Kind.SERVICE, null, true), "k1");
            assertThat(c.count("fnb_operation_receipt")).isOne();
        });
    }
}

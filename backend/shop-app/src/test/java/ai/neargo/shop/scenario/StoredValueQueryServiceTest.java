package ai.neargo.shop.scenario;

import ai.neargo.common.data.scope.DataScopeContext;
import ai.neargo.common.data.scope.DataScopeSpec;
import ai.neargo.shop.auth.ScopeDim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.user.PersonPort;
import ai.neargo.shop.spi.user.PersonPort.PersonView;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.AccountVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyRecordVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.MyStoreVO;
import ai.neargo.shop.storedvalue.dto.StoredValueQueryVOs.RecordVO;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValueQueryService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.CreateCmd;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.ReceiveCmd;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 余额与流水：店员只看本店，顾客只看自己、且看不到本金和赠金。 */
@SpringBootTest(properties = {"shop.stored-value.recharge-enabled=true",
        "spring.datasource.url=jdbc:h2:mem:stored-value-query;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class StoredValueQueryServiceTest {

    @Autowired private StoredValueQueryService queries;
    @Autowired private StoredValueRechargeService recharges;
    @Autowired private StoredValuePlanService plans;
    @Autowired private JdbcTemplate db;
    @MockitoBean private PersonPort people;

    private final String entity = "M-SVQ-" + id();
    private final String store = "S-SVQ-" + id();
    private final String sibling = "S-SVQ-" + id();
    private final String person = "P-SVQ-" + id();
    private String accountNo;

    @BeforeEach
    void rechargeOnce() {
        StoreOwnerFixture.store(db, entity, store);
        StoreOwnerFixture.store(db, entity, sibling);
        db.update("INSERT INTO mbr_member(tenant_no,member_no,scope_type,scope_no,entity_no,first_store_no,person_no,"
                + "status) VALUES('MAIN',?,'ENTITY',?,?,?,?,'ACTIVE')", "MB-" + store, entity, entity, store, person);
        var view = new PersonView(person, "8000", "U-" + person, "138****8000");
        when(people.find(person)).thenReturn(Optional.of(view));
        when(people.findByUser("U-" + person)).thenReturn(Optional.of(view));
        when(people.findByPhoneTail("8000")).thenReturn(List.of(person));
        when(people.matchPhones(any(), any())).thenReturn(List.of(view));
        String plan = plans.create(new StoredValuePlanService.CreateCmd(entity, store, "U1", "充一百送十块", 10000,
                1000, null)).planNo();
        String no = recharges.create(new CreateCmd(entity, store, "U1", id(), plan, null, "MB-" + store)).rechargeNo();
        accountNo = recharges.receive(new ReceiveCmd(entity, store, "U1", no, "CASH", 10000, null, null)).accountNo();
    }

    /** 真的登入时带着店员自己的数据范围：按会员号充值、看余额、看储值单、撤销都要照常 */
    @Test
    void works_under_the_signed_in_staff_data_scope() {
        DataScopeContext.set(DataScopeSpec.of(ScopeDim.SELF, Set.of("U1")));
        try {
            String member = "MB-" + store;
            assertThat(queries.accountOf(entity, store, "U1", null, member).balanceMinor()).isEqualTo(11000);
            String plan = plans.create(new StoredValuePlanService.CreateCmd(entity, store, "U1", "充二百", 20000,
                    0, null)).planNo();
            String no = recharges.create(new CreateCmd(entity, store, "U1", id(), plan, null, member)).rechargeNo();
            recharges.receive(new ReceiveCmd(entity, store, "U1", no, "CASH", 20000, null, null));
            assertThat(queries.accountOf(entity, store, "U1", null, member).balanceMinor()).isEqualTo(31000);
            assertThat(queries.records(entity, store, accountNo, null, 20).items()).hasSize(2);
            assertThat(recharges.list(entity, store, member, null, 20)).hasSize(2);
        } finally {
            DataScopeContext.clear();
        }
    }

    @Test
    void consumer_view_hides_principal_and_bonus() {
        assertThat(queries.myStores("U-" + person)).extracting(MyStoreVO::storeNo, MyStoreVO::balanceMinor)
                .containsExactly(tuple(store, 11000L));
        MyRecordVO record = queries.myRecords("U-" + person, store, null, 20).items().getFirst();
        assertThat(record).extracting(MyRecordVO::type, MyRecordVO::amountMinor, MyRecordVO::balanceAfterMinor)
                .containsExactly("RECHARGE", 11000L, 11000L);
        assertThat(queries.myRecord("U-" + person, record.recordNo())).isEqualTo(record);
        refused(() -> queries.myRecord("U-OTHER", record.recordNo()));
        assertThat(Stream.of(MyStoreVO.class, MyRecordVO.class).flatMap(t -> Arrays.stream(t.getRecordComponents()))
                .map(RecordComponent::getName)).noneMatch(n -> n.contains("principal") || n.contains("bonus"));
    }

    @Test
    void merchant_cannot_read_other_store() {
        assertThat(queries.accounts(entity, store, "8000", null, 20).items())
                .extracting(AccountVO::accountNo, AccountVO::phoneMasked, AccountVO::principalMinor)
                .containsExactly(tuple(accountNo, "138****8000", 10000L));
        RecordVO record = queries.records(entity, store, accountNo, null, 20).items().getFirst();

        assertThat(queries.accounts(entity, sibling, null, null, 20).items()).isEmpty();
        refused(() -> queries.account(entity, sibling, accountNo));
        refused(() -> queries.records(entity, sibling, accountNo, null, 20));
        refused(() -> queries.record(entity, sibling, record.recordNo()));
        refused(() -> queries.accountOf(entity, sibling, "U1", null, "MB-" + store));
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 12);
    }

    private static void refused(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));
    }
}

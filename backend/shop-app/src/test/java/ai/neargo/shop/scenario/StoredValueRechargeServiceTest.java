package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.storedvalue.dto.StoredValueRechargeVOs.RechargeVO;
import ai.neargo.shop.storedvalue.entity.SvRecharge;
import ai.neargo.shop.storedvalue.service.StoredValueCustomers;
import ai.neargo.shop.storedvalue.service.StoredValuePlanService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.CloseCmd;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.CreateCmd;
import ai.neargo.shop.storedvalue.service.StoredValueRechargeService.ReceiveCmd;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 充值：收了钱才有余额，本金和赠金各记各的；撤销只收没动过的那一批。 */
@SpringBootTest(properties = {"shop.stored-value.recharge-enabled=true",
        "spring.datasource.url=jdbc:h2:mem:stored-value-recharge;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"})
@ActiveProfiles("test")
class StoredValueRechargeServiceTest {

    @Autowired private StoredValueRechargeService recharges;
    @Autowired private StoredValuePlanService plans;
    @Autowired private JdbcTemplate db;
    @MockitoBean private StoredValueCustomers customers;

    private final String entity = "M-SVR-" + id();
    private final String store = "S-SVR-" + id();
    private String planNo;

    @BeforeEach
    void openStore() {
        StoreOwnerFixture.store(db, entity, store);
        planNo = plans.create(new StoredValuePlanService.CreateCmd(entity, store, "U1", "充一百送十块", 10000, 1000,
                null)).planNo();
        when(customers.require(any(), any(), any(), any(), any())).thenReturn("P-" + store);
    }

    @Test
    void receive_credits_principal_bonus_and_one_lot() {
        RechargeVO created = create();
        assertThat(created).extracting(RechargeVO::status, RechargeVO::balanceMinor)
                .containsExactly(SvRecharge.WAIT_COLLECTION, null);
        refused(ErrorCode.BAD_REQUEST, () -> receive(created.rechargeNo(), 9999));

        RechargeVO credited = receive(created.rechargeNo(), 10000);
        assertThat(credited).extracting(RechargeVO::status, RechargeVO::balanceMinor)
                .containsExactly(SvRecharge.CREDITED, 11000L);
        assertThat(credited.paymentRecordNo()).isNotNull();
        assertThat(receive(created.rechargeNo(), 10000)).as("重复点确认").isEqualTo(credited);

        assertThat(db.queryForMap("SELECT principal_amount,bonus_amount,account_seq FROM sv_account WHERE store_no=?",
                store)).containsEntry("principal_amount", 10000L).containsEntry("bonus_amount", 1000L)
                .containsEntry("account_seq", 1L);
        assertThat(count("sv_lot l JOIN sv_account a ON a.account_no=l.account_no WHERE a.store_no=?")).isEqualTo(1);
        assertThat(count("sv_voucher WHERE store_no=? AND biz_type='RECHARGE'")).isEqualTo(1);
        assertThat(count("ord_payment WHERE store_no=? AND biz_type='SV_RECHARGE' AND amount_minor=10000"))
                .isEqualTo(1);
        assertThat(count("biz_print_fact WHERE store_no=? AND scene='RECHARGE_RECEIPT'")).as("小票只出一张")
                .isEqualTo(1);
    }

    @Test
    void reverse_only_untouched_lot() {
        String first = create().rechargeNo(), second = create().rechargeNo();
        refused(ErrorCode.SV_RECHARGE_STATE, () -> reverse(first));
        receive(first, 10000);
        receive(second, 10000);
        db.update("UPDATE sv_lot SET bonus_amount=bonus_amount-1 WHERE recharge_no=?", first);
        refused(ErrorCode.SV_LOT_USED, () -> reverse(first));

        assertThat(reverse(second)).extracting(RechargeVO::status, RechargeVO::balanceMinor)
                .containsExactly(SvRecharge.REVERSED, 11000L);
        assertThat(reverse(second).status()).as("重复撤销").isEqualTo(SvRecharge.REVERSED);
        assertThat(db.queryForObject("SELECT SUM(amount_minor) FROM ord_payment WHERE store_no=? AND biz_no=?",
                Long.class, store, second)).isZero();
        assertThat(count("ord_payment WHERE store_no=? AND amount_minor<0")).isEqualTo(1);
    }

    @Test
    void uncollected_recharge_can_be_cancelled_and_never_credited() {
        String no = create().rechargeNo();
        assertThat(recharges.cancel(new CloseCmd(entity, store, "U1", no, "顾客不充了")).status())
                .isEqualTo(SvRecharge.CANCELLED);
        refused(ErrorCode.SV_RECHARGE_STATE, () -> receive(no, 10000));
        assertThat(count("sv_account WHERE store_no=?")).isZero();
    }

    @Test
    void list_finds_uncollected_newest_first() {
        String first = create().rechargeNo();
        when(customers.require(any(), any(), any(), any(), any())).thenReturn("P2-" + store);
        String second = create().rechargeNo(), third = create().rechargeNo();
        RechargeVO credited = receive(third, 10000);

        assertThat(list(null, null, 20)).extracting(RechargeVO::rechargeNo).containsExactly(third, second, first);
        assertThat(list(null, null, 20).getFirst()).as("与单张查询一致").isEqualTo(credited);
        assertThat(list(null, SvRecharge.WAIT_COLLECTION, 20)).extracting(RechargeVO::rechargeNo)
                .containsExactly(second, first);
        assertThat(list("MB2", SvRecharge.WAIT_COLLECTION, 20)).extracting(RechargeVO::rechargeNo)
                .containsExactly(second);
        assertThat(list(null, null, 1)).extracting(RechargeVO::rechargeNo).containsExactly(third);
        assertThat(recharges.list(entity, "OTHER-STORE", null, null, 20)).isEmpty();
        assertThat(recharges.list("OTHER-ENTITY", store, null, null, 20)).isEmpty();
    }

    private List<RechargeVO> list(String memberNo, String status, int limit) {
        return recharges.list(entity, store, memberNo, status, limit);
    }

    private RechargeVO create() {
        return recharges.create(new CreateCmd(entity, store, "U1", UUID.randomUUID().toString(), planNo, null, "MB1"));
    }

    private RechargeVO receive(String no, long amount) {
        return recharges.receive(new ReceiveCmd(entity, store, "U1", no, "CASH", amount, null, null));
    }

    private RechargeVO reverse(String no) {
        return recharges.reverse(new CloseCmd(entity, store, "U1", no, "充错了"));
    }

    private long count(String fromWhere) {
        return db.queryForObject("SELECT COUNT(*) FROM " + fromWhere, Long.class, store);
    }

    private static String id() {
        return UUID.randomUUID().toString().substring(0, 12);
    }

    private static void refused(ErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BizException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
    }
}

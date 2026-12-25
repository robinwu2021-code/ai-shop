package ai.neargo.shop.scenario;

import ai.neargo.shop.member.dto.MemberVOs.MemberVO;
import ai.neargo.shop.member.dto.MemberVOs.MemberQuery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.member.dto.MemberVOs.GradeThreshold;
import ai.neargo.shop.member.dto.MemberVOs.MemberDetailVO;
import ai.neargo.shop.member.entity.MbrLevelRule.Basis;
import ai.neargo.shop.member.service.MemberGradeService;
import ai.neargo.shop.member.service.MemberLevelService;
import ai.neargo.shop.member.service.MemberService;
import ai.neargo.shop.user.service.PersonService;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/** 商家自己定的会员等级：发布即定级，单数和消费一变就跟着变。 */
@SpringBootTest
@ActiveProfiles("test")
class MemberGradeFlowTest {

    private static final String MAIN = "MAIN";

    @Autowired private MemberGradeService grades;
    @Autowired private MemberService members;
    @Autowired private MemberLevelService levels;
    @Autowired private PersonService people;
    @Autowired private JdbcTemplate db;

    private static int seq = 4100;

    private record Buyer(String entity, String person, String user) {
    }

    private static String entity() {
        return "M-GRD-" + (++seq);
    }

    private Buyer buyer(String entity) {
        String phone = "1371300" + (++seq);
        String user = "U-GRD-" + seq;
        String person = people.resolveOrCreateByPhone(phone).getPersonNo();
        people.bindOnLogin(user, phone);
        return new Buyer(entity, person, user);
    }

    private String pay(Buyer b, long amount) {
        String order = "SUB-GRD-" + (++seq);
        members.onOrderPaid(order, b.user(), b.person(), b.entity(), "ST-GRD", amount,
                System.currentTimeMillis());
        return order;
    }

    private MemberDetailVO detail(Buyer b) {
        return members.detail(b.entity(), members.find(b.entity(), b.person()).orElseThrow().getMemberNo())
                .orElseThrow();
    }

    private static GradeThreshold orders(String code, int min) {
        return new GradeThreshold(code, code, min, null);
    }

    private static GradeThreshold spent(String code, long min) {
        return new GradeThreshold(code, code, null, min);
    }

    @Test
    @DisplayName("发布后老会员立即有等级；再付一单升级，整单退掉降回来")
    void publishGradesEveryoneAndFollowsOrders() {
        String entity = entity();
        Buyer once = buyer(entity);
        Buyer twice = buyer(entity);
        pay(once, 100);
        pay(twice, 100);
        pay(twice, 100);
        assertThat(detail(once).gradeCode()).isNull();

        var rule = grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("SILVER", 1), orders("GOLD", 2)),
                null, "OP");

        assertThat(detail(once).gradeCode()).isEqualTo("SILVER");
        assertThat(detail(once).levelRuleVersionNo()).isEqualTo(rule.versionNo());
        assertThat(detail(twice).gradeCode()).isEqualTo("GOLD");
        assertThat(members.settings(entity).activeGradeVersionNo()).isEqualTo(rule.versionNo());
        assertThat(members.settings(entity).gradeThresholds()).extracting(GradeThreshold::code)
                .containsExactly("SILVER", "GOLD");

        String second = pay(once, 100);
        assertThat(detail(once).gradeCode()).isEqualTo("GOLD");
        members.onOrderRefunded("RF-GRD-" + seq, second, entity, 100, true);
        assertThat(detail(once).gradeCode()).isEqualTo("SILVER");
    }

    @Test
    @DisplayName("按消费定级：没到最低一级没有等级；别家的会员不受影响")
    void gradesBySpendWithinOneMerchant() {
        String entity = entity();
        Buyer small = buyer(entity);
        Buyer big = buyer(entity);
        Buyer elsewhere = buyer(entity());
        pay(small, 9_999);
        pay(big, 10_000);
        pay(elsewhere, 50_000);

        grades.publish(MAIN, entity, Basis.SPEND, List.of(spent("VIP", 10_000)), null, "OP");

        assertThat(detail(small).gradeCode()).isNull();
        assertThat(detail(big).gradeCode()).isEqualTo("VIP");
        assertThat(detail(elsewhere).gradeCode()).isNull();
        assertThat(detail(elsewhere).levelRuleVersionNo()).isNull();
    }

    @Test
    @DisplayName("每日重算把没跟上的等级补齐，已经对的不动")
    void nightlyRecomputeAligns() {
        String entity = entity();
        Buyer b = buyer(entity);
        pay(b, 100);
        grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("SILVER", 1)), null, "OP");
        db.update("UPDATE mbr_member SET grade_code='STALE' WHERE entity_no=?", entity);

        levels.recompute(System.currentTimeMillis());

        assertThat(detail(b).gradeCode()).isEqualTo("SILVER");
    }

    @Test
    @DisplayName("别人刚改过就报冲突；两个人同时第一次发布只成一个")
    void concurrentPublishersDoNotOverwriteEachOther() throws Exception {
        String entity = entity();
        var first = grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("A", 0)), null, "OP");
        var second = grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("B", 0)), first.versionNo(), "OP");
        assertThatThrownBy(() -> grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("C", 0)),
                first.versionNo(), "OP")).extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.CONFLICT);
        assertThat(grades.active(MAIN, entity).orElseThrow().versionNo()).isEqualTo(second.versionNo());

        String fresh = entity();
        var gate = new CyclicBarrier(2);
        Callable<Boolean> publish = () -> {
            gate.await();
            try {
                grades.publish(MAIN, fresh, Basis.ORDER_COUNT, List.of(orders("A", 0)), null, "OP");
                return true;
            } catch (BizException conflict) {
                assertThat(conflict.errorCode()).isEqualTo(ErrorCode.CONFLICT);
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            List<Future<Boolean>> done = pool.invokeAll(List.of(publish, publish));
            assertThat(List.of(done.get(0).get(), done.get(1).get())).containsExactlyInAnyOrder(true, false);
        }
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_level_rule WHERE entity_no=?", Integer.class, fresh))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("别人的规则比自己的时钟晚几毫秒生效，也算已经有了，不会再发出第二份")
    void aRuleThatStartsJustAfterMyClockStillCounts() {
        String entity = entity();
        grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("A", 0)), null, "OP");
        db.update("UPDATE mbr_level_rule SET effective_from=? WHERE entity_no=?",
                LocalDateTime.now(ZoneOffset.UTC).plusSeconds(5), entity);
        assertThatThrownBy(() -> grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("B", 0)), null, "OP"))
                .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    @DisplayName("停用后没有等级，以前的版本留着；还能重新发布")
    void stopClearsGradesAndKeepsHistory() {
        String entity = entity();
        Buyer b = buyer(entity);
        pay(b, 100);
        var rule = grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("SILVER", 1)), null, "OP");

        grades.stop(MAIN, entity, rule.versionNo());

        assertThat(grades.active(MAIN, entity)).isEmpty();
        assertThat(detail(b).gradeCode()).isNull();
        pay(b, 100);
        assertThat(detail(b).gradeCode()).isNull();
        grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("GOLD", 2)), null, "OP");
        assertThat(detail(b).gradeCode()).isEqualTo("GOLD");
        assertThat(db.queryForObject("SELECT COUNT(*) FROM mbr_level_rule WHERE entity_no=?", Integer.class, entity))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("门槛不递增、编码重复、填错那一项都被拒")
    void rejectsInconsistentTiers() {
        String entity = entity();
        for (var tiers : List.of(List.of(orders("A", 2), orders("B", 2)), List.of(orders("A", 1), orders("A", 2)),
                List.of(spent("A", 1)))) {
            assertThatThrownBy(() -> grades.publish(MAIN, entity, Basis.ORDER_COUNT, tiers, null, "OP"))
                    .extracting(e -> ((BizException) e).errorCode()).isEqualTo(ErrorCode.BAD_REQUEST);
        }
        assertThat(grades.active(MAIN, entity)).isEmpty();
    }

    private static MemberQuery byGrade(String storeNo, String gradeCode, Boolean ungraded, long page, long size) {
        return new MemberQuery(storeNo, null, null, null, null, List.of(), null, null, null, null, page, size,
                null, null, null, gradeCode, ungraded);
    }

    @Test
    @DisplayName("名单按等级筛：总数和分页按筛后的算，门店范围照旧；没有等级的单独能筛")
    void listFiltersByGrade() {
        String entity = entity();
        for (int i = 0; i < 3; i++) {
            pay(buyer(entity), 100);
        }
        Buyer gold = buyer(entity);
        pay(gold, 100);
        pay(gold, 100);
        Buyer none = buyer(entity);
        members.enroll(entity, "1371300" + seq, null, List.of(), "ST-GRD", "OP");
        Buyer otherStore = buyer(entity);
        members.onOrderPaid("SUB-GRD-" + (++seq), otherStore.user(), otherStore.person(), entity, "ST-GRD2", 100,
                System.currentTimeMillis());
        grades.publish(MAIN, entity, Basis.ORDER_COUNT, List.of(orders("SILVER", 1), orders("GOLD", 2)), null, "OP");

        var silver = members.list(entity, byGrade(null, "SILVER", null, 2, 3));
        assertThat(silver.total()).isEqualTo(4);
        assertThat(silver.records()).singleElement().extracting(MemberVO::gradeCode).isEqualTo("SILVER");
        assertThat(members.list(entity, byGrade("ST-GRD", "SILVER", null, 1, 20)).total()).isEqualTo(3);
        assertThat(members.list(entity, byGrade("ST-GRD2", "GOLD", null, 1, 20)).total()).isZero();
        String ungraded = members.find(entity, none.person()).orElseThrow().getMemberNo();
        for (String store : new String[] {null, "ST-GRD"}) {
            assertThat(members.list(entity, byGrade(store, null, true, 1, 20)).records())
                    .extracting(MemberVO::memberNo).containsExactly(ungraded);
        }
    }
}

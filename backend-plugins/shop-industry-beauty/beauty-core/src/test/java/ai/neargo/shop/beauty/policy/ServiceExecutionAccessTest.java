package ai.neargo.shop.beauty.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.auth.DelegatedIdentityContext;
import ai.neargo.shop.beauty.BeautyReasons;
import ai.neargo.shop.common.BizDetailedException;
import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.LinkState;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.Observation;
import ai.neargo.shop.spi.personnel.PersonnelOperatorFactsPort.OperatorPersonnelFact;
import ai.neargo.shop.spi.security.DelegatedIdentity;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** TDD-美业我的任务拒绝原因：本人关联认不出来时，10403 说明卡在哪一步。 */
class ServiceExecutionAccessTest {
    private static final Instant NOW = Instant.parse("2026-12-24T02:00:00Z");
    private static final Instant FROM = NOW.minusSeconds(3600);

    private static ServiceExecutionAccess.Current self(PersonnelOperatorFactsPort port) {
        var beans = new StaticListableBeanFactory(Map.of("personnel", port));
        var access = new ServiceExecutionAccess(beans.getBeanProvider(PersonnelOperatorFactsPort.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        return DelegatedIdentityContext.call(new DelegatedIdentity("MAIN", "MERCHANT", "MCH", "A"),
                () -> access.requireSelf("E", "S"));
    }

    private static Observation linked(Instant observedAt, Instant validTo) {
        return new Observation(LinkState.LINKED, observedAt,
                new OperatorPersonnelFact("P1", "A1", 1, 1, 1, FROM, validTo));
    }

    private static void refused(PersonnelOperatorFactsPort port, String reason) {
        assertThatThrownBy(() -> self(port)).isInstanceOfSatisfying(BizDetailedException.class, failure -> {
            assertThat(failure.errorCode()).isEqualTo(ErrorCode.FORBIDDEN);
            assertThat(failure.details()).isEqualTo(Map.of("reason", reason));
        });
    }

    @Test
    void linkedTechnicianPasses() {
        assertThat(self(query -> linked(NOW, null)).personnel().personnelNo()).isEqualTo("P1");
    }

    @ParameterizedTest
    @CsvSource({"UNLINKED,ACCOUNT_NOT_LINKED", "NOT_IN_STORE,NOT_IN_STORE", "SUSPENDED,STORE_PAUSED",
            "NOT_EFFECTIVE,ASSIGNMENT_NOT_EFFECTIVE"})
    void eachAbsenceHasItsOwnReason(LinkState state, String reason) {
        refused(query -> new Observation(state, NOW, null), reason);
    }

    /** 查的时候还在任，用的时候刚好到期。 */
    @Test
    void assignmentEndingAfterTheLookupIsNotEffective() {
        refused(query -> linked(FROM, NOW), BeautyReasons.ASSIGNMENT_NOT_EFFECTIVE);
    }

    /** 只有归属方的 10403 算没权限；连不上之类的错误原样出去。 */
    @Test
    void onlyTheOwnersDenialMeansNoPermission() {
        refused(query -> { throw BizException.of(ErrorCode.FORBIDDEN); }, BeautyReasons.NO_PERMISSION);
        assertThatThrownBy(() -> self(query -> {
            throw BeautyReasons.of(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE);
        })).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(ErrorCode.BEAUTY_DEPENDENCY_UNAVAILABLE));
    }
}

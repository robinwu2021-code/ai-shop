package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.service.ActivityCommandDeduplicator;
import javax.sql.DataSource;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 会员营销命令的回执在主库统一防重表、业务数据在会员营销库（TDD-会员营销通用能力-权益接口下线 §2）：
 * 成功后重放首次结果；业务失败时两边都不留痕，原键可以重试。
 */
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:dedup-sep-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:dedup-sep-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.modules.member-marketing.datasource=rights",
        "shop.datasources.rights.url=jdbc:h2:mem:dedup-sep-rights;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.datasources.rights.username=sa", "shop.datasources.rights.password="})
@ActiveProfiles("test")
class ActivityCommandDedupSeparateDatabaseTest {
    private static final String OPERATION = "ACTIVITY_STATUS";
    private static final ActivityActor ACTOR = new ActivityActor("MAIN", "M1", "U1", null);
    @Autowired ActivityCommandDeduplicator commands;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx;
    private JdbcTemplate rights;

    @BeforeEach
    void table() {
        rights = new JdbcTemplate(memberData);
        rights.execute("CREATE TABLE IF NOT EXISTS dedup_probe(command_key VARCHAR(64) PRIMARY KEY)");
    }

    @Test
    void committedCommandReplaysItsReplyFromTheSharedReceipt() {
        String first = run(ACTOR, "KEY-DEDUP-1", "payload", false);
        assertThat(run(ACTOR, "KEY-DEDUP-1", "payload", false)).isEqualTo(first);
        assertThat(probes("KEY-DEDUP-1")).isEqualTo(1);
        assertThat(receipts("KEY-DEDUP-1")).isEqualTo(1);
        assertThat(commands.replay(ACTOR, OPERATION, "KEY-DEDUP-1", "payload", String.class)).contains(first);
    }

    @Test
    void changedPayloadOrActorCannotReuseAKey() {
        run(ACTOR, "KEY-DEDUP-2", "payload", false);
        assertCode(ErrorCode.CONFLICT, () -> run(ACTOR, "KEY-DEDUP-2", "other", false));
        assertCode(ErrorCode.CONFLICT,
                () -> run(new ActivityActor("MAIN", "M2", "U1", null), "KEY-DEDUP-2", "payload", false));
        assertCode(ErrorCode.NOT_FOUND,
                () -> run(new ActivityActor("MAIN", "M1", "U2", null), "KEY-DEDUP-2", "payload", false));
        assertThat(probes("KEY-DEDUP-2")).isEqualTo(1);
    }

    @Test
    void failedCommandLeavesNeitherReceiptNorBusinessRowAndTheSameKeyCanRetry() {
        assertThatThrownBy(() -> run(ACTOR, "KEY-DEDUP-3", "payload", true))
                .isInstanceOf(IllegalStateException.class);
        assertThat(receipts("KEY-DEDUP-3")).isZero();
        assertThat(probes("KEY-DEDUP-3")).isZero();
        assertThat(run(ACTOR, "KEY-DEDUP-3", "payload", false)).isEqualTo("reply-KEY-DEDUP-3");
        assertThat(probes("KEY-DEDUP-3")).isEqualTo(1);
    }

    private String run(ActivityActor actor, String key, String payload, boolean fail) {
        return commands.execute(actor, OPERATION, key, payload, "ACT-1", String.class,
                () -> new TransactionTemplate(memberTx).execute(tx -> {
                    rights.update("INSERT INTO dedup_probe(command_key) VALUES(?)", key);
                    if (fail) {
                        throw new IllegalStateException("activity change failed");
                    }
                    return "reply-" + key;
                }));
    }

    private int probes(String key) {
        return rights.queryForObject("SELECT COUNT(*) FROM dedup_probe WHERE command_key=?", Integer.class, key);
    }

    private int receipts(String key) {
        return main.queryForObject("SELECT COUNT(*) FROM sys_idempotent WHERE idem_key=?", Integer.class, key);
    }

    private static void assertCode(ErrorCode code, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BizException.class,
                failure -> assertThat(failure.errorCode()).isEqualTo(code));
    }
}

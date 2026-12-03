package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.promotion.dto.ActivityActor;
import ai.neargo.shop.promotion.service.MemberActivityCommandDeduplicator;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Activity version and governance commands deduplicate in the member-marketing database and share its transaction
 * (TDD-会员营销库收敛 D2): a rolled-back command leaves no claim, a committed one replays its stored reply.
 */
@SpringBootTest(properties = {"shop.promotion.activity.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:dedup-sep-main;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.inventory.datasource.url=jdbc:h2:mem:dedup-sep-inv;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.modules.member-marketing.datasource=rights",
        "shop.datasources.rights.url=jdbc:h2:mem:dedup-sep-rights;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "shop.datasources.rights.username=sa", "shop.datasources.rights.password="})
@ActiveProfiles("test")
class MemberCommandDedupSeparateDatabaseTest {
    private static final ActivityActor ACTOR = new ActivityActor("MAIN", "M1", "U1", null);
    @Autowired MemberActivityCommandDeduplicator commands;
    @Autowired JdbcTemplate main;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_DATA_SOURCE) DataSource memberData;
    @Autowired @Qualifier(ModuleDataSources.MEMBER_MARKETING_TX_MANAGER) PlatformTransactionManager memberTx;
    private JdbcTemplate rights;

    @BeforeEach void table() throws Exception {
        rights = new JdbcTemplate(memberData);
        String schema = new String(new ClassPathResource("schema-test.sql").getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int from = schema.indexOf("CREATE TABLE IF NOT EXISTS pmt_command_dedup\n");
        rights.execute(schema.substring(from, schema.indexOf(");", from) + 2));
    }

    private int claims(String key) {
        return rights.queryForObject("SELECT COUNT(*) FROM pmt_command_dedup WHERE request_key=?", Integer.class, key);
    }

    @Test void committedCommandReplaysItsReplyAndLivesOnlyInTheMemberDatabase() {
        var runs = new AtomicInteger();
        var tx = new TransactionTemplate(memberTx);
        String first = tx.execute(s -> commands.execute(ACTOR, "ACTIVITY_STATUS", "KEY-DEDUP-1", "payload", "ACT-1",
                String.class, () -> "reply-" + runs.incrementAndGet()));
        String again = tx.execute(s -> commands.execute(ACTOR, "ACTIVITY_STATUS", "KEY-DEDUP-1", "payload", "ACT-1",
                String.class, () -> "reply-" + runs.incrementAndGet()));
        assertThat(first).isEqualTo("reply-1");
        assertThat(again).isEqualTo("reply-1");
        assertThat(runs).hasValue(1);
        assertThat(claims("KEY-DEDUP-1")).isEqualTo(1);
        assertThat(main.queryForObject("SELECT COUNT(*) FROM pmt_command_dedup WHERE request_key='KEY-DEDUP-1'", Integer.class)).isZero();
        assertThat(commands.replay(ACTOR, "ACTIVITY_STATUS", "KEY-DEDUP-1", "payload", String.class)).contains("reply-1");
        assertThatThrownBy(() -> tx.execute(s -> commands.execute(ACTOR, "ACTIVITY_STATUS", "KEY-DEDUP-1", "other", "ACT-1",
                String.class, () -> "x"))).isInstanceOf(BizException.class);
    }

    @Test void rolledBackCommandLeavesNoClaim() {
        var tx = new TransactionTemplate(memberTx);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            commands.execute(ACTOR, "ACTIVITY_STATUS", "KEY-DEDUP-2", "payload", "ACT-2", String.class, () -> "reply");
            throw new IllegalStateException("activity change failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(claims("KEY-DEDUP-2")).isZero();
    }

    @Test void commandOutsideAMemberTransactionIsRejected() {
        assertThatThrownBy(() -> commands.execute(ACTOR, "ACTIVITY_STATUS", "KEY-DEDUP-3", "payload", "ACT-3", String.class, () -> "r"))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
    }
}

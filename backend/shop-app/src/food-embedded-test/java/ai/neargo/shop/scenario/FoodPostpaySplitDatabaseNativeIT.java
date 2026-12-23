package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** 先吃后付整链在主库、交易库、行业库分开时再跑一遍；库怎么分见 {@link FoodSplitDatabases}。 */
@TestPropertySource(properties = FoodSplitDatabases.ALLOW_JOB_STORE)
class FoodPostpaySplitDatabaseNativeIT extends FoodPostpayFlowNativeIT {
    private static final Set<String> JOB_FAILURES = new TreeSet<>();

    @DynamicPropertySource
    static void split(DynamicPropertyRegistry registry) {
        FoodSplitDatabases.bind(registry);
    }

    @Override JdbcTemplate fixtureTemplate(JdbcTemplate main) {
        return FoodSplitDatabases.fixture(main);
    }

    @Override JdbcTemplate tradeSql() {
        return new JdbcTemplate(FoodSplitDatabases.source("_trd"));
    }

    /** 每条流程走完都带着它留下的数据把必启任务跑一遍 */
    @AfterEach
    void runRequiredJobs() {
        JOB_FAILURES.addAll(FoodSplitDatabases.runRequiredJobs(context));
    }

    /** 全部流程走完再报一次，不把流程自己的结果盖住 */
    @AfterAll
    static void requiredJobsSucceed() {
        assertThat(JOB_FAILURES).isEmpty();
    }

    @Test
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        FoodSplitDatabases.verify(context);
    }
}

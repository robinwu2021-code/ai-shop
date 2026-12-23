package ai.neargo.shop.scenario;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** 先吃后付整链在主库、交易库、行业库分开时再跑一遍；库怎么分见 {@link FoodSplitDatabases}。 */
@TestPropertySource(properties = FoodSplitDatabases.ALLOW_JOB_STORE)
class FoodPostpaySplitDatabaseNativeIT extends FoodPostpayFlowNativeIT {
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

    @BeforeEach
    void bridgeRetailGaps() {
        FoodSplitDatabases.bridgeRetailGaps(context);
    }

    /** 每条流程走完都带着它留下的数据把必启任务跑一遍 */
    @AfterEach
    void requiredJobsSucceed() {
        FoodSplitDatabases.runRequiredJobs(context);
    }

    @Test
    @Override
    void nativeMigrationsAndRealHostStartTogether() {
        FoodSplitDatabases.verify(context);
    }
}

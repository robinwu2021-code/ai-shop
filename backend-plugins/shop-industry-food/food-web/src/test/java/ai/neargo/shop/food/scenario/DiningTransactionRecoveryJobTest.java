package ai.neargo.shop.food.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.job.api.JobInvocation;
import ai.neargo.job.api.JobResult;
import ai.neargo.job.api.TriggerType;
import ai.neargo.shop.food.job.DiningTransactionRecoveryJob;
import ai.neargo.shop.food.service.DiningTransactionRecoveryService.Report;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** 恢复任务的说明里写出很久没报到零售的批次号（TDD-餐饮上菜后回报零售的补报 §2） */
class DiningTransactionRecoveryJobTest {
    @Test
    void batchesNotReportedForLongAreNamedInTheDetail() {
        assertThat(run(List.of()).detail()).endsWith("failed=0");
        assertThat(run(List.of()).backlog()).isZero();
        var stuck = run(List.of("B1", "B2"));
        assertThat(stuck.backlog()).as("告警看这个数").isEqualTo(2);
        assertThat(stuck.detail()).endsWith("；上菜后超过 30 分钟还没报到零售 2 批：B1、B2");
        assertThat(stuck.status()).as("恢复本身没失败").isEqualTo(run(List.of()).status());
        assertThat(run(IntStream.rangeClosed(1, 7).mapToObj(i -> "B" + i).toList()).detail())
                .endsWith("7 批：B1、B2、B3、B4、B5 等");
    }

    private static JobResult run(List<String> unreported) {
        return new DiningTransactionRecoveryJob(limit -> new Report(1, 1, 0, 0, unreported))
                .run(new JobInvocation("T", TriggerType.MANUAL, LocalDate.of(2026, 12, 24), Map.of()));
    }
}

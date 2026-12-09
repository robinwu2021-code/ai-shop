package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Map;

/**
 * 完成一步：步骤号、任务的期望版本与非敏感的执行结果（如色号、时长；可省略，按空对象存）。
 * 下一步由服务端按顺序自动开始（TDD-美业服务执行开工完工 §2.1、§3）。
 */
public record CompleteServiceStepReq(
        @NotBlank @Size(max = 32) String stepNo,
        @Min(0) long expectedTaskRevision,
        Map<String, Object> result) {}

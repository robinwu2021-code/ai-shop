package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 把一项服务换给另一位技师（TDD-美业换人接手与提前结束），立即生效，不用对方确认。
 *
 * @param expectedTaskRevision 任务的期望版本（详情里的 taskRevision）
 * @param fromPersonnelNo 换下谁：一项可以同时有几位技师，只换这一位
 * @param toPersonnelNo 换成谁
 * @param reason 原因，只给店里看
 */
public record AssignServiceTaskReq(
        @Min(0) long expectedTaskRevision,
        @NotBlank @Size(max = 32) String fromPersonnelNo,
        @NotBlank @Size(max = 32) String toPersonnelNo,
        @NotBlank @Size(max = 100) String reason) {}

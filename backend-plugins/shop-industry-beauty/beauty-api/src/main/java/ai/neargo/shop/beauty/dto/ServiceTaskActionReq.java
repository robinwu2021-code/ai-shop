package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;

/** 开工（或恢复）、暂停、完工：只带任务的期望版本（详情里的 taskRevision）；动作人、时间与数量由服务端定（TDD-美业服务执行开工完工 §2.1）。 */
public record ServiceTaskActionReq(@Min(0) long expectedTaskRevision) {}

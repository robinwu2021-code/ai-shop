package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;

/** 关单：只带工单的期望版本（详情里工单的 revision）；关单条件由服务端按冻结范围核对（TDD-美业服务执行开工完工 AC6）。 */
public record CloseWorkOrderReq(@Min(0) long expectedRevision) {}

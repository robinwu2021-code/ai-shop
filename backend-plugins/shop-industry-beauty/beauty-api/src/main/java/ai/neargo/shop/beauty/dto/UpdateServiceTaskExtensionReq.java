package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.time.OffsetDateTime;

/**
 * 改一项正在做的服务的预计结束（TDD-美业全店排程与超时）。
 *
 * @param expectedTaskRevision 任务的期望版本（详情里的 taskRevision）
 * @param endAt 新的预计结束：整分钟，晚于此刻，最多晚四小时；可以比现在的早
 * @param allowOverlap true 才能压到别人约好的时段；不给按 false
 */
public record UpdateServiceTaskExtensionReq(
        @Min(0) long expectedTaskRevision, @NotNull OffsetDateTime endAt, Boolean allowOverlap) {}

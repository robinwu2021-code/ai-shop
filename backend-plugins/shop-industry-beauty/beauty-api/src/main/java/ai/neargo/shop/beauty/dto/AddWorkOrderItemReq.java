package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.OffsetDateTime;

/**
 * 到店后加一项（TDD-美业加项撤单与排班维护）：不给技师时谁有空谁做；不给开始时间时接在还没做完的项目后面。
 * 时长、价格与资源由服务端定。
 */
public record AddWorkOrderItemReq(@Min(0) long expectedRevision, @NotBlank @Size(max = 32) String skuNo,
        @Size(min = 1, max = 32) String personnelNo, OffsetDateTime startAt) {}

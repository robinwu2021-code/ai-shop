package ai.neargo.shop.beauty.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 把工单上一样商品没付的部分设定成几件（TDD-美业随单买商品）：0 是撤掉；付过的不受影响。 */
public record UpdateWorkOrderGoodsReq(@Min(0) long expectedRevision, @NotBlank @Size(max = 32) String skuNo,
        @NotNull @Min(0) @Max(99) Integer quantity) {}

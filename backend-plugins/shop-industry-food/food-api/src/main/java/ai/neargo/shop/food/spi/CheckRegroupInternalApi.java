package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 两桌合并的内部接口。 */
public interface CheckRegroupInternalApi {
    String MERGE_PATH = "/internal/food/check-regroup/merge";

    @PostExchange(MERGE_PATH) CheckMergeVO merge(@RequestBody Merge command);

    record Merge(@NotBlank String entityNo, @NotBlank String storeNo, @NotBlank String actorNo, @NotBlank String key,
            @Valid @NotNull MergeReq definition) { }
}

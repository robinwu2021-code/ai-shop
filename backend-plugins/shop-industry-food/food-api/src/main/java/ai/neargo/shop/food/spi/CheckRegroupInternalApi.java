package ai.neargo.shop.food.spi;

import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.LineSplitVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import ai.neargo.shop.food.dto.CheckRegroupContracts.SplitReq;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 两桌合并、按份拆的内部接口。 */
public interface CheckRegroupInternalApi {
    String MERGE_PATH = "/internal/food/check-regroup/merge";
    String SPLIT_PATH = "/internal/food/check-regroup/split";

    @PostExchange(MERGE_PATH) CheckMergeVO merge(@RequestBody Merge command);
    @PostExchange(SPLIT_PATH) LineSplitVO split(@RequestBody Split command);

    record Merge(@NotBlank String entityNo, @NotBlank String storeNo, @NotBlank String actorNo, @NotBlank String key,
            @Valid @NotNull MergeReq definition) { }
    record Split(@NotBlank String entityNo, @NotBlank String storeNo, @NotBlank String actorNo, @NotBlank String key,
            @Valid @NotNull SplitReq definition) { }
}

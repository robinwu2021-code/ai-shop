package ai.neargo.shop.food.foodclient;

import ai.neargo.shop.food.dto.CheckRegroupContracts.CheckMergeVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.LineSplitVO;
import ai.neargo.shop.food.dto.CheckRegroupContracts.MergeReq;
import ai.neargo.shop.food.dto.CheckRegroupContracts.SplitReq;
import ai.neargo.shop.food.service.CheckRegroupService;
import ai.neargo.shop.food.spi.CheckRegroupInternalApi;

/** 独立部署时转发合并、按份拆；拒绝的原因照 {@link RemoteCheckGiftService#invoke} 带回。 */
public class RemoteCheckRegroupService implements CheckRegroupService {
    private final CheckRegroupInternalApi api;

    public RemoteCheckRegroupService(CheckRegroupInternalApi api) {
        this.api = api;
    }

    @Override
    public CheckMergeVO merge(String entity, String store, String actor, MergeReq request, String key) {
        return RemoteCheckGiftService.invoke(
                () -> api.merge(new CheckRegroupInternalApi.Merge(entity, store, actor, key, request)));
    }

    @Override
    public LineSplitVO split(String entity, String store, String actor, SplitReq request, String key) {
        return RemoteCheckGiftService.invoke(
                () -> api.split(new CheckRegroupInternalApi.Split(entity, store, actor, key, request)));
    }
}

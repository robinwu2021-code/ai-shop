package ai.neargo.shop.food.spi;

import ai.neargo.shop.common.PageData;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftResultVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.GiftVO;
import ai.neargo.shop.food.dto.CheckGiftContracts.ListReq;
import ai.neargo.shop.food.dto.CheckGiftContracts.RevokeReq;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** 赠菜的内部接口；{@code requesterNo} 由已核过登录的入口填，见 {@code CheckGiftService}。 */
public interface CheckGiftInternalApi {
    String GIFT_PATH = "/internal/food/check-gift/gift";
    String REVOKE_PATH = "/internal/food/check-gift/revoke";
    String LIST_PATH = "/internal/food/check-gift/list";

    @PostExchange(GIFT_PATH) GiftResultVO gift(@RequestBody Gift command);

    @PostExchange(REVOKE_PATH) GiftResultVO revoke(@RequestBody Revoke command);

    @PostExchange(LIST_PATH) PageData<GiftVO> list(@RequestBody Query command);

    record Gift(@NotBlank String entityNo, @NotBlank String storeNo, @NotBlank String actorNo, String requesterNo,
            @NotBlank String key, @Valid @NotNull GiftReq definition) { }

    record Revoke(@NotBlank String entityNo, @NotBlank String storeNo, @NotBlank String actorNo, String requesterNo,
            @NotBlank String key, @Valid @NotNull RevokeReq definition) { }

    record Query(@NotBlank String entityNo, @NotBlank String storeNo, @NotBlank String actorNo,
            @Valid @NotNull ListReq definition) { }
}

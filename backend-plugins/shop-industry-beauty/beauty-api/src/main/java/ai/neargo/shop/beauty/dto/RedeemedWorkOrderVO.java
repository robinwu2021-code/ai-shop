package ai.neargo.shop.beauty.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.OffsetDateTime;

/**
 * 扫码后能看的服务单。
 *
 * @param accessUntil 最晚能看到什么时候；关单更早就到关单为止
 * @param storeName 门店名；暂时查不到为空
 * @param timezone 门店时区；暂时查不到为空
 */
public record RedeemedWorkOrderVO(String workOrderNo, OffsetDateTime accessUntil,
        @JsonInclude(JsonInclude.Include.NON_NULL) String storeName,
        @JsonInclude(JsonInclude.Include.NON_NULL) String timezone) {}

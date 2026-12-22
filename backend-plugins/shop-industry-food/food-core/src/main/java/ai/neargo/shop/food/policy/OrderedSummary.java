package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.DiningBatchItemVO;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 从批次冻结的下单内容（{@code fnb_order_batch.frozen_request}）取给人看的几样：桌号、报价金额、菜名与份数。
 * 只读不核对；读不出来的（旧批次、外部渠道单）就是空的，不让列表打不开。
 */
public record OrderedSummary(String tableNo, Long quotedAmountMinor, String currency, List<DiningBatchItemVO> items) {
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final OrderedSummary EMPTY = new OrderedSummary(null, null, null, null);

    public static OrderedSummary read(String frozen) {
        if (frozen == null || frozen.isBlank()) return EMPTY;
        try {
            var root = JSON.readTree(frozen);
            var due = root.path("quote").path("totals").path("receivableMinor");
            return new OrderedSummary(text(root.path("tableNo")), due.isIntegralNumber() ? due.asLong() : null,
                    text(root.path("quote").path("currency")), items(root.path("facts").path("payload")));
        } catch (JacksonException unreadable) {
            return EMPTY;
        }
    }

    private static List<DiningBatchItemVO> items(JsonNode payload) {
        var result = new ArrayList<DiningBatchItemVO>();
        for (var line : payload.path("cart").path("lines")) {
            String title = null;
            for (var item : payload.path("composition").path("items"))
                if (item.path("menuNo").equals(line.path("menuNo"))
                        && item.path("menuItemNo").equals(line.path("menuItemNo"))) title = text(item.path("title"));
            if (line.path("qty").isNumber()) result.add(new DiningBatchItemVO(title, line.path("qty").decimalValue()));
        }
        return result.isEmpty() ? null : result;
    }

    private static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }
}

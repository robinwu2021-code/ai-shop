package ai.neargo.shop.food.policy;

import ai.neargo.shop.food.dto.DiningBatchItemVO;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 从批次冻结的下单内容（{@code fnb_order_batch.frozen_request}）取给人看的几样：桌号、报价金额、菜名与份数、散客外带的称呼。
 * 只读不核对；读不出来的（旧批次、外部渠道单）就是空的，不让列表打不开。
 */
public record OrderedSummary(String tableNo, Long quotedAmountMinor, String currency, List<DiningBatchItemVO> items,
        String partyName) {
    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final OrderedSummary EMPTY = new OrderedSummary(null, null, null, null, null);
    /** 忽略空格与横线后连着 5 位数字，当电话处理 */
    private static final Pattern PHONE = Pattern.compile("(?:\\d[\\s\\-－()（）+]*){5,}", Pattern.UNICODE_CHARACTER_CLASS);
    private static final int NAME_LIMIT = 32;

    /** 叫号、厨房单上用的称呼；没留、或留的像电话，为空。 */
    public String callName() {
        if (partyName == null || PHONE.matcher(partyName).find()) return null;
        String name = partyName.strip();
        return name.length() > NAME_LIMIT ? name.substring(0, NAME_LIMIT) : name;
    }

    public static OrderedSummary read(String frozen) {
        if (frozen == null || frozen.isBlank()) return EMPTY;
        try {
            var root = JSON.readTree(frozen);
            var due = root.path("quote").path("totals").path("receivableMinor");
            return new OrderedSummary(text(root.path("tableNo")), due.isIntegralNumber() ? due.asLong() : null,
                    text(root.path("quote").path("currency")), items(root.path("facts").path("payload")),
                    text(root.path("partyName")));
        } catch (JacksonException unreadable) {
            return EMPTY;
        }
    }

    private static List<DiningBatchItemVO> items(JsonNode payload) {
        var result = new ArrayList<DiningBatchItemVO>();
        for (var line : payload.path("cart").path("lines")) {
            String title = title(payload, line);
            if (line.path("qty").isNumber()) result.add(new DiningBatchItemVO(title, line.path("qty").decimalValue()));
        }
        return result.isEmpty() ? null : result;
    }

    /** 购物车行的来源标识 → 下单时的菜名；没有菜名的不在里面。 */
    public static Map<String, String> titles(String frozen) {
        var result = new HashMap<String, String>();
        if (frozen == null || frozen.isBlank()) return result;
        try {
            var payload = JSON.readTree(frozen).path("facts").path("payload");
            for (var line : payload.path("cart").path("lines")) {
                String title = title(payload, line);
                if (title != null) result.put(text(line.path("sourceLineRef")), title);
            }
            return result;
        } catch (JacksonException unreadable) {
            return result;
        }
    }

    private static String title(JsonNode payload, JsonNode line) {
        String title = null;
        for (var item : payload.path("composition").path("items"))
            if (item.path("menuNo").equals(line.path("menuNo"))
                    && item.path("menuItemNo").equals(line.path("menuItemNo"))) title = text(item.path("title"));
        return title;
    }

    private static String text(JsonNode node) {
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }
}

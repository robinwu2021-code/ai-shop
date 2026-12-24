package ai.neargo.shop.printing.center.template;

import ai.neargo.shop.print.api.PrintFailure;

import tools.jackson.databind.JsonNode;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 厨房四种票的版式（{@code KITCHEN_V1}）：远看先认桌号，再认几份什么菜。行的先后和字号固定在这里，
 * 模板里的块只声明印哪些字段。编号只留末四码，完整的在冻结快照里。
 */
final class KitchenTicketRows {
    static final String STYLE = "KITCHEN_V1";

    private static final int PLACE = 28, DISH = 18, DETAIL = 12;

    /** 票种、菜前面的提醒字；没有提醒字的为空。 */
    private record Kind(String simplified, String traditional, String mark) {}

    private static final Map<String, Kind> KINDS =
            Map.of(
                    "KITCHEN", new Kind("厨房单", "廚房單", ""),
                    "KITCHEN_ADD", new Kind("加菜单", "加菜單", ""),
                    "KITCHEN_VOID", new Kind("退菜单", "退菜單", "退 "),
                    "URGE", new Kind("催菜单", "催菜單", "催 "));

    /** 只是「一份」的单位不印，斤、克这些照印。 */
    private static final Set<String> PIECES =
            Set.of("EA", "PC", "PCS", "PIECE", "份", "件", "个", "個");

    private KitchenTicketRows() {}

    static boolean enabled(JsonNode content) {
        return content.path("layout").path("style").asText().equals(STYLE);
    }

    static boolean supports(String scene) {
        return KINDS.containsKey(scene);
    }

    /** 不印全文也算交代过的字段：店名、各种长编号（末四码在票尾）、只有一部分票有的用餐方式。 */
    static boolean snapshotOnly(String path) {
        return path.startsWith("source.") && !path.equals("source.occurredAt")
                || path.equals("store.name")
                || path.equals("fields.diningMode")
                || path.startsWith("fields.") && path.endsWith("No")
                || path.equals("system.generatedAt");
    }

    static boolean traditional(JsonNode data) {
        return data.path("fields").path("locale").asText().equals("zh-Hant");
    }

    /** 第一行：票种 · 出品站。 */
    static String notice(String scene, JsonNode data) {
        var kind = KINDS.get(scene);
        return (traditional(data) ? kind.traditional() : kind.simplified())
                + " · "
                + CompactReceiptRows.plain(data.path("fields").path("stationName"));
    }

    /** 票尾：第几批、单号末四码；退菜、催菜写的是原来那批。 */
    static String footer(String scene, JsonNode data) {
        var fields = data.path("fields");
        boolean traditional = traditional(data), later = !KINDS.get(scene).mark().isEmpty();
        var parts = new ArrayList<String>();
        if (fields.path("batchSeq").asInt() > 0) parts.add("第 " + fields.path("batchSeq").asInt() + " 批");
        String no = CompactReceiptRows.plain(fields.path("batchNo"));
        if (no.isEmpty() && !later) no = CompactReceiptRows.plain(data.path("source").path("no"));
        if (!no.isEmpty())
            parts.add(
                    (later ? traditional ? "原單" : "原单" : traditional ? "單號" : "单号")
                            + (traditional ? "末四碼 " : "末四码 ")
                            + no.substring(Math.max(0, no.length() - 4)));
        return String.join(" · ", parts);
    }

    static List<Map<String, Object>> build(String scene, JsonNode data) {
        var fields = data.path("fields");
        var rows = new ArrayList<Map<String, Object>>();
        String place = CompactReceiptRows.plain(fields.path("placeTitle"));
        rows.add(row(place.isEmpty() ? CompactReceiptRows.plain(fields.path("tableLabel")) : place, PLACE));
        add(rows, fields.path("callName"), DISH);
        String mode = CompactReceiptRows.plain(fields.path("diningMode"));
        rows.add(row((mode.isEmpty() ? "" : mode + " · ") + time(data), DETAIL));
        rows.add(Map.of("type", "rule"));
        for (var item : data.path("lines")) {
            String unit = CompactReceiptRows.plain(item.path("unit"));
            String quantity =
                    KINDS.get(scene).mark()
                            + CompactReceiptRows.plain(item.path("quantity"))
                            + (PIECES.contains(unit.toUpperCase(Locale.ROOT)) ? "" : " " + unit);
            // 数量单独一栏，后面的字都从同一个位置起；leadLength 之前是数量
            rows.add(
                    Map.of(
                            "text", quantity + "  " + CompactReceiptRows.plain(item.path("title")),
                            "leadLength", quantity.length(),
                            "size", DISH));
            detail(rows, "", item.path("variant"));
            detail(rows, "", item.path("preparationNote"));
            detail(rows, "原因：", fields.path("voidReason"));
        }
        rows.add(Map.of("type", "rule"));
        return rows;
    }

    private static void detail(List<Map<String, Object>> rows, String label, JsonNode value) {
        String text = CompactReceiptRows.plain(value);
        if (!text.isEmpty()) rows.add(Map.of("text", label + text, "leadLength", 0, "size", DETAIL));
    }

    private static void add(List<Map<String, Object>> rows, JsonNode value, int size) {
        String text = CompactReceiptRows.plain(value);
        if (!text.isEmpty()) rows.add(row(text, size));
    }

    private static Map<String, Object> row(String text, int size) {
        return Map.of("text", text, "size", size);
    }

    private static String time(JsonNode data) {
        try {
            return DateTimeFormatter.ofPattern("HH:mm")
                    .withZone(ZoneId.of(data.path("store").path("timezone").asText()))
                    .format(Instant.parse(data.path("source").path("occurredAt").asText()));
        } catch (DateTimeException invalid) {
            throw new PrintFailure("print.invalidDate");
        }
    }
}

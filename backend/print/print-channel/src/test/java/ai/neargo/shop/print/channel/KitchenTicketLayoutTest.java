package ai.neargo.shop.print.channel;

import static ai.neargo.shop.print.channel.ReceiptSoftwareAcceptanceTest.*;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.printing.center.layout.PrintSystemSlotPolicy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/** 厨房票的版式：桌号最大、菜名和数量第二大、做法备注换行、长编号只留末四码、台湾店用繁体。 */
class KitchenTicketLayoutTest {
    private static final Instant TIME = Instant.parse("2026-12-24T11:38:00Z");
    private static final String LONG_NAME = "招牌紅燒半筋半肉牛肉麵佐手工辣油與酸菜大碗加量版";
    private static final String LONG_NOTE = "不要蔥、不要香菜；整單：趕時間，請和小菜一起上，小孩那份麵剪短";

    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void kitchenTicketReadsFromAcrossTheRoom(int width) {
        var layout = layout("KITCHEN", width, ticket(Map.of("placeTitle", "5+6 號桌")));
        var runs = runs(layout);
        assertEquals("廚房單 · 熱廚", runs.getFirst().text());
        assertEquals(28, size(layout, "5+6 號桌"));
        assertEquals(12, size(layout, "內用 · 19:38"));
        assertEquals(18, size(layout, "2"));
        assertEquals(8, size(layout, "第 1 批 · 單號末四碼 FDM1"));
        // 折行可以，少字不行
        assertEquals(LONG_NAME, joined(layout, 18, "2", "1", "炸醬麵"));
        assertTrue(joined(layout, 12, "廚房單 · 熱廚", "內用 · 19:38").contains(LONG_NOTE));
        String all = text(layout);
        for (String gone : List.of("EA", "FBAT", "FKIT", "PJ1", "小票", "南港小館", "2026-"))
            assertFalse(all.contains(gone), gone);
        inOrderAndInsideThePaper(layout, width);
    }

    /** 换行时标点跟着前一个字走，不落到行首；字一个不少。 */
    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void punctuationNeverStartsALine(int width) {
        var fact = ticket(Map.of());
        // 每次多一个字，让每个标点都轮到换行的位置
        for (int shift = 0; shift < 30; shift++) {
            String note = "字".repeat(shift) + LONG_NOTE + "（不要太鹹！？）2.5 份、「小碗」。";
            ((Map<String, Object>) ((List<?>) fact.get("lines")).getFirst()).put("preparationNote", note);
            var layout = layout("KITCHEN", width, fact);
            for (var run : runs(layout))
                assertFalse("，。、；：！？）」』】》…".contains(run.text().substring(0, 1)), run.text());
            assertTrue(joined(layout, 12).contains(note), note);
            inOrderAndInsideThePaper(layout, width);
        }
        var again = new PrintSystemSlotPolicy(metrics, json).instantiateCopy(layout("KITCHEN", width, ticket(Map.of())),
                new SystemPrintSlots("PJ2", PrintJobKind.REPRINT, 1, TIME, "PJ1", LONG_NOTE, Set.of(), null));
        for (var run : runs(again)) assertFalse("，。、；：".contains(run.text().substring(0, 1)), run.text());
    }

    /** 整行都是标点时没有字可以跟，照常换行，不卡住。 */
    @Test
    void aNoteOfOnlyPunctuationStillPrints() {
        var fact = ticket(Map.of());
        ((Map<String, Object>) ((List<?>) fact.get("lines")).getFirst()).put("preparationNote", "！".repeat(60));
        assertTrue(joined(layout("KITCHEN", 58, fact), 12).contains("！".repeat(60)));
    }

    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void takeawayShowsItsNumberOnOneLineAndTheNameBelow(int width) {
        var layout =
                layout("KITCHEN", width,
                        ticket(Map.of("placeTitle", "外帶 FDM1", "callName", "歐陽小姐", "diningMode", "外帶")));
        assertEquals(28, size(layout, "外帶 FDM1"));
        assertEquals(18, size(layout, "歐陽小姐"));
        assertEquals(12, size(layout, "外帶 · 19:38"));
    }

    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void otherTicketsSayWhatToDo(int width) {
        var added =
                layout("KITCHEN_ADD", width,
                        ticket(Map.of("additionNo", "FKIT2", "originalReleaseNo", "FKIT1", "batchSeq", 2)));
        assertTrue(text(added).startsWith("加菜單 · 熱廚"));
        assertTrue(text(added).contains("第 2 批 · 單號末四碼 FDM1"));
        var links = Map.<String, Object>of("originalReleaseNo", "FKIT1", "originalTicketNo", "FPRT1");
        var voided = new HashMap<>(links);
        voided.putAll(Map.of("voidNo", "FSEV1", "voidReason", "客人不要了"));
        var stop = layout("KITCHEN_VOID", width, ticket(voided));
        assertTrue(text(stop).startsWith("退菜單 · 熱廚"));
        assertEquals(18, size(stop, "退 2"));
        assertEquals(12, size(stop, "原因：客人不要了"));
        assertTrue(text(stop).contains("第 1 批 · 原單末四碼 FDM1"));
        assertFalse(text(stop).contains("FPRT1"));
        var urged = new HashMap<>(links);
        urged.put("urgeNo", "FSEV2");
        var urge = layout("URGE", width, ticket(urged));
        assertTrue(text(urge).startsWith("催菜單 · 熱廚"));
        assertEquals(18, size(urge, "催 2"));
    }

    /** 叫起单：桌号最大，每道菜前面写「做」；跨几批时票尾不写是第几批。 */
    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void firedDishesSayMakeThemNow(int width) {
        var links = Map.<String, Object>of("fireNo", "FSEV3", "originalReleaseNo", "FKIT1", "originalTicketNo", "FPRT1");
        var fire = layout("KITCHEN_FIRE", width, ticket(links));
        assertTrue(text(fire).startsWith("叫起單 · 熱廚"));
        assertEquals(28, size(fire, "5 號桌"));
        assertEquals(18, size(fire, "做 2"));
        assertEquals(18, size(fire, "做 1"));
        assertEquals(LONG_NAME, joined(fire, 18, "做 2", "做 1", "炸醬麵"));
        assertTrue(joined(fire, 12).contains(LONG_NOTE));
        assertTrue(text(fire).contains("第 1 批 · 原單末四碼 FDM1"));
        for (String gone : List.of("FSEV3", "FPRT1", "FKIT1")) assertFalse(text(fire).contains(gone), gone);
        inOrderAndInsideThePaper(fire, width);
        var several = ticket(links);
        for (String one : List.of("batchNo", "batchSeq")) ((Map<?, ?>) several.get("fields")).remove(one);
        assertFalse(text(layout("KITCHEN_FIRE", width, several)).contains("末四碼"));
    }

    /** 换桌单：最大一行是从哪桌到哪桌，58 毫米纸上也在一行里。 */
    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void movedTableShowsBothTablesOnOneLine(int width) {
        for (String title : List.of("5 → 8 號桌", "12 → 15 號桌", "A08 → A12 桌")) {
            var move = layout("TABLE_TRANSFER", width, moved(title));
            assertTrue(text(move).startsWith("換桌單 · 熱廚"));
            assertTrue(size(move, title) >= 22, title);
            assertTrue(size(move, title) > 18, "仍是票上最大的字");
            assertEquals(12, size(move, "還沒上的菜，改送新桌"));
            assertEquals(18, size(move, "送 2"));
            assertFalse(text(move).contains("FCOP1"));
            inOrderAndInsideThePaper(move, width);
        }
        // 换包前冻结的票没有新栏位
        var old = moved("");
        for (String one : List.of("placeTitle", "locale")) ((Map<?, ?>) old.get("fields")).remove(one);
        String all = text(layout("TABLE_TRANSFER", width, old));
        assertTrue(all.startsWith("换桌单 · 熱廚"));
        assertTrue(all.contains("5 → 8"), all);
    }

    /** 加桌、并帐、拆菜、移批次：版式同换桌单，票头各是各的。 */
    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void otherMovesLookLikeAMovedTable(int width) {
        var heads = Map.of("TABLE_COMBINE", "加桌單", "CHECK_MERGE", "併桌單", "DISH_MOVE", "移菜單", "BATCH_MOVE", "移菜單");
        heads.forEach((scene, head) -> {
            var move = layout(scene, width, moved("5 → 5+6 號桌"));
            assertTrue(text(move).startsWith(head + " · 熱廚"), text(move));
            assertTrue(size(move, "5 → 5+6 號桌") >= 22);
            assertEquals(12, size(move, scene.equals("TABLE_COMBINE") ? "還沒上的菜，桌號已改" : "還沒上的菜，改送新桌"));
            assertEquals(18, size(move, "送 2"));
            inOrderAndInsideThePaper(move, width);
        });
    }

    /** 重做、报损：桌号最大，菜前面写做什么，下面写原因。 */
    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void remakeAndLossSayWhy(int width) {
        var links = Map.<String, Object>of("originalReleaseNo", "FKIT1", "originalTicketNo", "FPRT1");
        var again = new HashMap<>(links);
        again.putAll(Map.of("remakeNo", "FSEV4", "remakeReason", "掉了"));
        var lost = new HashMap<>(links);
        lost.putAll(Map.of("lossNo", "FSEV5", "lossReason", "掉了"));
        var remake = layout("KITCHEN_REMAKE", width, ticket(again));
        assertTrue(text(remake).startsWith("重做單 · 熱廚"));
        assertEquals(18, size(remake, "重做 2"));
        var loss = layout("KITCHEN_LOSS", width, ticket(lost));
        assertTrue(text(loss).startsWith("報損單 · 熱廚"));
        assertEquals(18, size(loss, "作廢 2"));
        for (var one : List.of(remake, loss)) {
            assertEquals(28, size(one, "5 號桌"));
            assertEquals(12, size(one, "原因：掉了"));
            assertFalse(text(one).contains("FPRT1") || text(one).contains("FSEV"));
            inOrderAndInsideThePaper(one, width);
        }
    }

    static Map<String, Object> moved(String title) {
        var fact = ticket(Map.of("transferNo", "FCOP1", "fromTableLabel", "5", "toTableLabel", "8", "placeTitle", title));
        for (String one : List.of("tableLabel", "batchNo", "batchSeq", "releaseNo"))
            ((Map<?, ?>) fact.get("fields")).remove(one);
        return fact;
    }

    @ParameterizedTest
    @ValueSource(ints = {58, 80})
    void reprintSaysSoAndKeepsTheOrder(int width) {
        var first = layout("KITCHEN", width, ticket(Map.of()));
        var again =
                new PrintSystemSlotPolicy(metrics, json)
                        .instantiateCopy(
                                first,
                                new SystemPrintSlots(
                                        "PJ2", PrintJobKind.REPRINT, 1, TIME.plusSeconds(120), "PJ1", "缺紙",
                                        Set.of("补打副本", "原票结果未明，存在重复出纸风险"), null));
        String all = text(again);
        assertTrue(all.startsWith("補印 · 廚房單 · 熱廚"));
        assertTrue(all.contains("補印時間：12-24 19:40"));
        assertTrue(all.contains("補印原因：缺紙"));
        assertTrue(all.contains("原票結果未明"));
        assertFalse(all.contains("PJ"));
        assertFalse(all.contains("补打"));
        assertEquals(size(first, "5 號桌"), size(again, "5 號桌"));
        inOrderAndInsideThePaper(again, width);
    }

    /** 数量带单位又很长时，数量自己占一行，菜名照样印得出来。 */
    @Test
    void wideQuantityDoesNotSqueezeTheDishOut() {
        var fact = ticket(Map.of("voidNo", "V1", "originalReleaseNo", "K1", "originalTicketNo", "P1", "voidReason", "x"));
        ((Map<String, Object>) ((List<?>) fact.get("lines")).getFirst()).putAll(Map.of("quantity", "1000.125", "unit", "KG"));
        var layout = layout("KITCHEN_VOID", 58, fact);
        assertEquals(18, size(layout, "退 1000.125 KG"));
        inOrderAndInsideThePaper(layout, 58);
    }

    /** 菜很多时分页：一道不少，每页都看得出是哪种票、哪张单。 */
    @Test
    void longTicketsPaginateWithoutLosingDishes() {
        var fact = ticket(Map.of());
        var dishes = new ArrayList<Map<String, Object>>();
        for (int i = 0; i < 80; i++)
            dishes.add(Map.of("lineRef", "" + i, "title", "菜" + i, "quantity", "1", "unit", "EA", "variant", "選" + i));
        fact.put("lines", dishes);
        var layout = layout("KITCHEN", 58, fact);
        assertTrue(layout.pages().size() > 1);
        var texts = Set.copyOf(runs(layout).stream().map(PrintDrawing.TextRun::text).toList());
        for (int i = 0; i < 80; i++) assertTrue(texts.contains("菜" + i) && texts.contains("選" + i), "菜" + i);
        assertTrue(texts.contains("續頁 2"));
        for (var page : layout.pages()) assertTrue(page.heightMm().compareTo(BigDecimal.valueOf(270)) <= 0);
        long pages = runs(layout).stream().filter(run -> run.text().endsWith("單號末四碼 FDM1")).count();
        assertEquals(layout.pages().size(), pages);
    }

    @Test
    void storesOutsideTaiwanStaySimplified() {
        var fact = ticket(Map.of("placeTitle", "5 号桌", "diningMode", "堂食"));
        ((Map<?, ?>) fact.get("fields")).remove("locale");
        String all = text(layout("KITCHEN", 80, fact));
        assertTrue(all.startsWith("厨房单 · 熱廚"));
        assertTrue(all.contains("第 1 批 · 单号末四码 FDM1"));
    }

    /** 换包前已冻结、换包后才排版的票没有新栏位：照旧印得出来，不拦。 */
    @Test
    void ticketsFrozenBeforeTheUpgradeStillPrint() {
        var fact = ticket(Map.of());
        var fields = (Map<?, ?>) fact.get("fields");
        for (String added : List.of("placeTitle", "batchNo", "batchSeq", "locale")) fields.remove(added);
        String all = text(layout("KITCHEN", 58, fact));
        assertTrue(all.contains("\n5\n"), all);
        assertTrue(all.contains("单号末四码 FDM1"));
    }

    /** 门店自己发布过的模板还是原来的样子。 */
    @Test
    void templatesPublishedByTheStoreKeepTheOldLook() {
        String content =
                """
                {"layout":{"style":"COMPACT_V2","paperWidthMm":80},"blocks":[{"type":"systemMarks"},
                {"type":"text","binding":"store.name"},{"type":"keyValue","label":"单号","binding":"source.no"},
                {"type":"keyValue","label":"桌号","binding":"fields.tableLabel"},
                {"type":"keyValue","label":"批次","binding":"fields.releaseNo"},
                {"type":"keyValue","label":"档口","binding":"fields.stationName"},
                {"type":"keyValue","label":"方式","binding":"fields.diningMode"},
                {"type":"lineItems","binding":"lines","fields":["lineRef","title","variant","quantity","unit","preparationNote"]},
                {"type":"keyValue","label":"时间","binding":"source.occurredAt","format":"dateTimeAtStore"}]}""";
        String all = text(layout("KITCHEN", 80, ticket(Map.of()), content));
        assertTrue(all.startsWith("制作单 · 请制作"));
        assertTrue(all.contains("炸醬麵  1EA"));
        assertTrue(all.contains("小票号：PJ1"));
    }

    @Test
    void theKitchenLookCannotHideFieldsOfOtherTickets() {
        var content = scenes.require("KITCHEN").templates().get("STANDARD_80").path("content").toString();
        assertThrows(PrintFailure.class, () -> compiler.validateTemplate("KITCHEN_HOLD", content));
        var checkout = scenes.require("CHECKOUT").templates().get("STANDARD_80").path("content").toString();
        assertThrows(
                PrintFailure.class,
                () -> compiler.validateTemplate("CHECKOUT", checkout.replace("COMPACT_V2", "KITCHEN_V1")));
    }

    /** 5 号桌第一批：两份长名字的面（规格、备注都有）和一份炸酱面。 */
    static Map<String, Object> ticket(Map<String, Object> changed) {
        var fields =
                new HashMap<String, Object>(
                        Map.of("tableLabel", "5", "placeTitle", "5 號桌", "stationName", "熱廚", "diningMode", "內用",
                                "releaseNo", "FKIT261224REK6QMGTVC", "batchNo", "FBAT261224V34P75FDM1", "batchSeq", 1,
                                "locale", "zh-Hant"));
        fields.putAll(changed);
        var first =
                new HashMap<String, Object>(
                        Map.of("lineRef", "1", "title", LONG_NAME, "quantity", "2", "unit", "EA", "variant",
                                "大碗、加麵 ×2、少辣", "preparationNote", LONG_NOTE));
        var fact = new HashMap<String, Object>();
        fact.put("store", Map.of("name", "南港小館", "timezone", "Asia/Taipei"));
        fact.put("source", Map.of("type", "KITCHEN_RELEASE", "no", "FBAT261224V34P75FDM1", "factNo", "F1",
                "revision", "1", "occurredAt", TIME.toString()));
        fact.put("fields", fields);
        fact.put("lines", List.of(first, Map.of("lineRef", "2", "title", "炸醬麵", "quantity", "1", "unit", "EA")));
        return fact;
    }

    static PrintLayout layout(String code, int width, Map<String, Object> payload) {
        return layout(code, width, payload,
                scenes.require(code).templates().get("STANDARD_" + width).path("content").toString());
    }

    private static PrintLayout layout(String code, int width, Map<String, Object> payload, String content) {
        var frozen = json.freeze(payload);
        var original =
                Set.of("KITCHEN_VOID", "URGE", "KITCHEN_FIRE", "KITCHEN_REMAKE", "KITCHEN_LOSS").contains(code)
                        ? new OriginalTicketState("PJ0", 1L, PrintJobStatus.COMPLETED, TIME)
                        : null;
        var document =
                compiler.compile(
                        new PrintFact(
                                new PrintFactRef("T1", "E1", "S1",
                                        scenes.require(code).definition().path("sourceTypes").get(0).asText(),
                                        "F1", "1", code, frozen.sha256()),
                                null, null, "KITCHEN_RELEASED", "T", TIME, 1, frozen, Printability.READY, null,
                                List.of()),
                        new ResolvedTemplate(null, null, code, 1, code, "STANDARD_" + width, json.freeze(content),
                                json.freeze(Map.of())),
                        new SystemPrintSlots("PJ1", PrintJobKind.INITIAL, 1, TIME,
                                original == null ? null : original.jobNo(), null, Set.of(), original));
        return layoutEngine.layout(document, profiles.require("ROLL" + width, "1"));
    }

    private static List<PrintDrawing.TextRun> runs(PrintLayout layout) {
        return layout.pages().stream().flatMap(p -> p.drawings().stream())
                .filter(PrintDrawing.TextRun.class::isInstance).map(PrintDrawing.TextRun.class::cast)
                .filter(run -> !run.text().isEmpty()).toList();
    }

    private static String text(PrintLayout layout) {
        return String.join("\n", runs(layout).stream().map(PrintDrawing.TextRun::text).toList());
    }

    private static int size(PrintLayout layout, String text) {
        return runs(layout).stream().filter(run -> run.text().equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError(text + " not in\n" + text(layout))).pointSize().intValue();
    }

    /** 某个字号的字接起来，去掉不看的那几段。 */
    private static String joined(PrintLayout layout, int size, String... except) {
        return String.join("", runs(layout).stream().filter(run -> run.pointSize().intValue() == size)
                .map(PrintDrawing.TextRun::text).filter(text -> !List.of(except).contains(text)).toList());
    }

    /** 从上到下不叠字，左右不出纸边。 */
    private static void inOrderAndInsideThePaper(PrintLayout layout, int width) {
        BigDecimal bottom = BigDecimal.ZERO, line = BigDecimal.ZERO;
        for (var run : runs(layout)) {
            var right = run.advancesMm().stream().reduce(run.xMm(), BigDecimal::add);
            assertTrue(run.xMm().intValue() >= 4 && right.doubleValue() <= width - 4 + 0.001, run.text());
            if (run.yMm().compareTo(line) != 0) {
                assertTrue(run.yMm().compareTo(bottom) >= 0, "overlaps: " + run.text());
                line = run.yMm();
            }
            bottom = bottom.max(run.yMm().add(run.pointSize().multiply(new BigDecimal("0.35"))));
        }
    }
}

package ai.neargo.shop.print.channel;

import static ai.neargo.shop.print.channel.ReceiptSoftwareAcceptanceTest.*;

import static org.junit.jupiter.api.Assertions.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.printing.center.layout.PrintSystemSlotPolicy;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

class CompactReceiptAcceptanceTest {
    private static final Instant TIME = Instant.parse("2026-10-23T02:30:00Z");
    private static final PrintSystemSlotPolicy slots = new PrintSystemSlotPolicy(metrics, json);

    private PrintDocument document(String code, JsonNode payload, int width) {
        var scene = scenes.require(code);
        var frozen = json.freeze(payload);
        var ref =
                new PrintFactRef(
                        "T1",
                        "E1",
                        "S1",
                        scene.definition().path("sourceTypes").get(0).asText(),
                        "SAMPLE",
                        "1",
                        code,
                        frozen.sha256());
        var fact =
                new PrintFact(
                        ref,
                        null,
                        null,
                        "SAMPLE",
                        "SAMPLE",
                        TIME,
                        1,
                        frozen,
                        Printability.READY,
                        null,
                        List.of());
        var t = scene.templates().get("STANDARD_" + width);
        return compiler.compile(
                fact,
                new ResolvedTemplate(
                        null,
                        null,
                        t.path("definitionKey").asText(),
                        1,
                        code,
                        "STANDARD_" + width,
                        json.freeze(t.path("content")),
                        json.freeze(Map.of())),
                new SystemPrintSlots(
                        "TEST001",
                        PrintJobKind.INITIAL,
                        1,
                        TIME,
                        null,
                        null,
                        Set.of("模拟打印，非真实出票"),
                        null));
    }

    private PrintLayout layout(String code, JsonNode payload, int width) {
        return layoutEngine.layout(
                document(code, payload, width), profiles.require("ROLL" + width, "1"));
    }

    private String text(PrintLayout layout) {
        return layout.pages().stream()
                .flatMap(p -> p.drawings().stream())
                .filter(d -> d instanceof PrintDrawing.TextRun)
                .map(d -> ((PrintDrawing.TextRun) d).text())
                .collect(java.util.stream.Collectors.joining("\n"));
    }

    private List<PrintDrawing> body(PrintPage p) {
        int start = json.tree(p.systemSlots().getFirst().geometry()).path("lineCount").asInt() + 1;
        int end = json.tree(p.systemSlots().get(1).geometry()).path("startIndex").asInt();
        return p.drawings().subList(start, end);
    }

    private void bounds(PrintLayout l) {
        for (var p : l.pages()) {
            assertTrue(p.heightMm().compareTo(BigDecimal.valueOf(270)) <= 0);
            for (var d : p.drawings())
                if (d instanceof PrintDrawing.TextRun t) {
                    assertTrue(t.xMm().compareTo(BigDecimal.valueOf(4)) >= 0, t.text());
                    assertTrue(
                            t.xMm()
                                            .add(
                                                    t.advancesMm().stream()
                                                            .reduce(
                                                                    BigDecimal.ZERO,
                                                                    BigDecimal::add))
                                            .compareTo(p.widthMm().subtract(BigDecimal.valueOf(4)))
                                    <= 0,
                            t.text());
                }
        }
    }

    @Test
    void paymentIsConciseAndAmountIsAlignedWithoutDiscardingSource() {
        var p = scenes.require("ORDER_PAID").example();
        var doc = document("ORDER_PAID", p, 58);
        var narrow = layout("ORDER_PAID", p, 58);
        var wide = layout("ORDER_PAID", p, 80);
        String text = text(narrow);
        assertEquals(1, text.split("订单支付凭证", -1).length - 1);
        for (String forbidden :
                List.of("业务事实号", "业务版本", "来源子单", "下单时间", "生成时间", "INITIAL", "LINE001", "CNY"))
            assertFalse(text.contains(forbidden), forbidden);
        assertTrue(text.contains("人民币"));
        assertTrue(text.contains("88.00"));
        assertFalse(text.contains("配送费"));
        assertEquals(
                p.path("source").path("factNo"),
                json.tree(doc.businessData()).path("sourceSnapshot").path("source").path("factNo"));
        assertTrue(narrow.pages().getFirst().heightMm().compareTo(BigDecimal.valueOf(190)) < 0);
        assertTrue(
                wide.pages().getFirst().heightMm().compareTo(narrow.pages().getFirst().heightMm())
                        < 0);
        assertTrue(
                body(narrow.pages().getFirst()).stream()
                                .filter(d -> d instanceof PrintDrawing.TextRun)
                                .map(d -> ((PrintDrawing.TextRun) d).yMm())
                                .min(BigDecimal::compareTo)
                                .orElseThrow()
                                .compareTo(BigDecimal.valueOf(20))
                        < 0);
        var amount =
                narrow.pages().getFirst().drawings().stream()
                        .filter(
                                d ->
                                        d instanceof PrintDrawing.TextRun t
                                                && t.text().equals("88.00"))
                        .map(d -> (PrintDrawing.TextRun) d)
                        .findFirst()
                        .orElseThrow();
        assertEquals(
                0,
                amount.xMm()
                        .add(amount.advancesMm().stream().reduce(BigDecimal.ZERO, BigDecimal::add))
                        .compareTo(BigDecimal.valueOf(54)));
        bounds(narrow);
        bounds(wide);
    }

    @Test
    void zeroPaidAndRefundRemainVisibleWhileNonzeroFreightIsShown() {
        var p = (ObjectNode) scenes.require("ORDER_PAID").example().deepCopy();
        ((ObjectNode) p.path("fields").path("paidAmount")).put("minor", "0");
        ((ObjectNode) p.path("fields").path("freightAmount")).put("minor", "123");
        String t = text(layout("ORDER_PAID", p, 58));
        assertTrue(t.contains("实付金额"));
        assertTrue(t.contains("0.00"));
        assertTrue(t.contains("配送费"));
        assertTrue(t.contains("1.23"));
        var refund = (ObjectNode) scenes.require("REFUND_RECEIPT").example().deepCopy();
        ((ObjectNode) refund.path("fields").path("refundedAmount")).put("minor", "0");
        assertTrue(text(layout("REFUND_RECEIPT", refund, 58)).contains("0.00"));
    }

    @Test
    void currencyMismatchAndSuppressingProtectedZeroAreRejected() {
        var p = (ObjectNode) scenes.require("ORDER_PAID").example().deepCopy();
        ((ObjectNode) p.path("fields").path("paidAmount")).put("currency", "USD");
        assertThrows(PrintFailure.class, () -> layout("ORDER_PAID", p, 58));
        var content =
                scenes.require("ORDER_PAID")
                        .templates()
                        .get("STANDARD_58")
                        .path("content")
                        .deepCopy();
        for (var b : content.path("blocks"))
            if (b.path("binding").asText().equals("fields.paidAmount"))
                ((ObjectNode) b).put("omitIfZero", true);
        assertThrows(
                PrintFailure.class,
                () -> compiler.validateTemplate("ORDER_PAID", content.toString()));
    }

    @Test
    void copiesPreserveBusinessGeometryAndUseChineseProtectedMarks() throws Exception {
        for (int width : List.of(58, 80)) {
            var original = layout("ORDER_PAID", scenes.require("ORDER_PAID").example(), width);
            var copy =
                    slots.instantiateCopy(
                            original,
                            new SystemPrintSlots(
                                    "COPY001",
                                    PrintJobKind.REPRINT,
                                    1,
                                    TIME.plusSeconds(3600),
                                    "TEST001",
                                    "补交顾客",
                                    Set.of("原票结果未明，存在重复出纸风险", "模拟打印，非真实出票"),
                                    null));
            assertEquals(body(original.pages().getFirst()), body(copy.pages().getFirst()));
            String text = text(copy);
            assertTrue(text.contains("补打"));
            assertTrue(text.contains("原票结果待核实"));
            assertTrue(text.contains("TEST001"));
            assertTrue(text.contains("COPY001"));
            assertTrue(text.contains("补打时间"));
            assertFalse(text.contains("REPRINT"));
            bounds(copy);
            String output = System.getProperty("print.acceptance.output");
            if (output != null) {
                Files.createDirectories(Path.of(output));
                Files.write(
                        Path.of(output).resolve("ORDER_PAID-REPRINT-" + width + ".pdf"),
                        new ReceiptSoftwareAcceptanceTest()
                                .render(copy, PdfOutputProfile.ORIGINAL_ROLL)
                                .bytes());
            }
            var extra =
                    slots.instantiateCopy(
                            copy,
                            new SystemPrintSlots(
                                    "EXTRA001",
                                    PrintJobKind.EXTRA,
                                    2,
                                    TIME,
                                    "TEST001",
                                    null,
                                    Set.of(),
                                    null));
            assertTrue(text(extra).contains("加印"));
            assertFalse(text(extra).contains("COPY001"));
            assertEquals(body(original.pages().getFirst()), body(extra.pages().getFirst()));
        }
    }

    /** 预结单、结账单：平台写的字里，这些简体字一个都不该留下 */
    private static final String SIMPLIFIED = "单账业务时间应实补续联冲测试额结号凭证饮预币来据见为险复";

    private static ObjectNode bill(String code, String locale) {
        var payload = (ObjectNode) scenes.require(code).example().deepCopy();
        var fields = (ObjectNode) payload.path("fields");
        if (locale != null) fields.put("locale", locale);
        // 商家填的字照印，换成字母才看得出平台写的字有没有漏
        ((ObjectNode) payload.path("store")).put("name", "STORE");
        for (var line : payload.path("lines"))
            ((ObjectNode) line).put("title", "DISH").put("variant", "").put("unit", "x");
        for (var payment : payload.path("payments")) ((ObjectNode) payment).put("methodLabel", "CASH");
        return payload;
    }

    private static SystemPrintSlots marks(PrintJobKind kind, Set<String> warnings) {
        return new SystemPrintSlots("COPY001", kind, 2, TIME, "TEST001", null, warnings, null);
    }

    @Test
    void foodBillsMarkedTraditionalLeaveNoSimplifiedWords() {
        for (String code : List.of("PRE_BILL", "CHECKOUT"))
            for (int width : List.of(58, 80)) {
                var payload = bill(code, "zh-Hant");
                var lines = (tools.jackson.databind.node.ArrayNode) payload.path("lines");
                while (lines.size() < 90) lines.add(lines.get(0).deepCopy());
                var original = layout(code, payload, width);
                assertTrue(original.pages().size() > 1, "要有续页");
                var all = new ArrayList<PrintLayout>(List.of(original));
                for (var kind : List.of(PrintJobKind.REPRINT, PrintJobKind.EXTRA, PrintJobKind.VOID, PrintJobKind.TEST))
                    for (var warnings : List.of(Set.of("补打副本", "原票结果未明，存在重复出纸风险"),
                            Set.of("模拟预览，不代表真实出纸"), Set.of("加印副本"), Set.<String>of()))
                        all.add(slots.instantiateCopy(original, marks(kind, warnings)));
                for (var printed : all) {
                    bounds(printed);
                    String text = text(printed);
                    text.codePoints().forEach(c -> assertEquals(-1, SIMPLIFIED.indexOf(c),
                            () -> code + " 还有简体「" + Character.toString(c) + "」：" + text));
                }
                String first = text(original);
                assertTrue(first.startsWith(code.equals("PRE_BILL") ? "預結單 · 未結帳 · 非付款憑證" : "餐飲結帳憑證 · 已結清"));
                for (String label : code.equals("PRE_BILL") ? List.of("來源單號", "桌號", "帳單版本", "待結金額")
                        : List.of("來源單號", "桌號/取餐號", "結帳單", "應收", "實收"))
                    assertTrue(first.contains(label), label);
                for (String label : List.of("業務時間", "金額單位：", "小票號：", "續頁 2")) assertTrue(first.contains(label), label);
                String again = text(all.get(1));
                for (String mark : List.of("補印 · ", "原票號：TEST001", "補印時間：", "第2聯", "原票結果待核實"))
                    assertTrue(again.contains(mark), mark);
                for (int i = 0; i < original.pages().size(); i++)
                    assertEquals(body(original.pages().get(i)), body(all.get(1).pages().get(i)));
            }
    }

    /** 没写繁体的票逐字不变：补印、加印、冲销、测试和续页也是；基准之外的另见 UnchangedReceiptLayoutTest */
    @Test
    void onlyFoodBillsThatSayTraditionalChange() {
        for (String code : List.of("PRE_BILL", "CHECKOUT")) {
            var plain = layout(code, bill(code, null), 58);
            assertEquals(plain.contentHash(), layout(code, bill(code, "zh-Hans"), 58).contentHash());
            String title = code.equals("PRE_BILL") ? "预结单 · 未结账 · 非支付凭证" : "餐饮结账凭证 · 已结清";
            var titles = Map.of(PrintJobKind.REPRINT, "补打 · ", PrintJobKind.EXTRA, "加印 · ", PrintJobKind.VOID, "冲销 · ",
                    PrintJobKind.TEST, "测试 · ");
            titles.forEach((kind, mark) -> {
                String text = text(slots.instantiateCopy(plain, marks(kind, Set.of("模拟打印，非真实出票"))));
                assertTrue(text.startsWith(mark + title), text);
                assertTrue(text.contains("模拟打印，非真实出票"));
                assertTrue(text.contains("小票号：COPY001 · 第2联"));
                assertTrue(text.contains("原票号：TEST001"));
                assertTrue(text.contains(kind == PrintJobKind.REPRINT ? "补打时间：" : "加印时间："));
            });
        }
        // 零售、美业的票就算带了这个栏位也不换字
        for (String code : List.of("ORDER_PAID", "REFUND_RECEIPT")) {
            var marked = (ObjectNode) scenes.require(code).example().deepCopy();
            ((ObjectNode) marked.path("fields")).put("locale", "zh-Hant");
            assertEquals(layout(code, scenes.require(code).example(), 58).contentHash(),
                    layout(code, marked, 58).contentHash());
        }
    }

    @Test
    void compactPdfKeepsTechnicalExportReferencesOnlyInMetadata() throws Exception {
        var l = layout("ORDER_PAID", scenes.require("ORDER_PAID").example(), 58);
        var bytes =
                new ReceiptSoftwareAcceptanceTest()
                        .render(l, PdfOutputProfile.ORIGINAL_ROLL)
                        .bytes();
        try (var doc = org.apache.pdfbox.Loader.loadPDF(bytes)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertTrue(text.contains("PDF副本"));
            assertFalse(text.contains("SIMULATION_EXPORT"));
            assertFalse(text.contains("EXTEST001"));
            assertTrue(doc.getDocumentInformation().getTitle().contains("EXTEST001"));
        }
    }

    @Test
    void legacyFeieVerificationCannotAuthorizeCompactGeometry() {
        var adapter =
                new ai.neargo.shop.print.channel.port.feie.FeiePrintAdapter(
                        (operation, credentials, parameters) -> {
                            throw new AssertionError("No HTTP submission permitted");
                        },
                        null,
                        true);
        var l = layout("ORDER_PAID", scenes.require("ORDER_PAID").example(), 58);
        var result =
                adapter.submit(
                        new PrintDispatch(
                                new PrintScope("T1", "E1", "S1"),
                                "PJ1",
                                "PA1",
                                "P1",
                                1L,
                                "C1",
                                "FEIE",
                                "A1",
                                json.freeze(Map.of()),
                                l));
        assertEquals(DispatchOutcome.NOT_ACCEPTED, result.outcome());
        assertEquals("print.vendorCompactLayoutUnverified", result.errorKey());
        assertFalse(json.tree(result.evidence()).path("partialOutput").asBoolean());
        assertTrue(json.tree(result.evidence()).path("queueTerminated").asBoolean());
    }

    @Test
    void longNumericIdentifiersWrapButOversizedMoneyDoesNotSplit() {
        var p = (ObjectNode) scenes.require("REFUND_RECEIPT").example().deepCopy();
        String identifier = "1234567890".repeat(5);
        ((ObjectNode) p.path("source")).put("no", identifier);
        var l = layout("REFUND_RECEIPT", p, 58);
        bounds(l);
        assertTrue(text(l).replace("\n", "").contains(identifier));
        var paid = (ObjectNode) scenes.require("ORDER_PAID").example().deepCopy();
        ((ObjectNode) paid.path("fields").path("paidAmount")).put("minor", "9".repeat(30));
        assertThrows(PrintFailure.class, () -> layout("ORDER_PAID", paid, 58));
    }

    @Test
    void legacyFrozenCopySlotsKeepTheirGeometry() throws Exception {
        var d =
                new PrintDocument(
                        "OLD",
                        "ORDER_PAID",
                        1,
                        json.freeze(
                                Map.of(
                                        "rows",
                                        List.of(Map.of("text", "旧票业务内容", "size", 10)),
                                        "mandatoryNotice",
                                        "旧版凭证")),
                        new SystemPrintSlots(
                                "OLD001",
                                PrintJobKind.INITIAL,
                                1,
                                TIME,
                                null,
                                null,
                                Set.of(),
                                null),
                        Set.of());
        var old = layoutEngine.layout(d, profiles.require("ROLL58", "1"));
        assertEquals(8, old.pages().getFirst().systemSlots().size());
        try (var pdf =
                org.apache.pdfbox.Loader.loadPDF(
                        new ReceiptSoftwareAcceptanceTest()
                                .render(old, PdfOutputProfile.ORIGINAL_ROLL)
                                .bytes())) {
            assertNull(pdf.getDocumentInformation().getCustomMetadataValue("PrintArtifactKind"));
        }
        var copy =
                slots.instantiateCopy(
                        old,
                        new SystemPrintSlots(
                                "OLD002",
                                PrintJobKind.REPRINT,
                                1,
                                TIME,
                                "OLD001",
                                null,
                                Set.of(),
                                null));
        assertEquals(
                old.pages()
                        .getFirst()
                        .drawings()
                        .subList(8, old.pages().getFirst().drawings().size()),
                copy.pages()
                        .getFirst()
                        .drawings()
                        .subList(8, copy.pages().getFirst().drawings().size()));
    }

    @Test
    void longUnicodeItemsPaginateAndCopiesNeverOverlapFooter() {
        var payload = (ObjectNode) scenes.require("ORDER_PAID").example().deepCopy();
        var items = json.tree("[]").deepCopy();
        var list = (tools.jackson.databind.node.ArrayNode) items;
        for (int i = 0; i < 500; i++) {
            var line = (ObjectNode) payload.path("lines").get(0).deepCopy();
            line.put("title", String.format("条目%04d", i) + "超长商品名称与规格".repeat(8));
            list.add(line);
        }
        payload.set("lines", list);
        var layout = layout("ORDER_PAID", payload, 58);
        assertTrue(layout.pages().size() > 1);
        String text = text(layout);
        for (int i = 0; i < 500; i++) assertTrue(text.contains(String.format("条目%04d", i)));
        bounds(layout);
        var copy =
                slots.instantiateCopy(
                        layout,
                        new SystemPrintSlots(
                                "LONGCOPY",
                                PrintJobKind.REPRINT,
                                1,
                                TIME,
                                "TEST001",
                                "现场核验后补交",
                                Set.of("原票结果待核实", "模拟打印，非真实出票"),
                                null));
        bounds(copy);
        for (int i = 0; i < layout.pages().size(); i++)
            assertEquals(body(layout.pages().get(i)), body(copy.pages().get(i)));
    }
}

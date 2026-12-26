package ai.neargo.shop.printing.center.layout;

import ai.neargo.shop.spi.printing.*;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;

import tools.jackson.databind.JsonNode;

import java.math.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * V2 keeps business coordinates immutable; only protected header/footer slots change on copy.
 * 厨房票（文档带 {@code kitchenTicket}）用同一套坐标和槽位，只是票头大一号、数量单独一栏、票尾只有一行编号；
 * 票头槽位里记下这件事，补印时照样画。餐饮预结单、结账单写了繁体的（文档带 {@code traditional}）也记在那里。
 */
final class CompactPrintLayout {
    private static final BigDecimal MM = new BigDecimal("0.3527777778");
    private static final int KITCHEN_TITLE = 12;
    private static final String NOT_AT_LINE_START = "，。、；：！？）」』】》…,.;:!?)]}";
    /** 数量栏与菜名之间的空 */
    private static final BigDecimal LEAD_GAP = BigDecimal.valueOf(3);
    private static final Map<String, String> TRADITIONAL =
            Map.ofEntries(
                    Map.entry("原票结果待核实", "原票結果待核實"),
                    Map.entry("原票结果未明，存在重复出纸风险", "原票結果未明，可能重複出紙"),
                    Map.entry("模拟打印，非真实出票", "模擬列印，非真實出票"),
                    Map.entry("模拟预览，不代表真实出纸", "模擬預覽，不代表真實出紙"),
                    Map.entry("票据提示见下方", "票據提示見下方"),
                    Map.entry("补打副本", "補印副本"),
                    Map.entry("补打 · ", "補印 · "),
                    Map.entry("冲销 · ", "沖銷 · "),
                    Map.entry("测试 · ", "測試 · "),
                    Map.entry("小票号：", "小票號："),
                    Map.entry("原票号：", "原票號："),
                    Map.entry("补打时间：", "補印時間："),
                    Map.entry("加印时间：", "加印時間："),
                    Map.entry("联", "聯"),
                    Map.entry("续页 ", "續頁 "));
    private final PrintFontMetricsPort metrics;
    private final PrintJsonCodec json;

    CompactPrintLayout(PrintFontMetricsPort metrics, PrintJsonCodec json) {
        this.metrics = metrics;
        this.json = json;
    }

    PrintLayout layout(PrintDocument document, LayoutProfile profile) {
        String notice = json.tree(document.businessData()).path("mandatoryNotice").asText();
        String zone = json.tree(document.businessData()).path("timezone").asText("UTC");
        JsonNode kitchen = json.tree(document.businessData()).path("kitchenTicket");
        boolean isKitchen = kitchen.isObject();
        boolean traditional = json.tree(document.businessData()).path("traditional").asBoolean();
        FontRef font = profile.font();
        BigDecimal width = profile.paperWidthMm();
        int headerLines =
                wrap(
                                "补打 · " + notice,
                                font,
                                isKitchen ? KITCHEN_TITLE : 8,
                                width.subtract(BigDecimal.valueOf(8)),
                                false,
                                isKitchen)
                        .size();
        // 出品站名多长都要印出来，厨房票不限行数
        if (headerLines > 3 && !isKitchen) throw new PrintFailure("print.systemMarkLimit");
        BigDecimal top =
                        isKitchen
                                ? titleY(headerLines).add(BigDecimal.ONE)
                                : BigDecimal.valueOf(3 + headerLines * 3.5 + 4.5),
                y = top;
        BigDecimal column = leadColumn(json.tree(document.businessData()).path("rows"), font, width);
        var pages = new ArrayList<PrintPage>();
        var body = new ArrayList<PrintDrawing>();
        for (var row : json.tree(document.businessData()).path("rows")) {
            if (row.path("type").asText().equals("rule")) {
                if (y.add(BigDecimal.valueOf(3))
                                .compareTo(profile.maxHeightMm().subtract(BigDecimal.valueOf(44)))
                        > 0) {
                    if (pages.size() >= 199) throw new PrintFailure("print.pageLimit");
                    pages.add(
                            page(
                                    pages.size() + 1,
                                    width,
                                    font,
                                    notice,
                                    zone,
                                    kitchen,
                                    traditional,
                                    headerLines,
                                    body,
                                    y,
                                    document.systemSlots()));
                    body = new ArrayList<>();
                    y = top;
                }
                body.add(
                        new PrintDrawing.RuleLine(
                                BigDecimal.valueOf(4),
                                y.add(BigDecimal.ONE),
                                width.subtract(BigDecimal.valueOf(4)),
                                y.add(BigDecimal.ONE),
                                new BigDecimal("0.15")));
                y = y.add(BigDecimal.valueOf(3));
                continue;
            }
            String left = row.path("text").asText(), right = row.path("right").asText();
            BigDecimal available = width.subtract(BigDecimal.valueOf(8));
            int size = row.path("size").asInt(10);
            // 声明了 minSize 的行尽量排在一行里，缩到最小还放不下才换行
            for (int least = row.path("minSize").asInt(size);
                    size > least && measure(left, font, size).compareTo(available) > 0; ) size--;
            boolean hanging = row.has("leadLength");
            int leadLength = row.path("leadLength").asInt();
            String lead = left.substring(0, leadLength);
            var lines =
                    new ArrayList<>(
                            hanging
                                    ? wrap(left.substring(leadLength).strip(), font, size, available.subtract(column), false, isKitchen)
                                    : wrap(left, font, size, available, false, isKitchen));
            // 数量太宽放不进自己那栏：先单独占一行，菜名从下一行起
            boolean leadAlone =
                    !lead.isEmpty() && measure(lead, font, size).add(LEAD_GAP).compareTo(column) > 0;
            if (leadAlone) lines.addFirst("");
            // Values are indivisible when possible; a long identifier may wrap rather than
            // truncate.
            var rightLines =
                    right.isBlank()
                            ? List.<String>of()
                            : wrap(
                                    right,
                                    font,
                                    size,
                                    available,
                                    row.path("atomicRight").asBoolean());
            boolean together =
                    !right.isBlank()
                            && rightLines.size() == 1
                            && lines.size() == 1
                            && measure(left, font, size)
                                            .add(measure(right, font, size))
                                            .add(BigDecimal.valueOf(2))
                                            .compareTo(available)
                                    <= 0;
            var visual = new ArrayList<String[]>(lines.size() + rightLines.size());
            if (together) visual.add(new String[] {left, right});
            else {
                for (String line : lines) visual.add(new String[] {line, ""});
                for (String line : rightLines) visual.add(new String[] {"", line});
            }
            for (var pair : visual) {
                BigDecimal height =
                        BigDecimal.valueOf(size)
                                .multiply(MM)
                                // 大字的下缘比字号低，多留一点才不贴着下一行
                                .multiply(isKitchen ? new BigDecimal("1.12") : BigDecimal.ONE)
                                .add(BigDecimal.valueOf(1));
                if (y.add(height).compareTo(profile.maxHeightMm().subtract(BigDecimal.valueOf(44)))
                        > 0) {
                    if (pages.size() >= 199) throw new PrintFailure("print.pageLimit");
                    pages.add(
                            page(
                                    pages.size() + 1,
                                    width,
                                    font,
                                    notice,
                                    zone,
                                    kitchen,
                                    traditional,
                                    headerLines,
                                    body,
                                    y,
                                    document.systemSlots()));
                    body = new ArrayList<>();
                    y = top;
                }
                if (!lead.isEmpty()) {
                    body.add(text(lead, font, size, BigDecimal.valueOf(4), y));
                    lead = "";
                }
                String align = row.path("align").asText("left");
                if (!pair[0].isEmpty())
                    body.add(
                            text(
                                    pair[0],
                                    font,
                                    size,
                                    align.equals("center")
                                            ? BigDecimal.valueOf(4)
                                                    .add(
                                                            available
                                                                    .subtract(
                                                                            measure(
                                                                                    pair[0], font,
                                                                                    size))
                                                                    .divide(BigDecimal.valueOf(2)))
                                            : hanging ? column.add(BigDecimal.valueOf(4)) : BigDecimal.valueOf(4),
                                    y));
                if (!pair[1].isEmpty())
                    body.add(
                            text(
                                    pair[1],
                                    font,
                                    size,
                                    width.subtract(BigDecimal.valueOf(4))
                                            .subtract(measure(pair[1], font, size)),
                                    y));
                y = y.add(height);
            }
        }
        pages.add(
                page(
                        pages.size() + 1,
                        width,
                        font,
                        notice,
                        zone,
                        kitchen,
                        traditional,
                        headerLines,
                        body,
                        y,
                        document.systemSlots()));
        return new PrintLayout(
                profile.code() + "_COMPACT_V2",
                font.bundleVersion(),
                font.sha256(),
                width,
                pages,
                json.freeze(pages).sha256());
    }

    private PrintPage page(
            int index,
            BigDecimal width,
            FontRef font,
            String notice,
            String zone,
            JsonNode kitchen,
            boolean traditional,
            int headerLines,
            List<PrintDrawing> body,
            BigDecimal y,
            SystemPrintSlots marks) {
        var drawings = new ArrayList<PrintDrawing>();
        for (int i = 0; i < headerLines + 1; i++)
            drawings.add(text("", font, 8, BigDecimal.valueOf(4), BigDecimal.valueOf(3 + i * 3.5)));
        drawings.addAll(body);
        BigDecimal anchor = y.add(BigDecimal.valueOf(2));
        var header = new HashMap<String, Object>(Map.of("lineCount", headerLines, "notice", notice));
        if (kitchen.isObject()) header.put("kitchenTicket", kitchen);
        if (traditional) header.put("traditional", true);
        var slots =
                List.of(
                        new LayoutSlot(
                                "COMPACT_HEADER",
                                json.freeze(header),
                                json.freeze(Map.of()),
                                Set.of(notice)),
                        new LayoutSlot(
                                "COMPACT_FOOTER",
                                json.freeze(
                                        Map.of(
                                                "startIndex",
                                                drawings.size(),
                                                "anchorY",
                                                anchor,
                                                "zone",
                                                zone)),
                                json.freeze(Map.of()),
                                Set.of()));
        return apply(new PrintPage(index, width, anchor, drawings, slots), marks);
    }

    /** 数量栏多宽：放得下这张票最长的数量，最多占半张纸。没有数量栏的票为 0。 */
    private BigDecimal leadColumn(JsonNode rows, FontRef font, BigDecimal width) {
        BigDecimal column = BigDecimal.ZERO;
        BigDecimal limit = width.subtract(BigDecimal.valueOf(8)).divide(BigDecimal.valueOf(2));
        for (var row : rows) {
            int length = row.path("leadLength").asInt();
            if (length == 0) continue;
            String lead = row.path("text").asText().substring(0, length);
            var need = measure(lead, font, row.path("size").asInt()).add(LEAD_GAP);
            if (need.compareTo(limit) <= 0) column = column.max(need);
        }
        return column;
    }

    private static BigDecimal titleY(int line) {
        return BigDecimal.valueOf(3 + line * 5.25);
    }

    PrintLayout instantiateCopy(PrintLayout source, SystemPrintSlots marks) {
        var pages = source.pages().stream().map(p -> apply(p, marks)).toList();
        return new PrintLayout(
                source.profileVersion(),
                source.fontBundleVersion(),
                source.fontHash(),
                source.pageWidthMm(),
                pages,
                json.freeze(pages).sha256());
    }

    private PrintPage apply(PrintPage page, SystemPrintSlots marks) {
        var header = json.tree(page.systemSlots().get(0).geometry());
        if (header.path("kitchenTicket").isObject()) return applyKitchen(page, marks);
        var footer = json.tree(page.systemSlots().get(1).geometry());
        int count = header.path("lineCount").asInt(), start = footer.path("startIndex").asInt();
        var font = ((PrintDrawing.TextRun) page.drawings().getFirst()).font();
        var available = page.widthMm().subtract(BigDecimal.valueOf(8));
        boolean traditional = header.path("traditional").asBoolean();
        String kind =
                switch (marks.jobKind()) {
                    case INITIAL -> "";
                    case REPRINT -> "补打 · ";
                    case EXTRA -> "加印 · ";
                    case VOID -> "冲销 · ";
                    case TEST -> "测试 · ";
                };
        var titles = wrap(word(kind, traditional) + header.path("notice").asText(), font, 8, available);
        if (titles.size() > count) throw new PrintFailure("print.systemMarkLimit");
        var drawings = new ArrayList<PrintDrawing>(page.drawings().subList(0, start));
        for (int i = 0; i < count; i++)
            drawings.set(
                    i,
                    text(
                            i < titles.size() ? titles.get(i) : "",
                            font,
                            8,
                            BigDecimal.valueOf(4),
                            BigDecimal.valueOf(3 + i * 3.5)));
        String warning =
                marks.warnings().stream()
                                .anyMatch(
                                        w ->
                                                w.contains("原票")
                                                        && (w.contains("核实")
                                                                || w.contains("未明")
                                                                || w.contains("未知")))
                        ? "原票结果待核实"
                        : marks.warnings().stream().anyMatch(w -> w.contains("模拟"))
                                ? "模拟打印，非真实出票"
                                : marks.warnings().isEmpty() ? "" : "票据提示见下方";
        drawings.set(
                count,
                text(word(warning, traditional), font, 8, BigDecimal.valueOf(4), BigDecimal.valueOf(3 + count * 3.5)));
        var lines = new ArrayList<String>();
        lines.add(
                word("小票号：", traditional)
                        + marks.ticketNo()
                        + (marks.copyIndex() > 1
                                ? " · 第" + marks.copyIndex() + word("联", traditional)
                                : ""));
        if (marks.originalTicketNo() != null) lines.add(word("原票号：", traditional) + marks.originalTicketNo());
        if (marks.jobKind() != PrintJobKind.INITIAL)
            lines.add(
                    word(marks.jobKind() == PrintJobKind.REPRINT ? "补打时间：" : "加印时间：", traditional)
                            + DateTimeFormatter.ofPattern("MM-dd HH:mm")
                                    .withZone(ZoneId.of(footer.path("zone").asText()))
                                    .format(marks.generatedAt()));
        for (String w : new TreeSet<>(marks.warnings()))
            if (!w.equals(warning)) lines.add(word(w, traditional));
        if (marks.reason() != null && !marks.reason().isBlank()) lines.add("原因：" + marks.reason());
        var wrapped = new ArrayList<String>();
        for (String line : lines) wrapped.addAll(wrap(line, font, 8, available));
        if (wrapped.size() > 9) throw new PrintFailure("print.systemMarkLimit");
        BigDecimal y = footer.path("anchorY").decimalValue();
        for (String line : wrapped) {
            drawings.add(text(line, font, 8, BigDecimal.valueOf(4), y));
            y = y.add(BigDecimal.valueOf(3.5));
        }
        if (page.pageIndex() > 1) {
            drawings.add(text(word("续页 ", traditional) + page.pageIndex(), font, 8, BigDecimal.valueOf(4), y));
            y = y.add(BigDecimal.valueOf(3.5));
        }
        BigDecimal height = y.add(BigDecimal.valueOf(3));
        if (height.compareTo(BigDecimal.valueOf(270)) > 0)
            throw new PrintFailure("print.systemMarkLimit");
        return new PrintPage(
                page.pageIndex(), page.widthMm(), height, drawings, page.systemSlots());
    }

    private PrintPage applyKitchen(PrintPage page, SystemPrintSlots marks) {
        var header = json.tree(page.systemSlots().get(0).geometry());
        var footer = json.tree(page.systemSlots().get(1).geometry());
        boolean traditional = header.path("kitchenTicket").path("traditional").asBoolean();
        int count = header.path("lineCount").asInt(), start = footer.path("startIndex").asInt();
        var font = ((PrintDrawing.TextRun) page.drawings().getFirst()).font();
        var available = page.widthMm().subtract(BigDecimal.valueOf(8));
        String kind =
                switch (marks.jobKind()) {
                    case INITIAL -> "";
                    case REPRINT -> traditional ? "補印" : "补印";
                    case EXTRA -> "加印";
                    case VOID -> traditional ? "沖銷" : "冲销";
                    case TEST -> traditional ? "測試" : "测试";
                };
        var titles =
                wrap(
                        (kind.isEmpty() ? "" : kind + " · ") + header.path("notice").asText(),
                        font,
                        KITCHEN_TITLE,
                        available,
                        false,
                        true);
        if (titles.size() > count) throw new PrintFailure("print.systemMarkLimit");
        var drawings = new ArrayList<PrintDrawing>(page.drawings().subList(0, start));
        // 多出来的一个槽位是通用票头的提示行，厨房票的提示都在票尾
        for (int i = 0; i <= count; i++)
            drawings.set(
                    i,
                    text(
                            i < titles.size() ? titles.get(i) : "",
                            font,
                            KITCHEN_TITLE,
                            BigDecimal.valueOf(4),
                            titleY(i)));
        var lines = new ArrayList<String>();
        String numbers = header.path("kitchenTicket").path("footer").asText();
        if (marks.copyIndex() > 1)
            numbers += (numbers.isEmpty() ? "" : " · ") + "第 " + marks.copyIndex() + (traditional ? " 聯" : " 联");
        if (!numbers.isEmpty()) lines.add(numbers);
        if (page.pageIndex() > 1) lines.add((traditional ? "續頁 " : "续页 ") + page.pageIndex());
        if (!kind.isEmpty())
            lines.add(
                    kind
                            + (traditional ? "時間：" : "时间：")
                            + DateTimeFormatter.ofPattern("MM-dd HH:mm")
                                    .withZone(ZoneId.of(footer.path("zone").asText()))
                                    .format(marks.generatedAt()));
        for (String warning : new TreeSet<>(marks.warnings()))
            // 补印、加印已经写在第一行
            if (!warning.endsWith("副本"))
                lines.add(word(warning, traditional));
        if (marks.reason() != null && !marks.reason().isBlank()) lines.add(kind + "原因：" + marks.reason());
        var wrapped = new ArrayList<String>();
        for (String line : lines) wrapped.addAll(wrap(line, font, 8, available, false, true));
        if (wrapped.size() > 10) throw new PrintFailure("print.systemMarkLimit");
        BigDecimal y = footer.path("anchorY").decimalValue();
        for (String line : wrapped) {
            drawings.add(text(line, font, 8, BigDecimal.valueOf(4), y));
            y = y.add(BigDecimal.valueOf(3.5));
        }
        BigDecimal height = y.add(BigDecimal.valueOf(3));
        if (height.compareTo(BigDecimal.valueOf(270)) > 0)
            throw new PrintFailure("print.systemMarkLimit");
        return new PrintPage(
                page.pageIndex(), page.widthMm(), height, drawings, page.systemSlots());
    }

    private static String word(String simplified, boolean traditional) {
        return traditional ? TRADITIONAL.getOrDefault(simplified, simplified) : simplified;
    }

    private PrintDrawing.TextRun text(
            String value, FontRef font, int size, BigDecimal x, BigDecimal y) {
        var advances = new ArrayList<BigDecimal>();
        value.codePoints()
                .forEach(
                        cp -> advances.add(measure(new String(Character.toChars(cp)), font, size)));
        return new PrintDrawing.TextRun(value, font, BigDecimal.valueOf(size), x, y, advances);
    }

    private BigDecimal measure(String s, FontRef f, int size) {
        var m = metrics.measure(s, f, BigDecimal.valueOf(size));
        if (!m.missingCodePoints().isEmpty()) throw new PrintFailure("print.missingGlyph");
        return m.advancePt().multiply(MM);
    }

    private List<String> wrap(String value, FontRef f, int size, BigDecimal limit) {
        return wrap(value, f, size, limit, false, false);
    }

    private List<String> wrap(
            String value, FontRef f, int size, BigDecimal limit, boolean atomicNumber) {
        return wrap(value, f, size, limit, atomicNumber, false);
    }

    /** {@code tidy}：标点不落行首，换行时带上前一个字。只有厨房票用，别的票版面不变。 */
    private List<String> wrap(
            String value,
            FontRef f,
            int size,
            BigDecimal limit,
            boolean atomicNumber,
            boolean tidy) {
        var out = new ArrayList<String>();
        var line = new ArrayList<String>();
        BigDecimal width = BigDecimal.ZERO;
        var matcher =
                java.util.regex.Pattern.compile(
                                "[+-]?[0-9]+(?:[.][0-9]+)?|[A-Za-z0-9][A-Za-z0-9_.:/-]*|[\\s\\S]")
                        .matcher(value);
        while (matcher.find()) {
            String token = matcher.group();
            if (token.equals("\n")) {
                out.add(String.join("", line));
                line.clear();
                width = BigDecimal.ZERO;
                continue;
            }
            var tokens = new ArrayList<String>();
            if (measure(token, f, size).compareTo(limit) > 0) {
                if (atomicNumber && token.matches("[+-]?[0-9]+(?:[.][0-9]+)?"))
                    throw new PrintFailure("print.moneyTooWide");
                token.codePoints().forEach(cp -> tokens.add(new String(Character.toChars(cp))));
            } else tokens.add(token);
            for (String unit : tokens) {
                BigDecimal w = measure(unit, f, size);
                if (w.compareTo(limit) > 0) throw new PrintFailure("print.glyphTooWide");
                if (width.add(w).compareTo(limit) > 0) {
                    int cut = tidy ? lineBreak(line, unit) : line.size();
                    var carried = String.join("", line.subList(cut, line.size()));
                    // 带下去放不下就照常换行
                    if (measure(carried + unit, f, size).compareTo(limit) > 0) {
                        cut = line.size();
                        carried = "";
                    }
                    out.add(String.join("", line.subList(0, cut)));
                    line.subList(0, cut).clear();
                    width = carried.isEmpty() ? BigDecimal.ZERO : measure(carried, f, size);
                }
                line.add(unit);
                width = width.add(w);
            }
        }
        if (!line.isEmpty() || out.isEmpty()) out.add(String.join("", line));
        return out;
    }

    /** 这一行从哪里断开：下一行第一个字不能是标点；前面没有字可带时断在行尾。 */
    private static int lineBreak(List<String> line, String next) {
        int cut = line.size();
        while (cut > 0 && NOT_AT_LINE_START.contains(next)) next = line.get(--cut);
        return cut > 0 ? cut : line.size();
    }
}

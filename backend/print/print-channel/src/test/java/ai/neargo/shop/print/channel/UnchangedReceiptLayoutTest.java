package ai.neargo.shop.print.channel;

import static ai.neargo.shop.print.channel.ReceiptSoftwareAcceptanceTest.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ai.neargo.shop.print.api.*;
import ai.neargo.shop.printing.center.layout.PrintSystemSlotPolicy;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.*;

/**
 * 厨房六种票有自己的版式；其余的票（零售、美业、结帐单、预结单……）逐字逐坐标不变，首印和补打都看。
 * 哪张票是有意改的，把 {@code target/receipt-layout-actual.tsv} 里那几行抄进基准文件。
 */
class UnchangedReceiptLayoutTest {
    private static final Set<String> KITCHEN = Set.of("KITCHEN", "KITCHEN_ADD", "KITCHEN_VOID", "URGE",
            "KITCHEN_FIRE", "TABLE_TRANSFER", "TABLE_COMBINE", "CHECK_MERGE", "DISH_MOVE", "BATCH_MOVE",
            "KITCHEN_REMAKE", "KITCHEN_LOSS");
    private static final Instant TIME = Instant.parse("2026-10-23T02:30:00Z");

    @Test
    void everyOtherTicketKeepsItsExactLayout() throws Exception {
        var slots = new PrintSystemSlotPolicy(metrics, json);
        var actual = new TreeSet<String>();
        for (var scene : scenes.all()) {
            if (KITCHEN.contains(scene.code())) continue;
            for (String width : scene.definition().path("defaultVariants").propertyNames()) {
                var first = layout(scene.code(), width);
                actual.add(scene.code() + "\t" + width + "\tINITIAL\t" + first.contentHash());
                if (!first.profileVersion().endsWith("_COMPACT_V2")) continue;
                var again =
                        slots.instantiateCopy(
                                first,
                                new SystemPrintSlots(
                                        "TEST002",
                                        PrintJobKind.REPRINT,
                                        2,
                                        TIME,
                                        "TEST001",
                                        "卡纸",
                                        Set.of("补打副本", "原票结果未明，存在重复出纸风险"),
                                        null));
                actual.add(scene.code() + "\t" + width + "\tREPRINT\t" + again.contentHash());
            }
        }
        String text = String.join("\n", actual) + "\n";
        Files.writeString(Path.of("target/receipt-layout-actual.tsv"), text);
        try (var in = getClass().getResourceAsStream("/receipt-layout-baseline.tsv")) {
            assertEquals(new String(in.readAllBytes(), StandardCharsets.UTF_8), text);
        }
    }

    private static PrintLayout layout(String code, String width) {
        var scene = scenes.require(code);
        var payload = json.freeze(scene.example());
        var source = scene.definition().path("sourceTypes").get(0).asText();
        var template = scene.templates().get("STANDARD_" + width);
        var document =
                compiler.compile(
                        new PrintFact(
                                new PrintFactRef(
                                        "T1", "E1", "S1", source, "SAMPLE", "1", code, payload.sha256()),
                                null,
                                null,
                                "SAMPLE",
                                "SAMPLE",
                                TIME,
                                1,
                                payload,
                                Printability.READY,
                                null,
                                List.of()),
                        new ResolvedTemplate(
                                null,
                                null,
                                template.path("definitionKey").asText(),
                                1,
                                code,
                                "STANDARD_" + width,
                                json.freeze(template.path("content")),
                                json.freeze(Map.of())),
                        new SystemPrintSlots(
                                "TEST001", PrintJobKind.INITIAL, 1, TIME, null, null, Set.of(), null));
        return layoutEngine.layout(document, profiles.require("ROLL" + width, "1"));
    }
}

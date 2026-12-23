package ai.neargo.shop.printing.center.template;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.print.api.PrintFact;
import ai.neargo.shop.print.api.PrintFactRef;
import ai.neargo.shop.print.api.PrintJobKind;
import ai.neargo.shop.print.api.Printability;
import ai.neargo.shop.print.api.ResolvedTemplate;
import ai.neargo.shop.print.api.SystemPrintSlots;
import ai.neargo.shop.printing.center.support.PrintJsonCodec;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 美业三种单据两种纸宽的内置模板都能用样例编出来（TDD-美业通知提醒与单据打印 AC13）。 */
class BeautyTicketTemplateTest {
    private final PrintJsonCodec json = new PrintJsonCodec();
    private final PrintSceneRegistry scenes = new PrintSceneRegistry(json);

    @ParameterizedTest
    @CsvSource({"SERVICE_ORDER,58,服務單 · 非付款憑證,預約時間", "SERVICE_ORDER,80,服務單 · 非付款憑證,預約時間",
            "SERVICE_START,58,任務單 · 請核對注意事項,預計開始", "SERVICE_START,80,任務單 · 請核對注意事項,預計開始",
            "SERVICE_COMPLETE,58,消費憑條 · 非付款憑證,完成時間", "SERVICE_COMPLETE,80,消費憑條 · 非付款憑證,完成時間"})
    void compilesFromTheBuiltInExample(String scene, String width, String notice, String label) {
        var definition = scenes.require(scene);
        var payload = json.freeze(definition.example());
        var source = definition.example().path("source");
        var ref = new PrintFactRef("MAIN", "E", "S", source.path("type").asString(), source.path("factNo").asString(),
                "1", scene, payload.sha256());
        String variant = "STANDARD_" + width;
        var content = json.freeze(definition.templates().get(variant).path("content"));

        var document = new DefaultPrintDocumentCompiler(json, scenes).compile(
                new PrintFact(ref, null, null, definition.definition().path("triggers").path(0).asString(), "T",
                        Instant.EPOCH, 1, payload, Printability.READY, null, List.of()),
                new ResolvedTemplate(null, null, scene + "." + variant, 1, scene, variant, content, content),
                new SystemPrintSlots("PJ1", PrintJobKind.INITIAL, 1, Instant.EPOCH, null, null, Set.of(), null));

        assertThat(json.write(document)).contains(notice, label, "剪髮", "示例美髮");
    }

    @Test
    void beautyTicketsAreOnlyPrintedByHand() {
        for (String scene : List.of("SERVICE_ORDER", "SERVICE_START", "SERVICE_COMPLETE")) {
            assertThat(scenes.require(scene).definition().path("autoTrigger").asBoolean(true)).isFalse();
        }
    }
}

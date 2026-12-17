package ai.neargo.shop.paybridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import jakarta.validation.Validation;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** TDD-收款播报与站内信拆分 2026-12-05 增量 S1–S3。 */
class PaymentCollectionSpeechTest {
    private final PaymentCollectionSpeech defaults = new PaymentCollectionSpeech(new PaymentCollectionProperties.Speech());

    private String text(long minor) {
        return defaults.forPayment("TW", "TWD", minor).get("text");
    }

    @Test
    void taiwanDollarsAreSaidInTraditionalChineseNumberWords() {
        assertEquals("收到新台幣一元。", text(100));
        assertEquals("收到新台幣十二元。", text(1200));
        assertEquals("收到新台幣一百二十元。", text(12000));
        assertEquals("收到新台幣一千零五元。", text(100500));
        assertEquals("收到新台幣一萬零五元。", text(1000500));
        assertEquals("收到新台幣十萬元。", text(10000000));
        assertEquals("收到新台幣十二點五元。", text(1250));
        assertEquals(Map.of("text", "收到新台幣一元。", "locale", "zh-TW", "voice", "zh-TW-HsiaoChenNeural"),
                defaults.forPayment("TW", "TWD", 100));
    }

    @Test
    void methodMatchesPocketAndNeverGuessesFromAnEntryOrAcquirer() {
        assertEquals("信用卡", PaymentCollectionStream.methodLabel("CARD_WEB", "NEWEBPAY"));
        assertEquals("Apple Pay", PaymentCollectionStream.methodLabel("APPLE_PAY", "NEWEBPAY"));
        assertEquals("街口支付", PaymentCollectionStream.methodLabel("JKO_WALLET", null));
        assertEquals("LINE Pay", PaymentCollectionStream.methodLabel("WALLET", "LINEPAY"));
        assertNull(PaymentCollectionStream.methodLabel("STATIC_QR", "NEWEBPAY"));
        assertNull(PaymentCollectionStream.methodLabel(null, "NEWEBPAY_TEST"));
        assertNull(PaymentCollectionStream.methodLabel("unknown", "LINEPAY"));
    }

    @Test
    void marketsAndCurrenciesWithoutAnEntryHaveNoSpeech() {
        assertNull(defaults.forPayment("CN", "CNY", 100));
        assertNull(defaults.forPayment("TW", "USD", 100));
        assertNull(defaults.forPayment(null, "TWD", 100));
    }

    @Test
    void deploymentConfigChangesTheCopyAndVoice() {
        var entry = new PaymentCollectionProperties.SpeechEntry();
        entry.setTemplate("已收款新台幣{amount}元");
        entry.setVoice("zh-TW-YunJheNeural");
        var speech = new PaymentCollectionProperties.Speech();
        speech.setEntries(List.of(entry));
        assertEquals(Map.of("text", "已收款新台幣一百二十元", "locale", "zh-TW", "voice", "zh-TW-YunJheNeural"),
                new PaymentCollectionSpeech(speech).forPayment("TW", "TWD", 12000));
    }

    @Test
    void templateWithoutAmountIsRejected() {
        var entry = new PaymentCollectionProperties.SpeechEntry();
        entry.setTemplate("收到新台幣");
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertFalse(factory.getValidator().validate(entry).isEmpty());
        }
    }
}

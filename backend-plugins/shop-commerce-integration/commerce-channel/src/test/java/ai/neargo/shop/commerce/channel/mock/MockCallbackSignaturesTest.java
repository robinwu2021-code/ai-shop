package ai.neargo.shop.commerce.channel.mock;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

/** 期望值由替换前分两段送入的实现跑过：头部文本在前，原始字节在后，字节不经字符串转换。 */
class MockCallbackSignaturesTest {
    @Test
    void signatureKeepsItsExactBytes() {
        assertThat(MockCallbackSignatures.sign("wire", "1766650000", "MOCK:AUTH1", new byte[0]))
                .isEqualTo("56861fae0c94723443d9803a18afcf444e7b81563bbc7be8af9cb965ef8df9af");
        assertThat(
                        MockCallbackSignatures.sign(
                                "密鑰",
                                "1766650000",
                                "MOCK:憑證",
                                "{\"店\":\"早餐\"}".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("3c9f21638ffa6568c00a8b27a2ef0c225951b595f3cf0064185ab9ff18505904");
        byte[] raw = {(byte) 0xff, (byte) 0xfe, 0, (byte) 0x80, (byte) 0xc3, 0x28, 0x7b};
        assertThat(MockCallbackSignatures.sign("wire", "1766650000", "MOCK:AUTH1", raw))
                .isEqualTo("8c363e3cf833414fa6a8fa85ce9c2b8b6a2c97af0c0eacfe1f03029be806f407");
    }
}

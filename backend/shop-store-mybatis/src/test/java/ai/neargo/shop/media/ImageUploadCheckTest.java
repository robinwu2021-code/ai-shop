package ai.neargo.shop.media;

import ai.neargo.shop.common.BizException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageUploadCheckTest {

    private static final long MAX_BYTES = 5L * 1024 * 1024;

    @ParameterizedTest(name = "{0}×{1}")
    @CsvSource({"3024, 4032", "8160, 6120", "12000, 9000", "16000, 4000"})
    @DisplayName("手机照片照常收：1200 万、5000 万、1.08 亿像素与全景")
    void phonePhotosPass(int width, int height) throws IOException {
        assertThat(ImageUploadCheck.requireImage(image("jpeg", "a.jpg", width, height), MAX_BYTES)).isEqualTo("jpg");
    }

    @Test
    @DisplayName("文件很小、像素超过上限的图拒绝")
    void tooManyPixels() throws IOException {
        var bomb = image("png", "a.png", 16_000, 16_000);
        assertThat(bomb.getSize()).as("大小这一关拦不住").isLessThan(1024 * 1024);

        assertThatThrownBy(() -> ImageUploadCheck.requireImage(bomb, MAX_BYTES)).isInstanceOf(BizException.class);
    }

    @Test
    @DisplayName("读不出宽高的不拦：webp 没有解码器，截断的图也一样")
    void unknownDimensionsPass() {
        var webp = Arrays.copyOf("RIFF0000WEBP".getBytes(StandardCharsets.US_ASCII), 64);
        var broken = Arrays.copyOf(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 64);

        assertThat(ImageUploadCheck.requireImage(file("a.webp", webp), MAX_BYTES)).isEqualTo("webp");
        assertThat(ImageUploadCheck.requireImage(file("a.png", broken), MAX_BYTES)).isEqualTo("png");
        assertThat(ImageProbe.dimensionsOf(() -> new ByteArrayInputStream(broken))).containsExactly(0, 0);
    }

    private static MockMultipartFile image(String format, String name, int width, int height) throws IOException {
        var out = new ByteArrayOutputStream();
        int type = "png".equals(format) ? BufferedImage.TYPE_BYTE_BINARY : BufferedImage.TYPE_BYTE_GRAY;
        assertThat(ImageIO.write(new BufferedImage(width, height, type), format, out)).isTrue();
        return file(name, out.toByteArray());
    }

    private static MockMultipartFile file(String name, byte[] bytes) {
        return new MockMultipartFile("file", name, "image/any", bytes);
    }
}

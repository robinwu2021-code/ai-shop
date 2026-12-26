package ai.neargo.shop.portal.common;

import ai.neargo.shop.common.BizException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 证照图片按像素拒绝：文件很小的图也能解出几个 GB。 */
class CertDocumentReaderTest {

    @Test
    @DisplayName("文件很小、像素超过上限的图直接拒绝")
    void tooManyPixelsIsRejected() throws IOException {
        byte[] bomb = blank("png", 16_000, 16_000);
        assertThat(bomb.length).as("文件大小这一关拦不住").isLessThan(1024 * 1024);

        assertThatThrownBy(() -> CertDocumentReader.read(bomb, "image/png")).isInstanceOf(BizException.class);
    }

    @ParameterizedTest(name = "{0}×{1}")
    @CsvSource({"3024, 4032, 1200, 1600", "8160, 6120, 1600, 1200", "12000, 9000, 1600, 1200", "800, 600, 800, 600"})
    @DisplayName("手机照片照常通过：1200 万、5000 万、1.08 亿像素")
    void phonePhotosPass(int width, int height, int outWidth, int outHeight) throws IOException {
        CertDocumentReader.Input read = CertDocumentReader.read(blank("jpeg", width, height), "image/jpeg");

        BufferedImage image = ImageIO.read(new ByteArrayInputStream(read.bytes()));
        assertThat(image.getWidth()).isEqualTo(outWidth);
        assertThat(image.getHeight()).isEqualTo(outHeight);
    }

    private static byte[] blank(String format, int width, int height) throws IOException {
        var out = new ByteArrayOutputStream();
        int type = "png".equals(format) ? BufferedImage.TYPE_BYTE_BINARY : BufferedImage.TYPE_BYTE_GRAY;
        assertThat(ImageIO.write(new BufferedImage(width, height, type), format, out)).isTrue();
        return out.toByteArray();
    }
}

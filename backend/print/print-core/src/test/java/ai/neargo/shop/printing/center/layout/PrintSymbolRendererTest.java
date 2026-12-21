package ai.neargo.shop.printing.center.layout;

import ai.neargo.shop.print.api.PrintDrawing;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.decoder.Decoder;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrintSymbolRendererTest {
    @Test void shortInvoiceRequiresVersionSixOnLeftOnly() throws Exception {
        checkPair("A".repeat(77) + ":**********:1:1:1:餐點:1:1", "**", 41);
    }

    @Test void longerLeftAndContinuationStillRoundTrip() throws Exception {
        checkPair("A".repeat(77) + ":**********:2:2:1:" + "商品".repeat(15) + ":1:1:", "**咖啡:1:2", 49);
    }

    private void checkPair(String left, String right, int minimumWidth) throws Exception {
        var pair = PrintSymbolRenderer.qrPair(left, right, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.valueOf(48));
        assertEquals(2, pair.drawings().size());
        for (int i = 0; i < 2; i++) {
            var run = (PrintDrawing.ImageRun) pair.drawings().get(i);
            var image = ImageIO.read(new ByteArrayInputStream(run.embeddedBytes()));
            int size = image.getWidth();
            if (i == 0) assertTrue(size >= minimumWidth, "left modules: " + size);
            var bits = new BitMatrix(size);
            for (int y = 0; y < size; y++)
                for (int x = 0; x < size; x++)
                    if ((image.getRGB(x, y) & 255) == 0) bits.set(x, y);
            var decoded = new Decoder().decode(bits);
            assertEquals(i == 0 ? left : right, decoded.getText());
            assertEquals("L", decoded.getECLevel());
        }
    }
}

package ai.neargo.shop.portal.common;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.apache.pdfbox.Loader;
import org.springframework.web.multipart.MultipartFile;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/** 复用证照图片缩放与 EXIF 清理；PDF 仅在内存校验，不创建公开文件。 */
public final class CertDocumentReader {
    private static final long MAX_BYTES = 12L * 1024 * 1024;
    private static final int MAX_EDGE = 1600;
    /**
     * 解码前按文件头里的宽高拒绝：几十 KB 的图也能声明出几亿像素，全图解码每像素占 3～4 字节。
     * 1.2 亿放得下 1.08 亿像素的手机直出照片；两亿像素的直出文件远超 {@link #MAX_BYTES}，到不了这里。
     */
    private static final long MAX_PIXELS = 120_000_000L;
    private CertDocumentReader() { }

    public record Input(byte[] bytes, String contentType) { }

    public static Input read(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty() || file.getSize() > MAX_BYTES) throw BizException.of(ErrorCode.BAD_REQUEST);
        return read(file.getBytes(), file.getContentType());
    }

    /** 已在私有存储里的文件（如 near-pay 回读的实体附件）走同一套校验与重编码。 */
    public static Input read(byte[] bytes, String contentType) throws IOException {
        if (bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) throw BizException.of(ErrorCode.BAD_REQUEST);
        boolean pdf = bytes.length >= 5 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F' && bytes[4] == '-';
        if (pdf || "application/pdf".equalsIgnoreCase(contentType)) {
            try (var document = Loader.loadPDF(bytes)) {
                if (document.isEncrypted() || document.getNumberOfPages() == 0) throw BizException.of(ErrorCode.BAD_REQUEST);
            } catch (IOException e) { throw BizException.of(ErrorCode.BAD_REQUEST); }
            return new Input(bytes, "application/pdf");
        }
        BufferedImage source = decode(bytes);
        double scale = Math.min(1.0, (double) MAX_EDGE / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try { graphics.drawImage(source.getScaledInstance(width, height, Image.SCALE_SMOOTH), 0, 0, null); }
        finally { graphics.dispose(); }
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "jpeg", out);
        return new Input(out.toByteArray(), "image/jpeg");
    }

    /** 大图隔行隔列取样着解，长边仍留有输出的两倍以上，再由调用方平滑缩小。 */
    private static BufferedImage decode(byte[] bytes) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                throw BizException.of(ErrorCode.BAD_REQUEST);
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if ((long) width * height > MAX_PIXELS) {
                    throw BizException.of(ErrorCode.BAD_REQUEST);
                }
                int step = Math.max(1, Math.max(width, height) / (MAX_EDGE * 2));
                ImageReadParam param = reader.getDefaultReadParam();
                param.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        }
    }
}

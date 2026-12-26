package ai.neargo.shop.media;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import org.springframework.web.multipart.MultipartFile;

/**
 * 直传图片的入口检查：大小、后缀白名单、文件头与后缀是同一种、像素不超过 {@link ImageProbe#MAX_PIXELS}。
 *
 * <p>后缀与 Content-Type 都是客户端说了算，类型以文件头为准：少了这一道，
 * 任意字节都能以 {@code image/png} 落进<b>公开</b>目录并被公开取回。
 *
 * <p>上限由各入口给（头像 2MB、商品图与凭证 5MB）；key 怎么拼、归谁，也留在各入口。
 */
public final class ImageUploadCheck {

    private ImageUploadCheck() {
    }

    /**
     * @param file 可以为 null：缺文件与文件不合格回同一个错误码
     * @return 小写后缀，拼 key 与 {@link ImageProbe#contentTypeOf} 用；存储类型不要用客户端报的那个
     */
    public static String requireImage(MultipartFile file, long maxBytes) {
        if (file == null || file.isEmpty() || file.getSize() > maxBytes) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        String ext = ImageProbe.extensionOf(file.getOriginalFilename());
        if (!ImageProbe.ALLOWED_EXT.contains(ext) || !ImageProbe.looksLikeImage(file::getInputStream, ext)
                || ImageProbe.tooManyPixels(file::getInputStream)) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return ext;
    }
}

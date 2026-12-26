package ai.neargo.shop.merchant.service.impl;

import ai.neargo.shop.media.MediaStore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 取海报要画的商品封面图。封面地址来自商品数据，端上原样提交、没有校验过，所以<b>只取自家图片出口的图</b>：
 * <ul>
 *   <li>本地盘：{@code /uploads/…}，直接从存储读，不发请求；</li>
 *   <li>对象存储：当前公开出口、规范域名、直出域名，以及桶的默认域名（存量地址）。</li>
 * </ul>
 * 其余一律不请求，内网、本机、链路本地地址因此都到不了；也不跟随跳转。
 *
 * <p><b>为什么是白名单，不是「解析域名后挡掉内网 IP」</b>：在腾讯云机器上，COS 域名本来就解析到内网地址，
 * 按 IP 挡会把正常海报挡掉；而先解析、再连接之间，域名还可以换一个地址。
 */
@Component
public class PosterCoverSource {

    private static final Logger log = LoggerFactory.getLogger(PosterCoverSource.class);

    /** 商品图上传上限是 5MB，留一倍余量给存量图 */
    static final int MAX_BYTES = 10 * 1024 * 1024;
    /** 解码后每像素占 3～4 字节：文件很小的图也能撑出几个 GB */
    static final long MAX_PIXELS = 50_000_000L;
    /** 从发出到收完的总时限。请求自身的超时只管到响应头 */
    private static final Duration TOTAL = Duration.ofSeconds(8);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final ObjectProvider<MediaStore> stores;
    private final List<String> configuredExits;

    public PosterCoverSource(ObjectProvider<MediaStore> stores,
                             @Value("${shop.cos.domain:}") String canonical,
                             @Value("${shop.media.direct-base-url:}") String direct,
                             @Value("${shop.cos.bucket:}") String bucket,
                             @Value("${shop.cos.region:}") String region) {
        this.stores = stores;
        String bucketHost = bucket.isBlank() || region.isBlank() ? ""
                : "https://" + bucket + ".cos." + region + ".myqcloud.com";
        this.configuredExits = Stream.of(canonical, direct, bucketHost).filter(s -> !s.isBlank())
                .map(s -> s.replaceAll("/+$", "") + "/").toList();
    }

    /** @return 图片；没有封面、来源不在允许范围、取不到或太大时返回 null，由海报用色块代替 */
    BufferedImage load(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            byte[] bytes = read(url);
            return bytes == null ? null : decode(bytes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("海报封面图没取到，用色块代替：被中断");
        } catch (IOException | RuntimeException | ExecutionException | TimeoutException e) {
            // 只写异常类型：报错文字里可能带着完整地址
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            log.warn("海报封面图没取到，用色块代替：{}", cause.getClass().getSimpleName());
        }
        return null;
    }

    private byte[] read(String url) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        MediaStore store = stores.getIfAvailable();
        String exit = store == null ? "" : store.publicUrl("");
        if (exit.startsWith("/")) {
            if (url.startsWith(exit)) {
                try (InputStream in = store.openPublic(url.substring(exit.length()))) {
                    return withinLimit(in.readNBytes(MAX_BYTES + 1));
                }
            }
        } else if (!exit.isEmpty() && url.startsWith(exit)) {
            return download(url);
        }
        // 出口都以 / 结尾，前缀相同就保证了协议、主机、端口都相同
        if (configuredExits.stream().anyMatch(url::startsWith)) {
            return download(url);
        }
        log.warn("海报封面图不是自家图片出口的地址，不请求，用色块代替");
        return null;
    }

    private byte[] download(String url) throws InterruptedException, ExecutionException, TimeoutException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5)).GET().build();
        CompletableFuture<HttpResponse<byte[]>> pending =
                http.sendAsync(req, info -> new LimitedBytes(info.statusCode() == 200 ? MAX_BYTES : 0));
        try {
            HttpResponse<byte[]> resp = pending.get(TOTAL.toMillis(), TimeUnit.MILLISECONDS);
            if (resp.statusCode() != 200) {
                log.warn("海报封面图没取到，用色块代替：HTTP {}", resp.statusCode());
                return null;
            }
            return withinLimit(resp.body());
        } finally {
            pending.cancel(true);
        }
    }

    /** @param bytes null 或超过上限都表示太大 */
    private static byte[] withinLimit(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) {
            log.warn("海报封面图超过 {} 字节，用色块代替", MAX_BYTES);
            return null;
        }
        return bytes;
    }

    private static BufferedImage decode(byte[] bytes) throws IOException {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) {
                return null;   // 不认得的格式（如 webp）
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > MAX_PIXELS) {
                    log.warn("海报封面图有 {} 像素，太大，用色块代替", pixels);
                    return null;
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }

    /** 边收边数，超过上限立刻断开；结果为 null 表示超限 */
    private static final class LimitedBytes implements BodySubscriber<byte[]> {

        private final int limit;
        private final ByteArrayOutputStream received = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private Flow.Subscription subscription;

        LimitedBytes(int limit) {
            this.limit = limit;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            s.request(1);
        }

        @Override
        public void onNext(List<ByteBuffer> chunk) {
            for (ByteBuffer b : chunk) {
                if (received.size() + b.remaining() > limit) {
                    subscription.cancel();
                    body.complete(null);
                    return;
                }
                byte[] part = new byte[b.remaining()];
                b.get(part);
                received.writeBytes(part);
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable e) {
            body.completeExceptionally(e);
        }

        @Override
        public void onComplete() {
            body.complete(received.toByteArray());
        }
    }
}

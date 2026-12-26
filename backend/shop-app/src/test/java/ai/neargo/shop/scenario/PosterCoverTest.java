package ai.neargo.shop.scenario;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.neargo.shop.channel.media.LocalDiskMediaStore;
import ai.neargo.shop.media.MediaStore;
import ai.neargo.shop.merchant.entity.MchEntity;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchEntityMapper;
import ai.neargo.shop.merchant.mapper.MerchantMappers.MchStoreMapper;
import ai.neargo.shop.merchant.service.StoreCodeService;
import ai.neargo.shop.merchant.service.impl.PosterCoverSource;
import ai.neargo.shop.merchant.service.impl.PosterServiceImpl;
import ai.neargo.shop.spi.product.GoodsQueryPort;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.sun.net.httpserver.HttpServer;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** 海报封面只取自家图片出口的图；取不到用色块代替。对面是本机服务，不出网。 */
@DisplayName("海报封面图来源")
class PosterCoverTest {

    private static final Color PHOTO = new Color(10, 200, 30);
    private static final long FLOOD = 64L * 1024 * 1024;

    private final List<String> hits = new CopyOnWriteArrayList<>();
    private final AtomicLong flooded = new AtomicLong();
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(PosterCoverSource.class);
    private MediaStore store = mock(MediaStore.class);
    private String canonical = "";
    private HttpServer server;
    private String origin;

    @BeforeEach
    void start() throws IOException {
        byte[] photo = png(new BufferedImage(80, 60, BufferedImage.TYPE_INT_RGB));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            hits.add(path);
            if (path.endsWith("redirect.png")) {
                exchange.getResponseHeaders().add("Location", origin + "/internal/a.png");
                exchange.sendResponseHeaders(302, -1);
            } else if (path.endsWith("flood.png")) {
                exchange.sendResponseHeaders(200, 0);
                try (var out = exchange.getResponseBody()) {
                    out.write(photo);
                    byte[] junk = new byte[64 * 1024];
                    while (flooded.addAndGet(junk.length) < FLOOD) {
                        out.write(junk);
                    }
                }
            } else {
                byte[] body = path.endsWith("huge.png") ? twoColour(12_000) : path.endsWith("small.png") ? twoColour(80) : photo;
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(body);
                }
            }
            exchange.close();
        });
        server.start();
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        when(store.publicUrl(anyString())).thenAnswer(i -> origin + "/img/" + i.getArgument(0));
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void stop() {
        logger.detachAppender(logs);
        server.stop(0);
    }

    /** 每像素一位的图：文件极小，边长随便撑 */
    private static byte[] twoColour(int size) throws IOException {
        int rgb = PHOTO.getRGB();
        return png(new BufferedImage(size, size, BufferedImage.TYPE_BYTE_BINARY,
                new IndexColorModel(1, 2, new int[] {0, rgb}, 0, false, -1, DataBuffer.TYPE_BYTE)));
    }

    private static byte[] png(BufferedImage img) throws IOException {
        Graphics2D g = img.createGraphics();
        g.setColor(PHOTO);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    /** @return 海报上是否画出了封面图（false = 用了色块） */
    private boolean drawn(String cover) throws IOException {
        MchEntity merchant = new MchEntity();
        merchant.setEntityNo("M1");
        merchant.setName("店");
        MchEntityMapper merchants = mock(MchEntityMapper.class);
        when(merchants.selectOne(any())).thenReturn(merchant);
        GoodsQueryPort.SkuSnapshot sku = mock(GoodsQueryPort.SkuSnapshot.class);
        when(sku.cover()).thenReturn(cover);
        when(sku.title()).thenReturn("商品");
        GoodsQueryPort goods = mock(GoodsQueryPort.class);
        when(goods.snapshotOfGoods("G1")).thenReturn(Optional.of(sku));
        byte[] poster = service(merchants, goods).render("M1", null, "G1");
        int pixel = ImageIO.read(new ByteArrayInputStream(poster)).getRGB(20, 20);
        return new Color(pixel).equals(PHOTO);
    }

    private PosterServiceImpl service(MchEntityMapper merchants, GoodsQueryPort goods) {
        return new PosterServiceImpl(merchants, mock(MchStoreMapper.class), goods, mock(StoreCodeService.class),
                new PosterCoverSource(new StaticListableBeanFactory(Map.of("store", store)).getBeanProvider(MediaStore.class),
                        canonical, "", "", ""));
    }

    @Test
    @DisplayName("★★★ 自家图片出口的图照常画出来")
    void ownImagesAreDrawn() throws Exception {
        assertThat(drawn(origin + "/img/E1/S1/goods/a.png")).isTrue();
    }

    @Test
    @DisplayName("★★★ 规范域名与当前出口不同（存量地址）也画得出来")
    void configuredExitIsDrawnToo() throws Exception {
        canonical = origin + "/legacy/";
        assertThat(drawn(origin + "/legacy/E1/S1/goods/a.png")).isTrue();
    }

    @Test
    @DisplayName("★★★ 本地盘：站内相对地址直接从存储读，私有图与越界路径读不到")
    void localDiskImagesAreReadFromTheStore(@TempDir Path root) throws Exception {
        store = new LocalDiskMediaStore(root.resolve("uploads").toString(), "/uploads", "/media", "k");
        byte[] photo = png(new BufferedImage(80, 60, BufferedImage.TYPE_INT_RGB));
        for (String key : List.of("E1/S1/goods/a.png", "E1/S1/qual/a.png")) {
            store.put(key, new ByteArrayInputStream(photo), photo.length, "image/png");
        }
        Files.write(root.resolve("outside.png"), photo);

        assertThat(drawn("/uploads/E1/S1/goods/a.png")).isTrue();
        for (String cover : List.of("/uploads/E1/S1/qual/a.png", "/uploads/../outside.png",
                "/uploads/E1/S1/goods/../../../../outside.png", "/uploads/E1/S1/goods/none.png",
                origin + "/img/a.png")) {
            assertThat(drawn(cover)).as(cover).isFalse();
        }
        assertThat(hits).isEmpty();
    }

    @Test
    @DisplayName("★★★ 别的地址一律不请求：内网、本机、仿冒前缀、别的协议")
    void otherAddressesAreNeverRequested() throws Exception {
        for (String cover : List.of(origin + "/internal/a.png", origin + "/img-other/a.png", origin + "/img",
                origin.replace("http://", "http://img.example@") + "/img/a.png",
                "http://localhost:" + server.getAddress().getPort() + "/img/a.png",
                "file:///etc/hosts", "//127.0.0.1/a.png", "not a url")) {
            assertThat(drawn(cover)).as(cover).isFalse();
        }
        assertThat(hits).isEmpty();
    }

    @Test
    @DisplayName("★★★ 不跟随跳转")
    void redirectsAreNotFollowed() throws Exception {
        assertThat(drawn(origin + "/img/redirect.png")).isFalse();
        assertThat(hits).containsExactly("/img/redirect.png");
    }

    @Test
    @DisplayName("★★★ 图片过大：读到上限就断开，不全收进内存")
    void oversizedImagesAreCutOffWhileReading() throws Exception {
        assertThat(drawn(origin + "/img/flood.png")).isFalse();
        assertThat(flooded.get()).isLessThan(FLOOD);
    }

    @Test
    @DisplayName("★★ 文件小但像素极多的图不解码")
    void hugeDimensionsAreNotDecoded() throws Exception {
        assertThat(drawn(origin + "/img/small.png")).as("对照：同样格式的小图画得出来").isTrue();
        assertThat(drawn(origin + "/img/huge.png")).isFalse();
    }

    @Test
    @DisplayName("★★★ 日志不写地址")
    void logsNeverContainTheAddress() throws Exception {
        drawn("ftp://inner.example/a.png?sig=SECRET");
        server.stop(0);
        drawn(origin + "/img/E1/S1/goods/a.png?sig=SECRET");

        assertThat(logs.list).hasSize(2).allMatch(e -> e.getThrowableProxy() == null)
                .extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(l -> l.contains("SECRET") || l.contains("a.png") || l.contains("127.0.0.1"));
    }
}

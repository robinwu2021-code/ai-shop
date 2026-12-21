package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.StoreOrderValues.Kind;
import ai.neargo.shop.trade.order.StoreOrderWriter;
import ai.neargo.shop.trade.order.projection.StoreOrderChannel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 门店订单只有一个写入点（TDD-订单域调用链对齐与修复 批次二）：生产代码里建 {@link OrdSubOrder} 的类，
 * 落库必须经 {@link StoreOrderWriter}，不得自己调 Mapper 的 insert。
 */
class StoreOrderWriteGateTest {

    private static final Path BACKEND = Path.of(System.getProperty("user.dir")).getParent();
    private static final Path PLUGINS = BACKEND.resolveSibling("backend-plugins");
    private static final Pattern BUILDS = Pattern.compile("new\\s+OrdSubOrder\\s*\\(");
    private static final Pattern DIRECT = Pattern.compile("\\.insert\\(\\s*sub\\s*\\)");
    /** 只组装不落库的草稿工厂 */
    private static final List<String> DRAFT_ONLY = List.of("OrderDraftFactory.java");

    @Test
    void everyBuilderOfAStoreOrderWritesThroughTheWriter() throws IOException {
        List<String> hits;
        try (Stream<Path> a = Files.walk(BACKEND); Stream<Path> b = Files.walk(PLUGINS)) {
            hits = Stream.concat(a, b)
                    .filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .filter(p -> !DRAFT_ONLY.contains(p.getFileName().toString()))
                    .filter(p -> {
                        String s = read(p);
                        return BUILDS.matcher(s).find()
                                && (DIRECT.matcher(s).find() || !s.contains("StoreOrderWriter.insert("));
                    })
                    .map(p -> p.getFileName().toString()).sorted().toList();
        }
        assertThat(hits).as("建门店订单却不经 StoreOrderWriter 落库的生产类").isEmpty();
    }

    @Test
    void writerFillsDefaultsDerivesChannelAndRejectsUnknownValues() {
        @SuppressWarnings("unchecked")
        BaseMapper<OrdSubOrder> mapper = Mockito.mock(BaseMapper.class);
        var online = new OrdSubOrder();
        online.setFulfillment("EXPRESS");
        StoreOrderWriter.insert(mapper, null, online);
        assertThat(online.getOrderKind()).isEqualTo(Kind.NORMAL);
        assertThat(online.getAdmissionKind()).isEqualTo(Admission.LEGACY_FUNDED);
        assertThat(online.getCaller()).isEqualTo(Caller.RETAIL);
        assertThat(online.getOrderChannel()).isEqualTo(StoreOrderChannel.ONLINE);
        Mockito.verify(mapper).insert(online);

        var sale = new OrdSubOrder();
        sale.setAdmissionKind(Admission.STORE_SALE);
        sale.setCaller(Caller.FOOD);
        sale.setOrderKind(Kind.QUICK_PAY);
        StoreOrderWriter.insert(mapper, null, sale);
        assertThat(sale.getOrderChannel()).isEqualTo(StoreOrderChannel.STORE);

        var unknown = new OrdSubOrder();
        unknown.setOrderKind("SOMETHING");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> StoreOrderWriter.insert(mapper, null, unknown))
                .isInstanceOf(IllegalStateException.class);
        Mockito.verify(mapper, Mockito.never()).insert(unknown);
    }

    private static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

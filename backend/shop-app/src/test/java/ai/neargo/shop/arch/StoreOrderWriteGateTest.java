package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.trade.entity.OrdSubOrder;
import ai.neargo.shop.trade.order.StoreOrderValues.Admission;
import ai.neargo.shop.trade.order.StoreOrderValues.Caller;
import ai.neargo.shop.trade.order.StoreOrderValues.Kind;
import ai.neargo.shop.trade.order.StoreOrderWriter;
import ai.neargo.shop.trade.order.projection.StoreOrderChannel;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 门店订单只有一个写入点（TDD-订单域调用链对齐与修复 批次二）：生产代码里建 {@link OrdSubOrder} 的类，
 * 落库必须经 {@link StoreOrderWriter}，不得自己调 Mapper 的 insert。
 *
 * <p>同一张表 {@code ord_store_order} 还有别的实体映射着（共用持久层的 {@code store.entity.OrdStoreOrder}）。
 * 建那种实体的类同样在写门店订单，却进不了 {@link StoreOrderWriter}（它只收 {@link OrdSubOrder}），
 * 由 {@link #noOtherEntityOfTheSameTableIsBuiltOutsideTheWriter()} 管。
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

    /**
     * 门店订单表的另一套实体不得在写入点之外被构造（零售评审 C13、§4.7；任务 T8.13）。
     *
     * <p><b>挡的是什么</b>：上面那条只认 {@code new OrdSubOrder(}。换一套映射同一张表的实体来建单，
     * 它一个字都看不到 —— 而那样建出来的订单不经 {@link StoreOrderWriter}：类型、受理方式、行业三列的
     * 默认值与取值校验都不做，投影列也只能靠建单的人自己记得刷。
     *
     * <p><b>判法</b>：不写死实体名。先在生产源码里找出所有 {@code @TableName("ord_store_order")} 的实体，
     * 除 {@link OrdSubOrder} 外的每一个，谁 {@code new} 它谁就是旁路。以后再多出一套实体，这条规则自动认得。
     * 立闸那天的存量记在基线里，只许变短（去留归任务 T8.7）。
     */
    @Test
    @DisplayName("★★ 门店订单表的另一套实体（store.entity.OrdStoreOrder 等）不得在唯一写入点之外被构造 —— 存量只减不增")
    void noOtherEntityOfTheSameTableIsBuiltOutsideTheWriter() throws IOException {
        List<Path> sources;
        try (Stream<Path> a = Files.walk(BACKEND); Stream<Path> b = Files.walk(PLUGINS)) {
            sources = Stream.concat(a, b)
                    .filter(p -> p.toString().contains("/src/main/java/") && p.toString().endsWith(".java"))
                    .toList();
        }
        List<String> entities = sources.stream()
                .filter(p -> MAPS_STORE_ORDER.matcher(read(p)).find())
                .map(p -> p.getFileName().toString().replace(".java", ""))
                .sorted().toList();
        assertThat(entities).as("映射 ord_store_order 的实体一个都没找到的话，下面的规则对空集恒绿")
                .contains(OrdSubOrder.class.getSimpleName());

        List<String> bypass = new ArrayList<>();
        for (String entity : entities) {
            if (entity.equals(OrdSubOrder.class.getSimpleName())) {
                continue;
            }
            Pattern builds = Pattern.compile("new\\s+" + Pattern.quote(entity) + "\\s*\\(");
            for (Path p : sources) {
                if (builds.matcher(read(p)).find()) {
                    bypass.add(p.getFileName() + " -> " + entity);
                }
            }
        }
        ArchBaseline.assertOnlyShrinks(bypass, BYPASS_BASELINE,
                "这个类用另一套实体建门店订单，绕过了唯一写入点 StoreOrderWriter。"
                        + "改成组装 OrdSubOrder 后经 StoreOrderWriter.insert 落库。");
    }

    private static final Pattern MAPS_STORE_ORDER = Pattern.compile("@TableName\\(\\s*\"ord_store_order\"");
    private static final Path BYPASS_BASELINE = BACKEND.resolve("known-store-order-bypass.txt");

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

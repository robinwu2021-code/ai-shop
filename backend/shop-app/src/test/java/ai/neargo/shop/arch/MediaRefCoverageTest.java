package ai.neargo.shop.arch;

import ai.neargo.shop.media.MediaRefColumn;
import ai.neargo.shop.media.MediaRefSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AssignableTypeFilter;

import java.io.IOException;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * <b>schema 里每一个装图片地址的列，都必须有人认领。</b>
 *
 * <p>这是整套回收机制里最要紧的一道闸。回收的判据是「还有没有人引用」，
 * 而 {@link MediaRefSource} 的声明就是「谁算引用」的全集 ——
 * <b>漏一列的后果不是少删几张，是那一列引用的图全被判成孤儿然后删掉</b>。
 *
 * <p>而漏登记是件几乎必然会发生的事：加一张带 {@code cover} 的新表时，
 * 没有任何东西会提醒你还有一份清单要改。所以让它构建失败。
 *
 * <p><b>本测试读的是迁移 SQL 而不是 H2 的 schema-test.sql</b>：后者在转换时
 * 丢掉了 {@code COMMENT}，而「注释里提到图」正是识别可疑列的一半依据。
 */
class MediaRefCoverageTest {

    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");

    /** 列名一看就是放图的。 */
    private static final Set<String> IMAGE_NAMES = Set.of(
            "cover", "images", "image_url", "logo", "avatar", "qualifications");

    /** 自由文本列：地址可能嵌在正文里。 */
    private static final Set<String> TEXT_NAMES = Set.of("content");

    /**
     * 明确<b>不是</b>上传资产的列，连同理由。
     *
     * <p>之所以要求写理由而不是只列名字：这份名单是用来豁免检查的，
     * 而没有理由的豁免半年后就没人敢动，也没人记得当初为什么加。
     */
    private static final Map<String, String> NOT_MEDIA = new LinkedHashMap<>(Map.of(
            "sys_function.icon", "菜单图标是前端内置图标名（如 shop / user），不是上传的文件",
            "mch_store_audit.kind", "枚举值 BANNER/NOTICE，注释里提到「店招图」只是在解释枚举含义",
            "sys_media_asset.last_ref_desc", "记账表自己的人话描述列，内容是「商品 G0012 · 主图」这种标签",
            // 下面三条都是被「注释里含『图』就算可疑」这条启发式扫进来的 ——
            // 判据宁可多报也不漏报是对的，但这三列确实与上传资产无关。
            "usr_address.region", "省市区整串（如「浙江省杭州市西湖区」）。注释里的「图」出自"
                    + "「地图选点回填」—— 说的是这一串从哪来，不是说它装着一张图",
            "msg_template.content", "通知模板正文，含 {占位符} 的纯文本；列名 content 命中的是"
                    + "「长文本列」那半条启发式，不是图片",
            "msg_ticket.content", "工单正文，用户打字写的一段话。同上，命中的是列名不是内容",
            "prd_goods_revision.entry_source", "录入方式枚举（MANUAL/QUICK_TEXT/ZIP/IMAGE，16 字符）。"
                    + "命中的是注释里那句「IMAGE 图片识别」—— 那是在解释枚举含义，"
                    + "不是说这一列装着图片地址"));

    static {
        NOT_MEDIA.put("sys_notify_log.content", "NotifyLoggingSmsPort 写入短信网关实际提交的纯文本正文，不存上传资产");
        NOT_MEDIA.put("prn_template.content", "PrintDocumentPolicy.template/render只允许{{document}}与{{reprint}}的纯文本替换；内容打印为文本，不渲染上传图片");
        NOT_MEDIA.put("biz_print_fact.receipt_intent_key", "BusinessPrintFactServiceImpl保存sourceType+sourceNo、OrderPrintFactRecorder保存RECEIPT+身份+子单的SHA256作为收据业务意图幂等键（原 ord_print_fact 已并入本表）；只含散列值，不是上传资产地址，注释中的意图不表示图片");
        NOT_MEDIA.put("ord_print_fact.receipt_intent_key", "旧迁移 V583 建的表，打印事实已并入 biz_print_fact，代码不再读写；列是SHA256幂等键，不是图片");
        NOT_MEDIA.put("sv_voucher.biz_no","储值凭证关联的业务号，注释中的意图是业务意图，不是图片");
        NOT_MEDIA.put("ent_use_allocation.operation_no","核销操作编号，关联使用意图，不是图片地址");
        NOT_MEDIA.put("ent_usage.operation_no","核销操作编号，关联使用意图，不是图片地址");
        NOT_MEDIA.put("ent_use_intent.operation_no","使用意图号（预占引用），不是图片地址");
        NOT_MEDIA.put("ent_ledger.biz_no","卡券流水关联的业务号（发放号、使用意图号），注释中的意图是业务意图，不是图片");
        NOT_MEDIA.put("pmt_recharge_intent.intent_no","充值业务意图号，不存上传资产");
        NOT_MEDIA.put("pmt_benefit_intent.intent_no","活动权益业务意图号，不存上传资产");
        NOT_MEDIA.put("sv_hold_allocation.operation_no","储值预占操作号，关联核销意图，不是图片");
        NOT_MEDIA.put("stl_purchase_invoice.image_url", "结算发票随内嵌支付删除（2026-12-03）：主应用不再读写这张表，它的 MediaRefSource 在 pay-domain 里一并删了；表留待迁移清理");
        NOT_MEDIA.put("ent_code_token.consumed_operation_no","码令牌已消费的操作编号，不存二维码图片或明码");
    }

    /**
     * 迁移脚本里的旧表名 → 新库的表名（商品领域迁到门店交易库）。本测试读的是旧库迁移，
     * 旧表的图片列只要新表上同名的列已被声明，就算认领了 —— 回收扫描扫的是新表。
     */
    private static final Map<String, String> RENAMED = Map.of(
            "prd_spu_std", "prd_standard_goods");

    private static final Pattern CREATE_TABLE =
            Pattern.compile("CREATE TABLE(?:\\s+IF NOT EXISTS)?\\s+([a-z_]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLUMN =
            Pattern.compile("^\\s+([a-z_]+)\\s+(VARCHAR\\(\\d+\\)|TEXT|JSON)(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern DROP_TABLE =
            Pattern.compile("DROP TABLE(?:\\s+IF EXISTS)?\\s+([a-z_]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ADD_COLUMN = Pattern.compile(
            "ALTER TABLE\\s+([a-z_]+)\\s+ADD COLUMN\\s+([a-z_]+)\\s+(VARCHAR\\(\\d+\\)|TEXT|JSON)(.*)$",
            Pattern.CASE_INSENSITIVE);

    @Test
    @DisplayName("schema 里的图片列必须都被 MediaRefSource 声明，否则那批图会被判成孤儿")
    void everyImageColumnIsClaimed() throws Exception {
        Set<String> declared = new LinkedHashSet<>();
        // Optional sources inspect real table metadata; supply the migrated test schema,
        // without starting the application or assuming every SPI has a no-argument constructor.
        var database = new EmbeddedDatabaseBuilder()
                .setName("media-ref-" + java.util.UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE")
                .setType(EmbeddedDatabaseType.H2).addScript("schema-test.sql").build();
        try {
            for (MediaRefSource source : sources(database)) {
                for (MediaRefColumn c : source.columns()) {
                    declared.add(c.table() + "." + c.column());
                }
            }
        } finally {
            database.shutdown();
        }

        List<String> unclaimed = new ArrayList<>();
        for (String candidate : scanSchema()) {
            String table = candidate.substring(0, candidate.indexOf('.'));
            String renamed = RENAMED.containsKey(table)
                    ? RENAMED.get(table) + candidate.substring(candidate.indexOf('.')) : null;
            if (declared.contains(candidate) || NOT_MEDIA.containsKey(candidate)
                    || (renamed != null && declared.contains(renamed))) {
                continue;
            }
            unclaimed.add(candidate);
        }

        assertThat(unclaimed)
                .as("这些列看着装的是图片地址，但没有任何 MediaRefSource 声明它们。"
                        + "回收扫描不会把它们算作引用，于是它们指向的图会被判成孤儿并进待回收清单。"
                        + "要么在对应模块的 MediaRefSource 里补一行，"
                        + "要么加进本测试的 NOT_MEDIA 并写清为什么它不是上传资产")
                .isEmpty();
    }

    @Test
    @DisplayName("NOT_MEDIA 里不能留下已经不存在的列")
    void exemptionsMustStillExist() throws Exception {
        Set<String> all = scanSchema();
        List<String> stale = NOT_MEDIA.keySet().stream().filter(k -> !all.contains(k)).sorted().toList();

        assertThat(stale)
                .as("这些豁免项在 schema 里已经找不到了。留着它们只会让下一个人以为"
                        + "「这一列检查过了」——而它根本不存在。删掉")
                .isEmpty();
    }

    /** 插件声明的引用列按声明的句柄去对应库确认表在；主库里的同名旧表不算（R3）。 */
    @Test
    void pluginReferencesAreResolvedOnTheirDeclaredHandles() {
        var trade = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        var industry = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        var primary = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        try {
            var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
            beans.addBean(ai.neargo.shop.common.config.ModuleDataSources.dataSource(
                    ai.neargo.shop.common.config.ModuleDataSources.TRADE), trade);
            beans.addBean(ai.neargo.shop.common.config.ModuleDataSources.dataSource(
                    ai.neargo.shop.common.config.ModuleDataSources.INDUSTRY), industry);
            // 与餐饮在 food-web 的声明同形（FoodMediaRefAutoConfigurationTest 核对餐饮那份的内容）。
            ai.neargo.shop.spi.media.MediaRefDeclaration plugin = () -> List.of(
                    new ai.neargo.shop.spi.media.MediaRefDeclaration.Ref("trade", "fnb_dish", "presentation",
                            "菜品 · 展示图片", "goods_no"),
                    new ai.neargo.shop.spi.media.MediaRefDeclaration.Ref("industry", "fnb_config_revision",
                            "definition_snapshot", "餐饮配置 · 历史图片", "revision_no"));
            beans.addBean("plugin", plugin);
            var source = new ai.neargo.shop.media.DeclaredMediaRefs(
                    beans.getBeanProvider(ai.neargo.shop.spi.media.MediaRefDeclaration.class), primary, beans);
            assertThat(source.columns()).isEmpty();
            // 主库里的同名旧表不算：分库后读主库会把新库里引用的图当孤儿删掉。
            new org.springframework.jdbc.core.JdbcTemplate(primary)
                    .execute("CREATE TABLE fnb_config_revision (revision_no VARCHAR(64), definition_snapshot TEXT)");
            new org.springframework.jdbc.core.JdbcTemplate(trade)
                    .execute("CREATE TABLE fnb_dish (goods_no VARCHAR(64), presentation TEXT)");
            new org.springframework.jdbc.core.JdbcTemplate(industry)
                    .execute("CREATE TABLE fnb_config_revision (revision_no VARCHAR(64), definition_snapshot TEXT)");
            assertThat(source.columns().stream().map(c -> c.module() + ":" + c.table() + "." + c.column()))
                    .containsExactly("trade:fnb_dish.presentation",
                            "industry:fnb_config_revision.definition_snapshot");
        } finally {
            trade.shutdown();
            industry.shutdown();
            primary.shutdown();
        }
    }

    /** 扫迁移 SQL，挑出「看着像装图片地址」的列。 */
    private static Set<String> scanSchema() throws IOException {
        Set<String> found = new LinkedHashSet<>();
        try (Stream<Path> files = Files.list(MIGRATIONS)) {
            // 按版本号顺序读：后面的迁移 drop 掉的表，它的列不再算 schema 里的列
            for (Path f : files.filter(p -> p.getFileName().toString().endsWith(".sql"))
                    .sorted(java.util.Comparator.comparingInt(MediaRefCoverageTest::migrationVersion)).toList()) {
                String table = null;
                for (String line : Files.readAllLines(f)) {
                    Matcher dropped = DROP_TABLE.matcher(line);
                    if (dropped.find()) {
                        String gone = dropped.group(1).toLowerCase(Locale.ROOT) + ".";
                        found.removeIf(c -> c.startsWith(gone));
                        continue;
                    }
                    Matcher t = CREATE_TABLE.matcher(line);
                    if (t.find()) {
                        table = t.group(1).toLowerCase(Locale.ROOT);
                    }
                    Matcher add = ADD_COLUMN.matcher(line);
                    if (add.find()) {
                        collect(found, add.group(1), add.group(2), add.group(4));
                        continue;
                    }
                    Matcher c = COLUMN.matcher(line);
                    if (c.find() && table != null) {
                        collect(found, table, c.group(1), c.group(3));
                    }
                }
            }
        }
        return found;
    }

    private static int migrationVersion(Path f) {
        String name = f.getFileName().toString();
        Matcher v = Pattern.compile("^V(\\d+)__").matcher(name);
        return v.find() ? Integer.parseInt(v.group(1)) : Integer.MAX_VALUE;
    }

    private static void collect(Set<String> into, String table, String column, String rest) {
        String col = column.toLowerCase(Locale.ROOT);
        // 注释里提到「图」的也算可疑 —— 列名不一定叫 cover，但注释骗不了人
        boolean commentMentionsImage = rest != null && rest.contains("图");
        if (IMAGE_NAMES.contains(col) || TEXT_NAMES.contains(col) || commentMentionsImage) {
            into.add(table.toLowerCase(Locale.ROOT) + "." + col);
        }
    }

    /**
     * 找出所有实现。<b>不注入 Spring 容器</b>：这是一条构建期的结构规则，
     * 不该为它启一个应用上下文 —— 也不该因为某个域的 bean 起不来就顺带失效。
     */
    private static List<MediaRefSource> sources(DataSource database) throws Exception {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(MediaRefSource.class));
        List<MediaRefSource> found = new ArrayList<>();
        for (BeanDefinition bd : scanner.findCandidateComponents("ai.neargo.shop")) {
            Class<?> type = Class.forName(bd.getBeanClassName());
            if (type.isInterface()) {
                continue;
            }
            if (type == ai.neargo.shop.media.DeclaredMediaRefs.class) {
                // 插件声明的列：本仓主库迁移不含插件表，这里只确认它装得起来（插件那份由插件自己的测试核对）。
                var beans = new org.springframework.beans.factory.support.StaticListableBeanFactory();
                found.add(new ai.neargo.shop.media.DeclaredMediaRefs(
                        beans.getBeanProvider(ai.neargo.shop.spi.media.MediaRefDeclaration.class), database, beans));
            } else if (java.util.Arrays.stream(type.getDeclaredConstructors())
                    .anyMatch(c -> java.util.Arrays.equals(c.getParameterTypes(), new Class<?>[]{DataSource.class}))) {
                found.add((MediaRefSource) type.getDeclaredConstructor(DataSource.class).newInstance(database));
            } else {
                // Unexpected new dependencies still fail rather than silently skipping a source.
                found.add((MediaRefSource) type.getDeclaredConstructor().newInstance());
            }
        }
        assertThat(found).as("一个 MediaRefSource 实现都没扫到，这条守卫等于没跑").isNotEmpty();
        return found;
    }
}

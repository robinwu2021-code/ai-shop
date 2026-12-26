package ai.neargo.shop.arch;

import static org.assertj.core.api.Assertions.assertThat;

import ai.neargo.shop.auth.BizPerms;
import ai.neargo.shop.common.ErrorCode;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 后端 i18n 三语一致性。
 *
 * <p>端上早有这条守卫（{@code packages/shared/tests/i18n-parity.test.ts}）， 漏的正是后端这一侧 ——
 * 实测阿语请求收到的是<b>中文报错</b>： 界面全套阿语、报错突然变中文，比英文兜底还糟，用户不知道那是不是出错了。
 *
 * <p>还守一条更隐蔽的：<b>同一个 key 不能出现两次</b>。 properties 后者覆盖前者，于是文件里躺着一条永远不会生效的文案 ——
 * 改错了那条，改的人以为改好了，而线上一个字都没变。 {@code err.settle.receiver_not_ready} 就这么在中英两份里各重复了一次。
 */
class BackendI18nParityTest {

    private static final String BASE = "i18n/messages.properties";
    private static final List<String> LOCALES = List.of("en", "ar");

    @Test
    @DisplayName("★ 三语键集一致 —— 缺一条，那个语言的用户就会看到别的语言")
    void allLocalesHaveTheSameKeys() throws IOException {
        Set<String> base = keysOf(BASE);
        assertThat(base).as("基准文件读不到，路径变了？").isNotEmpty();

        for (String locale : LOCALES) {
            String path = "i18n/messages_" + locale + ".properties";
            Set<String> keys = keysOf(path);

            Set<String> missing = new TreeSet<>(base);
            missing.removeAll(keys);
            assertThat(missing).as("%s 缺这些词条 —— 这些错误码会回落到中文，而界面是 %s 的", path, locale).isEmpty();

            Set<String> extra = new TreeSet<>(keys);
            extra.removeAll(base);
            assertThat(extra).as("%s 多出这些词条 —— 要么基准漏了，要么这几条是删剩的死文案", path).isEmpty();
        }
    }

    @Test
    @DisplayName("★★ 同一个 key 不能出现两次 —— 后者覆盖前者，改错那条不会有任何反应")
    void noDuplicateKeys() throws IOException {
        List<String> files = new ArrayList<>();
        files.add(BASE);
        for (String locale : LOCALES) {
            files.add("i18n/messages_" + locale + ".properties");
        }
        for (String path : files) {
            List<String> all = allKeysOf(path);
            Set<String> seen = new LinkedHashSet<>();
            Set<String> dup = new TreeSet<>();
            for (String k : all) {
                if (!seen.add(k)) {
                    dup.add(k);
                }
            }
            assertThat(dup).as("%s 里这些 key 重复了：生效的是最后一条，前面那条是死的", path).isEmpty();
        }
    }

    /** 繁体只登记已经翻译的几条，其余回落简体，所以不要求键集一致；登记了的要对得上简体那条 */
    @Test
    @DisplayName("★ 繁体词条：不重复、不多出、占位符与简体一致")
    void traditionalChineseEntriesMatchTheBase() throws IOException {
        String path = "i18n/messages_zh_TW.properties";
        assertThat(allKeysOf(path)).doesNotHaveDuplicates();
        assertThat(keysOf(path)).isNotEmpty().isSubsetOf(keysOf(BASE));
        assertThat(placeholdersOf(BASE)).containsAllEntriesOf(placeholdersOf(path));
    }

    @Test
    @DisplayName("★ 词条不能是空值 —— 空串会渲染成一个什么都不说的提示框")
    void noEmptyValues() throws IOException {
        List<String> files = new ArrayList<>();
        files.add(BASE);
        for (String locale : LOCALES) {
            files.add("i18n/messages_" + locale + ".properties");
        }
        for (String path : files) {
            List<String> empties = new ArrayList<>();
            for (String line : linesOf(path)) {
                int i = line.indexOf('=');
                if (i > 0 && line.substring(i + 1).isBlank()) {
                    empties.add(line.substring(0, i));
                }
            }
            assertThat(empties).as("%s 里这些词条是空的", path).isEmpty();
        }
    }

    @Test
    @DisplayName("★★ 每个错误码指的文案都要存在 —— 缺一条，用户看到的是 err.xxx 这串键本身")
    void everyErrorCodeHasAMessage() throws IOException {
        Set<String> keys = keysOf(BASE);

        List<String> missing = new ArrayList<>();
        for (ErrorCode e : ErrorCode.values()) {
            if (!keys.contains(e.msgKey())) {
                missing.add(e.name() + " → " + e.msgKey());
            }
        }

        /*
         * 为什么这条守卫此前不存在，而它拦的东西一直有：
         * 上面那条三语一致比的是**三份 properties 之间**，码指着一个谁都没有的键时，
         * 三份齐齐地没有 —— 它一致、它绿。ErrorCodeUniqueTest 比的是码与键**不重复**，
         * 不存在的键当然也不重复。两条守卫各自成立，中间那条缝没人量。
         *
         * 缝里躺着的是 2026-09-06 查出的两条：代客下单的单笔与每日限额
         * （{@code PROXY_ORDER_AMOUNT_LIMIT} / {@code PROXY_ORDER_DAILY_LIMIT}），
         * 两条都真的会抛（PlatformOrderServiceImpl），而 {@link ai.neargo.shop.common.Messages}
         * 取不到 key 时**返回 key 本身** —— 运营点「代客下单」超限，界面上弹出的是
         * {@code err.trade.proxy_amount_limit} 这串字符。零报错、零日志。
         */
        assertThat(missing)
                .as("这些错误码在 %s 里没有文案，端上会直接看到 key：\n  %s", BASE, String.join("\n  ", missing))
                .isEmpty();
    }

    @Test
    @DisplayName("★ 每条文案必须由错误码或消息生产者引用")
    void everyMessageBelongsToAnErrorCode() throws IOException {
        Set<String> referenced = new LinkedHashSet<>();
        for (ErrorCode e : ErrorCode.values()) {
            referenced.add(e.msgKey());
        }

        // Notifications are another real producer; discover actual literal calls, not an orphan
        // allowlist.
        Set<String> notificationKeys = new LinkedHashSet<>();
        var calls = Pattern.compile("Messages\\.get\\(\\s*(?:locale,\\s*)?\"([^\"]+)\"");
        // 发票厂商显示名称（TDD-发票B端接口补齐 AC4）是第二个字面量 Messages.get 生产者
        // 付款页上「到店付款」这一种的名称（零售-店员代客先付单用会员优惠 §5.1）由订单服务给
        for (String root : List.of("../shop-core/src/main/java/ai/neargo/shop/message",
                "../shop-core/src/main/java/ai/neargo/shop/trade/service/impl/OrderServiceImpl.java",
                "../shop-core/src/main/java/ai/neargo/shop/promotion", "../shop-core/src/main/java/ai/neargo/shop/member",
                "../invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice")) {
            try (var sources = java.nio.file.Files.walk(java.nio.file.Path.of(root))) {
                for (var source : sources.filter(p -> p.toString().endsWith(".java")).toList()) {
                    var matcher = calls.matcher(java.nio.file.Files.readString(source));
                    while (matcher.find()) notificationKeys.add(matcher.group(1));
                }
            }
        }
        assertThat(keysOf(BASE)).containsAll(notificationKeys);
        referenced.addAll(notificationKeys);

        // Identity role labels are response text, not ErrorCodes. Discover the literal
        // MessageSource calls in the actual producer so removing one makes its key orphaned.
        Set<String> identityKeys = new LinkedHashSet<>();
        var identityCalls = Pattern.compile("messages\\.getMessage\\(\\s*\"([^\"]+)\"");
        var identitySource = java.nio.file.Path.of(
                "../shop-gateway/src/main/java/ai/neargo/shop/merchantbridge/impl/LoginIdentityServiceImpl.java");
        var identityMatcher = identityCalls.matcher(java.nio.file.Files.readString(identitySource));
        while (identityMatcher.find()) identityKeys.add(identityMatcher.group(1));
        assertThat(keysOf(BASE)).containsAll(identityKeys);
        referenced.addAll(identityKeys);

        // 退款失败给店员看的话：按渠道原因码选词条，不是错误码
        Set<String> refundKeys = new LinkedHashSet<>();
        var refundMatcher = Pattern.compile("\"(msg\\.refund_fail\\.[a-z_]+)\"").matcher(java.nio.file.Files.readString(
                java.nio.file.Path.of("../shop-core/src/main/java/ai/neargo/shop/trade/service/impl/RefundFailMessages.java")));
        while (refundMatcher.find()) refundKeys.add(refundMatcher.group(1));
        assertThat(keysOf(BASE)).containsAll(refundKeys);
        referenced.addAll(refundKeys);

        // 注销拦截原因：两个检查类里的每个原因码各有一条给商家看的话
        Set<String> blockerKeys = new LinkedHashSet<>();
        for (String source : List.of("MerchantDeregisterChecks", "MerchantPayUnsettledChecks")) {
            var codes = Pattern.compile("public static final String [A-Z_]+ = \"([A-Z_]+)\"").matcher(java.nio.file.Files.readString(
                    java.nio.file.Path.of("../shop-gateway/src/main/java/ai/neargo/shop/merchantbridge/" + source + ".java")));
            while (codes.find()) blockerKeys.add("deregister.blocker." + codes.group(1).toLowerCase(java.util.Locale.ROOT));
        }
        assertThat(keysOf(BASE)).containsAll(blockerKeys);
        referenced.addAll(blockerKeys);

        // 餐饮存进单据的字：整桌附加费在门店订单上的行名、没送到厨房的整单退菜的默认原因
        Set<String> foodKeys = new LinkedHashSet<>();
        for (String source : List.of("support/TableFees", "impl/OrderExceptionServiceImpl")) {
            var foodMatcher = Pattern.compile("Messages\\.get\\(\"(food\\.[a-z_.]+)\"").matcher(java.nio.file.Files.readString(
                    java.nio.file.Path.of("../../backend-plugins/shop-industry-food/food-core/src/main/java/ai/neargo/shop/food/"
                            + "service/" + source + ".java")));
            while (foodMatcher.find()) foodKeys.add(foodMatcher.group(1));
        }
        assertThat(keysOf(BASE)).containsAll(foodKeys);
        referenced.addAll(foodKeys);

        // 平台内置岗位：键由岗位模板码拼出来；简体与模板名一致才会翻译（PlatformRoleNames），两边要对得上
        var roleNames = new java.util.TreeMap<String, String>();
        for (String script : List.of("V7__role_catalog", "V8__food_role_templates", "V12__beauty_manager_template")) {
            var roleMatcher = Pattern.compile("'MAIN','([A-Z_]+)',1,'([^']+)','',|'([A-Z_]+)' AS code,'([^']+)' AS name")
                    .matcher(java.nio.file.Files.readString(
                            java.nio.file.Path.of("src/main/resources/db/n_base/" + script + ".sql")));
            while (roleMatcher.find()) {
                boolean core = roleMatcher.group(1) != null;
                roleNames.put("role.platform." + roleMatcher.group(core ? 1 : 3).toLowerCase(java.util.Locale.ROOT),
                        roleMatcher.group(core ? 2 : 4));
            }
        }
        // 店主不是岗位模板，名称在补种预置岗位的迁移里
        var ownerMatcher = Pattern.compile("'\\*', 'OWNER', '([^']+)'").matcher(java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/resources/db/migration/V642__builtin_role_backfill.sql")));
        assertThat(ownerMatcher.find()).as("V642 里有店主岗位").isTrue();
        roleNames.put("role.platform.owner", ownerMatcher.group(1));
        var base = new java.util.Properties();
        try (var reader = java.nio.file.Files.newBufferedReader(java.nio.file.Path.of("src/main/resources/" + BASE))) {
            base.load(reader);
        }
        assertThat(roleNames).hasSizeGreaterThan(10).allSatisfy((key, name) -> assertThat(base.getProperty(key)).as(key).isEqualTo(name));
        referenced.addAll(roleNames.keySet());

        // 权限名：键由权限码拼出来（BizPerms.labelOf），简体与 LABELS 是同一句话，两边要对得上
        Set<String> permKeys = new LinkedHashSet<>();
        BizPerms.LABELS.forEach((code, label) -> {
            String key = BizPerms.labelKey(code);
            assertThat(base.getProperty(key)).as(key).isEqualTo(label);
            permKeys.add(key);
        });
        assertThat(keysOf("i18n/messages_zh_TW.properties")).as("70006 的繁体里不能嵌一个简体权限名").containsAll(permKeys);
        referenced.addAll(permKeys);

        List<String> orphans = new ArrayList<>();
        for (String key : keysOf(BASE)) {
            if (!referenced.contains(key)) {
                orphans.add(key);
            }
        }

        /*
         * 与上一条互为反向：上一条守「码指着的键必须存在」，这一条守「存在的键必须有码指着」。
         * 没人指的文案永远不会生效，而三语一致那条会把它当成正经词条逼着补翻译 ——
         * err.settle.split_reverse_failed 就这样从初始提交一路被翻进阿语文件，
         * 从来没有任何一个 ErrorCode 指过它（2026-09-06 查出并删除）。
         *
         * 错误提示经 ErrorCode.msgKey()，消息通知经生产者的 Messages.get、身份角色经 MessageSource.getMessage 字面量调用，
         * 所以这个反向集合没有误报来源；将来出现第二种键的生产者，改的是这里的 referenced。
         */
        assertThat(orphans)
                .as("这些词条没有任何 ErrorCode 指着，是死文案：\n  %s", String.join("\n  ", orphans))
                .isEmpty();
    }

    @Test
    @DisplayName("★★ 占位符三语一致 —— 下标错位与少一个同样致命，用户看到的是字面的 {1}")
    void placeholdersMatchAcrossLocales() throws IOException {
        Map<String, Set<String>> base = placeholdersOf(BASE);

        List<String> bad = new ArrayList<>();
        for (String locale : LOCALES) {
            String path = "i18n/messages_" + locale + ".properties";
            Map<String, Set<String>> keys = placeholdersOf(path);
            for (var e : base.entrySet()) {
                Set<String> other = keys.get(e.getKey());
                if (other != null && !other.equals(e.getValue())) {
                    bad.add(
                            "%s · %s：中文 %s，%s %s"
                                    .formatted(locale, e.getKey(), e.getValue(), locale, other));
                }
            }
        }

        /*
         * 三语键集一致（上面那条）与**每条文案里的占位符**一致，是两件事。
         * 后者错了没有任何报错：MessageFormat 把多出来的参数直接丢掉 ——
         * 中文说「标题里的「秒杀」不能用：平台禁售词」，阿语只说「不能用」，
         * 而两边都是绿的。这一条与 message-placeholder 那两向合起来才闭合：
         * 那两向管的是「码与中文文案」，这一条管的是「中文文案与另外两种语言」。
         *
         * **比的是下标集合，不是个数。**第一版只比 size()，于是「中文 {0}、阿语 {1}」
         * 这种错位两边都是 1、判为一致 —— 而抛出点只传一个参数，MessageFormat
         * 找不到下标 1 的实参，就把 `{1}` 原样留在结果里：阿语用户看到一句话里嵌着
         * 字面的 {1}。个数对不上与下标对不上，后果是同一种，判据不该只认前一种。
         */
        assertThat(bad).as("这些词条的占位符个数与中文对不上，参数会被静默丢掉：\n  %s", String.join("\n  ", bad)).isEmpty();
    }

    /** key → 文案里出现过的占位符下标集合（{@code {0}} → "0"） */
    private static Map<String, Set<String>> placeholdersOf(String path) throws IOException {
        Map<String, Set<String>> out = new LinkedHashMap<>();
        for (String line : linesOf(path)) {
            int i = line.indexOf('=');
            if (i <= 0) {
                continue;
            }
            Matcher m = PLACEHOLDER.matcher(line.substring(i + 1));
            Set<String> seen = new LinkedHashSet<>();
            while (m.find()) {
                seen.add(m.group(1));
            }
            out.put(line.substring(0, i).trim(), seen);
        }
        return out;
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\d+)}");

    private static Set<String> keysOf(String path) throws IOException {
        return new LinkedHashSet<>(allKeysOf(path));
    }

    /** 保留重复项 —— 去重会让 {@link #noDuplicateKeys} 永远绿 */
    private static List<String> allKeysOf(String path) throws IOException {
        List<String> out = new ArrayList<>();
        for (String line : linesOf(path)) {
            int i = line.indexOf('=');
            if (i > 0) {
                out.add(line.substring(0, i).trim());
            }
        }
        return out;
    }

    private static List<String> linesOf(String path) throws IOException {
        try (InputStream in =
                BackendI18nParityTest.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("找不到 " + path);
            }
            List<String> out = new ArrayList<>();
            try (var reader =
                    new java.io.BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String t = line.trim();
                    if (!t.isEmpty() && !t.startsWith("#") && !t.startsWith("!")) {
                        out.add(t);
                    }
                }
            }
            return out;
        }
    }
}

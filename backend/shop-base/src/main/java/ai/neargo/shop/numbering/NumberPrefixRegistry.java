package ai.neargo.shop.numbering;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 号码前缀注册表（22 号 D1 §2.5）：{@code classpath:numbering/prefix-registry.tsv}，三端共用一份，前缀全局唯一。
 * 读到重复、格式不对的行就拒绝加载（启动失败），没登记的前缀不能发号。
 */
public final class NumberPrefixRegistry {
    /** 新格式：前缀 + yyMMdd + 6 位，按前缀全局计数、满 999999 回到 000001 */
    public static final String SEQ6 = "SEQ6";
    /** 仍按旧格式发号（单据号服务按天计数，或 BizKey 随机号），前缀已被占用，以后再迁 */
    public static final String LEGACY = "LEGACY";
    /** 只占前缀，本系统目前不发这种号 */
    public static final String PLANNED = "PLANNED";
    /** 外部系统发号或历史号：前缀保留，不能再分配 */
    public static final String RESERVED = "RESERVED";
    private static final java.util.Set<String> FORMATS = java.util.Set.of(SEQ6, LEGACY, PLANNED, RESERVED);

    public static final String RESOURCE = "numbering/prefix-registry.tsv";

    public record Entry(String prefix, String system, String format, int step, boolean offline, String document) {
        public boolean sequenced() {
            return SEQ6.equals(format);
        }
    }

    private static final NumberPrefixRegistry DEFAULT = load();

    private final Map<String, Entry> entries;

    NumberPrefixRegistry(Map<String, Entry> entries) {
        this.entries = Map.copyOf(entries);
    }

    public static NumberPrefixRegistry get() {
        return DEFAULT;
    }

    public Optional<Entry> find(String prefix) {
        return Optional.ofNullable(prefix == null ? null : entries.get(prefix));
    }

    /** 没登记就报错：前缀必须先登记才能发号 */
    public Entry require(String prefix) {
        return find(prefix).orElseThrow(() -> new IllegalStateException("号码前缀未登记：" + prefix
                + "（先在 " + RESOURCE + " 登记）"));
    }

    /**
     * 启动检查：本系统经统一号码工具发号的前缀都必须登记为 SEQ6，否则启动失败（22 号 §2.5，与 NearPay 同一口径）。
     */
    public void requireSequenced(Collection<String> prefixes) {
        for (String p : prefixes) {
            Entry e = require(p);
            if (!e.sequenced())
                throw new IllegalStateException("号码前缀 " + p + " 由本系统按新格式发号，注册表须为 SEQ6，现为 " + e.format());
        }
    }

    public Collection<Entry> entries() {
        return entries.values();
    }

    static NumberPrefixRegistry load() {
        try (InputStream in = NumberPrefixRegistry.class.getClassLoader().getResourceAsStream(RESOURCE)) {
            if (in == null) throw new IllegalStateException("缺号码前缀注册表 " + RESOURCE);
            return parse(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines().toList());
        } catch (IOException e) {
            throw new IllegalStateException("读号码前缀注册表失败", e);
        }
    }

    static NumberPrefixRegistry parse(java.util.List<String> lines) {
        var map = new LinkedHashMap<String, Entry>();
        int n = 0;
        for (String raw : lines) {
            n++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] c = raw.split("\t");
            if (c.length != 6) throw new IllegalStateException(RESOURCE + " 第 " + n + " 行应有 6 列（Tab 分隔）");
            String prefix = c[0].strip();
            if (!prefix.matches("[A-Z]{1,3}")) throw new IllegalStateException(RESOURCE + " 第 " + n + " 行前缀不合法：" + prefix);
            String format = c[2].strip();
            if (!FORMATS.contains(format)) {
                throw new IllegalStateException(RESOURCE + " 第 " + n + " 行 format 只能是 SEQ6 / LEGACY / PLANNED / RESERVED");
            }
            int step;
            try {
                step = Integer.parseInt(c[3].strip());
            } catch (NumberFormatException e) {
                throw new IllegalStateException(RESOURCE + " 第 " + n + " 行 step 不是数字");
            }
            if (step < 1 || step > 1000) throw new IllegalStateException(RESOURCE + " 第 " + n + " 行 step 须在 1..1000");
            String offline = c[4].strip();
            if (!"Y".equals(offline) && !"N".equals(offline)) throw new IllegalStateException(RESOURCE + " 第 " + n + " 行 offline 只能是 Y / N");
            if ("Y".equals(offline) && !SEQ6.equals(format)) throw new IllegalStateException(RESOURCE + " 第 " + n + " 行离线号段只给 SEQ6 前缀");
            if (map.put(prefix, new Entry(prefix, c[1].strip(), format, step, "Y".equals(offline), c[5].strip())) != null) {
                throw new IllegalStateException(RESOURCE + " 前缀重复：" + prefix);
            }
        }
        return new NumberPrefixRegistry(map);
    }
}

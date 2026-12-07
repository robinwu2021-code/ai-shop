package ai.neargo.secret.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * 主密钥提供者注册表（门面）：按条目的 {@code provider} 分组，交给对应 {@link MasterKeyProviderFactory} 校验与创建；
 * 同一环境出现多种托管方式时组合成 {@link CompositeMasterKeyProvider}。
 * SEC 装配（单环境与隔离模式）只依赖本类，不再直接 new 具体提供者。
 */
public final class MasterKeyProviders {

    private final Map<String, MasterKeyProviderFactory> factories = new LinkedHashMap<>();

    public MasterKeyProviders(List<MasterKeyProviderFactory> factories) {
        for (MasterKeyProviderFactory f : factories) {
            if (this.factories.put(f.type(), f) != null) {
                throw new IllegalArgumentException("duplicate master key provider type " + f.type());
            }
        }
    }

    public static String typeOf(MasterKeyEntry entry) {
        return entry.provider() == null || entry.provider().isBlank()
                ? InjectedMasterKeyProviderFactory.TYPE : entry.provider().trim().toUpperCase(Locale.ROOT);
    }

    /** 整体校验：别名跨环境唯一；按托管方式交给各工厂校验。在任何写库之前调用。 */
    public void validate(Map<String, List<MasterKeyEntry>> byEnvironment) {
        var aliases = new HashSet<String>();
        var grouped = new TreeMap<String, Map<String, List<MasterKeyEntry>>>();
        byEnvironment.forEach((env, entries) -> entries.forEach(key -> {
            if (key.alias() == null || key.alias().isBlank() || !aliases.add(key.alias())) {
                throw new IllegalArgumentException("SEC master aliases must be present and distinct across environments");
            }
            if (key.namespace() == null) {
                throw new IllegalArgumentException("SEC master key " + key.alias() + " requires a namespace");
            }
            grouped.computeIfAbsent(typeOf(key), t -> new TreeMap<>())
                    .computeIfAbsent(env, e -> new ArrayList<>()).add(key);
        }));
        grouped.forEach((type, part) -> factory(type).validate(part));
    }

    /** 为一个环境创建提供者（单一托管方式直接返回，混用时组合）。 */
    public MasterKeyProvider create(String environment, List<MasterKeyEntry> entries) {
        var grouped = new LinkedHashMap<String, List<MasterKeyEntry>>();
        for (MasterKeyEntry key : entries) {
            grouped.computeIfAbsent(typeOf(key), t -> new ArrayList<>()).add(key);
        }
        if (grouped.isEmpty()) {
            return factory(InjectedMasterKeyProviderFactory.TYPE).create(environment, List.of());
        }
        var providers = grouped.entrySet().stream().map(g -> factory(g.getKey()).create(environment, g.getValue())).toList();
        return providers.size() == 1 ? providers.getFirst() : new CompositeMasterKeyProvider(providers);
    }

    private MasterKeyProviderFactory factory(String type) {
        MasterKeyProviderFactory f = factories.get(type);
        if (f == null) {
            throw new IllegalArgumentException("unknown SEC master key provider " + type + "; installed: " + factories.keySet());
        }
        return f;
    }
}

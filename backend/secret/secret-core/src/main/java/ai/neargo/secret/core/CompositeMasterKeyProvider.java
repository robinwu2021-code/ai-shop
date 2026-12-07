package ai.neargo.secret.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 组合模式：同一环境同时持有多种托管方式的主密钥（迁移期：新 KMS 主密钥 active，旧注入主密钥只解密）。
 * 按别名把包裹 / 解包路由到持有该别名的提供者。
 *
 * <p>{@link #providerType()} 返回持有 active 主密钥的提供者类型——{@code MasterKeyBook} 只在首次登记别名时写入该值，
 * 已登记的旧别名保留原值。
 */
public final class CompositeMasterKeyProvider implements MasterKeyProvider {

    private final Map<String, MasterKeyProvider> byAlias = new HashMap<>();
    private final List<Descriptor> declared = new ArrayList<>();
    private final MasterKeyProvider primary;

    public CompositeMasterKeyProvider(List<MasterKeyProvider> delegates) {
        if (delegates.isEmpty()) {
            throw new IllegalArgumentException("composite master key provider needs at least one delegate");
        }
        MasterKeyProvider active = null;
        for (MasterKeyProvider p : delegates) {
            for (Descriptor d : p.declared()) {
                if (byAlias.put(d.alias(), p) != null) {
                    throw new IllegalArgumentException("duplicate master key alias " + d.alias());
                }
                declared.add(d);
                if (d.active()) {
                    if (active != null && active != p) {
                        throw new IllegalArgumentException("active master keys must come from one provider type per environment");
                    }
                    active = p;
                }
            }
        }
        this.primary = active != null ? active : delegates.getFirst();
    }

    @Override
    public String providerType() {
        return primary.providerType();
    }

    @Override
    public List<Descriptor> declared() {
        return List.copyOf(declared);
    }

    @Override
    public boolean has(String alias) {
        return byAlias.containsKey(alias);
    }

    @Override
    public byte[] wrap(String alias, byte[] dataKey, byte[] aad) {
        return route(alias).wrap(alias, dataKey, aad);
    }

    @Override
    public byte[] unwrap(String alias, byte[] wrapped, byte[] aad) {
        return route(alias).unwrap(alias, wrapped, aad);
    }

    private MasterKeyProvider route(String alias) {
        MasterKeyProvider p = byAlias.get(alias);
        if (p == null) {
            throw new IllegalStateException("master key " + alias + " is not held by this process");
        }
        return p;
    }

    @Override
    public String toString() {
        return "CompositeMasterKeyProvider" + byAlias.keySet();
    }
}

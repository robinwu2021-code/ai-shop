package ai.neargo.shop.printing.center.support;

import ai.neargo.secret.api.KeyOwner;
import ai.neargo.secret.api.SecretNamespace;
import ai.neargo.secret.api.SecretRef;
import ai.neargo.secret.api.SecretVault;
import ai.neargo.shop.print.api.PrintFailure;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;

/**
 * 打印机凭据的唯一出入口（D4 E6）：凭据封进平台保险库，{@code prn_printer.credential_ref} 只存密文行 id。
 *
 * <p>归属是 {@code KeyOwner(PLATFORM, "PRINTER_CREDENTIAL", 打印机行 id)}，按归属打开。换凭据是另封一份、
 * 改引用，旧密文行保留（在途投递的回执查询还要用旧凭据）。
 */
@Component
public class PrintCredentialVault {
    static final String OWNER_TYPE = "PRINTER_CREDENTIAL";

    private final ObjectProvider<SecretVault> vault;
    private final JsonMapper json = JsonMapper.builder().build();

    public PrintCredentialVault(ObjectProvider<SecretVault> vault) {
        this.vault = vault;
    }

    private SecretVault vault() {
        var v = vault.getIfAvailable();
        if (v == null) throw new PrintFailure("print.credentialUnavailable");
        return v;
    }

    static KeyOwner owner(long printerId) {
        return new KeyOwner(SecretNamespace.PLATFORM, OWNER_TYPE, printerId);
    }

    /** 封存一份凭据，返回要写进 {@code credential_ref} 的引用。 */
    public String seal(long printerId, Map<String, String> credentials) {
        byte[] bytes = json.writeValueAsString(new TreeMap<>(credentials)).getBytes(StandardCharsets.UTF_8);
        try {
            return String.valueOf(vault().seal(owner(printerId), bytes).blobId());
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /** 按归属打开；引用不是数字、或密文不属于这台打印机，都按凭据不可用处理。 */
    public Map<String, String> open(long printerId, String credentialRef) {
        long blobId;
        try {
            blobId = Long.parseLong(credentialRef);
        } catch (RuntimeException e) {
            throw new PrintFailure("print.credentialUnavailable");
        }
        byte[] bytes;
        try {
            bytes = vault().open(owner(printerId), new SecretRef(blobId));
        } catch (PrintFailure e) {
            throw e;
        } catch (RuntimeException e) {
            throw new PrintFailure("print.credentialUnavailable");
        }
        try {
            var n = json.readTree(bytes);
            var out = new TreeMap<String, String>();
            n.properties().forEach(e -> out.put(e.getKey(), e.getValue().asText()));
            return Map.copyOf(out);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}

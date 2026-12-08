package ai.neargo.shop.invoice.channel.turnkey;

import ai.neargo.shop.invoice.channel.base.AbstractFileExchangeInvoiceGateway;
import ai.neargo.shop.invoice.gateway.ProviderProfile;
import ai.neargo.shop.invoice.gateway.ProviderProfile.NumberingMode;
import ai.neargo.shop.invoice.gateway.ProviderProfile.ReportMode;
import ai.neargo.shop.invoice.gateway.ReceiptCapability;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 财政部 Turnkey，台湾 · 文件交换形态（{@link AbstractFileExchangeInvoiceGateway}）：把 MIG 报文写成 XML 文件放进
 * Turnkey 的上传目录，由 Turnkey 程序负责签章与上传大平台。不需要与任何加值中心签约，号段由商家自领、在 B 端登记。
 *
 * <p><b>目录</b>：{@code shop.invoice.turnkey.root} 是 Turnkey 安装时配置的数据根；子路径按报文代号替换
 * {@code {mig}}，默认 {@code UpCast/B2SSTORAGE/{mig}/SRC}，与所装 Turnkey 版本的目录设置不一致时改配置即可。
 * 文件名 = 报文代号 + 业务号；原子落盘与重发覆盖由基类保证。
 * 「送达」只表示文件已交给 Turnkey。
 *
 * <p><b>回执</b>（TDD-发票中等项 §2.3）：Turnkey 处理不了的文件会被移进错误目录（{@code shop.invoice.turnkey.error-pattern}，
 * 默认 {@code UpCast/B2SSTORAGE/{mig}/ERR}）。{@link #pollReceipts} 列出其中较新的文件，按同名换回交出时的路径作回执号 ——
 * 送达时回给上传任务的 {@code gateway_ref} 就是那个路径。只读目录，不删不移。大平台的 ProcessResult 本期不解析。
 */
@Component
@ConditionalOnProperty(name = "shop.invoice.turnkey.root")
public class TurnkeyInvoiceGateway extends AbstractFileExchangeInvoiceGateway implements ReceiptCapability {

    static final ProviderProfile PROFILE =
            new ProviderProfile(Set.of("TW_EGUI"), NumberingMode.LOCAL_RANGE, ReportMode.FILE_DROP, false);

    private static final Map<String, String> ROOT_ELEMENT =
            Map.of("F0401", "Invoice", "F0501", "CancelInvoice", "G0401", "Allowance", "G0501", "CancelAllowance");

    private final Path root;
    private final String pathPattern;
    private final String errorPattern;

    public TurnkeyInvoiceGateway(@Value("${shop.invoice.turnkey.root}") String root,
            @Value("${shop.invoice.turnkey.path-pattern:UpCast/B2SSTORAGE/{mig}/SRC}") String pathPattern,
            @Value("${shop.invoice.turnkey.error-pattern:UpCast/B2SSTORAGE/{mig}/ERR}") String errorPattern,
            ObjectMapper json) {
        super(json);
        this.root = Path.of(root);
        this.pathPattern = pathPattern;
        this.errorPattern = errorPattern;
    }

    @Override
    public List<Receipt> pollReceipts(Instant since) {
        var out = new ArrayList<Receipt>();
        for (var mig : List.copyOf(new TreeSet<>(ROOT_ELEMENT.keySet()))) {
            Path errors = root.resolve(errorPattern.replace("{mig}", mig));
            if (!Files.isDirectory(errors)) continue;
            Path sources = root.resolve(pathPattern.replace("{mig}", mig));
            try (var files = Files.list(errors)) {
                for (var file : files.filter(f -> f.getFileName().toString().endsWith(".xml")).sorted().toList()) {
                    Instant at = changedAt(file);
                    if (at == null || !at.isAfter(since)) continue;
                    String name = file.getFileName().toString();
                    out.add(new Receipt(sources.resolve(name).toString(), Receipt.Result.REJECTED,
                            "TURNKEY_ERR:" + name, at));
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return out;
    }

    /**
     * 文件进错误目录的时刻：取修改时间与 inode 变更时间里较晚的。Turnkey 是「移」文件，移动不改修改时间
     * （那是我们写出的时刻，早于任务标为送达），但会改 inode 变更时间；没有 unix 属性的系统退回修改时间。
     */
    static Instant changedAt(Path file) {
        try {
            Instant modified = Files.getLastModifiedTime(file).toInstant();
            try {
                Instant changed = ((FileTime) Files.getAttribute(file, "unix:ctime")).toInstant();
                return changed.isAfter(modified) ? changed : modified;
            } catch (UnsupportedOperationException | IllegalArgumentException e) {
                return modified;
            }
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public String code() {
        return "TURNKEY";
    }

    @Override
    public ProviderProfile profile() {
        return PROFILE;
    }

    @Override
    protected ExchangeFile render(GatewayRequest request, JsonNode message) {
        String mig = message.path("mig").asText();
        String rootElement = ROOT_ELEMENT.get(mig);
        if (rootElement == null) throw new UnsupportedMessageException("Unsupported MIG message: " + mig);
        String id = switch (mig) {
            case "F0401" -> message.path("Main").path("InvoiceNumber").asText();
            case "F0501" -> message.path("CancelInvoiceNumber").asText();
            case "G0501" -> message.path("CancelAllowanceNumber").asText();
            default -> message.path("Main").path("AllowanceNumber").asText();
        };
        Path dir = root.resolve(pathPattern.replace("{mig}", mig));
        return new ExchangeFile(dir.resolve(mig + "_" + id + ".xml"), xml(rootElement, mig, message));
    }

    /**
     * 报文树 → MIG XML。对象成元素，数组成同名重复元素；顶层 {@code mig} 只决定命名空间、{@code ext} 是给加值中心的
     * 补充字段（MIG 之外），都不输出。
     */
    static String xml(String rootElement, String mig, JsonNode message) {
        var out = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        out.append('<').append(rootElement).append(" xmlns=\"urn:GEINV:eInvoiceMessage:").append(mig)
                .append(":4.0\">");
        for (var name : List.copyOf(message.propertyNames()))
            if (!name.equals("mig") && !name.equals("ext")) element(out, name, message.get(name));
        return out.append("</").append(rootElement).append(">\n").toString();
    }

    private static void element(StringBuilder out, String name, JsonNode value) {
        if (value == null || value.isNull()) return;
        if (value.isArray()) {
            for (var item : value) element(out, name, item);
            return;
        }
        out.append('<').append(name).append('>');
        if (value.isObject()) for (var child : List.copyOf(value.propertyNames())) element(out, child, value.get(child));
        else out.append(escape(value.asText()));
        out.append("</").append(name).append('>');
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}

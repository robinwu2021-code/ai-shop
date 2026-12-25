package ai.neargo.shop.food.policy;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;
import ai.neargo.shop.food.dto.BundleConfigVO;
import ai.neargo.shop.food.dto.ReplaceBundleDefinitionReq;
import ai.neargo.shop.food.entity.FnbConfigRevision;
import ai.neargo.shop.spi.product.industry.BundlePort;
import java.util.List;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;

/** Captures one coherent working aggregate; original remote identity reads remain in the publication service. */
public final class BundlePublicationSource {
    private final BundlePort bundles;
    private final BooleanSupplier enabled;

    public BundlePublicationSource(BundlePort bundles, BooleanSupplier enabled) {
        this.bundles = bundles; this.enabled = enabled;
    }

    public record Captured(BundleConfigVO definition, List<String> skuNos) { }

    public Captured capture(String entity, String number, boolean lock) {
        if (!enabled.getAsBoolean()) throw BizException.of(ErrorCode.NOT_FOUND);
        var head = bundles.head(entity, number, lock);
        if (head == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (head.version() < 0 || head.configVersion() < 0
                || !("DRAFT".equals(head.status()) || "ACTIVE".equals(head.status()))) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        var saved = bundles.definition(entity, number);
        var definition = BundlePublicationPolicy.validate(new ReplaceBundleDefinitionReq(head.version(),
                ProductDraftViews.groups(saved), ProductDraftViews.choices(saved)));
        var members = new TreeSet<String>();
        definition.choices().forEach(c -> members.add(c.skuNo()));
        definition.groups().forEach(g -> { if (g.baseSkuNo() != null) members.add(g.baseSkuNo()); });
        if (members.contains(number)) throw BizException.of(ErrorCode.BAD_REQUEST);
        if (!bundles.heads(entity, members, lock).isEmpty()) throw BizException.of(ErrorCode.BAD_REQUEST);
        members.add(number);
        var view = ProductDraftViews.bundle(head, definition.groups(), definition.choices());
        return new Captured(view, List.copyOf(members));
    }

    /** Publishing advances only the working CAS and management hint, never the definition counter. */
    public long currentVersion(String entity, String store, String number, boolean lock) {
        if (!enabled.getAsBoolean()) throw BizException.of(ErrorCode.NOT_FOUND);
        var row = bundles.head(entity, number, lock);
        if (row == null) throw BizException.of(ErrorCode.NOT_FOUND);
        if (!("DRAFT".equals(row.status()) || "ACTIVE".equals(row.status()))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
        return row.version();
    }

    public void advance(String entity, String number, long version, FnbConfigRevision revision) {
        var row = bundles.head(entity, number, true);
        boolean effective = "EFFECTIVE".equals(revision.getStatus());
        if (row == null || !bundles.updateHead(new BundlePort.Head(entity, number, row.configVersion(),
                effective ? "ACTIVE" : "DRAFT", effective ? revision.getRevisionNo() : row.publishedRevisionNo(),
                version))) {
            throw BizException.of(ErrorCode.CONFLICT);
        }
    }
}

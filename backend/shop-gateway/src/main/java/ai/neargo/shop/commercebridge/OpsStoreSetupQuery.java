package ai.neargo.shop.commercebridge;

import ai.neargo.shop.spi.dict.DictionaryPort;
import ai.neargo.shop.spi.dict.DictionaryPort.IndustryRow;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Read-only store choices after the OPS controller authenticates its existing creation/review capability. */
@Component
@ConditionalOnProperty(prefix="commerce", name={"enabled", "mall.http.enabled"}, havingValue="true")
public class OpsStoreSetupQuery {
    private final PlatstoreStores mall;
    private final DictionaryPort dictionary;
    public OpsStoreSetupQuery(PlatstoreStores mall, DictionaryPort dictionary) {
        this.mall=mall;this.dictionary=dictionary;
    }
    public record Choice(String industryCode, String subIndustryCode, String businessTypeCode,
                         String nameZh, String nameTw, String nameEn, int sort,
                         boolean enabled, boolean available) {}

    public List<Choice> choices() {
        return choices(dictionary.storeIndustries(),mall.setupTypes());
    }

    static List<Choice> choices(List<IndustryRow> rows, Set<String> published) {
            var parents=rows.stream().filter(r->r.enabled() && r.subIndustryCode()==null)
                    .map(IndustryRow::industryCode).collect(Collectors.toSet());
            var selectable=rows.stream().filter(r->r.enabled() && r.subIndustryCode()!=null
                    && parents.contains(r.industryCode()) && published.contains(r.businessTypeCode()))
                    .map(IndustryRow::industryCode).collect(Collectors.toSet());
            return rows.stream().filter(r->r.enabled() && parents.contains(r.industryCode()))
                    .map(r->new Choice(r.industryCode(),r.subIndustryCode(),r.businessTypeCode(),
                            r.nameZh(),r.nameTw(),r.nameEn(),r.sort(),true,
                            r.subIndustryCode()==null ? selectable.contains(r.industryCode())
                                    : published.contains(r.businessTypeCode()))).toList();
    }
}

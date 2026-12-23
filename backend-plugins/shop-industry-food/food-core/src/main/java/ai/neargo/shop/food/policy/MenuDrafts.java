package ai.neargo.shop.food.policy;

import com.fasterxml.jackson.annotation.JsonInclude;
import ai.neargo.shop.food.dto.MenuContextInput;
import ai.neargo.shop.food.dto.MenuVO;
import ai.neargo.shop.spi.product.industry.StoreMenuPort;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import lombok.With;
import tools.jackson.databind.ObjectMapper;

/** 餐牌草稿行与餐饮含义之间的换算：点餐场景、配置版本、改价币别放在草稿行的行业 JSON 里。 */
public final class MenuDrafts {
    /** 渠道绑定为空时 channelScopeKey 写 LOCAL。 */
    public record Context(String contextNo, String orderSource, String fulfillment, String channelBindingNo,
            String channelScopeKey, String pricePolicyRef) {
        MenuContextInput input() {
            return new MenuContextInput(orderSource, fulfillment, channelBindingNo, pricePolicyRef);
        }
    }

    /**
     * priceCurrencies：条目号 → SKU → 币别；价格本身在条目 SKU 行上。
     * revisionFloor：停用后重新启用时已有的最大发布序号，旧数据没有这一项。
     */
    private record Extension(long configVersion, List<Context> contexts,
            Map<String, Map<String, String>> priceCurrencies,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long revisionFloor) { }

    @With
    public record Menu(String entityNo, String storeNo, String menuNo, String name, String menuType,
            String timezone, LocalDate validFrom, LocalDate validTo, Integer priority, String exclusiveGroup,
            String status, long configVersion, List<Context> contexts,
            Map<String, Map<String, String>> priceCurrencies, Long revisionFloor, long version) {
        public boolean disabled() {
            return StoreMenuPort.DISABLED.equals(status);
        }

        /** 重新启用前发布的版本（含还没到点的排期）都不再对顾客生效，只认之后发布的。 */
        public boolean superseded(long revision) {
            return revisionFloor != null && revision <= revisionFloor;
        }

        /** 内容改动：回到草稿并推进配置版本。 */
        public Menu edited() {
            return withStatus(StoreMenuPort.DRAFT).withConfigVersion(configVersion + 1);
        }

        public MenuVO view() {
            var view = new MenuVO(menuNo, storeNo, name, menuType, timezone, priority, exclusiveGroup, status,
                    version, configVersion);
            if (!MenuDefinitionPolicy.valid(view, storeNo)) {
                throw new IllegalStateException("Invalid menu working head");
            }
            return view;
        }

        public List<MenuContextInput> contextInputs() {
            try {
                return MenuContextDefinitions.normalize(contexts.stream().map(Context::input).toList());
            } catch (RuntimeException invalid) {
                throw new IllegalStateException("Invalid stored menu contexts", invalid);
            }
        }
    }

    public record MenuPage(List<Menu> rows, long total) { }

    private final StoreMenuPort port;
    private final ObjectMapper json;

    public MenuDrafts(StoreMenuPort port, ObjectMapper json) {
        this.port = port;
        this.json = json;
    }

    /** 不存在或不在这家门店时返回 null。 */
    public Menu find(String entity, String store, String number, boolean lock) {
        var head = port.menu(entity, store, number, lock);
        return head == null ? null : menu(head);
    }

    public MenuPage page(String entity, String store, String status, String keyword, int page, int size) {
        var result = port.page(entity, store, status, keyword, page, size);
        return new MenuPage(result.rows().stream().map(this::menu).toList(), result.total());
    }

    public List<String> activeNos(String entity, String store) {
        return port.activeMenuNos(entity, store);
    }

    public void insert(Menu menu) {
        port.insert(head(menu));
    }

    /** 版本不符返回 false。 */
    public boolean update(Menu menu, String actor) {
        return port.update(head(menu), actor);
    }

    public void release(Menu menu, StoreMenuPort.Release release) {
        port.release(head(menu), release);
    }

    private StoreMenuPort.Head head(Menu menu) {
        return new StoreMenuPort.Head(menu.entityNo(), menu.storeNo(), menu.menuNo(), menu.name(), menu.menuType(),
                menu.timezone(), menu.validFrom(), menu.validTo(), menu.priority(), menu.exclusiveGroup(),
                menu.status(), menu.contexts().stream().map(Context::orderSource).distinct().sorted().toList(),
                menu.contexts().stream().map(Context::fulfillment).distinct().sorted().toList(),
                json.writeValueAsString(new Extension(menu.configVersion(), menu.contexts(),
                        menu.priceCurrencies(), menu.revisionFloor())), menu.version());
    }

    private Menu menu(StoreMenuPort.Head head) {
        var extension = json.readValue(head.extension(), Extension.class);
        return new Menu(head.entityNo(), head.storeNo(), head.menuNo(), head.name(), head.menuType(),
                head.timezone(), head.validFrom(), head.validTo(), head.priority(), head.exclusiveGroup(),
                head.status(), extension.configVersion(), extension.contexts(), extension.priceCurrencies(),
                extension.revisionFloor(), head.version());
    }
}

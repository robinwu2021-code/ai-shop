package ai.neargo.shop.pay.channel.port;

import ai.neargo.shop.common.config.ModuleDataSources;
import ai.neargo.shop.spi.pay.PayChannelMasterPort.ChannelBrief;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** 公共主数据只投影启用的正式通道及其产品明示支持的支付方式。 */
@Component
@ConditionalOnProperty(name = "shop.master-data.common-dictionary-enabled", havingValue = "true")
public class CommonPayChannelBriefs {
    private record Channel(String code, String name) {}
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final String defaultMarket;

    public CommonPayChannelBriefs(@Qualifier(ModuleDataSources.COMMON_DATA_SOURCE) DataSource ds,
                                  ObjectMapper json,
                                  @Value("${shop.merchant.default-market:${shop.default-market:CN}}") String market) {
        this.jdbc = new JdbcTemplate(ds);
        this.json = json;
        this.defaultMarket = market;
    }

    public List<ChannelBrief> enabled(String market) {
        var channels = new LinkedHashMap<Channel, LinkedHashSet<String>>();
        jdbc.query("""
                SELECT c.item_code,c.name,c.attrs AS channel_attrs,p.attrs AS product_attrs
                FROM sys_dict_item c LEFT JOIN sys_dict_item p
                  ON p.tenant_no=c.tenant_no AND p.parent_code=c.item_code AND p.market=c.market
                  AND p.dict_type='PAY_PRODUCT' AND p.source='OFFICIAL' AND p.owner_entity_no IS NULL
                  AND p.status='ENABLED' AND p.deleted=0
                WHERE c.tenant_no='MAIN' AND c.dict_type='PAY_CHANNEL' AND c.source='OFFICIAL'
                  AND c.owner_entity_no IS NULL AND c.status='ENABLED' AND c.deleted=0 AND c.market=?
                ORDER BY c.sort_no,c.id,p.sort_no,p.id
                """, row -> {
            String attrs = row.getString("channel_attrs");
            if (attrs != null && json.readTree(attrs).path("test_channel").asBoolean(false)) {
                return;
            }
            var channel = new Channel(row.getString("item_code"), row.getString("name"));
            var methods = channels.computeIfAbsent(channel, ignored -> new LinkedHashSet<>());
            String product = row.getString("product_attrs");
            if (product != null) {
                String method = json.readTree(product).path("pay_method").asString(null);
                if (method != null && !method.isBlank()) {
                    methods.add(method);
                }
            }
        }, (market == null || market.isBlank() ? defaultMarket : market).trim().toUpperCase(Locale.ROOT));
        return channels.entrySet().stream().map(e -> new ChannelBrief(e.getKey().code(), e.getKey().name(),
                true, List.copyOf(e.getValue()))).toList();
    }
}

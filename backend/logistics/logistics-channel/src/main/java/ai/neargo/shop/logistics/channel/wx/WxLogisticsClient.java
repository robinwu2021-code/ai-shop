package ai.neargo.shop.logistics.channel.wx;

import ai.neargo.shop.common.wx.WxAccessToken;
import ai.neargo.shop.common.wx.WxAccessTokens;
import ai.neargo.shop.event.outbox.OutboxLease;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * 微信物流查询插件的服务端接口（{@code /cgi-bin/express/delivery/open_msg/*}）。
 *
 * <p>access_token 取自公共的 {@link WxAccessTokens}（shop-base），与别的微信通道共用一份。
 *
 * <p><b>单独开关 {@code shop.wx.logistics.enabled}，默认关</b>（2026-11-27 用户要求先屏蔽微信相关外呼）：
 * 关着时即使配了小程序凭据（登录要用）也按「未配置」处理 —— 各网关走已有的未配置分支，记原因、不外呼。
 * 恢复只需把它设成 true（环境变量 {@code SHOP_WX_LOGISTICS_ENABLED}）。
 */
@Component
public class WxLogisticsClient {

    private final String host;
    private final boolean credentials;
    private final WxAccessToken accessToken;
    private final boolean enabled;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    public WxLogisticsClient(@Value("${shop.wx.host:https://api.weixin.qq.com}") String host,
                             @Value("${shop.wx.appid:}") String appid,
                             @Value("${shop.wx.secret:}") String secret,
                             @Value("${shop.wx.logistics.enabled:false}") boolean enabled,
                             WxAccessTokens accessTokens) {
        this.host = host;
        this.enabled = enabled;
        String id = appid == null ? "" : appid;
        String key = secret == null ? "" : secret;
        this.credentials = !id.isBlank() && !key.isBlank();
        this.accessToken = accessTokens.of(host, id, key);
    }

    public boolean configured() {
        return enabled && credentials;
    }

    /** POST 一个 open_msg 接口，返回原始 JSON。网络异常与取 token 失败原样抛出（调用方归为可重试） */
    JsonNode post(String api, Map<String, Object> body, Duration timeout) throws Exception {
        if (!enabled) {
            throw new IllegalStateException("微信物流通道未启用（shop.wx.logistics.enabled=false），不外呼：" + api);
        }
        String payload = json.writeValueAsString(body);
        return json.readTree(accessToken.call(token -> {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(host + "/cgi-bin/express/delivery/open_msg/" + api + "?access_token=" + token))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            OutboxLease.check();
            return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }).body());
    }
}

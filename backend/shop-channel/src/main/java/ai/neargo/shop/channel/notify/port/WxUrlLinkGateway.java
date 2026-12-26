package ai.neargo.shop.channel.notify.port;

import ai.neargo.shop.common.codec.JsonText;
import ai.neargo.shop.common.wx.WxAccessToken;
import ai.neargo.shop.common.wx.WxAccessTokens;
import ai.neargo.shop.common.wx.WxTokenException;
import ai.neargo.shop.spi.notify.WxUrlLinkPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 微信小程序 URL Link 的真通道（{@code urllink.generate}）。
 *
 * <p>开关独立（{@code shop.wx.urllink.stub=false}），理由同 {@code WxShippingGateway} 的类注释：
 * 合成一个总开关会让「先把这条接通」被别的 fail-fast 拦在启动阶段。
 *
 * <p>令牌取自公共的 {@link WxAccessTokens}。失败一律返回空（不抛）：URL Link 是增强，断了退回 H5，不该拖垮发货短信。
 */
@Component("wxUrlLinkGateway")
@ConditionalOnProperty(name = "shop.wx.urllink.stub", havingValue = "false")
public class WxUrlLinkGateway implements WxUrlLinkPort {

    private static final Logger log = LoggerFactory.getLogger(WxUrlLinkGateway.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern ERRCODE = Pattern.compile("\"errcode\"\\s*:\\s*(-?\\d+)");
    private static final Pattern ERRMSG = Pattern.compile("\"errmsg\"\\s*:\\s*\"([^\"]*)\"");

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5)).build();

    private final String host;
    private final WxAccessToken accessToken;
    /** URL Link 有效期（天），由应用配置与看件令牌保持一致 */
    private final int expireDays;
    private final String envVersion;

    public WxUrlLinkGateway(@Value("${shop.wx.host:https://api.weixin.qq.com}") String host,
                            @Value("${shop.wx.appid:}") String appid,
                            @Value("${shop.wx.secret:}") String secret,
                            @Value("${shop.wx.urllink.expire-days:30}") int expireDays,
                            @Value("${shop.wx.urllink.env-version:release}") String envVersion,
                            WxAccessTokens accessTokens) {
        this.host = host;
        this.expireDays = expireDays > 0 && expireDays <= 30 ? expireDays : 30;
        this.envVersion = switch (envVersion) {
            case "trial", "develop" -> envVersion;
            default -> "release";
        };
        if (appid == null || appid.isBlank() || secret == null || secret.isBlank()) {
            throw new IllegalStateException(
                    "URL Link 已开启（shop.wx.urllink.stub=false）但缺少 WX_APPID / WX_SECRET");
        }
        this.accessToken = accessTokens.of(host, appid, secret);
    }

    @Override
    public Optional<String> generate(String path, String query) {
        // expire_interval 单位是天，is_expire=true 时必填
        String body = "{\"path\":\"" + JsonText.escape(path) + "\",\"query\":\"" + JsonText.escape(query)
                + "\",\"env_version\":\"" + envVersion
                + "\",\"is_expire\":true,\"expire_type\":1,\"expire_interval\":" + expireDays + "}";
        try {
            HttpResponse<String> resp = accessToken.call(token -> http.send(
                    HttpRequest.newBuilder(URI.create(host + "/wxa/generate_urllink?access_token=" + token))
                            .timeout(Duration.ofSeconds(10))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                            .build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)));
            // WeChat may escape slashes in JSON. A regex preserves those escapes and breaks browser navigation.
            String link = decodeLink(resp.body());
            if (link == null || link.isBlank()) {
                log.warn("[wx-urllink] 生成失败，退回 H5：HTTP {} errcode={} errmsg={}", resp.statusCode(),
                        group(ERRCODE, resp.body()), group(ERRMSG, resp.body()));
                return Optional.empty();
            }
            return Optional.of(link);
        } catch (WxTokenException e) {
            log.warn("[wx-urllink] 退回 H5：{}", e.getMessage());
            return Optional.empty();
        } catch (java.io.IOException e) {
            log.warn("[wx-urllink] 网络失败，退回 H5：{}", e.getMessage());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private static String group(Pattern p, String s) {
        if (s == null) {
            return null;
        }
        Matcher m = p.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static String decodeLink(String body) {
        try {
            JsonNode link = JSON.readTree(body).get("url_link");
            return link != null && link.isString() ? link.asString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }
}

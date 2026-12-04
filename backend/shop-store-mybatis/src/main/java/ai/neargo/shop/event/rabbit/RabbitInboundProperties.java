package ai.neargo.shop.event.rabbit;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** 接收外部消息用的 RabbitMQ 连接，与 {@code shop.events.rabbitmq} 分开：外部结果的 broker 可以不是同一个。 */
@ConfigurationProperties(prefix = "shop.inbound.rabbitmq")
public class RabbitInboundProperties {
    private boolean enabled;
    private String host;
    private int port = 5672;
    private String virtualHost = "/";
    private String username;
    private String password;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getHost() { return host; }
    public void setHost(String host) { this.host = host; }
    public int getPort() { return port; }
    public void setPort(int port) { this.port = port; }
    public String getVirtualHost() { return virtualHost; }
    public void setVirtualHost(String virtualHost) { this.virtualHost = virtualHost; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }

    /** 漏配直接失败，不带着空口令去连。 */
    void validate() {
        for (var field : new String[][] {{host, "host"}, {username, "username"}, {password, "password"}}) {
            if (field[0] == null || field[0].isBlank()) {
                throw new IllegalStateException("shop.inbound.rabbitmq." + field[1] + " 未配置");
            }
        }
    }
}

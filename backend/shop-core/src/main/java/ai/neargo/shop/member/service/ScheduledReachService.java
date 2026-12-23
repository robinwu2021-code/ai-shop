package ai.neargo.shop.member.service;

import ai.neargo.shop.spi.member.MemberQueryPort.AudienceItem;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

public interface ScheduledReachService {
    record Request(@NotEmpty List<@NotNull AudienceItem> audiences, @Size(max = 128) String audienceDesc,
                   @NotNull @Pattern(regexp = "NOTICE|WAKEUP|COUPON") String scene,
                   @NotBlank @Size(max = 64) String title, @Size(max = 255) String body,
                   @NotNull LocalDateTime localTime) {}

    /** 立即发送的内容。旧版 App 的标题、场景没有格式约束，所以不复用 {@link Request} */
    record Message(List<AudienceItem> audiences, String audienceDesc, String scene, String title, String body) {}

    /**
     * 立即发送：落名单、逐人投递，最多占用 {@code budget} 这么久；没发完的由分钟任务接着发。
     *
     * @param requestKey 防重键。同键同内容返回原来那次的任务号，不会再发；同键不同内容报冲突。空 = 不防重
     * @return 任务号
     */
    String sendNow(String entityNo, Message message, String operatorNo, String requestKey, Duration budget);

    String schedule(String entityNo, Request request, String operatorNo, String requestKey);
    void cancel(String entityNo, String taskNo);
    int dispatchDue(int maxRecipientsPerTask);
}

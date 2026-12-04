package ai.neargo.shop.payclient;

import ai.neargo.shop.pay.client.NearPayOrigin;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Exact N2 transport. User credentials/bytes; the host adds its source-caller credential after its own check. */
public final class PayChannelAccountClaimForwarder {
    public static final String BASE="/biz/pay/v2/channel-account-claims";
    private final java.util.function.Supplier<String> origin;
    private final HttpClient http;
    /** 固定地址：启动即校验，规则见 {@link NearPayOrigin}。 */
    public PayChannelAccountClaimForwarder(URI origin) {
        this(fixed(origin));
    }
    /** 每次现查的地址（{@link NearPayOrigin#resolving}）。 */
    public PayChannelAccountClaimForwarder(java.util.function.Supplier<String> origin) {
        this.origin=origin;
        http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    }
    private static java.util.function.Supplier<String> fixed(URI origin) {
        String checked=NearPayOrigin.check(origin.toString(),false);
        return ()->checked;
    }
    public record Response(int status,Map<String,List<String>> headers,byte[] body) {
        @Override public String toString(){return "ChannelAccountClaimResponse[status="+status+"]";}
    }
    public Response forward(String method,String target,Map<String,String> headers,byte[] body) throws IOException,InterruptedException {
        return forward(method,target,headers,body,Map.of());
    }
    /** {@code source}: the host's own source-caller credential, added only after the host checked the merchant. */
    public Response forward(String method,String target,Map<String,String> headers,byte[] body,Map<String,String> source) throws IOException,InterruptedException {
        if(!allowed(method,target)) throw new IllegalArgumentException("unsupported channel account claim route");
        boolean upload="POST".equals(method)&&URI.create(target).getPath().endsWith("/files");
        if(body==null||body.length>(upload?6*1024*1024:1024*1024)) throw new IllegalArgumentException("BIZ request exceeds limit");
        var request=HttpRequest.newBuilder(URI.create(NearPayOrigin.current(origin)+target)).timeout(Duration.ofSeconds(20))
                .method(method,HttpRequest.BodyPublishers.ofByteArray(body));
        Set<String> input=Set.of("authorization","x-merchant-no","x-store-no","x-request-id","x-trace-id","accept","accept-language","content-type");
        headers.forEach((name,value)->{if(name!=null&&value!=null&&input.contains(name.toLowerCase(Locale.ROOT)))request.header(name,value);});
        source.forEach((name,value)->{if(ai.neargo.shop.pay.client.BizOnboardingForwarder.SOURCE_HEADERS.contains(name.toLowerCase(Locale.ROOT))&&value!=null)request.setHeader(name,value);});
        var response=http.send(request.build(),HttpResponse.BodyHandlers.ofByteArray());
        var out=new LinkedHashMap<String,List<String>>();
        Set<String> output=Set.of("content-type","content-disposition","cache-control","pragma","x-content-type-options","content-security-policy","x-frame-options","x-request-id");
        response.headers().map().forEach((name,value)->{if(output.contains(name))out.put(name,List.copyOf(value));});
        return new Response(response.statusCode(),Map.copyOf(out),response.body());
    }
    public static boolean allowed(String method,String target) {
        if(method==null||target==null||target.contains("%")||target.contains("\\")||target.contains("..")||target.contains("#"))return false;
        URI uri;try{uri=URI.create(target);}catch(IllegalArgumentException invalid){return false;}
        if(uri.isAbsolute()||uri.getAuthority()!=null)return false;
        String path=uri.getPath(),id="[A-Za-z0-9_-]{1,64}",root=java.util.regex.Pattern.quote(BASE);
        if("GET".equals(method))return path.matches(root+"(?:/by-request/"+id+"|/"+id+"(?:/commands/"+id+"|/files(?:/[a-f0-9]{32})?)?)?");
        return "POST".equals(method)&&(path.equals(BASE)||path.matches(root+"/"+id+"/(?:files|submit)"));
    }
}

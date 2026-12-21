package ai.neargo.shop.realtime;

import java.util.Optional;
import java.util.Set;

/**
 * 设备核实 SPI：设备号在册在用、设备类型与端代码对得上，并给出它订阅的工位。由设备台账所在域实现。
 * 没有实现时，设备号按端上声明的接受（同店店员范围内），工位为空。
 */
public interface RealtimeDeviceVerifier {

    /** 核实不过返回空 */
    Optional<Set<String>> verify(String entityNo, String storeNo, String deviceNo, String clientCode);
}

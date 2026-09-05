package io.github.chance722.modelgen.core;

import java.util.List;

/**
 * 接口定义来源 SPI：从哪拿接口定义，可插拔。
 *
 * <p>当前实现 {@code SpringEndpointCollector} 用运行时反射扫本服务的 Controller；
 * 未来想换 Maven 插件形态或 CLI 形态，只需在 core 外面再套一个本接口的实现。
 */
public interface EndpointCollector {

    /**
     * 采集本服务所有业务端点。
     *
     * @return 端点列表；采集失败/无可用端点时返回空列表，不得抛异常阻断应用启动
     */
    List<ApiEndpoint> collect();
}

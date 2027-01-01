package com.nxch.agent.runtime.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * RDMP 上游连接配置。app 与 rdmp 编译零依赖，仅运行时 HTTP 调用。
 */
@ConfigurationProperties(prefix = "agent.rdmp")
public class RdmpProperties {

    /** RDMP 服务基址（默认本地 8084）。 */
    private String baseUrl = "http://localhost:8084";

    /** 连接超时（毫秒）。 */
    private int connectTimeoutMs = 1000;

    /** 读取超时（毫秒）。 */
    private int readTimeoutMs = 3000;

    /** RDMP 内部服务凭证（对应请求头 X-Internal-Token）。 */
    private String internalToken = "";

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }

    public String getInternalToken() {
        return internalToken == null ? "" : internalToken;
    }

    public void setInternalToken(String internalToken) {
        this.internalToken = internalToken == null ? "" : internalToken;
    }
}

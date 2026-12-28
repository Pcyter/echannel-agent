package com.nxch.agent.core.model;

import com.nxch.agent.common.trace.TraceContext;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * 模型通道 HTTP 客户端的唯一装配点：连接超时、读取超时与出站链路标识只在这里定义一次。
 *
 * <p>为什么集中：四个通道原本各自 {@code RestClient.builder()}，其中三个连超时都没设，
 * 只有内部通道自己建了一套 {@code HttpClient}（{@code P2-4} 点名的缺陷）。收敛到这里之后，
 * "有没有超时"是工厂里的固定事实，新增通道不可能再漏。</p>
 *
 * <p>出站 `X-Trace-Id` 由拦截器统一注入（{@code P4-5} 要求模型通道也带链路标识），
 * 通道实现只管鉴权头，不必各自重复。</p>
 *
 * <p>超时口径：连接缺省 {@value #DEFAULT_CONNECT_TIMEOUT_MS} ms、读取缺省
 * {@value #DEFAULT_READ_TIMEOUT_MS} ms；传入非正值时回落缺省，避免"配了 0 等于永不超时"。</p>
 */
public final class ModelHttpClientPolicy {

    /** 连接超时缺省值（毫秒）。 */
    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 3_000;

    /** 读取超时缺省值（毫秒）。需小于对话整轮超时，见 qa-conversation-copy「长耗时通道不被整轮超时误判」。 */
    public static final int DEFAULT_READ_TIMEOUT_MS = 60_000;

    /** 出站链路标识头，与网关、各服务入站口径一致。 */
    static final String TRACE_HEADER = "X-Trace-Id";

    private ModelHttpClientPolicy() {
    }

    /** 按缺省超时构造。 */
    public static RestClient restClient(String baseUrl) {
        return restClient(baseUrl, DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS);
    }

    /**
     * 构造带超时与链路头的客户端。
     *
     * @param baseUrl          上游根地址
     * @param connectTimeoutMs 连接超时，非正值取缺省
     * @param readTimeoutMs    读取超时，非正值取缺省
     */
    public static RestClient restClient(String baseUrl, long connectTimeoutMs, long readTimeoutMs) {
        long connect = connectTimeoutMs > 0 ? connectTimeoutMs : DEFAULT_CONNECT_TIMEOUT_MS;
        long read = readTimeoutMs > 0 ? readTimeoutMs : DEFAULT_READ_TIMEOUT_MS;

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connect))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(read));

        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().set(TRACE_HEADER, TraceContext.traceIdOr("-"));
                    return execution.execute(request, body);
                })
                .build();
    }
}

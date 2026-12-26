package com.nxch.agent.runtime.dialogue;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Jackson 2（com.fasterxml）与 Jackson 3（tools.jackson）共存校验。
 *
 * <p>Spring Boot 4 的默认序列化走 Jackson 3，而 AgentScope 与既有槽位序列化仍用 Jackson 2。
 * 两者坐标不同、包名不同，本测试确认它们能在同一类路径下各自完成序列化与反序列化，
 * 不出现类加载或方法签名冲突。</p>
 */
class JacksonCoexistenceTest {

    @Test
    void jackson2StillSerializes() throws Exception {
        ObjectMapper mapper = new ObjectMapper();

        String json = mapper.writeValueAsString(payload());

        assertThat(json).contains("\"title\":\"登录失败重试\"");
        assertThat(mapper.readTree(json).get("title").asText()).isEqualTo("登录失败重试");
    }

    @Test
    void jackson3CoexistsOnTheSameClasspath() {
        tools.jackson.databind.ObjectMapper mapper = new tools.jackson.databind.ObjectMapper();

        String json = mapper.writeValueAsString(payload());

        assertThat(json).contains("\"title\":\"登录失败重试\"");
        assertThat(mapper.readTree(json).get("title").asString()).isEqualTo("登录失败重试");
    }

    private Map<String, Object> payload() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", "登录失败重试");
        payload.put("priority", "P1");
        return payload;
    }
}

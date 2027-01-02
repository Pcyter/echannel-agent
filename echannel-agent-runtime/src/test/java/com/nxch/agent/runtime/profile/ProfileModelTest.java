package com.nxch.agent.runtime.profile;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ProfileModelTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    @Test
    void fieldNormalizationHandlesCodeAliasAndChineseLabel() {
        assertThat(ProfileField.fromText("occupation")).contains(ProfileField.OCCUPATION);
        assertThat(ProfileField.fromText("display-name")).contains(ProfileField.DISPLAY_NAME);
        assertThat(ProfileField.fromText("称呼")).contains(ProfileField.DISPLAY_NAME);
        assertThat(ProfileField.fromText("技术栈")).contains(ProfileField.TECH_STACK);
        assertThat(ProfileField.fromText("部门")).contains(ProfileField.TEAM);
        assertThat(ProfileField.fromText("不存在的字段")).isEmpty();
        assertThat(ProfileField.normalizeCode("NickName")).isEqualTo("display_name");
    }

    @Test
    void memoryJsonRoundTripsWithSchemaVersionAndUnknownFieldsTolerated() throws Exception {
        UserProfileMemory memory = UserProfileMemory.empty("u1")
                .withFact(ProfileFact.explicit("occupation", "需求分析师"));
        String json = mapper.writeValueAsString(memory);
        assertThat(json).contains("\"schemaVersion\":1", "occupation", "需求分析师");

        UserProfileMemory parsed = mapper.readValue(json, UserProfileMemory.class);
        assertThat(parsed.schemaVersion()).isEqualTo(1);
        assertThat(parsed.facts()).containsKey("occupation");
        assertThat(parsed.facts().get("occupation").source()).isEqualTo(ProfileSource.EXPLICIT_USER);

        String withUnknownFactField = json.replaceFirst("\"updatedAt\"",
                "\"futureFactFlag\":\"x\",\"updatedAt\"");
        String forwardCompatible = withUnknownFactField.substring(0, withUnknownFactField.lastIndexOf('}'))
                + ",\"futureFlag\":true}";
        UserProfileMemory tolerant = mapper.readValue(forwardCompatible, UserProfileMemory.class);
        assertThat(tolerant.facts()).containsKey("occupation");
        assertThat(tolerant.facts().get("occupation").value()).isEqualTo("需求分析师");
    }

    @Test
    void factRejectsBlankFieldAndNormalizesNullSource() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new ProfileFact(" ", "v", null, null));
        ProfileFact fact = new ProfileFact("team", "平台组", null, null);
        assertThat(fact.source()).isEqualTo(ProfileSource.EXPLICIT_USER);
        assertThat(fact.updatedAt()).isNotNull();
    }

    @Test
    void redisKeyIsIndependentAndStable() {
        String key1 = ProfileUserKeys.redisKey("nxch:agent:user-profile:", "alice");
        String key2 = ProfileUserKeys.redisKey("nxch:agent:user-profile:", "alice");
        String other = ProfileUserKeys.redisKey("nxch:agent:user-profile:", "bob");
        assertThat(key1).startsWith("nxch:agent:user-profile:").isEqualTo(key2).isNotEqualTo(other);
        assertThat(key1).doesNotContain("alice");
        assertThat(ProfileUserKeys.isAnonymous(" ")).isTrue();
        assertThat(ProfileUserKeys.isAnonymous("anonymous")).isTrue();
        assertThat(ProfileUserKeys.normalize("  bob ")).isEqualTo("bob");
    }
}

package com.nxch.agent.rdmp.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** RDMP 认证配置（application.yml: rdmp.auth.*）。 */
@ConfigurationProperties(prefix = "rdmp.auth")
public class AuthProperties {

    private String adminInitialPassword = "123456";

    private String internalToken = "";

    private int sessionTtlHours = 8;

    public String getAdminInitialPassword() {
        return adminInitialPassword == null || adminInitialPassword.isEmpty() ? "123456" : adminInitialPassword;
    }

    public void setAdminInitialPassword(String adminInitialPassword) {
        this.adminInitialPassword = adminInitialPassword;
    }

    public String getInternalToken() {
        return internalToken == null ? "" : internalToken;
    }

    public void setInternalToken(String internalToken) {
        this.internalToken = internalToken;
    }

    public int getSessionTtlHours() {
        return sessionTtlHours <= 0 ? 8 : sessionTtlHours;
    }

    public void setSessionTtlHours(int sessionTtlHours) {
        this.sessionTtlHours = sessionTtlHours;
    }
}

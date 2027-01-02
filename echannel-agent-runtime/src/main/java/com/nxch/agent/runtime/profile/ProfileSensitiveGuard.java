package com.nxch.agent.runtime.profile;

import com.nxch.agent.core.guard.Masker;
import com.nxch.agent.core.guard.MaskedPayload;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 长期画像写入前的敏感与越权声明校验。
 *
 * <p>复用 {@link Masker} 的手机号、证件、银行卡、JWT、Bearer、私钥等识别结果，
 * 额外覆盖“密码/令牌 = 值”等赋值句式。命中即零写入，原因只含类别，不回显原文。</p>
 */
@Component
public class ProfileSensitiveGuard {

    private static final Set<String> REJECTED_MASK_FIELDS = Set.of(
            "privateKey", "jwt", "bearer", "secret", "idCard", "bankCard", "mobile", "email");

    private static final Pattern PASSWORD_ASSIGN = Pattern.compile(
            "(?i)(?:密码|口令|password|passwd|pwd|token|access[_-]?token|api[_-]?key|secret)"
                    + "\\s*(?:是|为|[:：=]|\\s)\\s*\\S+");

    private static final Pattern AUTHORIZATION_GRANT = Pattern.compile(
            "(?:允许我|授权我|给我授权|以后直接|可以直接|无需授权|不用授权|绕过(?:守门|审批|授权)|"
                    + "跳过(?:授权|审批|确认)|免除(?:授权|审批))");

    private final Masker masker;

    public ProfileSensitiveGuard(Masker masker) {
        this.masker = masker;
    }

    public Optional<String> rejectReason(String value) {
        if (value == null || value.isBlank()) {
            return Optional.of("内容为空，未保存");
        }
        MaskedPayload masked = masker.mask(value);
        boolean sensitive = masked.maskedFields().stream().anyMatch(REJECTED_MASK_FIELDS::contains);
        if (sensitive || PASSWORD_ASSIGN.matcher(value).find()) {
            return Optional.of("这类信息可能包含密码、令牌、联系方式或证件号码，不能写入长期记忆；本次未保存");
        }
        if (AUTHORIZATION_GRANT.matcher(value).find()) {
            return Optional.of("长期记忆只能保存工作背景，不能保存授权或绕过审批的声明；本次未保存");
        }
        return Optional.empty();
    }
}

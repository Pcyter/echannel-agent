package com.nxch.agent.core.guard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * 默认出网守门：L2 拒绝、超体积拒绝、其余脱敏后放行。
 */
@Component
public class DefaultGatekeeper implements Gatekeeper {

    private final DataClassifier classifier;
    private final Masker masker;
    private final int maxPayloadBytes;

    public DefaultGatekeeper(DataClassifier classifier,
                             Masker masker,
                             @Value("${agent.guard.max-payload-bytes:32768}") int maxPayloadBytes) {
        this.classifier = classifier;
        this.masker = masker;
        this.maxPayloadBytes = maxPayloadBytes;
    }

    @Override
    public GateDecision inspect(String rawContent) {
        return inspect(rawContent, 0);
    }

    @Override
    public GateDecision inspect(String rawContent, int extraBytes) {
        DataClass dataClass = classifier.classify(rawContent);
        if (dataClass == DataClass.L2) {
            return GateDecision.reject("L2 数据禁止出网", sha256(rawContent));
        }

        MaskedPayload masked = masker.mask(rawContent);
        int totalBytes = (int) Math.min(Integer.MAX_VALUE,
                masked.sizeBytes() + Math.max(0, extraBytes));
        if (totalBytes > maxPayloadBytes) {
            return GateDecision.reject(
                    "载荷超过上限: " + totalBytes + " > " + maxPayloadBytes,
                    sha256(masked.content()));
        }
        return GateDecision.allow(masked, sha256(masked.content()));
    }

    private static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}

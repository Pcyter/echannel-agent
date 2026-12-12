package com.nxch.agent.core.guard;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 默认脱敏器。规则顺序不可随意调整：先抹密钥类，再抹证件类，最后抹联系方式类，
 * 否则长数字会被短规则提前切碎，导致漏掩码。
 */
@Component
public class DefaultMasker implements Masker {

    private static final String STAR13 = "*".repeat(13);

    private static final Pattern PRIVATE_KEY =
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----");
    private static final Pattern JWT =
            Pattern.compile("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}");
    private static final Pattern BEARER =
            Pattern.compile("(?i)(bearer\\s+)([A-Za-z0-9._\\-]{16,})");
    private static final Pattern SECRET_ASSIGN =
            Pattern.compile("(?i)((?:access[_\\-]?key|secret[_\\-]?key|access[_\\-]?secret|ak|sk)\\s*[:=]\\s*)([A-Za-z0-9/+]{8,})");
    private static final Pattern ID_CARD =
            Pattern.compile("\\b(\\d{3})\\d{13}(\\d[\\dXx])\\b");
    private static final Pattern BANK_CARD =
            Pattern.compile("\\b(\\d{12,15})(\\d{4})\\b");
    private static final Pattern MOBILE =
            Pattern.compile("\\b(1[3-9]\\d)\\d{4}(\\d{4})\\b");
    private static final Pattern EMAIL =
            Pattern.compile("\\b([A-Za-z0-9._%+-])[A-Za-z0-9._%+-]*(@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})\\b");
    private static final Pattern PRIVATE_IP =
            Pattern.compile("\\b((?:10|172|192)\\.\\d{1,3}\\.\\d{1,3})\\.\\d{1,3}\\b");

    @Override
    public MaskedPayload mask(String content) {
        if (content == null || content.isEmpty()) {
            return new MaskedPayload("", DataClass.L0, List.of());
        }
        String text = content;
        Set<String> fields = new LinkedHashSet<>();

        text = replaceAll(text, PRIVATE_KEY, m -> "<private-key:redacted>", fields, "privateKey");
        text = replaceAll(text, JWT,
                m -> "jwt:sha256:" + sha256Short(m.group()) + "(len=" + m.group().length() + ")",
                fields, "jwt");
        text = replaceAll(text, BEARER, m -> m.group(1) + "<redacted>", fields, "bearer");
        text = replaceAll(text, SECRET_ASSIGN, m -> m.group(1) + "<redacted>", fields, "secret");
        text = replaceAll(text, ID_CARD, m -> m.group(1) + STAR13 + m.group(2), fields, "idCard");
        text = replaceAll(text, BANK_CARD, m -> "**** **** **** " + m.group(2), fields, "bankCard");
        text = replaceAll(text, MOBILE, m -> m.group(1) + "****" + m.group(2), fields, "mobile");
        text = replaceAll(text, EMAIL, m -> m.group(1) + "***" + m.group(2), fields, "email");
        text = replaceAll(text, PRIVATE_IP, m -> m.group(1) + ".*", fields, "privateIp");

        DataClass dc = fields.isEmpty() ? DataClass.L0 : DataClass.L1;
        return new MaskedPayload(text, dc, List.copyOf(fields));
    }

    private static String replaceAll(String text, Pattern pattern,
                                     Function<Matcher, String> replacer,
                                     Set<String> fields, String field) {
        Matcher matcher = pattern.matcher(text);
        if (!matcher.find()) {
            return text;
        }
        fields.add(field);
        StringBuilder sb = new StringBuilder();
        do {
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacer.apply(matcher)));
        } while (matcher.find());
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String sha256Short(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 3);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}

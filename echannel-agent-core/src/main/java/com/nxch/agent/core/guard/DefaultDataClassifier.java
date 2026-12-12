package com.nxch.agent.core.guard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 默认数据分级器。
 *
 * <p>默认 class 取 L1（脱敏后可出网），可用 {@code agent.guard.default-class} 调整为 L2（全拦截）。
 * L2 由高危模式强制命中，不受默认值影响，保证密钥类数据永远不出网。</p>
 */
@Component
public class DefaultDataClassifier implements DataClassifier {

    private static final List<Pattern> L2_PATTERNS = List.of(
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----"),
            Pattern.compile("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}"),
            Pattern.compile("(?i)bearer\\s+[A-Za-z0-9._\\-]{16,}"),
            Pattern.compile("(?i)(access[_\\-]?key|secret[_\\-]?key|access[_\\-]?secret)\\s*[:=]\\s*\\S{8,}"),
            Pattern.compile("(?i)(^|[^a-z])(ak|sk)\\s*[:=]\\s*[A-Za-z0-9/+]{16,}")
    );

    private final DataClass defaultClass;

    public DefaultDataClassifier(@Value("${agent.guard.default-class:L1}") String defaultClass) {
        this.defaultClass = parse(defaultClass);
    }

    private static DataClass parse(String value) {
        try {
            return DataClass.valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return DataClass.L1;
        }
    }

    @Override
    public DataClass classify(String content) {
        if (content == null || content.isEmpty()) {
            return DataClass.L0;
        }
        for (Pattern pattern : L2_PATTERNS) {
            if (pattern.matcher(content).find()) {
                return DataClass.L2;
            }
        }
        return defaultClass;
    }
}

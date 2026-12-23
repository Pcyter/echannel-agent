package com.nxch.agent.core.conversation;

/**
 * 会话标题规则：去除首尾空白后 1–50 个字符（按码点计，避免表情符号被算成两个）。
 */
public final class ConversationTitles {

    public static final int MAX_LENGTH = 50;

    private ConversationTitles() {
    }

    public static String normalize(String raw) {
        String title = raw == null ? "" : raw.strip();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("标题不能为空");
        }
        if (title.codePointCount(0, title.length()) > MAX_LENGTH) {
            throw new IllegalArgumentException("标题最多 " + MAX_LENGTH + " 个字");
        }
        return title;
    }
}

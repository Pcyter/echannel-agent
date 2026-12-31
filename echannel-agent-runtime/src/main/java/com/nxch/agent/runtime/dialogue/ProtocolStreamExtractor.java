package com.nxch.agent.runtime.dialogue;

import java.util.function.Consumer;

/**
 * 模型协议流式解析器：从模型输出的分片文本中增量提取“最终正文”，供 ChatResponse 分片下发。
 *
 * <p>生产通道协议为单对象 JSON：{@code {"tool":null,"answer":"..."}}（工具调用时为
 * {@code {"tool":"name","arguments":{...}}}，不含 answer）；newland 等通道可能输出
 * {@code <seed:tool_call>} XML 或纯文本。解析规则：</p>
 * <ul>
 *   <li>首个非空白字符为 '{' → 按 JSON 解析，仅在顶层 {@code answer} 字符串值上增量吐字，
 *       正确处理跨分片的引号、反斜杠、换行与 Unicode 转义及引号边界；</li>
 *   <li>首个非空白字符为 '<' → 视为 XML/未知格式，不做增量，结束时由完整响应兜底；</li>
 *   <li>其余按纯文本增量吐字，但保留尾部窗口，避免把 {@code <seed:tool_call>} 标签当正文流出。</li>
 * </ul>
 *
 * <p>本类不是通用 JSON 解析器，只在格式无法识别时停止增量；最终结果始终以完整响应解析为准。</p>
 */
final class ProtocolStreamExtractor {

    private static final String SEED_TAG = "<seed:tool_call>";

    private enum Mode { DETECT, JSON, PLAIN, XML, DONE }

    private enum JsonState { SCAN, STRING, ESCAPE, UNICODE, AFTER_KEY, WAIT_VALUE }

    private final Consumer<String> sink;
    private final StringBuilder detect = new StringBuilder();
    private final StringBuilder out = new StringBuilder();
    private final StringBuilder plain = new StringBuilder();
    private final StringBuilder key = new StringBuilder();
    private final StringBuilder hex = new StringBuilder();

    private Mode mode = Mode.DETECT;
    private JsonState jsonState = JsonState.SCAN;
    private int depth;
    /** 当前字符串用途：0=忽略（嵌套/非答案值），1=顶层候选键，2=answer 正文字符串。 */
    private int stringMode;
    private boolean unicodeInKey;
    private boolean emitted;

    ProtocolStreamExtractor(Consumer<String> sink) {
        this.sink = sink;
    }

    /** 喂入一段模型原始输出。 */
    void feed(String chunk) {
        if (chunk == null || chunk.isEmpty() || mode == Mode.XML || mode == Mode.DONE) {
            return;
        }
        if (mode == Mode.DETECT) {
            detect.append(chunk);
            int i = 0;
            while (i < detect.length() && Character.isWhitespace(detect.charAt(i))) {
                i++;
            }
            if (i == detect.length()) {
                return;
            }
            char first = detect.charAt(i);
            String rest = detect.substring(i + 1);
            if (first == '{') {
                mode = Mode.JSON;
                depth = 1;
                jsonState = JsonState.SCAN;
                feedJson(rest);
            } else if (first == '<') {
                mode = Mode.XML;
            } else {
                mode = Mode.PLAIN;
                feedPlain(detect.substring(0, i + 1));
                feedPlain(rest);
            }
            flushOut();
            return;
        }
        if (mode == Mode.JSON) {
            feedJson(chunk);
        } else if (mode == Mode.PLAIN) {
            feedPlain(chunk);
        }
        flushOut();
    }

    /** 流结束：刷出尾部保留窗口。 */
    void finish() {
        if (mode == Mode.PLAIN && plain.length() > 0) {
            out.append(plain);
            plain.setLength(0);
        }
        flushOut();
    }

    private void flushOut() {
        if (out.length() > 0 && sink != null) {
            String piece = out.toString();
            out.setLength(0);
            emitted = true;
            sink.accept(piece);
        }
    }

    private void feedPlain(String text) {
        plain.append(text);
        int tag = plain.indexOf(SEED_TAG);
        if (tag >= 0) {
            // 标签前的内容即正文；标签及其后属于工具调用，不再作为正文流出
            out.append(plain, 0, tag);
            plain.setLength(0);
            mode = Mode.DONE;
            return;
        }
        int keep = Math.min(SEED_TAG.length() - 1, plain.length());
        int emit = plain.length() - keep;
        if (emit > 0) {
            out.append(plain, 0, emit);
            plain.delete(0, emit);
        }
    }

    private void feedJson(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (jsonState) {
                case SCAN -> scanChar(c);
                case STRING -> stringChar(c);
                case ESCAPE -> escapeChar(c);
                case UNICODE -> unicodeChar(c);
                case AFTER_KEY -> afterKeyChar(c);
                case WAIT_VALUE -> waitValueChar(c);
            }
        }
    }

    private void scanChar(char c) {
        if (c == '{' || c == '[') {
            depth++;
        } else if (c == '}' || c == ']') {
            depth--;
        } else if (c == '"') {
            stringMode = depth == 1 ? 1 : 0;
            key.setLength(0);
            jsonState = JsonState.STRING;
        }
    }

    private void stringChar(char c) {
        if (c == '\\') {
            jsonState = JsonState.ESCAPE;
        } else if (c == '"') {
            if (stringMode == 1) {
                jsonState = JsonState.AFTER_KEY;
            } else {
                jsonState = JsonState.SCAN;
            }
        } else {
            appendDecoded(c);
        }
    }

    private void escapeChar(char c) {
        switch (c) {
            case '"' -> appendDecoded('"');
            case '\\' -> appendDecoded('\\');
            case '/' -> appendDecoded('/');
            case 'b' -> appendDecoded('\b');
            case 'f' -> appendDecoded('\f');
            case 'n' -> appendDecoded('\n');
            case 'r' -> appendDecoded('\r');
            case 't' -> appendDecoded('\t');
            case 'u' -> {
                hex.setLength(0);
                unicodeInKey = stringMode == 1;
                jsonState = JsonState.UNICODE;
                return;
            }
            default -> appendDecoded(c);
        }
        jsonState = JsonState.STRING;
    }

    private void unicodeChar(char c) {
        hex.append(c);
        if (hex.length() < 4) {
            return;
        }
        char decoded;
        try {
            decoded = (char) Integer.parseInt(hex.toString(), 16);
        } catch (NumberFormatException e) {
            decoded = '?';
        }
        if (unicodeInKey) {
            key.append(decoded);
        } else if (stringMode == 2) {
            out.append(decoded);
        }
        jsonState = JsonState.STRING;
    }

    private void appendDecoded(char c) {
        if (stringMode == 1) {
            key.append(c);
        } else if (stringMode == 2) {
            out.append(c);
        }
    }

    private void afterKeyChar(char c) {
        if (Character.isWhitespace(c)) {
            return;
        }
        if (c == ':' && "answer".equals(key.toString())) {
            jsonState = JsonState.WAIT_VALUE;
        } else {
            jsonState = JsonState.SCAN;
            scanChar(c);
        }
    }

    private void waitValueChar(char c) {
        if (Character.isWhitespace(c)) {
            return;
        }
        if (c == '"') {
            stringMode = 2;
            jsonState = JsonState.STRING;
        } else {
            jsonState = JsonState.SCAN;
            scanChar(c);
        }
    }

    /** 是否已产出过增量文本。 */
    boolean emitted() {
        return emitted;
    }
}

package com.nxch.agent.config.log;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 日志文本脱敏：姓名、地址、号码、身份证四类。
 *
 * <p>规则顺序不可随意调整：先抹长证件号（18 位身份证），再抹手机号，最后处理带标签的
 * 姓名/地址/号码，避免长数字被短规则提前切碎。只作用于 INFO/WARN/ERROR 级别消息，
 * DEBUG/TRACE 由 {@link MaskingMessageConverter} 原样放行。</p>
 *
 * <p>手机号口径（2026-12-22 收窄）：手机号与订单号/流水号/traceId 等业务 ID 都是
 * 11 位纯数字，只看数字形态无法区分。裸匹配会把「订单号 13800138000」这类 ID 一并打星，
 * 影响排障取证。因此在裸匹配之外增加一条约束：紧邻业务 ID 标签的 11 位数字按 ID 放行。
 * 标签之外的裸 11 位数字仍按手机号脱敏——宁可误伤不可漏脱敏，真手机号无标签时也必须盖住。</p>
 */
public final class LogMasker {

    private static final Pattern ID_CARD =
            Pattern.compile("\\b(\\d{3})\\d{13}(\\d[\\dXx])\\b");
    private static final Pattern MOBILE =
            Pattern.compile("\\b(1[3-9]\\d)\\d{4}(\\d{4})\\b");
    /**
     * 业务 ID 标签：其后紧邻的 11 位数字按 ID 放行，不当手机号打星。
     * 标签与数字之间最多隔一个分隔符，避免长距离误判。
     */
    private static final Pattern ID_LABEL =
            Pattern.compile("(?i)(订单号?|流水号?|工单号?|批次号?|需求编号|单号|编号|卡号|账号|"
                    + "凭证号|sku|reqId|traceId|taskId|sessionId|userId|projectId|billNo|"
                    + "serial|requestId|orderNo|orderId|batchNo)\\s*[:：=#]?\\s*$");
    private static final Pattern LANDLINE =
            Pattern.compile("\\b(\\d{3,4}-)\\d{4}(\\d{3,4})\\b");
    private static final Pattern LABELLED_NO =
            Pattern.compile("(?i)(号码|电话|tel|phone)\\s*[:：=]\\s*(\\d{6,15})");
    private static final Pattern NAME =
            Pattern.compile("(?i)(姓名|name|联系人|客户|用户)\\s*[:：=]\\s*([\\u4e00-\\u9fa5]{2,4})");
    private static final Pattern ADDRESS =
            Pattern.compile("(?i)(地址|住址|address)\\s*[:：=]\\s*([^\\s,，;；]{4,40})");

    private LogMasker() {
    }

    public static String mask(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String out = text;
        out = ID_CARD.matcher(out).replaceAll("$1*************$2");
        out = maskMobile(out);
        out = LANDLINE.matcher(out).replaceAll("$1****$2");
        out = replaceLabelled(out, LABELLED_NO, 2, 3, 4);
        out = replaceName(out);
        out = replaceAddress(out);
        return out;
    }

    /**
     * 手机号脱敏：跳过紧邻业务 ID 标签的数字串，其余按前 3 后 4 打星。
     */
    private static String maskMobile(String text) {
        Matcher m = MOBILE.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String replacement = isIdLabelled(text, m.start())
                    ? m.group(0)
                    : m.group(1) + "****" + m.group(2);
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * 判断匹配位置之前是否紧邻业务 ID 标签（如「订单号 13800138000」）。
     */
    private static boolean isIdLabelled(String text, int start) {
        int from = Math.max(0, start - 40);
        return ID_LABEL.matcher(text.substring(from, start)).find();
    }

    private static String replaceLabelled(String text, Pattern pattern,
                                          int valueGroup, int keepHead, int keepTail) {
        Matcher m = pattern.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = m.group(valueGroup);
            String masked = value.length() <= keepHead + keepTail
                    ? "*".repeat(value.length())
                    : value.substring(0, keepHead) + "****" + value.substring(value.length() - keepTail);
            String replacement = m.group(0).substring(0, m.start(valueGroup) - m.start())
                    + masked
                    + m.group(0).substring(m.end(valueGroup) - m.start());
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceName(String text) {
        Matcher m = NAME.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(2);
            String masked = name.charAt(0) + "*".repeat(name.length() - 1);
            String replacement = m.group(1) + m.group(0).substring(m.end(1) - m.start(), m.start(2) - m.start())
                    + masked;
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String replaceAddress(String text) {
        Matcher m = ADDRESS.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String addr = m.group(2);
            int keep = Math.min(6, addr.length());
            String masked = addr.substring(0, keep) + "****";
            String replacement = m.group(1) + m.group(0).substring(m.end(1) - m.start(), m.start(2) - m.start())
                    + masked;
            m.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}

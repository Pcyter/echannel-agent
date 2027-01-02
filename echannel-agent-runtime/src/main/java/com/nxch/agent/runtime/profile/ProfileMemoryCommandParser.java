package com.nxch.agent.runtime.profile;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 当前用户原始消息中的显式长期记忆指令解析器。
 *
 * <p>只识别明确的保存、查询、单删与清空句式，不做语义推断。业务混合句保留原始输入，
 * 由运行时在执行记忆操作后继续调用 Agent；解析器不截断、不改写业务请求。</p>
 */
@Component
public class ProfileMemoryCommandParser {

    public enum Type { NONE, SAVE, QUERY, DELETE, CLEAR }

    public record Command(Type type, ProfileField field, String value, String requestedField,
                          boolean pure) {

        public static Command none() {
            return new Command(Type.NONE, null, null, null, false);
        }

        public boolean present() {
            return type != Type.NONE;
        }
    }

    private static final String POLITE_PREFIX = "(?:请|麻烦你|麻烦|帮我|给我|我想|我要|以后|现在)*\\s*";
    private static final String VALUE = "([^，,。；;！？!?\\n]+)";
    private static final List<String> CLEAR_PHRASES = List.of(
            "忘掉关于我的全部长期记忆", "忘记关于我的全部长期记忆",
            "忘掉我的全部长期记忆", "忘记我的全部长期记忆",
            "忘掉我的所有长期记忆", "忘记我的所有长期记忆",
            "清空我的全部长期记忆", "清除我的全部长期记忆",
            "清空全部长期记忆", "清除全部长期记忆",
            "清空我的所有记忆", "清除我的所有记忆",
            "忘掉我的全部记忆", "忘记我的全部记忆",
            "忘掉我的所有记忆", "忘记我的所有记忆",
            "清空全部记忆", "清除全部记忆", "删除所有记忆", "删除全部记忆");

    private static final Pattern QUERY_ALL = Pattern.compile(
            "你(?:都)?记得我(?:什么|哪些|多少|啥)(?:长期)?(?:背景|记忆|信息|资料|内容)?|"
                    + "你记住了我(?:什么|哪些|啥)(?:长期)?(?:背景|记忆|信息|资料|内容)?|"
                    + "你知道我(?:什么|哪些|啥)(?:长期)?(?:背景|记忆|信息)?|"
                    + "(?:查看|看看|列出|显示)(?:一下)?(?:我的)?(?:全部)?(?:长期)?记忆|"
                    + "我的(?:长期)?记忆(?:是什么|有哪些)?|我的全部背景|你都知道我什么");
    private static final Pattern QUERY_FIELD = Pattern.compile(
            "(?:你记得|你知道|我问你)(?:我的)?(职业|岗位|职责|称呼|名字|姓名|团队|部门|技术栈|工作背景|工作内容)"
                    + "(?:吗|么|是什么|有哪些)?[？?]?|"
                    + "我的(职业|岗位|职责|称呼|名字|姓名|团队|部门|技术栈|工作背景|工作内容)是什么");

    private static final Pattern CLEAR = Pattern.compile(
            "(?:忘掉|忘记|删除|清除|清空|别保留|不要保留)"
                    + "(?:关于)?我的?(?:全部|所有)(?:长期)?(?:记忆|背景|画像)|"
                    + "(?:清空|清除|删除)(?:我的)?(?:全部|所有)?(?:长期)?记忆");

    private static final Pattern DELETE = Pattern.compile(
            "(?:忘记|忘掉|删除|清除|别记住|不要记住|不要再记住|别保留|不要再保留)"
                    + "(?:一下)?(?:关于)?(?:我的|我)?\\s*"
                    + "([\\p{L}A-Za-z_]{1,12})(?:的)?(?:信息|资料|背景|记忆)?");

    private static final Pattern REMEMBER_FIELD = Pattern.compile(
            "(?:记住|记一下|给我记住|以后记住|帮我记住)(?:一下)?"
                    + "(?:我的)?(职业|岗位|职责|称呼|名字|姓名|团队|部门|技术栈|常用技术|技术背景|工作背景|工作内容)"
                    + "(?:是|为|叫|：|:)?\\s*" + VALUE);
    private static final Pattern REMEMBER_IDENTITY = Pattern.compile(
            "(?:记住|记一下|给我记住|以后记住|帮我记住)(?:一下)?"
                    + "(?:我是|我叫|我负责|我从事|我现在转做)\\s*" + VALUE);
    private static final Pattern DIRECT_FIELD = Pattern.compile(
            "(?:我的)?(职业|岗位|职责|称呼|名字|姓名|团队|部门|技术栈|常用技术|技术背景|工作背景|工作内容)"
                    + "(?:是|为|叫|：|:)\\s*" + VALUE);
    private static final Pattern RESPONSIBLE = Pattern.compile(
            "(?:^|[，,。；;]\\s*)我负责\\s*" + VALUE);
    private static final Pattern DOING = Pattern.compile(
            "我是做\\s*" + VALUE + "\\s*的");
    private static final Pattern OCCUPATION = Pattern.compile(
            "我是\\s*([\\p{L}A-Za-z0-9+#]{0,30}?"
                    + "(?:工程师|分析师|经理|设计师|开发人员|开发者|开发|测试工程师|测试|运维工程师|运维|产品经理|顾问|专员|主管|架构师|负责人))");
    private static final Pattern CALLED = Pattern.compile("我叫\\s*([\\p{L}A-Za-z·]{2,20})");
    private static final Pattern CALLED_ME = Pattern.compile(
            "(?:以后|今后|往后)?\\s*(?:请|麻烦你|麻烦)?\\s*叫我\\s*([\\p{L}A-Za-z·]{2,20})");
    private static final Pattern TRANSITION = Pattern.compile(
            "我现在(?:转做|从事|做)\\s*" + VALUE);

    public Command parse(String rawInput) {
        if (rawInput == null || rawInput.isBlank()) {
            return Command.none();
        }
        String input = rawInput.strip();

        Optional<Command> clear = parseClear(input);
        if (clear.isPresent()) {
            return clear.get();
        }
        Optional<Command> query = parseQuery(input);
        if (query.isPresent()) {
            return query.get();
        }
        Optional<Command> delete = parseDelete(input);
        if (delete.isPresent()) {
            return delete.get();
        }
        return parseSave(input).orElseGet(Command::none);
    }

    private Optional<Command> parseClear(String input) {
        for (String phrase : CLEAR_PHRASES) {
            Matcher phraseMatcher = Pattern.compile(Pattern.quote(phrase)).matcher(input);
            if (phraseMatcher.find()) {
                boolean pure = isPureAround(input, phraseMatcher.start(), phraseMatcher.end());
                return Optional.of(new Command(Type.CLEAR, null, null, null, pure));
            }
        }
        Matcher matcher = CLEAR.matcher(input);
        if (matcher.find()) {
            boolean pure = isPureAround(input, matcher.start(), matcher.end());
            return Optional.of(new Command(Type.CLEAR, null, null, null, pure));
        }
        return Optional.empty();
    }

    private Optional<Command> parseQuery(String input) {
        Matcher all = QUERY_ALL.matcher(input);
        if (all.find()) {
            return Optional.of(new Command(Type.QUERY, null, null, null,
                    isPureAround(input, all.start(), all.end())));
        }
        Matcher field = QUERY_FIELD.matcher(input);
        if (field.find()) {
            String label = firstNonNull(field.group(1), field.group(2));
            ProfileField profileField = ProfileField.fromText(label).orElse(null);
            return Optional.of(new Command(Type.QUERY, profileField, null, label,
                    isPureAround(input, field.start(), field.end())));
        }
        return Optional.empty();
    }

    private Optional<Command> parseDelete(String input) {
        Matcher matcher = DELETE.matcher(input);
        while (matcher.find()) {
            String requested = matcher.group(1);
            if (requested == null || isDeleteStopWord(requested)) {
                continue;
            }
            ProfileField field = ProfileField.fromText(requested).orElse(null);
            boolean pure = isPureAround(input, matcher.start(), matcher.end());
            return Optional.of(new Command(Type.DELETE, field, null, requested, pure));
        }
        return Optional.empty();
    }

    private Optional<Command> parseSave(String input) {
        // 疑问/转述/查需求语境（如“我是说这个需求…”“我是来查需求的”）不得当作职业自述
        if (isQuestion(input) || isNonSelfIntroduction(input)) {
            return Optional.empty();
        }
        Matcher rememberedField = REMEMBER_FIELD.matcher(input);
        if (rememberedField.find()) {
            return saveCommand(input, rememberedField, rememberedField.group(1), rememberedField.group(2));
        }
        Matcher rememberedIdentity = REMEMBER_IDENTITY.matcher(input);
        if (rememberedIdentity.find()) {
            String prefix = input.substring(rememberedIdentity.start(), rememberedIdentity.end());
            ProfileField field = prefix.contains("负责") ? ProfileField.ROLE
                    : prefix.contains("转做") || prefix.contains("从事") ? ProfileField.OCCUPATION
                    : prefix.contains("我叫") ? ProfileField.DISPLAY_NAME : ProfileField.OCCUPATION;
            return saveCommand(input, rememberedIdentity, field, rememberedIdentity.group(1));
        }
        Matcher direct = DIRECT_FIELD.matcher(input);
        if (direct.find()) {
            return saveCommand(input, direct, direct.group(1), direct.group(2));
        }
        Matcher responsible = RESPONSIBLE.matcher(input);
        if (responsible.find()) {
            return saveCommand(input, responsible, ProfileField.ROLE, responsible.group(1));
        }
        Matcher doing = DOING.matcher(input);
        if (doing.find()) {
            return saveCommand(input, doing, ProfileField.OCCUPATION, doing.group(1));
        }
        Matcher occupation = OCCUPATION.matcher(input);
        if (occupation.find()) {
            return saveCommand(input, occupation, ProfileField.OCCUPATION, occupation.group(1));
        }
        Matcher called = CALLED.matcher(input);
        if (called.find()) {
            return saveCommand(input, called, ProfileField.DISPLAY_NAME, called.group(1));
        }
        Matcher calledMe = CALLED_ME.matcher(input);
        if (calledMe.find()) {
            return saveCommand(input, calledMe, ProfileField.DISPLAY_NAME, calledMe.group(1));
        }
        Matcher transition = TRANSITION.matcher(input);
        if (transition.find()) {
            return saveCommand(input, transition, ProfileField.OCCUPATION, transition.group(1));
        }
        return Optional.empty();
    }

    private static Optional<Command> saveCommand(String input, Matcher matcher, String label, String value) {
        ProfileField field = ProfileField.fromText(label).orElse(null);
        if (field == null) {
            return Optional.empty();
        }
        return saveCommand(input, matcher, field, value);
    }

    private static Optional<Command> saveCommand(String input, Matcher matcher, ProfileField field,
                                                 String rawValue) {
        String value = cleanValue(rawValue);
        if (value.isBlank() || isNonFactValue(value)) {
            return Optional.empty();
        }
        boolean pure = isPureAround(input, matcher.start(), matcher.end());
        return Optional.of(new Command(Type.SAVE, field, value, field.code(), pure));
    }

    private static String cleanValue(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.strip();
        value = value.replaceFirst("^(?:是|为|叫|成|为了)\\s*", "");
        value = value.replaceAll("[，,、\\s]+$", "");
        value = value.replaceAll("^[「『“\"']+|[」』”\"']+$", "");
        return value.strip();
    }

    private static boolean isNonFactValue(String value) {
        return value.isBlank()
                || value.matches("(?i)(?:什么|哪些|多少|吗|呢|吧|啊|不知道|没有)")
                || value.startsWith("说这个") || value.startsWith("来查")
                || value.startsWith("来询问") || value.startsWith("来咨询");
    }

    private static boolean isQuestion(String input) {
        return input.endsWith("吗？") || input.endsWith("吗?")
                || input.endsWith("？") && input.contains("吗");
    }

    /** 非自我介绍语境：转述措辞、“来做某事”目的句、以及查询本人信息的业务问句。 */
    private static boolean isNonSelfIntroduction(String input) {
        return input.contains("我是说")
                || input.contains("我是来")
                || input.contains("我是去")
                || input.contains("我是想问")
                || input.contains("我是想问")
                || (input.contains("我是") && input.contains("哪个团队"));
    }

    private static boolean isDeleteStopWord(String word) {
        return List.of("什么", "哪些", "一下", "这个", "那个", "刚才", "上次", "关于").contains(word);
    }

    /**
     * 命中片段之外只剩礼貌语气/标点时视为纯管理句；否则说明同句还有业务请求，必须继续 Agent。
     */
    private static boolean isPureAround(String input, int start, int end) {
        String prefix = input.substring(0, start);
        String suffix = input.substring(Math.min(end, input.length()));
        return stripPolite(prefix).isBlank() && stripPolite(suffix).isBlank();
    }

    private static String stripPolite(String text) {
        if (text == null) {
            return "";
        }
        return text.replaceAll("[\\s，,。.;；!！?？、：:]", "")
                .replace("请", "")
                .replace("麻烦你", "")
                .replace("麻烦", "")
                .replace("帮我", "")
                .replace("谢谢", "")
                .replace("感谢", "")
                .replace("一下", "")
                .replace("吧", "")
                .replace("啊", "")
                .replace("呀", "")
                .replace("现在", "")
                .replace("马上", "")
                .replace("可以吗", "")
                .replace("好吗", "")
                .strip();
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }
}

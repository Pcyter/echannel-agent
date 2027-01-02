package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.runtime.dto.RdmpDtos;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import lombok.RequiredArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 需求实体解析器：把用户原话、近 N 轮用户消息与工具结果中的
 * {@code REQ-YYYYMMDD-NNNN} 编码与数字标识统一解析为 {@link ResolvedReference}。
 *
 * <p>解析路径：抽取候选编码/数字 → U06 {@code keyword=<code>} 取候选 → 按 reqCode 精确匹配
 * （客户端比对，不依赖上游是否精确查询）→ 唯一命中时经 U07 取 status/version。
 * 三种结果显式区分：RESOLVED / NOT_FOUND / AMBIGUOUS（候选 ≤5 条）。</p>
 */
@RequiredArgsConstructor
public class RequirementReferenceResolver {

    /** 编码格式 REQ-YYYYMMDD-NNNN。 */
    public static final Pattern CODE_PATTERN = Pattern.compile("REQ-\\d{8}-\\d{4}");

    /** 解析结果。 */
    public sealed interface Result {
    }

    /** 唯一命中：可直接用于后续流转。 */
    public record Resolved(ResolvedReference reference) implements Result {
    }

    /** 编码在需求平台查不到：给出可核对文案，不再落到「请补充需求编号」。 */
    public record NotFound(String reqCode) implements Result {
    }

    /** 多条候选：列出候选让用户选择，不自动执行写操作。 */
    public record Ambiguous(List<RequirementView> candidates) implements Result {
    }

    /** 编码与数字标识冲突：不执行流转，请用户确认以哪个为准。 */
    public record Conflict(String reqCode, long id) implements Result {
    }

    /** 没有任何可解析的候选（用户本轮未给标识且历史里也没有）。 */
    public record NoTarget() implements Result {
    }

    private final RdmpClient rdmpClient;

    /** 解析入口：候选来源 = 当前输入 + 近 N 轮用户消息 + 工具结果文本。 */
    public Result resolve(String currentInput, List<String> recentUserMessages, List<String> toolTexts) {
        Set<String> codes = new LinkedHashSet<>();
        Long bareId = null;
        if (currentInput != null) {
            codes.addAll(codesIn(currentInput));
            bareId = bareIdIn(currentInput);
        }
        for (String message : recentUserMessages == null ? List.<String>of() : recentUserMessages) {
            codes.addAll(codesIn(message));
        }
        for (String text : toolTexts == null ? List.<String>of() : toolTexts) {
            codes.addAll(codesIn(text));
        }
        if (codes.isEmpty() && bareId == null) {
            return new NoTarget();
        }
        String primaryCode = codes.isEmpty() ? null : codes.iterator().next();
        // 本轮同时出现编码与数字标识且都存在时，先按编码取详情核对一致性
        if (primaryCode != null) {
            Result byCode = resolveByCode(primaryCode);
            if (byCode instanceof Resolved resolved && bareId != null
                    && resolved.reference().id() != bareId) {
                return new Conflict(primaryCode, bareId);
            }
            return byCode;
        }
        if (bareId != null) {
            return resolveById(bareId);
        }
        return new NoTarget();
    }

    /** 按编码解析：reqCode 精确过滤 + 客户端精确比对。 */
    private Result resolveByCode(String code) {
        List<RequirementView> matches = exactByCode(code);
        if (matches.isEmpty()) {
            return new NotFound(code);
        }
        if (matches.size() > 1) {
            return new Ambiguous(matches.stream().limit(5).toList());
        }
        RequirementView view = matches.get(0);
        return new Resolved(new ResolvedReference(view.id(), view.reqCode(), view.status(), view.version(), "resolved"));
    }

    private Result resolveById(long id) {
        try {
            RdmpDtos.RequirementDetail detail = rdmpClient.detail(id);
            if (detail != null && detail.requirement() != null) {
                RdmpDtos.RequirementView view = detail.requirement();
                return new Resolved(new ResolvedReference(view.id(), view.reqCode(), view.status(), view.version(), "resolved"));
            }
        } catch (RdmpUnavailableException e) {
            // 上游故障不得被当成「需求不存在」（D-07）
            throw e;
        } catch (RuntimeException e) {
            if (isServiceAuthFailure(e)) {
                // 服务认证/授权失败不得被吞成「需求不存在」，交给对话层给出可定位提示
                throw e;
            }
            // 详情查不到（1001 等）按未命中处理
        }
        return new NotFound(String.valueOf(id));
    }

    /** U06 reqCode 精确过滤；若上游尚未支持该参数，退回 keyword 查询并在客户端精确比对。 */
    private List<RequirementView> exactByCode(String code) {
        try {
            PageResult<RequirementView> page = rdmpClient.page(null, null, null, null, code, 1, 20);
            if (page.total() == 0) {
                return List.of();
            }
            List<RequirementView> out = new ArrayList<>();
            for (RequirementView view : page.records()) {
                if (code.equals(view.reqCode())) {
                    out.add(view);
                }
            }
            return out;
        } catch (RdmpUnavailableException e) {
            // 上游故障不得被当成「需求不存在」（D-07）
            throw e;
        } catch (RuntimeException e) {
            if (isServiceAuthFailure(e)) {
                throw e;
            }
            return List.of();
        }
    }

    /** RDMP 认证/授权失败（1013/1015/1016 或网关 401/403）必须向上传播，不得转成空结果。 */
    static boolean isServiceAuthFailure(Throwable error) {
        if (!(error instanceof ToolException)) {
            return false;
        }
        String message = error.getMessage();
        if (message == null) {
            return false;
        }
        return message.contains("RDMP code=1013")
                || message.contains("RDMP code=1015")
                || message.contains("RDMP code=1016")
                || message.contains("RDMP code=401")
                || message.contains("RDMP code=403");
    }

    /** 从文本中抽取全部编码（去掉重复）。 */
    public static Set<String> codesIn(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) {
            return out;
        }
        Matcher matcher = CODE_PATTERN.matcher(text.toUpperCase());
        while (matcher.find()) {
            out.add(matcher.group());
        }
        return out;
    }

    /** 抽取「id 是 123」式上下文中的裸数字（1–9 位，避免误吞日期与页码）。 */
    public static Long bareIdIn(String text) {
        if (text == null) {
            return null;
        }
        Matcher id = Pattern.compile("(?:id|编号|标识)\\s*(?:是|=|:|：)?\\s*#?\\s*(\\d{1,9})").matcher(text);
        if (id.find()) {
            return Long.parseLong(id.group(1));
        }
        return null;
    }
}

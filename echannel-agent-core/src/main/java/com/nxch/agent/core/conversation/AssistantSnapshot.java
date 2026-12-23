package com.nxch.agent.core.conversation;

import com.nxch.agent.core.runtime.Action;
import com.nxch.agent.core.runtime.Clarification;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.TurnStatus;

import java.util.List;

/**
 * 一轮对话中助手结果的快照：脱离运行时也能还原当时的回复卡片。
 *
 * <p>只保留用户可见的结构化字段，不保存模型原始出入参；缺失字段按默认值容错，
 * 以便读取旧版本写入的历史。</p>
 */
public record AssistantSnapshot(
        String text,
        TurnStatus status,
        Confidence confidence,
        List<String> steps,
        List<Evidence> evidence,
        List<Action> actions,
        Clarification clarification,
        boolean degraded,
        String degradeReason
) {

    public AssistantSnapshot {
        text = text == null ? "" : text;
        status = status == null ? TurnStatus.COMPLETED : status;
        confidence = confidence == null ? Confidence.MEDIUM : confidence;
        steps = steps == null ? List.of() : List.copyOf(steps);
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        actions = actions == null ? List.of() : List.copyOf(actions);
    }
}

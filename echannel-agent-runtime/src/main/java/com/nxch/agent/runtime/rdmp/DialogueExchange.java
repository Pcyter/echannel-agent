package com.nxch.agent.runtime.rdmp;

/**
 * 单次对话请求的槽位交换通道。
 *
 * <p>控制器在调用运行时之前创建，运行时只读入参、只更新快照，控制器在响应写回时统一保存会话，
 * 避免运行时与控制器双写覆盖。通过 {@code AgentRequest.variables} 传递，不改变核心契约。</p>
 */
public final class DialogueExchange {

    public static final String VARIABLE_KEY = "dialogueExchange";

    private DialogueSlots slots;

    public DialogueExchange(DialogueSlots slots) {
        this.slots = slots == null ? DialogueSlots.empty() : slots;
    }

    public DialogueSlots slots() {
        return slots;
    }

    public void updateSlots(DialogueSlots next) {
        if (next != null) {
            this.slots = next;
        }
    }
}

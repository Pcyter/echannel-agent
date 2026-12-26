package com.nxch.agent.runtime.rdmp;

/**
 * 单次对话请求的状态交换通道。
 *
 * <p>控制器在调用运行时之前创建，运行时只更新槽位、意图与待续跑轮次快照，
 * 控制器在响应写回时统一保存会话，避免运行时与控制器双写覆盖。
 * 通过 {@code AgentRequest.variables} 传递，不改变核心契约。</p>
 */
public final class DialogueExchange {

    public static final String VARIABLE_KEY = "dialogueExchange";

    private DialogueSlots slots;
    private DialogueIntent intent;
    private PendingTurn pendingTurn;

    public DialogueExchange(DialogueSlots slots) {
        this(slots, DialogueIntent.empty(), null);
    }

    public DialogueExchange(DialogueSlots slots, DialogueIntent intent, PendingTurn pendingTurn) {
        this.slots = slots == null ? DialogueSlots.empty() : slots;
        this.intent = intent == null ? DialogueIntent.empty() : intent;
        this.pendingTurn = pendingTurn;
    }

    public DialogueSlots slots() {
        return slots;
    }

    public void updateSlots(DialogueSlots next) {
        if (next != null) {
            this.slots = next;
        }
    }

    public DialogueIntent intent() {
        return intent;
    }

    public void updateIntent(DialogueIntent next) {
        if (next != null) {
            this.intent = next;
        }
    }

    public PendingTurn pendingTurn() {
        return pendingTurn;
    }

    public void updatePendingTurn(PendingTurn next) {
        this.pendingTurn = next;
    }
}

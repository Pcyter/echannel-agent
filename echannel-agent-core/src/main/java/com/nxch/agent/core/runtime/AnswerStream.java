package com.nxch.agent.core.runtime;

/**
 * 流式对话的正文增量回调：{@link #delta(String)} 追加助手最终正文片段，
 * {@link #reset()} 丢弃本轮已显示的过渡文本（例如模型先输出文字后转为工具调用）。
 */
public interface AnswerStream {

    void delta(String text);

    void reset();

    /** 空实现：同步链路与不关心正文增量的调用方使用。 */
    AnswerStream NONE = new AnswerStream() {
        @Override
        public void delta(String text) {
            // 不消费正文增量
        }

        @Override
        public void reset() {
            // 不消费正文增量
        }
    };
}

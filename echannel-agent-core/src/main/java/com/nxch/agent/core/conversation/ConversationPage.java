package com.nxch.agent.core.conversation;

import java.util.List;

/**
 * 一页历史会话。
 *
 * @param items     按最近活跃倒序排列的会话摘要
 * @param available 历史存储是否可用；false 时 items 为空，界面只提示不报错
 * @param nextBefore 下一页游标（上一页最后一条的 updatedAt）；没有更多时为空
 */
public record ConversationPage(
        List<ConversationSummary> items,
        boolean available,
        Long nextBefore
) {

    public ConversationPage {
        items = items == null ? List.of() : List.copyOf(items);
    }

    public static ConversationPage unavailable() {
        return new ConversationPage(List.of(), false, null);
    }
}

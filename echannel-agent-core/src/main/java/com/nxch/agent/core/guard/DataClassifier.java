package com.nxch.agent.core.guard;

public interface DataClassifier {

    DataClass classify(String content);

    /**
     * 快速布尔判定，用于需要短路的高频路径。
     */
    default boolean isBlocked(String content) {
        return classify(content) == DataClass.L2;
    }
}

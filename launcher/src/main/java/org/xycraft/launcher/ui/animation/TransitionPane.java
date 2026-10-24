package org.xycraft.launcher.ui.animation;

import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.util.Duration;

/**
 * 内容过渡容器，对标 HMCL 的 {@code animation/TransitionPane}：
 * 同一时刻至多保留新旧两个子节点，动画结束后清理旧节点。
 */
public final class TransitionPane extends StackPane {

    private boolean switching;

    public TransitionPane() {
        getStyleClass().add("transition-pane");
    }

    /**
     * 切换到新内容。
     *
     * @param content  新内容节点
     * @param producer 过渡动画
     * @param duration 动画时长
     */
    public void setContent(Node content, ContainerAnimations.AnimationProducer producer,
                           Duration duration) {
        if (switching) {
            // 上一次过渡尚未结束时，直接覆盖，避免容器内节点堆积。
            getChildren().setAll(content);
            switching = false;
            return;
        }
        Node previous = getChildren().isEmpty() ? null : getChildren().get(getChildren().size() - 1);
        if (previous == content) {
            return;
        }
        switching = true;
        producer.animate(this, content, previous, duration);
        if (duration == null || duration.isUnknown() || duration.lessThanOrEqualTo(Duration.ZERO)) {
            switching = false;
        } else {
            javafx.animation.PauseTransition settle = new javafx.animation.PauseTransition(duration);
            settle.setOnFinished(event -> switching = false);
            settle.play();
        }
    }
}

package org.xycraft.launcher.ui.page;

import javafx.scene.layout.Region;

/**
 * 内容区页面契约。
 *
 * <p>页面本身就是一个 {@link Region}，由外壳挂载到内容容器；
 * {@link #onShow()} 在首次显示时触发，{@link #refresh()} 在每次切入时触发。
 */
public interface LauncherPage {

    /** 页面根节点（同一页面实例始终返回同一个节点）。 */
    Region view();

    /** 页面首次显示时调用，用于启动一次性动效。 */
    default void onShow() {
    }

    /** 页面每次切入时调用，用于从磁盘/上下文重新读取数据。 */
    default void refresh() {
    }
}

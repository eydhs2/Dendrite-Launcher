package org.xycraft.launcher.ui;

/**
 * 页面可用的外壳能力：跨页导航与外壳信息刷新。
 *
 * <p>页面只依赖该接口，不直接引用 {@link MainShell}，避免循环耦合。
 */
public interface LauncherShell {

    /**
     * 切换到指定导航项。
     *
     * @param sectionId 目标导航项 id，不存在时忽略
     */
    void showSection(String sectionId);

    /** 刷新外壳中随设置变化的信息（如侧边栏底部内存摘要）。 */
    void refreshChrome();
}

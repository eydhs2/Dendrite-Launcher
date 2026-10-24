package org.xycraft.launcher.ui;

import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.TranslateTransition;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.page.LauncherPage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 主窗口外壳：左侧导航栏 + 右侧内容区。
 *
 * <p>布局参考 HMCL 的「持久侧边栏 + 单内容区」结构：
 * <ul>
 *     <li>侧边栏：品牌区、导航项、底部内存摘要；</li>
 *     <li>内容区：页头（标题/副标题/版本胶囊）+ 页面容器；</li>
 *     <li>页面切换带淡出→淡入+上移动画，页面实例按导航项懒加载并缓存。</li>
 * </ul>
 */
public final class MainShell extends BorderPane implements LauncherShell {

    private static final Logger LOG = LoggerFactory.getLogger(MainShell.class);

    private static final double SIDEBAR_WIDTH = 214.0d;
    private static final Duration PAGE_FADE_OUT = Duration.millis(110);
    private static final Duration PAGE_FADE_IN = Duration.millis(220);

    private final LauncherContext context;
    private final List<AppSection> sections = AppSection.defaults();
    private final Map<String, NavItem> navItems = new LinkedHashMap<>();
    private final Map<String, LauncherPage> pages = new LinkedHashMap<>();
    private final StackPane pageHost = new StackPane();
    private final Label pageTitle = new Label();
    private final Label pageSubtitle = new Label();
    private final Label memorySummary = new Label();

    private String activeSectionId;

    public MainShell(LauncherContext context) {
        this.context = context;
        getStyleClass().add("app-shell");
        setLeft(buildSidebar());
        setCenter(buildContent());
        refreshChrome();
        if (!sections.isEmpty()) {
            showSection(sections.get(0).id());
        }
    }

    @Override
    public void showSection(String sectionId) {
        if (sectionId == null || sectionId.equals(activeSectionId)) {
            return;
        }
        AppSection section = sections.stream()
                .filter(candidate -> candidate.id().equals(sectionId))
                .findFirst()
                .orElse(null);
        if (section == null) {
            LOG.warn("忽略未知导航项: {}", sectionId);
            return;
        }

        LauncherPage page = pages.computeIfAbsent(sectionId, key -> {
            LauncherPage created = section.pageFactory().apply(context, this);
            LOG.debug("创建页面: {}", key);
            return created;
        });
        Region view = page.view();

        navItems.forEach((id, item) -> item.setSelected(id.equals(sectionId)));
        pageTitle.setText(section.title());
        pageSubtitle.setText(section.subtitle());
        activeSectionId = sectionId;

        Node previous = pageHost.getChildren().isEmpty() ? null : pageHost.getChildren().get(0);
        if (previous == null) {
            pageHost.getChildren().setAll(view);
            playEnterAnimation(view);
        } else if (previous != view) {
            FadeTransition fadeOut = new FadeTransition(PAGE_FADE_OUT, previous);
            fadeOut.setFromValue(1.0d);
            fadeOut.setToValue(0.0d);
            fadeOut.setOnFinished(event -> {
                pageHost.getChildren().setAll(view);
                playEnterAnimation(view);
            });
            fadeOut.play();
        }

        page.onShow();
        page.refresh();
    }

    @Override
    public void refreshChrome() {
        memorySummary.setText("内存 %s / %s MiB".formatted(
                context.effectiveMinHeapMb(), context.effectiveMaxHeapMb()));
        memorySummary.setTooltip(new javafx.scene.control.Tooltip(
                "物理内存 " + context.systemInfo().physicalMemoryDisplay()
                        + "，JVM 参数 " + context.memoryArgumentsPreview()));
    }

    private Node buildSidebar() {
        VBox brand = buildBrand();

        VBox navBox = new VBox(2.0d);
        navBox.getStyleClass().add("nav-box");
        for (AppSection section : sections) {
            NavItem item = new NavItem(section, () -> showSection(section.id()));
            navItems.put(section.id(), item);
            navBox.getChildren().add(item);
        }

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);

        memorySummary.getStyleClass().add("sidebar-footer-value");
        Label footerCaption = new Label("当前堆配置");
        footerCaption.getStyleClass().add("sidebar-footer-caption");
        VBox footer = new VBox(2.0d, footerCaption, memorySummary);
        footer.getStyleClass().add("sidebar-footer");

        VBox sidebar = new VBox(14.0d, brand, navBox, spacer, footer);
        sidebar.getStyleClass().add("sidebar");
        sidebar.setPrefWidth(SIDEBAR_WIDTH);
        sidebar.setMinWidth(SIDEBAR_WIDTH);
        sidebar.setMaxWidth(SIDEBAR_WIDTH);
        return sidebar;
    }

    private VBox buildBrand() {
        Label mark = new Label("XY");
        mark.getStyleClass().add("brand-mark");
        StackPane markHolder = new StackPane(mark);
        markHolder.getStyleClass().add("brand-mark-holder");

        Label name = new Label(LauncherEnv.APP_NAME);
        name.getStyleClass().add("brand-name");
        Label version = new Label("v" + LauncherEnv.APP_VERSION);
        version.getStyleClass().add("brand-version");
        VBox texts = new VBox(1.0d, name, version);
        texts.setAlignment(Pos.CENTER_LEFT);

        HBox brand = new HBox(10.0d, markHolder, texts);
        brand.setAlignment(Pos.CENTER_LEFT);
        brand.getStyleClass().add("brand");

        return new VBox(brand);
    }

    private Node buildContent() {
        pageTitle.getStyleClass().add("page-title");
        pageSubtitle.getStyleClass().add("page-subtitle");
        VBox titleBox = new VBox(2.0d, pageTitle, pageSubtitle);
        titleBox.setAlignment(Pos.CENTER_LEFT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Label edition = new Label(LauncherEnv.isPortable() ? "便携模式" : "标准模式");
        edition.getStyleClass().add("chip");

        HBox header = new HBox(12.0d, titleBox, spacer, edition);
        header.setAlignment(Pos.CENTER_LEFT);
        header.getStyleClass().add("content-header");

        pageHost.getStyleClass().add("page-host");

        VBox content = new VBox(header, pageHost);
        VBox.setVgrow(pageHost, Priority.ALWAYS);
        content.getStyleClass().add("content-root");
        return content;
    }

    private void playEnterAnimation(Node node) {
        node.setOpacity(0.0d);
        node.setTranslateY(10.0d);
        FadeTransition fadeIn = new FadeTransition(PAGE_FADE_IN, node);
        fadeIn.setToValue(1.0d);
        TranslateTransition slideUp = new TranslateTransition(PAGE_FADE_IN, node);
        slideUp.setToY(0.0d);
        new ParallelTransition(fadeIn, slideUp).play();
    }
}

/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/main/SettingsPage.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.main;

import javafx.animation.FadeTransition;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.SpinnerValueFactory;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Window;
import javafx.util.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xycraft.launcher.core.JvmMemoryPlanner;
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.core.LauncherSettings;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.DecoratorPage;
import org.xycraft.launcher.ui.construct.ComponentList;
import org.xycraft.launcher.ui.construct.HintPane;
import org.xycraft.launcher.ui.construct.LineComponent;
import org.xycraft.launcher.util.ShellOpen;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;

/**
 * 设置页：内存分配、Java 可执行文件、数据目录。
 *
 * <p>版式与 HMCL 的 {@code main/SettingsPage} 一致：{@link ComponentList} 分组卡片 +
 * {@link LineComponent} 行（左侧标题/说明，右侧操作控件），底部保存按钮。
 */
public final class SettingsPage extends StackPane implements DecoratorPage {

    private static final Logger LOG = LoggerFactory.getLogger(SettingsPage.class);

    private static final int MAX_HEAP_LIMIT_MB = 65536;

    private final CheckBox autoMemory = new CheckBox("自动");
    private final Spinner<Integer> maxHeapSpinner = new Spinner<>();
    private final Spinner<Integer> minHeapSpinner = new Spinner<>();
    private final TextField javaPathField = new TextField();
    private final Label javaStatus = new Label();
    private final Label memoryPreview = new Label();
    private final Label saveStatus = new Label();

    public SettingsPage() {
        setPadding(new Insets(20));

        configureSpinner(maxHeapSpinner);
        configureSpinner(minHeapSpinner);

        autoMemory.selectedProperty().addListener((observable, oldValue, newValue) -> syncMemoryControls());
        maxHeapSpinner.valueProperty().addListener((observable, oldValue, newValue) -> updateMemoryPreview());
        minHeapSpinner.valueProperty().addListener((observable, oldValue, newValue) -> updateMemoryPreview());

        javaPathField.getStyleClass().add("path-field");
        javaPathField.setPromptText("留空表示由启动器自动探测 JDK");
        javaPathField.setPrefWidth(330.0d);
        javaPathField.textProperty().addListener((observable, oldValue, newValue) -> verifyJavaPath());

        javaStatus.getStyleClass().addAll("subtitle-label", "status-muted");
        memoryPreview.getStyleClass().add("subtitle-label");
        saveStatus.getStyleClass().addAll("subtitle-label", "status-muted");
        saveStatus.setOpacity(0.0d);

        VBox content = new VBox(14.0d,
                memoryList(),
                javaList(),
                dataList(),
                new HintPane(HintPane.Type.INFO,
                        "设置保存在数据目录的 settings.json 中，写入采用临时文件 + 原子替换，异常退出不会损坏配置。"),
                actionBar());
        content.setFillWidth(true);

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("page-scroll");

        getChildren().setAll(scroll);
        refresh();
    }

    @Override
    public Region root() {
        return this;
    }

    @Override
    public String title() {
        return "设置";
    }

    @Override
    public void refresh() {
        LauncherContext context = Controllers.getContext();
        LauncherSettings settings = context.settings();

        autoMemory.setSelected(settings.isAutoMemory());
        setSpinnerValue(maxHeapSpinner, settings.getMaxMemoryMb());
        setSpinnerValue(minHeapSpinner, settings.getMinMemoryMb());
        javaPathField.setText(settings.getJavaPath());
        syncMemoryControls();
        verifyJavaPath();
    }

    // ------------------------------------------------------------------ 分组

    private Node memoryList() {
        LineComponent auto = new LineComponent("自动分配堆大小",
                "取物理内存的一半，下限 512 MiB、上限 12288 MiB，并按 256 MiB 对齐");
        auto.setTrailing(autoMemory);

        LineComponent max = new LineComponent("堆上限（-Xmx）", "Minecraft 可用堆内存的最大值");
        max.setTrailing(withUnit(maxHeapSpinner, "MiB"));

        LineComponent min = new LineComponent("堆初值（-Xms）", "与上限一致可减少运行期扩堆造成的卡顿");
        min.setTrailing(withUnit(minHeapSpinner, "MiB"));

        LineComponent preview = new LineComponent("生效参数", "当前配置换算出的 JVM 参数");
        preview.setTrailing(memoryPreview);

        return new ComponentList("内存分配").addAll(auto, max, min, preview);
    }

    private Node javaList() {
        Button browse = new Button("浏览…");
        browse.getStyleClass().add("flat-button");
        browse.setOnAction(event -> chooseJavaExecutable());

        Button useCurrent = new Button("使用当前 JVM");
        useCurrent.getStyleClass().add("flat-button");
        useCurrent.setOnAction(event -> javaPathField.setText(
                Controllers.getContext().systemInfo().javaHome()));

        HBox controls = new HBox(6.0d, javaPathField, browse, useCurrent);
        controls.setAlignment(Pos.CENTER_LEFT);

        LineComponent path = new LineComponent("Java 可执行文件", "可填 java.exe、bin 目录或 JDK 根目录");
        path.setTrailing(controls);

        LineComponent status = new LineComponent("探测状态", "游戏与安装器都将使用该 JDK 启动");
        status.setTrailing(javaStatus);

        return new ComponentList("Java 运行环境").addAll(path, status);
    }

    private Node dataList() {
        ComponentList list = new ComponentList("数据目录");

        LineComponent home = new LineComponent("数据根目录",
                LauncherEnv.home() + (LauncherEnv.isPortable() ? "（便携模式）" : "（标准模式）"));
        Button openHome = new Button("打开");
        openHome.getStyleClass().add("flat-button");
        openHome.setOnAction(event -> ShellOpen.openDirectory(LauncherEnv.home()));
        home.setTrailing(openHome);

        LineComponent instances = new LineComponent("实例目录", LauncherEnv.instancesDir().toString());
        Button openInstances = new Button("打开");
        openInstances.getStyleClass().add("flat-button");
        openInstances.setOnAction(event -> ShellOpen.openDirectory(LauncherEnv.instancesDir()));
        instances.setTrailing(openInstances);

        LineComponent logs = new LineComponent("日志目录", LauncherEnv.logsDir().toString());
        Button openLogs = new Button("打开");
        openLogs.getStyleClass().add("flat-button");
        openLogs.setOnAction(event -> ShellOpen.openDirectory(LauncherEnv.logsDir()));
        logs.setTrailing(openLogs);

        return list.addAll(home, instances, logs);
    }

    private Node actionBar() {
        Button save = new Button("保存设置");
        save.setOnAction(event -> saveSettings());

        Button reset = new Button("恢复自动分配");
        reset.getStyleClass().add("flat-button");
        reset.setOnAction(event -> {
            autoMemory.setSelected(true);
            setSpinnerValue(maxHeapSpinner, Controllers.getContext().recommendedMaxHeapMb());
            setSpinnerValue(minHeapSpinner, Controllers.getContext().recommendedMinHeapMb());
            syncMemoryControls();
        });

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox bar = new HBox(10.0d, save, reset, spacer, saveStatus);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(2, 2, 12, 2));
        return bar;
    }

    // ------------------------------------------------------------------ 行为

    private void saveSettings() {
        commitEditor(maxHeapSpinner);
        commitEditor(minHeapSpinner);

        LauncherSettings settings = Controllers.getContext().settings();
        boolean auto = autoMemory.isSelected();
        settings.setAutoMemory(auto);
        if (!auto) {
            settings.setMaxMemoryMb(currentValue(maxHeapSpinner, settings.getMaxMemoryMb()));
            settings.setMinMemoryMb(currentValue(minHeapSpinner, settings.getMinMemoryMb()));
        }
        settings.setJavaPath(javaPathField.getText());
        try {
            settings.save();
            Controllers.getDecorator().getContentContainer().requestLayout();
            refresh();
            LOG.info("设置已保存: auto={}, xmx={} MiB, xms={} MiB", auto,
                    settings.getMaxMemoryMb(), settings.getMinMemoryMb());
            showSaveStatus("设置已保存", true);
            Controllers.toast("设置已保存");
        } catch (IOException e) {
            LOG.error("设置保存失败", e);
            showSaveStatus("保存失败：" + e.getMessage(), false);
        }
    }

    private void syncMemoryControls() {
        boolean auto = autoMemory.isSelected();
        maxHeapSpinner.setDisable(auto);
        minHeapSpinner.setDisable(auto);
        updateMemoryPreview();
    }

    private void updateMemoryPreview() {
        LauncherContext context = Controllers.getContext();
        int max;
        int min;
        if (autoMemory.isSelected()) {
            max = context.recommendedMaxHeapMb();
            min = context.recommendedMinHeapMb();
        } else {
            max = currentValue(maxHeapSpinner, context.recommendedMaxHeapMb());
            min = Math.min(currentValue(minHeapSpinner, context.recommendedMinHeapMb()), max);
        }
        memoryPreview.setText(String.join(" ", JvmMemoryPlanner.toJvmArguments(min, max)));
    }

    private void verifyJavaPath() {
        String text = javaPathField.getText() == null ? "" : javaPathField.getText().trim();
        if (text.isEmpty()) {
            setStatus(javaStatus, "未指定，将自动探测（优先 JDK 21）", "status-muted");
            return;
        }
        Path path;
        try {
            path = Paths.get(text);
        } catch (InvalidPathException e) {
            setStatus(javaStatus, "路径非法", "status-error");
            return;
        }
        Path executable = resolveJavaExecutable(path);
        if (executable == null) {
            setStatus(javaStatus, "未找到可执行的 java", "status-error");
        } else {
            setStatus(javaStatus, "已识别：" + executable, "status-ok");
        }
    }

    private void chooseJavaExecutable() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择 java 可执行文件");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Java 可执行文件", "java.exe", "java"),
                new FileChooser.ExtensionFilter("所有文件", "*.*"));
        Path initial = Paths.get("C:/Program Files/Java");
        if (Files.isDirectory(initial)) {
            chooser.setInitialDirectory(initial.toFile());
        }
        Window window = getScene() == null ? null : getScene().getWindow();
        File selected = chooser.showOpenDialog(window);
        if (selected != null) {
            javaPathField.setText(selected.getAbsolutePath());
        }
    }

    private void showSaveStatus(String message, boolean success) {
        setStatus(saveStatus, message, success ? "status-ok" : "status-error");
        saveStatus.setOpacity(1.0d);
        FadeTransition fade = new FadeTransition(Duration.seconds(2.2d), saveStatus);
        fade.setDelay(Duration.seconds(2.0d));
        fade.setFromValue(1.0d);
        fade.setToValue(0.0d);
        fade.play();
    }

    private static void setStatus(Label label, String message, String styleClass) {
        label.setText(message);
        label.getStyleClass().removeAll("status-ok", "status-error", "status-muted");
        label.getStyleClass().add(styleClass);
    }

    private void configureSpinner(Spinner<Integer> spinner) {
        int initial = Controllers.getContext().recommendedMaxHeapMb();
        SpinnerValueFactory.IntegerSpinnerValueFactory factory =
                new SpinnerValueFactory.IntegerSpinnerValueFactory(
                        JvmMemoryPlanner.MIN_HEAP_MB, MAX_HEAP_LIMIT_MB, initial, JvmMemoryPlanner.STEP_MB);
        spinner.setValueFactory(factory);
        spinner.setEditable(true);
        spinner.setPrefWidth(120.0d);
    }

    private static Node withUnit(Spinner<Integer> spinner, String unit) {
        Label unitLabel = new Label(unit);
        unitLabel.getStyleClass().add("subtitle-label");
        HBox box = new HBox(6.0d, spinner, unitLabel);
        box.setAlignment(Pos.CENTER_RIGHT);
        return box;
    }

    private static void setSpinnerValue(Spinner<Integer> spinner, int value) {
        SpinnerValueFactory<Integer> factory = spinner.getValueFactory();
        if (factory != null) {
            factory.setValue(Math.max(JvmMemoryPlanner.MIN_HEAP_MB, Math.min(value, MAX_HEAP_LIMIT_MB)));
        }
    }

    private static int currentValue(Spinner<Integer> spinner, int fallback) {
        Integer value = spinner.getValue();
        return value == null || value <= 0 ? fallback : value;
    }

    private static void commitEditor(Spinner<Integer> spinner) {
        try {
            Integer parsed = spinner.getValueFactory().getConverter().fromString(spinner.getEditor().getText());
            if (parsed != null) {
                spinner.getValueFactory().setValue(parsed);
                spinner.getEditor().setText(String.valueOf(parsed));
            }
        } catch (RuntimeException ignored) {
            // 输入非法时保留上一个合法值。
        }
    }

    private static Path resolveJavaExecutable(Path candidate) {
        if (candidate == null) {
            return null;
        }
        String executableName = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")
                ? "java.exe" : "java";
        Path[] candidates = {
                candidate,
                candidate.resolve(executableName),
                candidate.resolve("bin").resolve(executableName)
        };
        for (Path path : candidates) {
            if (Files.isRegularFile(path)
                    && path.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("java")) {
                return path.toAbsolutePath().normalize();
            }
        }
        return null;
    }
}

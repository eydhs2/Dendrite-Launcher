package org.xycraft.launcher.ui.page;

import javafx.animation.FadeTransition;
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
import org.xycraft.launcher.ui.LauncherShell;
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
 * <p>所有改动都在点击「保存设置」后一次性落盘，落盘成功会同步刷新外壳的内存摘要。
 */
public final class SettingsPage extends ScrollPane implements LauncherPage {

    private static final Logger LOG = LoggerFactory.getLogger(SettingsPage.class);

    private static final int MAX_HEAP_LIMIT_MB = 65536;
    private static final Duration SAVE_STATUS_HOLD = Duration.seconds(2.4d);

    private final LauncherContext context;
    private final LauncherShell shell;

    private final VBox page = new VBox(16.0d);
    private final CheckBox autoMemory = new CheckBox("根据物理内存自动分配堆大小（推荐）");
    private final Spinner<Integer> maxHeapSpinner = new Spinner<>();
    private final Spinner<Integer> minHeapSpinner = new Spinner<>();
    private final Label memoryPreview = new Label();
    private final TextField javaPathField = new TextField();
    private final Label javaStatus = new Label();
    private final Label dataDirectory = new Label();
    private final Label saveStatus = new Label();

    public SettingsPage(LauncherContext context, LauncherShell shell) {
        this.context = context;
        this.shell = shell;

        getStyleClass().add("page-scroll");
        setFitToWidth(true);
        setHbarPolicy(ScrollBarPolicy.NEVER);

        configureSpinner(maxHeapSpinner);
        configureSpinner(minHeapSpinner);

        autoMemory.getStyleClass().add("auto-memory-toggle");
        autoMemory.selectedProperty().addListener((observable, oldValue, newValue) -> syncMemoryControls());
        maxHeapSpinner.valueProperty().addListener((observable, oldValue, newValue) -> updateMemoryPreview());
        minHeapSpinner.valueProperty().addListener((observable, oldValue, newValue) -> updateMemoryPreview());
        javaPathField.textProperty().addListener((observable, oldValue, newValue) -> verifyJavaPath());

        page.getStyleClass().add("page");
        page.getChildren().addAll(memorySection(), javaSection(), dataSection(), actionBar());
        setContent(page);

        refresh();
    }

    @Override
    public Region view() {
        return this;
    }

    @Override
    public void refresh() {
        LauncherSettings settings = context.settings();
        autoMemory.setSelected(settings.isAutoMemory());
        setSpinnerValue(maxHeapSpinner, settings.getMaxMemoryMb());
        setSpinnerValue(minHeapSpinner, settings.getMinMemoryMb());
        javaPathField.setText(settings.getJavaPath());
        dataDirectory.setText(LauncherEnv.home().toString());
        syncMemoryControls();
        verifyJavaPath();
    }

    private Node memorySection() {
        HBox maxRow = spinnerRow("堆上限（-Xmx）", maxHeapSpinner, "MiB");
        HBox minRow = spinnerRow("堆初值（-Xms）", minHeapSpinner, "MiB");
        memoryPreview.getStyleClass().add("card-hint");
        memoryPreview.setWrapText(true);

        VBox card = new VBox(10.0d,
                cardHeader("内存分配", "自动策略取物理内存的一半，下限 512 MiB、上限 12288 MiB，并按 256 MiB 对齐"),
                autoMemory, maxRow, minRow, memoryPreview);
        card.getStyleClass().add("card");
        return card;
    }

    private Node javaSection() {
        javaPathField.setPromptText("留空表示由启动器自动探测可用的 JDK");
        javaPathField.getStyleClass().add("path-field");
        HBox.setHgrow(javaPathField, Priority.ALWAYS);
        javaPathField.setMaxWidth(Double.MAX_VALUE);

        Button browse = new Button("浏览…");
        browse.getStyleClass().add("ghost-button");
        browse.setOnAction(event -> chooseJavaExecutable());

        Button useDetected = new Button("填入当前 JVM");
        useDetected.getStyleClass().add("ghost-button");
        useDetected.setOnAction(event -> javaPathField.setText(context.systemInfo().javaHome()));

        HBox pathRow = new HBox(8.0d, javaPathField, browse, useDetected);
        pathRow.setAlignment(Pos.CENTER_LEFT);

        javaStatus.getStyleClass().addAll("status-text", "status-muted");

        VBox card = new VBox(10.0d,
                cardHeader("Java 运行环境", "游戏与安装器将使用该 JDK 启动；路径可指向 java.exe 或其所在目录"),
                pathRow, javaStatus);
        card.getStyleClass().add("card");
        return card;
    }

    private Node dataSection() {
        dataDirectory.getStyleClass().add("info-value");
        dataDirectory.setWrapText(true);

        Button openHome = new Button("打开数据目录");
        openHome.getStyleClass().add("ghost-button");
        openHome.setOnAction(event -> ShellOpen.openDirectory(LauncherEnv.home()));

        Button openInstances = new Button("打开实例目录");
        openInstances.getStyleClass().add("ghost-button");
        openInstances.setOnAction(event -> ShellOpen.openDirectory(LauncherEnv.instancesDir()));

        Button openLogs = new Button("打开日志目录");
        openLogs.getStyleClass().add("ghost-button");
        openLogs.setOnAction(event -> ShellOpen.openDirectory(LauncherEnv.logsDir()));

        HBox actions = new HBox(8.0d, openHome, openInstances, openLogs);
        actions.setAlignment(Pos.CENTER_LEFT);

        HBox pathRow = new HBox(12.0d, labeledCell("数据根目录"), dataDirectory);
        pathRow.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(dataDirectory, Priority.ALWAYS);
        dataDirectory.setMaxWidth(Double.MAX_VALUE);

        VBox card = new VBox(10.0d,
                cardHeader("数据目录", (LauncherEnv.isPortable() ? "便携模式：" : "标准模式：") + "设置、实例与资源均存放于此"),
                pathRow, actions);
        card.getStyleClass().add("card");
        return card;
    }

    private Node actionBar() {
        Button save = new Button("保存设置");
        save.getStyleClass().add("primary-button");
        save.setOnAction(event -> saveSettings());

        Button reset = new Button("恢复自动分配");
        reset.getStyleClass().add("ghost-button");
        reset.setOnAction(event -> {
            autoMemory.setSelected(true);
            setSpinnerValue(maxHeapSpinner, context.recommendedMaxHeapMb());
            setSpinnerValue(minHeapSpinner, context.recommendedMinHeapMb());
            syncMemoryControls();
        });

        saveStatus.getStyleClass().addAll("status-text", "status-muted");
        saveStatus.setOpacity(0.0d);

        HBox bar = new HBox(10.0d, save, reset, saveStatus);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.getStyleClass().add("action-bar");
        return bar;
    }

    private void saveSettings() {
        commitEditor(maxHeapSpinner);
        commitEditor(minHeapSpinner);

        LauncherSettings settings = context.settings();
        boolean auto = autoMemory.isSelected();
        settings.setAutoMemory(auto);
        if (!auto) {
            settings.setMaxMemoryMb(currentValue(maxHeapSpinner, settings.getMaxMemoryMb()));
            settings.setMinMemoryMb(currentValue(minHeapSpinner, settings.getMinMemoryMb()));
        }
        settings.setJavaPath(javaPathField.getText());
        try {
            settings.save();
            shell.refreshChrome();
            refresh();
            LOG.info("设置已保存: auto={}, xmx={} MiB, xms={} MiB, java={}",
                    auto, settings.getMaxMemoryMb(), settings.getMinMemoryMb(), settings.getJavaPath());
            showSaveStatus("设置已保存", true);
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
        int max;
        int min;
        if (autoMemory.isSelected()) {
            max = context.recommendedMaxHeapMb();
            min = context.recommendedMinHeapMb();
        } else {
            max = currentValue(maxHeapSpinner, context.recommendedMaxHeapMb());
            min = Math.min(currentValue(minHeapSpinner, context.recommendedMinHeapMb()), max);
        }
        memoryPreview.setText("生效参数：%s　（%s）".formatted(
                String.join(" ", JvmMemoryPlanner.toJvmArguments(min, max)),
                autoMemory.isSelected() ? "自动" : "手动"));
    }

    private void verifyJavaPath() {
        String text = javaPathField.getText() == null ? "" : javaPathField.getText().trim();
        if (text.isEmpty()) {
            setStatus(javaStatus, "未指定，启动器将自动探测 JDK（优先 JDK 21）", "status-muted");
            return;
        }
        Path path;
        try {
            path = Paths.get(text);
        } catch (InvalidPathException e) {
            setStatus(javaStatus, "路径非法：" + text, "status-error");
            return;
        }
        Path executable = resolveJavaExecutable(path);
        if (executable == null) {
            setStatus(javaStatus, "未找到可执行的 java：" + text, "status-error");
            return;
        }
        setStatus(javaStatus, "已识别 Java：" + executable, "status-ok");
    }

    private void chooseJavaExecutable() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("选择 java 可执行文件");
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter("Java 可执行文件", "java.exe", "java"),
                new FileChooser.ExtensionFilter("所有文件", "*.*"));
        Path current = resolveJavaExecutable(pathFromField());
        Path initial = current != null ? current.getParent() : Paths.get("C:/Program Files/Java");
        if (initial != null && Files.isDirectory(initial)) {
            chooser.setInitialDirectory(initial.toFile());
        }
        Window window = getScene() == null ? null : getScene().getWindow();
        File selected = chooser.showOpenDialog(window);
        if (selected != null) {
            javaPathField.setText(selected.getAbsolutePath());
        }
    }

    private Path pathFromField() {
        String text = javaPathField.getText();
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Paths.get(text.trim());
        } catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * 将用户输入（java.exe 文件、bin 目录或 JDK 根目录）规范化为 java 可执行文件路径。
     *
     * @return 可执行文件路径，无法定位时返回 {@code null}
     */
    private static Path resolveJavaExecutable(Path candidate) {
        if (candidate == null) {
            return null;
        }
        String executableName = isWindows() ? "java.exe" : "java";
        Path[] candidates = {
                candidate,
                candidate.resolve(executableName),
                candidate.resolve("bin").resolve(executableName)
        };
        for (Path path : candidates) {
            if (Files.isRegularFile(path) && path.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("java")) {
                return path.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private void showSaveStatus(String message, boolean success) {
        setStatus(saveStatus, message, success ? "status-ok" : "status-error");
        saveStatus.setOpacity(1.0d);
        FadeTransition fade = new FadeTransition(SAVE_STATUS_HOLD, saveStatus);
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
        SpinnerValueFactory.IntegerSpinnerValueFactory factory =
                new SpinnerValueFactory.IntegerSpinnerValueFactory(
                        JvmMemoryPlanner.MIN_HEAP_MB, MAX_HEAP_LIMIT_MB,
                        context.recommendedMaxHeapMb(), JvmMemoryPlanner.STEP_MB);
        spinner.setValueFactory(factory);
        spinner.setEditable(true);
        spinner.setPrefWidth(132.0d);
        spinner.getStyleClass().add("memory-spinner");
    }

    private static void setSpinnerValue(Spinner<Integer> spinner, int value) {
        SpinnerValueFactory<Integer> factory = spinner.getValueFactory();
        if (factory == null) {
            return;
        }
        int clamped = Math.max(JvmMemoryPlanner.MIN_HEAP_MB, Math.min(value, MAX_HEAP_LIMIT_MB));
        factory.setValue(clamped);
    }

    private static int currentValue(Spinner<Integer> spinner, int fallback) {
        Integer value = spinner.getValue();
        return value == null || value <= 0 ? fallback : value;
    }

    /** 让手动输入但未失焦的文本立即写入 Spinner。 */
    private static void commitEditor(Spinner<Integer> spinner) {
        try {
            Integer parsed = spinner.getValueFactory().getConverter().fromString(spinner.getEditor().getText());
            if (parsed != null) {
                spinner.getValueFactory().setValue(parsed);
                spinner.getEditor().setText(String.valueOf(parsed));
            }
        } catch (RuntimeException ignored) {
            // 输入非法时保留上一个合法值，交由 setSpinnerValue 兜底。
        }
    }

    private static HBox spinnerRow(String label, Spinner<Integer> spinner, String unit) {
        Label unitLabel = new Label(unit);
        unitLabel.getStyleClass().add("unit-label");
        HBox row = new HBox(10.0d, labeledCell(label), spinner, unitLabel);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("field-row");
        return row;
    }

    private static Label labeledCell(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("field-label");
        label.setMinWidth(112.0d);
        return label;
    }

    private static VBox cardHeader(String title, String subtitle) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("card-title");
        Label subtitleLabel = new Label(subtitle);
        subtitleLabel.getStyleClass().add("card-subtitle");
        subtitleLabel.setWrapText(true);
        VBox header = new VBox(1.0d, titleLabel, subtitleLabel);
        header.getStyleClass().add("card-header");
        return header;
    }
}

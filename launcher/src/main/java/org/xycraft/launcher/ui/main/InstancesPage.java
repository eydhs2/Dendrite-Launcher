/*
 * XYCraft Launcher
 * Copyright (C) 2026 XYCraft Contributors
 *
 * 本文件的界面实现参考并移植自 Hello Minecraft! Launcher (HMCL)：
 *   ui/instances/GameListPage.java
 *   Copyright (C) 2020-2026 huangyuhui <huanghongxun2008@126.com> and contributors
 *   https://github.com/HMCL-dev/HMCL
 *   Licensed under GNU General Public License v3.0
 *
 * 本项目以 GNU Affero General Public License v3.0 发布；
 * 依据 AGPLv3 第 13 条与 GPLv3 的兼容性，上述来源部分继续受 GPLv3 约束。
 * 详见项目根目录 NOTICE。
 */
package org.xycraft.launcher.ui.main;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.DecoratorPage;
import org.xycraft.launcher.ui.Svg;
import org.xycraft.launcher.ui.construct.HintPane;
import org.xycraft.launcher.ui.construct.TwoLineListItem;
import org.xycraft.launcher.util.ShellOpen;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * 实例管理页：扫描数据目录下的本地实例并展示，对标 HMCL 的实例列表页。
 *
 * <p>实例目录约定：{@code <数据目录>/instances/<实例名>/}，若其中存在 {@code instance.json}
 * 则读取 {@code name / minecraftVersion / loader} 字段（模块 1 定义完整 schema）。
 */
public final class InstancesPage extends StackPane implements DecoratorPage {

    private static final Logger LOG = LoggerFactory.getLogger(InstancesPage.class);

    private final VBox list = new VBox(10.0d);
    private final Label summary = new Label();

    public InstancesPage() {
        setPadding(new Insets(20));

        summary.getStyleClass().add("subtitle-label");

        Button openDirectory = new Button("打开实例目录");
        openDirectory.getStyleClass().add("flat-button");
        openDirectory.setOnAction(event -> openInstancesDirectory());

        Button refreshButton = new Button("刷新");
        refreshButton.getStyleClass().add("flat-button");
        refreshButton.setOnAction(event -> refresh());

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox toolbar = new HBox(8.0d, summary, spacer, refreshButton, openDirectory);
        toolbar.setAlignment(Pos.CENTER_LEFT);

        VBox content = new VBox(14.0d, toolbar, list);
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
        return "实例管理";
    }

    @Override
    public boolean refreshable() {
        return true;
    }

    @Override
    public void refresh() {
        Path instancesDirectory = LauncherEnv.instancesDir();
        List<Path> directories = new ArrayList<>();
        List<Node> rows = new ArrayList<>();

        try (Stream<Path> stream = Files.list(instancesDirectory)) {
            stream.filter(Files::isDirectory).forEach(directories::add);
        } catch (IOException e) {
            LOG.warn("读取实例目录失败: {}", instancesDirectory, e);
            rows.add(new HintPane(HintPane.Type.ERROR, "无法读取实例目录：" + e.getMessage()));
        }

        directories.sort(Comparator.comparing(path -> path.getFileName().toString().toLowerCase(Locale.ROOT)));
        for (Path directory : directories) {
            rows.add(instanceRow(directory));
        }
        if (rows.isEmpty()) {
            rows.add(emptyState());
        }

        list.getChildren().setAll(rows);
        summary.setText("共 %d 个实例 · %s".formatted(directories.size(), instancesDirectory));
    }

    // ------------------------------------------------------------------ 行

    private Node instanceRow(Path directory) {
        InstanceMeta meta = readMeta(directory);

        Label iconLabel = new Label(meta.name().substring(0, 1).toUpperCase(Locale.ROOT));
        iconLabel.getStyleClass().add("instance-icon-label");
        StackPane icon = new StackPane(iconLabel);
        icon.getStyleClass().add("instance-icon");
        icon.setMinSize(44, 44);
        icon.setPrefSize(44, 44);
        icon.setMaxSize(44, 44);

        TwoLineListItem text = new TwoLineListItem();
        text.setTitle(meta.name());
        text.setSubtitle(meta.describe());
        HBox.setHgrow(text, Priority.ALWAYS);

        Button open = new Button("打开目录");
        open.getStyleClass().add("flat-button");
        open.setOnAction(event -> {
            if (!ShellOpen.openDirectory(directory)) {
                Controllers.toast("无法打开目录：" + directory);
            }
        });

        HBox row = new HBox(14.0d, icon, text, open);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("card");
        return row;
    }

    private Node emptyState() {
        Button openDirectory = new Button("打开实例目录");
        openDirectory.setOnAction(event -> openInstancesDirectory());

        Button refreshButton = new Button("重新扫描");
        refreshButton.getStyleClass().add("flat-button");
        refreshButton.setOnAction(event -> refresh());

        Label hint = new Label("尚无本地实例。把整合包或版本目录放入实例目录后点击「重新扫描」，"
                + "或在后续版本中使用内置安装器创建实例。");
        hint.setWrapText(true);
        hint.getStyleClass().add("subtitle-label");

        VBox box = new VBox(10.0d,
                new HintPane(HintPane.Type.INFO, "实例目录为空"),
                hint,
                new HBox(8.0d, openDirectory, refreshButton));
        box.getStyleClass().add("card");
        return box;
    }

    private void openInstancesDirectory() {
        if (!ShellOpen.openDirectory(LauncherEnv.instancesDir())) {
            Controllers.toast("无法打开实例目录");
        }
    }

    // ------------------------------------------------------------------ 元数据

    private static InstanceMeta readMeta(Path directory) {
        String name = directory.getFileName().toString();
        String version = "版本未知";
        String loader = "原版";
        boolean initialized = Files.isRegularFile(directory.resolve("instance.json"));

        if (initialized) {
            try (Reader reader = Files.newBufferedReader(directory.resolve("instance.json"), StandardCharsets.UTF_8)) {
                JsonElement element = JsonParser.parseReader(reader);
                if (element.isJsonObject()) {
                    JsonObject object = element.getAsJsonObject();
                    name = readString(object, "name", name);
                    version = readString(object, "minecraftVersion", version);
                    loader = readString(object, "loader", loader);
                }
            } catch (IOException | RuntimeException e) {
                LOG.debug("实例元数据读取失败: {}", directory, e);
                version = "元数据损坏";
            }
        }

        boolean isolated = Files.isDirectory(directory.resolve("mods")) || Files.isDirectory(directory.resolve("config"));
        return new InstanceMeta(name, version, loader, isolated, initialized);
    }

    private static String readString(JsonObject object, String key, String fallback) {
        if (object.has(key) && object.get(key).isJsonPrimitive()) {
            String value = object.get(key).getAsString();
            return value == null || value.isBlank() ? fallback : value;
        }
        return fallback;
    }

    /** 实例列表展示所需的元数据。 */
    private record InstanceMeta(String name, String version, String loader, boolean isolated, boolean initialized) {

        String describe() {
            String base = loader + " · " + version;
            if (!initialized) {
                return base + " · 未初始化（缺少 instance.json）";
            }
            return isolated ? base + " · 已版本隔离" : base + " · 未隔离";
        }
    }
}

package org.xycraft.launcher.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动器用户设置，持久化在数据根目录的 {@code settings.json}。
 *
 * <p>写入采用「临时文件 + 原子替换」，避免进程被强杀时留下半截 JSON。
 */
public final class LauncherSettings {

    public static final int DEFAULT_MAX_MEMORY_MB = 2048;
    public static final int DEFAULT_MIN_MEMORY_MB = JvmMemoryPlanner.MIN_HEAP_MB;

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .serializeNulls()
            .create();

    private boolean autoMemory = true;
    private int minMemoryMb = DEFAULT_MIN_MEMORY_MB;
    private int maxMemoryMb = DEFAULT_MAX_MEMORY_MB;
    private String javaPath = "";
    private List<String> customJvmArgs = new ArrayList<>();

    /**
     * 从磁盘读取设置；文件缺失或损坏时回退到默认值。
     */
    public static LauncherSettings load() {
        Path file = LauncherEnv.settingsFile();
        if (!Files.isRegularFile(file)) {
            return new LauncherSettings();
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            LauncherSettings settings = GSON.fromJson(reader, LauncherSettings.class);
            if (settings == null) {
                return new LauncherSettings();
            }
            settings.normalize();
            return settings;
        } catch (JsonSyntaxException | IOException e) {
            backupBrokenFile(file);
            return new LauncherSettings();
        }
    }

    private static void backupBrokenFile(Path file) {
        try {
            Path backup = file.resolveSibling("settings.json.broken");
            Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // 备份失败不影响启动流程，设置仍会以默认值继续运行。
        }
    }

    /**
     * 落盘当前设置。
     *
     * @throws IOException 写入失败时抛出
     */
    public void save() throws IOException {
        normalize();
        Path file = LauncherEnv.settingsFile();
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling("settings.json.tmp");
        try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
            GSON.toJson(this, writer);
        }
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicFailure) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void normalize() {
        minMemoryMb = clampMemory(minMemoryMb, DEFAULT_MIN_MEMORY_MB);
        maxMemoryMb = clampMemory(maxMemoryMb, DEFAULT_MAX_MEMORY_MB);
        if (minMemoryMb > maxMemoryMb) {
            minMemoryMb = Math.max(DEFAULT_MIN_MEMORY_MB, maxMemoryMb / 2);
        }
        if (javaPath == null) {
            javaPath = "";
        }
        if (customJvmArgs == null) {
            customJvmArgs = new ArrayList<>();
        }
    }

    private static int clampMemory(int value, int fallback) {
        if (value <= 0) {
            return fallback;
        }
        return Math.max(JvmMemoryPlanner.MIN_HEAP_MB, Math.min(value, 128 * 1024));
    }

    public boolean isAutoMemory() {
        return autoMemory;
    }

    public void setAutoMemory(boolean autoMemory) {
        this.autoMemory = autoMemory;
    }

    public int getMinMemoryMb() {
        return minMemoryMb;
    }

    public void setMinMemoryMb(int minMemoryMb) {
        this.minMemoryMb = minMemoryMb;
        normalize();
    }

    public int getMaxMemoryMb() {
        return maxMemoryMb;
    }

    public void setMaxMemoryMb(int maxMemoryMb) {
        this.maxMemoryMb = maxMemoryMb;
        normalize();
    }

    /** 用户指定的 java 可执行文件路径；空串表示由 Java 管家自动探测。 */
    public String getJavaPath() {
        return javaPath;
    }

    public void setJavaPath(String javaPath) {
        this.javaPath = javaPath == null ? "" : javaPath.trim();
    }

    public List<String> getCustomJvmArgs() {
        return customJvmArgs;
    }

    public void setCustomJvmArgs(List<String> customJvmArgs) {
        this.customJvmArgs = customJvmArgs == null ? new ArrayList<>() : new ArrayList<>(customJvmArgs);
    }
}

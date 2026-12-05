package org.dendrite.core.launch;

/**
 * 测试用的"假游戏"进程。
 *
 * <p>用一个真实的子 JVM 充当 Minecraft，用来验证进程管理、日志泵与退出检测，
 * 而不需要显示器、显卡或正版账号。
 *
 * <p>参数（都是系统属性，避免依赖命令行解析）：
 * <ul>
 *   <li>{@code -Dfake.lines=N} 打印多少行</li>
 *   <li>{@code -Dfake.exit=N} 退出码</li>
 *   <li>{@code -Dfake.stderr=true} 是否往 stderr 也写</li>
 * </ul>
 */
public final class FakeGameMain {

    public static void main(String[] args) {
        int lines = Integer.getInteger("fake.lines", 5);
        int exitCode = Integer.getInteger("fake.exit", 0);
        boolean toStderr = Boolean.getBoolean("fake.stderr");

        // 模仿真实 Minecraft 的输出特征，让阶段识别逻辑有机会被触发
        System.out.println("Loading Minecraft 1.20.1 with Fabric Loader 0.19.5");
        System.out.println("Loading 42 mods:");

        for (int i = 0; i < lines; i++) {
            String line = "[main/INFO] tick " + i;
            if (toStderr && i % 100 == 0) {
                System.err.println("[main/ERROR] simulated stderr line " + i);
            }
            System.out.println(line);
        }

        if (exitCode != 0) {
            // 制造一个可被决策树识别的崩溃特征
            System.out.println("java.lang.OutOfMemoryError: Java heap space");
            System.out.println("\tat net.minecraft.client.Minecraft.run(Minecraft.java:900)");
            System.out.println("[main/ERROR] Game crashed!");
        }
        System.out.flush();
        System.exit(exitCode);
    }
}

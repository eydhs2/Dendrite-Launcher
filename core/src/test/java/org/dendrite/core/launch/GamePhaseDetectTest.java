package org.dendrite.core.launch;

import org.dendrite.proto.v1.LaunchPhase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 启动阶段推断的离线回归。
 *
 * <p>重点守两类事实：
 * <ol>
 *   <li>现代版本的同一条规则不能被改坏（快照/原版/加载器的关键行）；</li>
 *   <li>考古版本必须能从**真实日志行**识别出窗口已经建好——这些版本没有主菜单，
 *       不识别的话界面会一直停在"正在启动 JVM"，冒烟也永远等不到 IN_GAME。</li>
 * </ol>
 * 下面用的远古版本日志行都来自 Classic 0.30 的真实运行输出。
 */
class GamePhaseDetectTest {

    private static LaunchPhase phaseOf(String line) {
        GameProcess.PhaseHint hint = GameProcess.classifyPhase(line);
        return hint == null ? null : hint.phase();
    }

    @Test
    void detectsLegacyWindowCreationAsInGame() {
        String line = "Loading current icons for window from: C:\\temp\\minecraft\\assets\\virtual\\pre-1.6\\icons\\icon_16x16.png";
        assertEquals(LaunchPhase.LAUNCH_PHASE_IN_GAME, phaseOf(line));
    }

    @Test
    void detectsLaunchWrapperStagesInOrder() {
        assertEquals(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING,
                phaseOf("信息: Using tweak class name net.minecraft.launchwrapper.AlphaVanillaTweaker"));
        assertEquals(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING, phaseOf("信息: Launching wrapped minecraft"));
        assertEquals(LaunchPhase.LAUNCH_PHASE_MODS_LOADING,
                phaseOf("Found likely Minecraft candidate: private com.mojang.minecraft.l com.mojang.minecraft.MinecraftApplet.minecraft"));
    }

    @Test
    void keepsModernVersionRules() {
        assertEquals(LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING, phaseOf("[Client thread/INFO] Loading Minecraft 1.21.1"));
        assertEquals(LaunchPhase.LAUNCH_PHASE_MODS_LOADING, phaseOf("Loading 42 mods"));
        assertEquals(LaunchPhase.LAUNCH_PHASE_GAME_WINDOW_OPENED, phaseOf("LWJGL Version: 3.3.3"));
        assertEquals(LaunchPhase.LAUNCH_PHASE_IN_GAME, phaseOf("[Render thread/INFO] Sound engine started"));
        assertEquals(LaunchPhase.LAUNCH_PHASE_IN_GAME, phaseOf("Starting integrated minecraft server version 1.21.1"));
    }

    @Test
    void unrelatedLinesYieldNothing() {
        assertNull(phaseOf(""));
        assertNull(phaseOf(null));
        assertNull(phaseOf("Setting user: Player"));
        assertNull(phaseOf("警告: Found unknown Windows version: Windows 11"));
    }

    @Test
    void phaseNumbersAreChronologicalSoProgressNeverGoesBackwards() {
        // detectPhase 用编号单调递增来防止阶段回退，这里把顺序钉住
        assertEquals(1, LaunchPhase.LAUNCH_PHASE_PREPARING.getNumber());
        assertEquals(2, LaunchPhase.LAUNCH_PHASE_JVM_LAUNCHING.getNumber());
        assertEquals(3, LaunchPhase.LAUNCH_PHASE_MIXIN_LOADING.getNumber());
        assertEquals(4, LaunchPhase.LAUNCH_PHASE_MODS_LOADING.getNumber());
        assertEquals(5, LaunchPhase.LAUNCH_PHASE_GAME_WINDOW_OPENED.getNumber());
        assertEquals(6, LaunchPhase.LAUNCH_PHASE_IN_GAME.getNumber());
        assertEquals(7, LaunchPhase.LAUNCH_PHASE_EXITING.getNumber());
    }
}

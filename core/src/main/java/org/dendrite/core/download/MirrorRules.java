package org.dendrite.core.download;

import java.util.ArrayList;
import java.util.List;

/**
 * BMCLAPI 镜像规则表与 URL 重写。
 *
 * <p>规则语义：前缀替换、首个匹配优先。这个模型足够表达 Minecraft 生态里全部已知的
 * 镜像重写需求——官方元数据域名整体重定向、maven 仓库需要补 {@code /libraries} 或
 * {@code /maven} 路径段、以及某些镜像只能作为备选。
 *
 * <p>规则表描述的是**公开可见的资源分发端点**与国内镜像约定（Mojang / Forge / Fabric /
 * NeoForge / liteloader 的官方域名，以及 BMCLAPI、腾讯云、MCIMirror 等公开镜像），
 * 属于事实性的端点映射。
 */
public final class MirrorRules {

    /** BMCLAPI 根地址（国内默认镜像）。 */
    public static final String BMCLAPI_ROOT = "https://bmclapi2.bangbang93.com";

    /** 镜像使用策略。 */
    public enum Mode {
        /** 优先镜像，失败回退官方（国内推荐，本项目默认）。 */
        PREFER_MIRROR,
        /** 只用官方源。 */
        OFFICIAL_ONLY,
        /** 优先官方，失败回退镜像。 */
        PREFER_OFFICIAL
    }

    /**
     * 单条镜像规则。
     *
     * @param source       官方 URL 前缀
     * @param target       镜像 URL 前缀
     * @param fallbackOnly true 表示镜像仅作备选
     */
    public record Rule(String source, String target, boolean fallbackOnly) {

        public Rule(String source, String target) {
            this(source, target, false);
        }
    }

    private final List<Rule> rules;

    private MirrorRules(List<Rule> rules) {
        this.rules = List.copyOf(rules);
    }

    /** 默认规则表（BMCLAPI + 国内 maven 镜像 + 模组平台镜像）。 */
    public static MirrorRules bmclApi() {
        return bmclApi(BMCLAPI_ROOT);
    }

    public static MirrorRules bmclApi(String root) {
        String r = root.endsWith("/") ? root.substring(0, root.length() - 1) : root;
        List<Rule> rules = new ArrayList<>(32);

        // —— 游戏元数据 / 资源 ——
        rules.add(new Rule("https://bmclapi2.bangbang93.com", r));
        rules.add(new Rule("https://launchermeta.mojang.com", r));
        rules.add(new Rule("https://piston-meta.mojang.com", r));
        rules.add(new Rule("https://piston-data.mojang.com", r));
        rules.add(new Rule("https://launcher.mojang.com", r));

        // —— 依赖库 / 加载器 maven ——
        rules.add(new Rule("https://libraries.minecraft.net", r + "/libraries"));
        rules.add(new Rule("http://files.minecraftforge.net/maven", r + "/maven"));
        rules.add(new Rule("https://files.minecraftforge.net/maven", r + "/maven"));
        rules.add(new Rule("https://maven.minecraftforge.net", r + "/maven"));
        rules.add(new Rule("https://maven.neoforged.net/releases/", r + "/maven/"));
        rules.add(new Rule("http://dl.liteloader.com/versions", r + "/maven"));
        rules.add(new Rule("https://dl.liteloader.com/versions", r + "/maven"));

        // —— 加载器元数据 ——
        rules.add(new Rule("https://meta.fabricmc.net", r + "/fabric-meta"));
        rules.add(new Rule("https://maven.fabricmc.net", r + "/maven"));

        // —— 账号相关 ——
        rules.add(new Rule("https://authlib-injector.yushi.moe", r + "/mirrors/authlib-injector"));

        // —— 通用 maven 中央仓库（走腾讯云） ——
        rules.add(new Rule("https://repo1.maven.org/maven2",
                "https://mirrors.cloud.tencent.com/nexus/repository/maven-public"));
        rules.add(new Rule("https://repo.maven.apache.org/maven2",
                "https://mirrors.cloud.tencent.com/nexus/repository/maven-public"));

        // —— 模组平台镜像：仅作备选（内容可能滞后官方） ——
        rules.add(new Rule("https://api.modrinth.com", "https://mod.mcimirror.top/modrinth", true));
        rules.add(new Rule("https://cdn.modrinth.com", "https://mod.mcimirror.top", true));
        rules.add(new Rule("https://api.curseforge.com", "https://mod.mcimirror.top/curseforge", true));
        rules.add(new Rule("https://edge.forgecdn.net", "https://mod.mcimirror.top", true));

        return new MirrorRules(rules);
    }

    /**
     * 把单个官方 URL 展开成按优先级排序的候选地址列表。
     *
     * @param url  官方地址
     * @param mode 镜像策略
     * @return 至少包含一个候选；无匹配规则时原样返回
     */
    public List<String> resolve(String url, Mode mode) {
        if (url == null || url.isBlank() || mode == Mode.OFFICIAL_ONLY) {
            return List.of(url);
        }

        Rule hit = null;
        for (Rule rule : rules) {
            if (url.startsWith(rule.source)) {
                hit = rule;
                break; // 首个匹配优先
            }
        }
        if (hit == null) {
            return List.of(url);
        }

        String mirrored = hit.target() + url.substring(hit.source().length());

        // fallbackOnly 的规则永远不优先
        boolean mirrorFirst = mode == Mode.PREFER_MIRROR && !hit.fallbackOnly();
        return mirrorFirst
                ? List.of(mirrored, url)
                : List.of(url, mirrored);
    }

    /** 便捷方法：解析单个 URL 并取首选候选。 */
    public String resolveFirst(String url, Mode mode) {
        return resolve(url, mode).get(0);
    }

    /**
     * 资源对象（assets）的镜像地址构造。
     *
     * <p>官方资源对象存放在 {@code https://resources.download.minecraft.net/<前两位>/<hash>}，
     * BMCLAPI 暴露为 {@code <root>/assets/<前两位>/<hash>}。前缀规则无法覆盖这个路径差异，
     * 因此单独提供方法。
     */
    public static List<String> assetObjectUrls(String root, String hash) {
        String prefix = hash.substring(0, 2);
        String official = "https://resources.download.minecraft.net/" + prefix + "/" + hash;
        String mirrored = root + "/assets/" + prefix + "/" + hash;
        return List.of(mirrored, official);
    }

    public List<Rule> rules() {
        return rules;
    }
}

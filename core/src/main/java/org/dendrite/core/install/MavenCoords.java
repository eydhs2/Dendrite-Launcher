package org.dendrite.core.install;

/**
 * Maven 坐标解析。
 *
 * <p>Minecraft 生态的库依赖一律用 maven 坐标描述，格式为
 * {@code groupId:artifactId:version[:classifier][@extension]}，
 * 落盘路径由坐标唯一确定：{@code groupId(把点换成斜杠)/artifactId/version/artifactId-version[-classifier].ext}。
 */
public record MavenCoords(String group, String artifact, String version,
                          String classifier, String extension) {

    public MavenCoords {
        if (group == null || group.isBlank()) {
            throw new IllegalArgumentException("maven 坐标缺少 groupId");
        }
        if (artifact == null || artifact.isBlank()) {
            throw new IllegalArgumentException("maven 坐标缺少 artifactId: " + group);
        }
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("maven 坐标缺少 version: " + group + ":" + artifact);
        }
    }

    /**
     * 解析坐标字符串。
     *
     * @param coordinates 例如 {@code org.ow2.asm:asm:9.10.1} 或
     *                    {@code net.minecraftforge:forge:1.20.1-47.2.0:universal}
     * @return 解析结果
     */
    public static MavenCoords parse(String coordinates) {
        if (coordinates == null || coordinates.isBlank()) {
            throw new IllegalArgumentException("maven 坐标为空");
        }
        String value = coordinates.trim();

        // 扩展名后缀，例如 @zip
        String extension = "jar";
        int at = value.indexOf('@');
        if (at >= 0) {
            extension = value.substring(at + 1);
            value = value.substring(0, at);
        }

        String[] parts = value.split(":");
        if (parts.length < 3) {
            throw new IllegalArgumentException("非法的 maven 坐标：" + coordinates);
        }
        String classifier = parts.length >= 4 && !parts[3].isBlank() ? parts[3] : null;
        return new MavenCoords(parts[0], parts[1], parts[2], classifier, extension);
    }

    /** 相对路径，如 {@code org/ow2/asm/asm/9.10.1/asm-9.10.1.jar}。 */
    public String relativePath() {
        StringBuilder sb = new StringBuilder(64);
        sb.append(group.replace('.', '/')).append('/')
                .append(artifact).append('/')
                .append(version).append('/')
                .append(artifact).append('-').append(version);
        if (classifier != null) {
            sb.append('-').append(classifier);
        }
        return sb.append('.').append(extension).toString();
    }

    /** 文件名部分。 */
    public String fileName() {
        String path = relativePath();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    @Override
    public String toString() {
        return group + ":" + artifact + ":" + version
                + (classifier == null ? "" : ":" + classifier)
                + ("jar".equals(extension) ? "" : "@" + extension);
    }
}

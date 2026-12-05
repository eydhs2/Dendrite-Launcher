/**
 * 前端可见的版本号。
 *
 * 唯一来源仍然是 `gradle.properties` 的 `dendrite.version`：`:core:checkVersion` 会校验
 * `ui/package.json`、`Cargo.toml`、`tauri.conf.json` 与它完全一致。这里直接读
 * `package.json`，不在前端再硬编码一份——否则就是第五处会慢慢漂移的副本。
 */
import pkg from "../package.json";

export const APP_VERSION: string = pkg.version;

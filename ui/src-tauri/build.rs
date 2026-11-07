//! 构建脚本：把共享的 `proto/launcher.proto` 生成成 Rust 代码。
//!
//! 与 Java 侧使用的是**同一份** proto 文件，两端各自生成，保证协议一致。
//! protoc 由 `protoc-bin-vendored` 内嵌（含 well-known types 的 include 目录），
//! 因此贡献者和 CI 都不需要预装 protoc。
fn main() {
    let protoc = protoc_bin_vendored::protoc_bin_path().expect("找不到内嵌的 protoc");
    let wkt_include = protoc_bin_vendored::include_path().expect("找不到 protoc 的 include 目录");

    // SAFETY: build.rs 在编译期单线程运行，此处设置环境变量不与其他线程竞争。
    unsafe {
        std::env::set_var("PROTOC", protoc);
    }

    tonic_prost_build::configure()
        .build_client(true)
        // 外壳只需要客户端；服务端代码留着方便日后本地联调
        .build_server(false)
        .compile_protos(
            &["../../proto/launcher.proto"],
            &[
                "../../proto",
                wkt_include.to_str().expect("include 路径非 UTF-8"),
            ],
        )
        .expect("生成 gRPC 客户端代码失败");

    println!("cargo:rerun-if-changed=../../proto/launcher.proto");

    tauri_build::build()
}

package org.dendrite.core.install;

/**
 * 用户取消安装时抛出。
 *
 * <p>单独成类（而不是塞在某个安装器内部）是因为它需要跨越
 * {@link VanillaInstaller}、{@link MetaLoaderInstaller}、{@link org.dendrite.core.grpc.InstallServiceImpl}
 * 三处传递；调用方靠它把"取消"和"失败"区分开——取消不该被记为错误。
 */
public final class InstallCancelledException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public InstallCancelledException() {
        super("安装已取消");
    }

    public InstallCancelledException(String message) {
        super(message);
    }
}

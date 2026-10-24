package org.xycraft.launcher.ui.main;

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
import org.xycraft.launcher.core.LauncherContext;
import org.xycraft.launcher.core.LauncherEnv;
import org.xycraft.launcher.ui.Controllers;
import org.xycraft.launcher.ui.DecoratorPage;
import org.xycraft.launcher.ui.construct.ComponentList;
import org.xycraft.launcher.ui.construct.HintPane;
import org.xycraft.launcher.ui.construct.LineComponent;
import org.xycraft.launcher.util.ShellOpen;

/**
 * 关于页：版本、协议与运行环境，对标 HMCL 的 {@code main/AboutPage}。
 */
public final class AboutPage extends StackPane implements DecoratorPage {

    private static final String LICENSE_URL = "https://www.gnu.org/licenses/agpl-3.0.txt";
    private static final String HMCL_URL = "https://github.com/HMCL-dev/HMCL";

    public AboutPage() {
        setPadding(new Insets(20));

        VBox content = new VBox(14.0d,
                identityCard(),
                environmentCard(),
                licenseHint(),
                links());
        content.setFillWidth(true);

        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.getStyleClass().add("page-scroll");

        getChildren().setAll(scroll);
    }

    @Override
    public Region root() {
        return this;
    }

    @Override
    public String title() {
        return "关于";
    }

    private Node identityCard() {
        Label mark = new Label("XY");
        mark.getStyleClass().add("instance-icon-label");
        StackPane logo = new StackPane(mark);
        logo.getStyleClass().add("instance-icon");
        logo.setMinSize(52, 52);
        logo.setPrefSize(52, 52);
        logo.setMaxSize(52, 52);

        Label name = new Label(LauncherEnv.APP_NAME);
        name.getStyleClass().add("title-label");
        name.setStyle("-fx-font-size: 16px; -fx-font-weight: bold;");
        Label version = new Label("版本 " + LauncherEnv.APP_VERSION + " · 面向开发者与玩家的双用启动器");
        version.getStyleClass().add("subtitle-label");

        VBox texts = new VBox(2.0d, name, version);
        texts.setAlignment(Pos.CENTER_LEFT);
        HBox.setHgrow(texts, Priority.ALWAYS);

        HBox row = new HBox(14.0d, logo, texts);
        row.setAlignment(Pos.CENTER_LEFT);
        row.getStyleClass().add("card");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return new VBox(10.0d, row, spacer);
    }

    private Node environmentCard() {
        LauncherContext context = Controllers.getContext();
        ComponentList list = new ComponentList("运行环境");
        list.add(new LineComponent("操作系统", context.systemInfo().osDisplayName()));
        list.add(new LineComponent("处理器", context.systemInfo().cpuCount() + " 线程"));
        list.add(new LineComponent("物理内存", context.systemInfo().physicalMemoryDisplay()));
        list.add(new LineComponent("Java 运行时",
                context.systemInfo().javaVersion() + "（" + context.systemInfo().javaVendor() + "）"));
        list.add(new LineComponent("Java 路径", context.systemInfo().javaHome()));
        list.add(new LineComponent("数据目录", LauncherEnv.home().toString()));
        return list;
    }

    private Node licenseHint() {
        return new HintPane(HintPane.Type.INFO,
                "XYCraft Launcher 以 GNU Affero 通用公共许可证 v3.0 发布；界面与交互设计参考 HMCL"
                        + "（GPL v3），感谢 HMCL 作者与社区的开源工作。");
    }

    private Node links() {
        Button license = new Button("查看 AGPL v3 全文");
        license.setOnAction(event -> {
            if (!ShellOpen.openUrl(LICENSE_URL)) {
                Controllers.toast("无法打开浏览器，许可证文件已随程序发布（LICENSE）");
            }
        });

        Button hmcl = new Button("HMCL 项目主页");
        hmcl.getStyleClass().add("flat-button");
        hmcl.setOnAction(event -> {
            if (!ShellOpen.openUrl(HMCL_URL)) {
                Controllers.toast("无法打开浏览器：" + HMCL_URL);
            }
        });

        HBox row = new HBox(10.0d, license, hmcl);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(2));
        return row;
    }
}

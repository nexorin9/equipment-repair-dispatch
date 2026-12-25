package org.chaosforge.repair.ui;

import org.chaosforge.repair.config.AppConfig;
import org.chaosforge.repair.store.Db;

import javax.swing.SwingUtilities;
import java.awt.AWTException;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.Image;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.Rectangle;
import java.awt.Robot;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.event.ActionEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 桌面入口：主窗口 + 系统托盘常驻。关闭窗口只隐藏，托盘仍在；托盘菜单含暂停/恢复作业。
 *
 * <p>{@code --screenshot-dir <目录>} 是演示/取证通道：真实运行窗口后采集首屏、录入、
 * 工单树、验收签字四张截图，不以设计稿冒充。
 */
public final class DesktopApp {

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parse(args);
        if (options.containsKey("home")) {
            System.setProperty("erd.home", options.get("home"));
        }
        if (GraphicsEnvironment.isHeadless()) {
            System.out.println("当前环境无图形显示，桌面入口不可用；请使用 scripts/erd.sh 的命令行入口。");
            return;
        }
        Tokens.installSwingDefaults();
        AppConfig config = AppConfig.fromEnv();
        try (Db db = Db.open(config.workDb(), config.home().resolve("migrations/001_init.sql"))) {
            DesktopModel model = new DesktopModel(db, config);
            if (options.containsKey("demo")) {
                seedVerificationOrder(model);
            }
            @SuppressWarnings("unchecked") MainFrame[] holder = new MainFrame[1];
            SwingUtilities.invokeAndWait(() -> {
                MainFrame frame = new MainFrame(model);
                if (!options.containsKey("screenshot-dir")) {
                    installTray(frame);
                }
                frame.setVisible(true);
                holder[0] = frame;
            });
            if (options.containsKey("screenshot-dir")) {
                // 截图必须在 EDT 外执行：内部会用 invokeAndWait 切换视图。
                ScreenshotCapture.capture(holder[0], Path.of(options.get("screenshot-dir")));
                SwingUtilities.invokeAndWait(() -> { });
                System.out.println("截图采集完成，共 4 张。");
                System.exit(0);
            } else {
                // 有托盘时由托盘菜单退出；无托盘时不要留下不可关闭的后台线程。
                if (!SystemTray.isSupported()) {
                    Thread.currentThread().join();
                }
            }
        }
    }

    /** 演示取证：把首单推进到待验收，使签字面板有真实数据可渲染。 */
    private static void seedVerificationOrder(DesktopModel model) {
        for (var order : model.orders()) {
            if (order.state() == org.chaosforge.repair.domain.State.PENDING_VERIFICATION) {
                return;
            }
            if (order.state() == org.chaosforge.repair.domain.State.DISPATCHED) {
                try {
                    model.transition(order.repairNo(), org.chaosforge.repair.domain.State.ACCEPTED,
                            "工程师乙", "演示：接单");
                    model.transition(order.repairNo(), org.chaosforge.repair.domain.State.IN_PROGRESS,
                            "工程师乙", "演示：到场");
                    model.transition(order.repairNo(), org.chaosforge.repair.domain.State.PENDING_VERIFICATION,
                            "工程师乙", "演示：处置完成，提交验收");
                    model.db().orders.save(new org.chaosforge.repair.domain.RepairOrder(
                            order.repairNo(), order.reportedAt(), order.assetCode(), order.deptCode(),
                            order.deptName(), order.priority(), org.chaosforge.repair.domain.State.PENDING_VERIFICATION,
                            order.assignedEngineer(), "已更换电源模块，复测通过，待科室验收",
                            null, order.syncState(), order.receiptNo(), order.acceptedState(),
                            order.faultCardJson(), order.specVersion(), order.pendingReason(), order.createdAt()));
                    return;
                } catch (RuntimeException ignored) {
                    // 该单状态不适合演示，继续找下一单。
                }
            }
        }
    }

    private static void installTray(MainFrame frame) {
        if (!SystemTray.isSupported()) {
            frame.toast("当前系统不支持托盘，关闭窗口即退出", UiComponents.Kind.WARNING);
            frame.setDefaultCloseOperation(javax.swing.JFrame.EXIT_ON_CLOSE);
            return;
        }
        TrayIcon icon = new TrayIcon(trayImage(), "医疗设备报修调度", popupMenu(frame));
        icon.setImageAutoSize(true);
        icon.setToolTip(frame.trayHint());
        icon.addActionListener((ActionEvent e) -> {
            frame.setVisible(true);
            frame.toFront();
        });
        try {
            SystemTray.getSystemTray().add(icon);
        } catch (AWTException e) {
            frame.toast("托盘图标创建失败：" + e.getMessage(), UiComponents.Kind.WARNING);
        }
    }

    private static PopupMenu popupMenu(MainFrame frame) {
        PopupMenu menu = new PopupMenu();
        MenuItem open = new MenuItem("打开主窗口");
        open.addActionListener(e -> {
            frame.setVisible(true);
            frame.toFront();
        });
        MenuItem pause = new MenuItem("暂停作业");
        pause.addActionListener(e -> frame.setJobsPaused(true));
        MenuItem resume = new MenuItem("恢复作业");
        resume.addActionListener(e -> frame.setJobsPaused(false));
        MenuItem exit = new MenuItem("退出");
        exit.addActionListener(e -> System.exit(0));
        menu.add(open);
        menu.add(pause);
        menu.add(resume);
        menu.addSeparator();
        menu.add(exit);
        return menu;
    }

    /** Java2D 矢量绘制托盘图标，不用 emoji、不用 PNG 缩放。 */
    private static Image trayImage() {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(Tokens.ACCENT.getRGB(), true));
        g.fillRoundRect(2, 2, 28, 28, 8, 8);
        g.setColor(new Color(Tokens.TEXT.getRGB(), true));
        g.setStroke(new BasicStroke(2));
        g.drawLine(9, 16, 23, 16);
        g.drawLine(16, 9, 16, 23);
        g.dispose();
        return image;
    }

    private static Map<String, String> parse(String[] args) {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            if (!args[i].startsWith("--")) {
                continue;
            }
            String key = args[i].substring(2);
            if (i + 1 < args.length && !args[i + 1].startsWith("--")) {
                out.put(key, args[++i]);
            } else {
                out.put(key, "true");
            }
        }
        return out;
    }

    /** 真实窗口截图采集；Robot 不可用时退化为真实 Swing 组件离屏渲染。 */
    static final class ScreenshotCapture {
        static void capture(MainFrame frame, Path dir) {
            try {
                Files.createDirectories(dir);
                String[] names = {"01-主窗口首屏.png", "02-报修录入与故障卡.png",
                        "03-在途工单树.png", "04-验收签字面板.png"};
                for (int i = 0; i < names.length; i++) {
                    int view = i;
                    System.out.println("[截图] 切换视图 " + view);
                    SwingUtilities.invokeAndWait(() -> frame.showView(view));
                    Thread.sleep(900);
                    System.out.println("[截图] 渲染 " + view);
                    BufferedImage image = grab(frame);
                    javax.imageio.ImageIO.write(image, "png", dir.resolve(names[i]).toFile());
                    System.out.println("截图：" + dir.resolve(names[i]));
                }
            } catch (Exception e) {
                throw new IllegalStateException("截图采集失败：" + e.getMessage(), e);
            }
        }

        /** 抓取运行期 Swing 组件的真实渲染；不依赖屏幕截图权限，也不会被远程显示卡住。 */
        private static BufferedImage grab(MainFrame frame) {
            BufferedImage image = new BufferedImage(frame.getWidth(), frame.getHeight(),
                    BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            g.setColor(Tokens.color(Tokens.hex(Tokens.BG)));
            g.fillRect(0, 0, image.getWidth(), image.getHeight());
            frame.printAll(g);
            g.dispose();
            return image;
        }
    }
}

package dev.codex.pickup;

import android.content.Context;
import android.content.pm.PackageManager;

enum SourceApp {
    TAOBAO("淘宝", "com.taobao.taobao", "com.taobao.tao.welcome.Welcome", "OPEN", "snapshot"),
    PINDUODUO("拼多多", "com.xunmeng.pinduoduo", ".ui.activity.MainFrameActivity", "OPEN_PINDUODUO", "snapshot_pinduoduo"),
    DOUYIN("抖音", "com.ss.android.ugc.aweme", ".splash.SplashActivity", "OPEN_DOUYIN", "snapshot_douyin"),
    JINGDONG("京东", "com.jingdong.app.mall", ".MainFrameActivity", "OPEN_JINGDONG", "snapshot_jingdong"),
    MAICAI("多多买菜", "com.xunmeng.pinduoduo", ".ui.activity.MainFrameActivity", "OPEN_MAICAI", "snapshot_maicai");

    final String label;
    String packageName;
    final String openCommand;
    final String snapshotKey;
    String launcherActivity;

    SourceApp(String label, String packageName, String activity, String openCommand, String snapshotKey) {
        this.label = label;
        this.packageName = packageName;
        this.launcherActivity = activity;
        this.openCommand = openCommand;
        this.snapshotKey = snapshotKey;
    }

    /**
     * 抖音主 App 未安装但装了「抖音商城」(com.ss.android.ugc.livelite) 时，退回复用商城包内的订单页。
     * 主进程与 shell 助手进程都需要各自调用一次，保证枚举里的包名/启动组件一致。
     */
    static void resolveInstalled(Context context) {
        resolveInstalled(context.getPackageManager());
    }

    static void resolveInstalled(PackageManager pm) {
        if (installed(pm, "com.ss.android.ugc.aweme")) {
            DOUYIN_PROBLEM = null;
            return;
        }
        // 只装了「抖音商城」(livelite) 时它不是抖音主 App，订单页和读屏结构都不同，不冒充支持
        DOUYIN_PROBLEM = installed(pm, "com.ss.android.ugc.livelite")
            ? "这台手机没有安装抖音 App（只有抖音商城，订单页不同），请在设置里关闭抖音渠道。"
            : "这台手机没有安装抖音 App，请在设置里关闭抖音渠道。";
    }

    static volatile String DOUYIN_PROBLEM;

    private static boolean installed(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Exception missing) {
            return false;
        }
    }

    String launcher() {
        return packageName + "/" + launcherActivity;
    }

    ScanSource scanner() {
        return switch (this) {
            case TAOBAO -> new TaobaoSource();
            case PINDUODUO -> new PinduoduoSource();
            case DOUYIN -> new DouyinSource();
            case JINGDONG -> new JingdongSource();
            case MAICAI -> new MaicaiSource();
        };
    }

    static SourceApp fromCommand(String command) {
        for (SourceApp source : values()) if (source.openCommand.equals(command)) return source;
        return null;
    }
}

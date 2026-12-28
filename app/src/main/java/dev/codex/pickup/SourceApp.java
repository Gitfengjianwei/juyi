package dev.codex.pickup;

import android.content.Context;
import android.content.pm.PackageManager;

enum SourceApp {
    TAOBAO("淘宝", "com.taobao.taobao", "com.taobao.tao.welcome.Welcome", "OPEN", "snapshot"),
    PINDUODUO("拼多多", "com.xunmeng.pinduoduo", ".ui.activity.MainFrameActivity", "OPEN_PINDUODUO", "snapshot_pinduoduo"),
    DOUYIN("抖音", "com.ss.android.ugc.aweme", ".splash.SplashActivity", "OPEN_DOUYIN", "snapshot_douyin"),
    DOUYIN_MALL("抖音商城", "com.ss.android.ugc.livelite", "com.ss.android.ugc.aweme.splash.SplashActivity", "OPEN_DOUYIN_MALL", "snapshot_douyin_mall"),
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
     * 「抖音」(com.ss.android.ugc.aweme) 与「抖音商城」(com.ss.android.ugc.livelite) 是两个独立渠道，
     * 这里只探测各自是否安装并给出明确提示，不做互相替代。主进程与 shell 助手进程都需要调用一次。
     */
    static void resolveInstalled(Context context) {
        resolveInstalled(context.getPackageManager());
    }

    static void resolveInstalled(PackageManager pm) {
        boolean aweme = installed(pm, "com.ss.android.ugc.aweme");
        boolean livelite = installed(pm, "com.ss.android.ugc.livelite");
        DOUYIN_PROBLEM = aweme ? null
            : livelite
            ? "这台手机没有安装抖音 App（只有抖音商城），请在设置里改用「抖音商城」渠道。"
            : "这台手机没有安装抖音 App，请在设置里关闭抖音渠道。";
        DOUYIN_MALL_PROBLEM = livelite
            ? null : "这台手机没有安装抖音商城，请在设置里关闭该渠道。";
    }

    static volatile String DOUYIN_PROBLEM;
    static volatile String DOUYIN_MALL_PROBLEM = "";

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
            case DOUYIN_MALL -> new DouyinMallSource();
            case JINGDONG -> new JingdongSource();
            case MAICAI -> new MaicaiSource();
        };
    }

    static SourceApp fromCommand(String command) {
        for (SourceApp source : values()) if (source.openCommand.equals(command)) return source;
        return null;
    }
}

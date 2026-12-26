package dev.codex.pickup;

enum SourceApp {
    TAOBAO("淘宝", "com.taobao.taobao", "com.taobao.tao.welcome.Welcome", "OPEN", "snapshot"),
    PINDUODUO("拼多多", "com.xunmeng.pinduoduo", ".ui.activity.MainFrameActivity", "OPEN_PINDUODUO", "snapshot_pinduoduo"),
    DOUYIN("抖音", "com.ss.android.ugc.aweme", ".splash.SplashActivity", "OPEN_DOUYIN", "snapshot_douyin"),
    JINGDONG("京东", "com.jingdong.app.mall", ".MainFrameActivity", "OPEN_JINGDONG", "snapshot_jingdong"),
    MAICAI("多多买菜", "com.xunmeng.pinduoduo", ".ui.activity.MainFrameActivity", "OPEN_MAICAI", "snapshot_maicai");

    final String label;
    final String packageName;
    final String launcher;
    final String openCommand;
    final String snapshotKey;

    SourceApp(String label, String packageName, String activity, String openCommand, String snapshotKey) {
        this.label = label;
        this.packageName = packageName;
        this.launcher = packageName + "/" + activity;
        this.openCommand = openCommand;
        this.snapshotKey = snapshotKey;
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

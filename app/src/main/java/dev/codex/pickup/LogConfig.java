package dev.codex.pickup;

import java.util.List;

/**
 * 诊断日志开关与脱敏工具。
 * 默认（verbose=false）只输出「导航结构关键词」及坐标，绝不输出商品标题、驿站名称/地址、取件码、提货码。
 * 仅当通过 adb 显式开启 verbose_log 时才输出整屏文字（仍做号码/取件码脱敏）。
 */
final class LogConfig {
    private static volatile boolean verbose = false;

    private static final String[] SAFE = {
        "待收货", "待付款", "待使用", "待评价", "已完成", "全部订单", "我的订单", "买菜订单", "订单列表", "订单",
        "首页", "我的", "个人中心", "购物车", "消息", "搜索", "返回", "多多买菜", "多多视频", "百亿补贴",
        "待提货", "待取货", "提货码", "取件码", "取货码", "自提码", "核销码", "取件凭证",
        "驿站", "快递柜", "自提柜", "自提点", "查看物流", "物流详情", "查物流", "物流跟踪", "确认收货",
        "退款", "售后", "再来一单", "再次购买", "去使用", "待自提", "评价", "团购", "商城", "服务",
        "筛选", "智能筛选", "搜索我的订单", "登录", "跳过", "关闭", "我知道了", "知道了", "以后再说",
        "暂不", "暂不需要", "下次再说", "不再提示", "不再提醒", "同意并继续", "同意", "广告", "立即领取",
        "去逛逛", "开心收下", "隐私政策", "进入", "推荐", "关注", "提货", "门店", "自提", "待支付",
        "待发货", "多多果园", "待确认收货", "已发货", "购物", "秒送", "外卖", "养车", "全部", "评价", "地址", "营业时间", "自提时间", "提货时间", "二维码", "核销", "确认提货", "提货码", "自提点", "复制"
    };

    private LogConfig() {}

    static void setVerbose(boolean value) { verbose = value; }
    static boolean verbose() { return verbose; }

    /** 把文本中的取件码、提货码、长号码、字母数字混排码统一打码。 */
    static String redact(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\n', ' ');
        s = s.replaceAll("[0-9]{10,}", "[号码已隐藏]");
        s = s.replaceAll("[0-9]{3}[*＊]{3,}[0-9]{2,}", "[号码已隐藏]");
        s = s.replaceAll("(取件码|取货码|提货码|自提码|核销码|取件凭证|订单号|运单号|手机号|联系电话)([:：]?)\\s*[A-Za-z0-9*＊-]{2,}", "$1$2***");
        s = s.replaceAll("(?<![A-Za-z0-9])[A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}(?![A-Za-z0-9])", "***");
        s = s.replaceAll("[0-9]{4,}", "***");
        s = s.replaceAll("(?<![A-Za-z0-9])(?=[A-Za-z0-9]*[A-Za-z])(?=[A-Za-z0-9]*[0-9])[A-Za-z0-9]{4,12}(?![A-Za-z0-9])", "***");
        return s;
    }

    /** 默认模式：只保留屏幕上的结构/导航关键词，丢弃商品名、驿站名、地址、取件码等自由文本。 */
    static String safeLogText(String raw) {
        if (raw == null) return "";
        if (verbose) return redact(raw);
        StringBuilder sb = new StringBuilder();
        for (String k : SAFE) {
            if (raw.contains(k) && sb.indexOf(k) < 0) {
                if (sb.length() > 0) sb.append('/');
                sb.append(k);
            }
        }
        return sb.toString();
    }

    /** 统一的屏幕摘要日志格式：坐标 + 安全关键词。 */
    static String logScreen(String tag, List<ScreenText> lines) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(lines.size(), 70);
        for (int i = 0; i < limit; i++) {
            String safe = safeLogText(lines.get(i).text());
            if (safe.isEmpty()) continue;
            sb.append(lines.get(i).x()).append(',').append(lines.get(i).y()).append(':').append(safe).append(" | ");
        }
        return tag + " -> lines=" + lines.size() + " " + sb;
    }
}

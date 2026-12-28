package dev.codex.pickup;

import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 抖音商城（com.ss.android.ugc.livelite）待收货订单扫描。
 * 与抖音主 App 不同：商城首页底部只有 发现/消息/购物车/我，订单页入口在 我 → 我的订单 → 待收货，
 * 订单列表标签为「待收货/使用」。空列表文案「暂无相关订单」在无障碍树里不一定可见，需要 OCR 兜底。
 */
final class DouyinMallSource implements ScanSource {
    private static final Pattern CODE = Pattern.compile("(?:取件码|取货码)[:：]?\\s*([A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|[0-9]{4,8})(?![0-9])");
    private static final Pattern STATION = Pattern.compile("(?:在|至|由|存入|放至|放进)【([^】]{2,40})】");
    private static final String[] TAB_LABELS = {"全部", "待支付", "待发货", "待收货/使用", "评价", "售后"};

    @Override public Result scan(ScanSession session) throws Exception {
        if (SourceApp.DOUYIN_MALL_PROBLEM != null) throw new IOException(SourceApp.DOUYIN_MALL_PROBLEM);
        List<ScreenText> screen = openWaitingTab(session);
        if (isEmpty(screen)) return new Result(List.of(), Map.of(), 0, true);

        var orders = new LinkedHashMap<String, Order>();
        var stations = new LinkedHashMap<String, Order.Station>();
        collect(screen, orders, stations);
        if (orders.isEmpty()) {
            try {
                List<ScreenText> picture = session.ocr();
                logScreen("dymall_list_ocr", picture);
                if (isEmpty(picture)) return new Result(List.of(), Map.of(), 0, true);
                collect(picture, orders, stations);
            } catch (Exception ignored) {}
        }
        if (orders.isEmpty()) {
            logScreen("dymall_unparsed", screen);
            throw new IOException("抖音商城订单页有内容，暂未识别到收件信息，请保持订单页在「待收货/使用」后重试。");
        }
        return new Result(List.copyOf(orders.values()), Map.copyOf(stations), orders.size(), false);
    }

    private static List<ScreenText> openWaitingTab(ScanSession session) throws Exception {
        int tabClicks = 0;
        int meTaps = 0;
        for (int attempt = 0; attempt < 18; attempt++) {
            SystemClock.sleep(attempt == 0 ? 1200 : 650);
            if (attempt > 0 && attempt <= 3 && session.dismissPopupIfAny()) continue;
            List<ScreenText> screen = session.nodes();
            ScreenText tab = waitingTab(screen);
            List<ScreenText> picture = null;
            if (tab == null && attempt >= 1) {
                try {
                    picture = session.ocr();
                    tab = waitingTab(picture);
                } catch (Exception ignored) {}
            }
            if (tab != null) {
                boolean selected = selected(screen) || (picture != null && selected(picture));
                if (!selected && tabClicks < 3) {
                    tabClicks++;
                    session.click(tab);
                    SystemClock.sleep(900);
                    continue;
                }
                SystemClock.sleep(700);
                List<ScreenText> ready = session.nodes();
                if (isEmpty(ready)) return ready;
                try {
                    List<ScreenText> fresh = session.ocr();
                    if (isEmpty(fresh)) return fresh;
                    if (ready.size() < 6) return fresh;
                } catch (Exception ignored) {}
                return ready;
            }
            // 个人页：点「我的订单」里的「待收货」入口
            List<ScreenText> profile = screen;
            if (!has(profile, "我的订单")) {
                if (picture == null) {
                    try { picture = session.ocr(); } catch (Exception ignored) {}
                }
                if (picture != null && has(picture, "我的订单")) profile = picture;
            }
            ScreenText waiting = exact(profile, "待收货", 200, 1400, 0, ShellHelper.WIDTH);
            if (waiting != null && has(profile, "我的订单")) {
                session.tap(waiting);
                SystemClock.sleep(1000);
                continue;
            }
            // 商城首页/其它页：点底部「我」
            ScreenText me = bottomNamed(profile, "我");
            if (me == null) me = bottomNamed(screen, "我");
            if (me == null) me = exact(screen, "我", 1500, ShellHelper.HEIGHT, 0, ShellHelper.WIDTH);
            if (me != null && meTaps < 3) {
                meTaps++;
                session.tap(me);
                SystemClock.sleep(1000);
                continue;
            }
            if (attempt >= 4) logScreen("dymall_nav_" + attempt, screen);
        }
        try { logScreen("dymall_nav_fail", session.ocr()); } catch (Exception ignored) {}
        throw new IOException("没有找到抖音商城的「待收货/使用」订单入口。");
    }

    private static ScreenText waitingTab(List<ScreenText> lines) {
        return lines.stream()
            .filter(line -> {
                String t = ScreenText.compact(line.text());
                return t.equals("待收货/使用") || t.startsWith("待收货/使用，");
            })
            .min(Comparator.comparingInt(line -> line.bounds().width())).orElse(null);
    }

    private static boolean selected(List<ScreenText> lines) {
        return lines.stream().anyMatch(line -> {
            String t = ScreenText.compact(line.text());
            return t.startsWith("待收货/使用") && t.contains("已选中") && !t.contains("未选中");
        });
    }

    private static ScreenText exact(List<ScreenText> lines, String label, int top, int bottom, int left, int right) {
        return lines.stream().filter(line -> line.x() >= left && line.x() <= right && line.y() >= top && line.y() <= bottom)
            .filter(line -> ScreenText.compact(line.text()).equals(label))
            .min(Comparator.comparingInt(line -> line.bounds().width())).orElse(null);
    }

    private static ScreenText bottomNamed(List<ScreenText> lines, String label) {
        return lines.stream().filter(line -> line.y() >= ShellHelper.HEIGHT - 220 && ScreenText.compact(line.text()).equals(label))
            .max(Comparator.comparingInt(ScreenText::x)).orElse(null);
    }

    private static boolean isEmpty(List<ScreenText> lines) {
        return lines.stream().anyMatch(line -> {
            String t = ScreenText.compact(line.text());
            return t.contains("暂无相关订单") || t.contains("暂无订单") || t.contains("暂无收货订单") || t.contains("没有相关订单");
        });
    }

    private static boolean has(List<ScreenText> lines, String value) {
        return lines.stream().anyMatch(line -> ScreenText.compact(line.text()).contains(value));
    }

    private static void collect(List<ScreenText> lines, Map<String, Order> orders, Map<String, Order.Station> stations) {
        for (ScreenText line : lines) {
            String raw = line.text().replace('\n', ' ').strip();
            String compact = ScreenText.compact(raw);
            if (compact.isEmpty() || compact.length() > 400) continue;
            if (isTabLabel(compact)) continue;
            String code = codeOf(compact);
            Order.State state = stateOf(compact);
            if (code.isEmpty() && state == null) continue;
            if (code.isEmpty() && raw.length() > 160 && !state.equals(Order.State.PICKUP)) continue;
            if (code.isEmpty() && state == Order.State.SHIPPING && raw.length() > 60) continue;

            String key = !code.isEmpty() ? "code:" + code : state + ":" + compact.substring(0, Math.min(compact.length(), 80));
            if (orders.containsKey(key)) continue;
            if (!code.isEmpty()) state = Order.State.PICKUP;
            String stationName = "";
            var stationMatcher = STATION.matcher(compact);
            if (stationMatcher.find()) stationName = stationMatcher.group(1);
            String title = "抖音商城订单";
            if (!code.isEmpty()) title = "抖音商城取件码订单";
            boolean signedWithoutCode = state == Order.State.SIGNED && code.isEmpty();
            if (signedWithoutCode) title = "抖音商城已签收订单";
            else if (state == Order.State.SHIPPING) title = "抖音商城运输中订单";
            orders.put(key, new Order(title, "", "", state, code, limit(raw, 150), "", "", "", "", ""));
            if (!code.isEmpty() && !stationName.isEmpty()) stations.put(code, new Order.Station(stationName, ""));
        }
    }

    private static boolean isTabLabel(String compact) {
        for (String tab : TAB_LABELS) if (compact.equals(tab)) return true;
        return false;
    }

    private static String codeOf(String compact) {
        var m = CODE.matcher(compact.replaceAll("[﹣–—−_]", "-"));
        while (m.find()) {
            String value = m.group(1);
            if (!value.matches("\\d{6}-\\d{2}-\\d{4}")) return value; // 排除形似电话/日期的串
        }
        return "";
    }

    private static Order.State stateOf(String compact) {
        if (compact.contains("取件码") || compact.contains("取货码")) {
            if (compact.contains("已签收") && !compact.contains("待取件") && !compact.contains("已到达")) return Order.State.SIGNED;
            return Order.State.PICKUP;
        }
        if (compact.startsWith("待取件") || compact.startsWith("已到驿站") || compact.startsWith("可自提") || compact.startsWith("已送达驿站")) return Order.State.PICKUP;
        if (compact.startsWith("已签收") || compact.startsWith("已准时送达") || compact.startsWith("已取件") || compact.startsWith("已完成")) return Order.State.SIGNED;
        if (compact.startsWith("运输中") || compact.startsWith("派送中") || compact.startsWith("已发货") || compact.startsWith("已揽收") || compact.startsWith("待收货")) return Order.State.SHIPPING;
        return null;
    }

    private static String limit(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max - 1) + "…";
    }

    private static void logScreen(String tag, List<ScreenText> lines) {
        android.util.Log.i("JuYiScan", LogConfig.logScreen(tag, lines));
    }
}

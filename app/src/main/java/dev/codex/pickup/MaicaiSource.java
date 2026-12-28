package dev.codex.pickup;

import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 多多买菜（拼多多 App 内频道）待提货单扫描。
 * 多多买菜核销靠「提货码」，与快递驿站取件码是两套体系，因此单独采集并归入同名聚合看板。
 * 频道内部分页面为混合渲染，采用 控件文本优先 + ML Kit OCR 兜底，并输出脱敏日志到 JuYiScan。
 */
final class MaicaiSource implements ScanSource {
    private static final Pattern CODE_LABEL = Pattern.compile("(?:提货码|取货码|核销码|自提码)");
    private static final Pattern CODE_VALUE = Pattern.compile("([A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|[0-9]{4,10})");
    private static final Pattern STATION_HINT = Pattern.compile("自提点|自提|驿站|便利店|超市|生鲜|商店|店");
    private static final Pattern ADDRESS_HINT = Pattern.compile("地址|位置|路|街|[0-9]+号|[东西南北]门|楼|层|栋|门口");

    @Override public Result scan(ScanSession session) throws Exception {
        List<ScreenText> screen = openPickupOrders(session);
        if (isEmpty(screen)) return new Result(List.of(), Map.of(), 0, true);
        // 订单列表里只有已提货/退款的旧单、没有任何「提货」按钮或提货码 → 暂无待提货
        if (extractPickups(screen).isEmpty() && pickupButtons(screen).isEmpty()
            && (has(screen, "已提货") || has(screen, "订单列表"))) {
            return new Result(List.of(), Map.of(), 0, true);
        }

        var merged = new LinkedHashMap<String, Order>();
        var stations = new LinkedHashMap<String, Order.Station>();

        List<PickupEntry> direct = extractPickups(screen);
        if (!direct.isEmpty()) {
            PhoneInfo.Recipient recipientInfo = PhoneInfo.extractRecipient(screen);
            for (PickupEntry entry : direct) {
                if (merged.containsKey(entry.code())) continue;
                String title = findGoodsTitle(screen, entry).orElse("多多买菜提货单");
                merged.put(entry.code(), new Order(title, "", "", Order.State.PICKUP, entry.code(), "多多买菜 · 出示提货码核销",
                    "", "", "", recipientInfo.name(), recipientInfo.phone()));
                Order.Station station = findStation(screen, entry);
                if (station != null) stations.put(entry.code(), station);
            }
            return new Result(List.copyOf(merged.values()), Map.copyOf(stations), merged.size(), true);
        }

        // 订单列表每单有一个「提货」按钮：逐个点开详情读提货码/自提点，再返回列表
        List<ScreenText> list = screen;
        int processed = 0;
        for (int round = 0; round < 10; round++) {
            List<ScreenText> buttons = pickupButtons(list);
            android.util.Log.i("JuYiScan", "MAICAI_BTN_COUNT=" + buttons.size());
            if (buttons.isEmpty() || processed >= buttons.size()) break;
            ScreenText button = buttons.get(processed);
            String listTitle = titleNearButton(list, button);
            session.progress("正在打开多多买菜提货页…");
            session.tap(button);
            SystemClock.sleep(1400);
            List<ScreenText> detail = readScreen(session);
            logScreen("maicai_detail", detail);
            List<PickupEntry> entries = extractPickups(detail);
            if (entries.isEmpty()) {
                try {
                    List<ScreenText> ocr = session.ocr();
                    logScreen("maicai_detail_ocr", ocr);
                    if (!extractPickups(ocr).isEmpty()) { detail = ocr; entries = extractPickups(ocr); }
                } catch (Exception ignored) {}
            }
            if (entries.isEmpty()) {
                logScreen("maicai_detail_no_code", detail);
                session.back();
                SystemClock.sleep(700);
                processed++;
                List<ScreenText> backList = readScreen(session);
                if (!pickupButtons(backList).isEmpty()) list = backList;
                continue;
            }
            PickupEntry entry = entries.get(0);
            if (!merged.containsKey(entry.code())) {
                String title = findGoodsTitle(detail, entry).orElse(listTitle.isEmpty() ? "多多买菜提货单" : listTitle);
                PhoneInfo.Recipient recipientInfo = PhoneInfo.extractRecipient(detail);
                merged.put(entry.code(), new Order(title, "", "", Order.State.PICKUP, entry.code(), "多多买菜 · 出示提货码核销",
                    "", "", "", recipientInfo.name(), recipientInfo.phone()));
                Order.Station station = findStation(detail, entry);
                if (station != null) stations.put(entry.code(), station);
            }
            processed++;
            session.progress("正在读取多多买菜提货码 · 已识别 " + merged.size() + " 个");
            session.back();
            SystemClock.sleep(850);
            for (int w = 0; w < 5; w++) {
                List<ScreenText> back = readScreen(session);
                if (!pickupButtons(back).isEmpty() || inMaicaiChannel(back)) { list = back; break; }
                SystemClock.sleep(400);
            }
        }

        if (merged.isEmpty() && !isEmpty(list)) {
            logScreen("maicai_unparsed", list);
            throw new java.io.IOException("已进入多多买菜订单页，但暂未识别到提货码，已记录屏幕文字供适配。");
        }
        return new Result(List.copyOf(merged.values()), Map.copyOf(stations), merged.size(), true);
    }

    private static List<ScreenText> readScreen(ScanSession session) throws Exception {
        List<ScreenText> nodes = session.nodes();
        if (nodes.size() >= 6) return nodes;
        try { return session.ocr(); } catch (Exception ignored) { return nodes; }
    }

    private static List<ScreenText> pickupButtons(List<ScreenText> lines) {
        return lines.stream()
            .filter(l -> {
                String t = text(l.text());
                return t.equals("提货") || t.equals("去提货") || t.equals("立即提货") || t.equals("查看提货码")
                    || t.equals("提货码") || t.equals("去提货>") || t.equals("提货>");
            })
            .filter(l -> l.y() > 250 && l.y() < 1850)
            .sorted(Comparator.comparingInt(ScreenText::y)).toList();
    }

    private static String titleNearButton(List<ScreenText> lines, ScreenText button) {
        return lines.stream()
            .filter(l -> l.y() < button.y() && button.y() - l.y() < 380)
            .filter(l -> l.x() < 620)
            .filter(l -> l.text().length() >= 8 && l.text().length() < 70)
            .filter(l -> !l.text().matches(".*(?:提货|订单|实付|合计|数量|再次购买|退款|￥|¥).*"))
            .max(Comparator.comparingInt(l -> l.text().length()))
            .map(l -> l.text().replace('\n', ' ').strip()).orElse("");
    }
    private static List<ScreenText> openPickupOrders(ScanSession session) throws Exception {
        boolean homeClicked = false;
        boolean allClicked = false;
        for (int attempt = 0; attempt < 20; attempt++) {
            SystemClock.sleep(attempt == 0 ? 1300 : 800);
            if (attempt > 0 && session.dismissPopupIfAny()) continue;
            List<ScreenText> screen = session.nodes();
            if (screen.size() < 6) screen = session.ocr();
            if (attempt <= 5) logScreen("maicai_nav_step_" + attempt, screen);
            if (attempt <= 2) logScreen("maicai_nodes_" + attempt, session.nodes());

            // 0. 当前页已经能看到「提货」按钮或提货码 → 直接采集，不再切换标签
            if (!pickupButtons(screen).isEmpty() || !extractPickups(screen).isEmpty()) return screen;
            if (has(screen, "订单列表") && has(screen, "已提货")) return screen;

            // 1. 只点「待提货/待取货」这类买菜专属标签；拼多多通用订单页上的「待收货」是快递订单 tab，不能点
            ScreenText waitingTab = tabWith(screen, "待提货", "待取货", "待提货订单");
            if (waitingTab != null) {
                session.click(waitingTab);
                List<ScreenText> last = screen;
                for (int w = 0; w < 5; w++) {
                    SystemClock.sleep(520);
                    List<ScreenText> after = session.nodes();
                    if (after.size() < 6) after = session.ocr();
                    last = after;
                    if (!pickupButtons(after).isEmpty() || !extractPickups(after).isEmpty() || isEmpty(after)) {
                        logScreen("maicai_waiting_after", after);
                        return after;
                    }
                }
                return last;
            }

            // 2. 拼多多首页：先点底部「首页」回到顶部，再找「多多买菜」频道入口
            if (isPddHome(screen)) {
                ScreenText homeTab = bottomExact(screen, "首页");
                if (!homeClicked) {
                    if (homeTab != null) session.tap(homeTab);
                    homeClicked = true;
                    SystemClock.sleep(900);
                    continue;
                }
                ScreenText entry = homeEntry(screen);
                if (entry != null) {
                    session.tap(entry);
                    SystemClock.sleep(1100);
                    continue;
                }
                List<ScreenText> ocr = session.ocr();
                entry = homeEntry(ocr);
                if (entry != null) {
                    session.tap(entry);
                    SystemClock.sleep(1100);
                    continue;
                }
                logScreen("maicai_home_no_entry_ocr", ocr);
                session.scroll(-500);
                SystemClock.sleep(700);
                continue;
            }

            // 3. 多多买菜频道内：进「我的订单 / 个人中心 / 待提货」
            if (inMaicaiChannel(screen)) {
                // 订单列表里的「全部」tab 会混排待提货与已提货，先把全部列出来再判断
                ScreenText allTab = firstMatch(screen, "全部");
                if (!allClicked && allTab != null && (has(screen, "订单列表") || has(screen, "已提货"))) {
                    allClicked = true;
                    session.click(allTab);
                    SystemClock.sleep(950);
                    continue;
                }
                ScreenText orderEntry = firstMatch(screen, "我的订单", "买菜订单", "全部订单", "订单");
                if (orderEntry != null) {
                    session.click(orderEntry);
                    SystemClock.sleep(950);
                    continue;
                }
                ScreenText profile = firstMatch(screen, "个人中心", "我的");
                if (profile != null) {
                    session.click(profile);
                    SystemClock.sleep(950);
                    continue;
                }
                ScreenText pickupEntry = screen.stream()
                    .filter(l -> text(l.text()).contains("待提货") || text(l.text()).contains("待取货") || text(l.text()).contains("提货"))
                    .filter(l -> l.y() > 200 && l.y() < 1700 && l.text().length() < 16)
                    .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
                if (pickupEntry != null) {
                    session.click(pickupEntry);
                    SystemClock.sleep(950);
                    continue;
                }
            }

            if (has(screen, "登录后查看") || has(screen, "登录后使用")) {
                throw new java.io.IOException("请先登录拼多多，再刷新多多买菜。");
            }
            // 迷路了（例如在拼多多普通订单页）→ 返回上一级
            if (attempt >= 2) {
                session.back();
                SystemClock.sleep(750);
                continue;
            }
        }
        try { logScreen("maicai_nav_ocr_fail", session.ocr()); } catch (Exception ignored) { logScreen("maicai_nav_nodes_fail", session.nodes()); }
        throw new java.io.IOException("未能自动进入多多买菜「待提货」页面，请先手动确认多多买菜已开通。");
    }

    private static boolean isPddHome(List<ScreenText> lines) {
        return has(lines, "百亿补贴") || has(lines, "多多视频") || has(lines, "多多果园") || bottomExact(lines, "首页") != null
            || (has(lines, "推荐") && has(lines, "关注"));
    }

    private static boolean inMaicaiChannel(List<ScreenText> lines) {
        if (isPddHome(lines)) return false;
        return has(lines, "买菜订单") || has(lines, "多多买菜") || has(lines, "自提点") || has(lines, "提货码") || has(lines, "多多买菜自提")
            || has(lines, "已提货") || has(lines, "待提货") || has(lines, "订单列表");
    }

    private static ScreenText homeEntry(List<ScreenText> lines) {
        return lines.stream()
            .filter(line -> text(line.text()).contains("多多买菜"))
            .filter(line -> line.text().length() <= 14)
            .filter(line -> line.y() > 240 && line.y() < 1450)
            .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
    }
    private static List<PickupEntry> extractPickups(List<ScreenText> lines) {
        var result = new ArrayList<PickupEntry>();
        var seen = new LinkedHashMap<String, Boolean>();

        for (ScreenText label : lines) {
            String normalized = text(label.text());
            var direct = Pattern.compile("(?:提货码|取货码|核销码|自提码)[:：]?\\s*([A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|[0-9]{4,10})(?![0-9])").matcher(normalized);
            if (direct.find()) {
                String code = direct.group(1);
                if (seen.putIfAbsent(code, Boolean.TRUE) == null) result.add(new PickupEntry(code, label));
                continue;
            }
            if (!normalized.matches("(?:提货码|取货码|核销码|自提码)[:：]?")) continue;

            for (ScreenText candidate : lines) {
                if (candidate == label) continue;
                int dx = candidate.x() - label.x();
                int dy = candidate.y() - label.y();
                boolean sameRow = candidate.x() >= label.bounds().right - 20 && candidate.x() - label.bounds().right < 380 && Math.abs(dy) < 40;
                boolean below = Math.abs(dx) < 260 && dy > -10 && dy < 125;
                if (!sameRow && !below) continue;
                String raw = text(candidate.text()).replaceAll("[﹣–—−_]", "-");
                var m = CODE_VALUE.matcher(raw);
                if (m.matches() && !candidate.text().matches(".*(?:号|元|件|斤|kg|KG|g|克).*")) {
                    String code = m.group(1);
                    // Avoid matching dates or phone fragments (handled by 10-digit exclusion and pure 4-10 digits only when labeled)
                    if (seen.putIfAbsent(code, Boolean.TRUE) == null) result.add(new PickupEntry(code, label));
                    break;
                }
            }
        }
        return result;
    }

    private static java.util.Optional<String> findGoodsTitle(List<ScreenText> lines, PickupEntry entry) {
        int y0 = entry.anchor.y();
        return lines.stream()
            .filter(line -> Math.abs(line.y() - y0) < 340)
            .filter(line -> line.x() >= 120)
            .filter(line -> line.text().length() >= 6 && line.text().length() < 60)
            .filter(line -> !CODE_LABEL.matcher(line.text()).find())
            .filter(line -> !line.text().matches(".*(?:提货码|自提点|提货地址|订单号|手机号|实付|合计|退款|售后|出示|核销|有效期|请于|逾期).*"))
            .filter(line -> !ADDRESS_HINT.matcher(line.text()).find())
            .min(Comparator.comparingInt(line -> Math.abs(line.y() - y0)))
            .map(line -> line.text().replace('\n', ' ').strip());
    }

    private static Order.Station findStation(List<ScreenText> lines, PickupEntry entry) {
        int y0 = entry.anchor.y();
        String name = lines.stream()
            .filter(line -> line.y() < y0 && y0 - line.y() < 460)
            .filter(line -> line.text().length() >= 3 && line.text().length() < 42)
            .filter(line -> STATION_HINT.matcher(line.text()).find())
            .filter(line -> !line.text().matches(".*(?:自提点电话|联系电话|取货方式|自提点介绍|营业|配送).*"))
            .max(Comparator.comparingInt(ScreenText::y))
            .map(line -> clean(line.text())).orElse("");

        String address = lines.stream()
            .filter(line -> Math.abs(line.y() - y0) < 300 && line.text().length() < 72)
            .filter(line -> ADDRESS_HINT.matcher(line.text()).find() || line.text().startsWith("地址"))
            .filter(line -> !line.text().equals(name))
            .filter(line -> !line.text().contains("提货码") && !line.text().contains("订单号"))
            .min(Comparator.comparingInt(line -> Math.abs(line.y() - y0)))
            .map(line -> clean(line.text())).orElse("");

        if (name.isEmpty() && address.isEmpty()) return null;
        return new Order.Station(name.isEmpty() ? "多多买菜自提点" : name, address);
    }

    private static boolean isEmpty(List<ScreenText> lines) {
        return has(lines, "暂无订单") || has(lines, "暂无待提货") || has(lines, "没有相关订单") || has(lines, "没有相关的订单") || has(lines, "还没有相关的订单") || has(lines, "还没有相关订单") || has(lines, "全部提完了") || has(lines, "去买菜首页逛逛");
    }

    private static ScreenText tabWith(List<ScreenText> lines, String... names) {
        for (String name : names) {
            for (ScreenText line : lines) {
                String s = text(line.text());
                if (s.equals(name) || s.matches(name + "[（(]?\\d{0,3}[）)]?")) {
                    if (line.y() < 1350) return line;
                }
            }
        }
        return null;
    }

    private static ScreenText firstMatch(List<ScreenText> lines, String... values) {
        for (String value : values) {
            ScreenText found = lines.stream().filter(line -> text(line.text()).equals(value))
                .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
            if (found != null) return found;
        }
        return null;
    }

    private static ScreenText bottomExact(List<ScreenText> lines, String label) {
        return lines.stream().filter(line -> line.y() >= ShellHelper.HEIGHT - 230 && text(line.text()).equals(label))
            .min(Comparator.comparingInt(ScreenText::x)).orElse(null);
    }

    private static String text(String value) { return ScreenText.compact(value); }

    private static String clean(String value) {
        String safe = value.replace('\n', ' ').replaceAll("[0-9]{10,}|[0-9]{3}[*＊]{3,}[0-9]{2,}", "[号码已隐藏]").strip();
        return safe.length() <= 80 ? safe : safe.substring(0, 79) + "…";
    }

    private static boolean has(List<ScreenText> lines, String value) {
        return lines.stream().anyMatch(line -> text(line.text()).contains(value));
    }

    private static void logScreen(String tag, List<ScreenText> lines) {
        Log.i("JuYiScan", LogConfig.logScreen(tag, lines));
    }

    private record PickupEntry(String code, ScreenText anchor) {}
}

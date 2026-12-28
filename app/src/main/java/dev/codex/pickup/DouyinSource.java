package dev.codex.pickup;

import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class DouyinSource implements ScanSource {
    private static final Pattern WAITING = Pattern.compile("待收货(?:[/、]?(?:待)?使用)?(?:[（(]?\\d{1,3}[）)]?)?");
    private static final Pattern EMPTY = Pattern.compile("(?:暂[无没]|没有)[^订单]{0,8}订单");
    private static final String CODE_VALUE = "(?:[A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|[0-9]{4,8})";
    private static final Pattern PICKUP_CODE = Pattern.compile("(?:取件码|取货码)[:：]?(" + CODE_VALUE + ")(?![0-9])");
    private static final Pattern TAB_COUNT = Pattern.compile("(\\d{1,3})[）)]?$");
    private static final Pattern DEPOSIT = Pattern.compile("(?:已放至|已放入|已存放至|已暂存至|已存放在)[:：]?([^,，。;；!！]{2,70})");
    private static final Pattern ADDRESS = Pattern.compile("入口|[0-9一二三四五六]楼|[东西南北]门|[0-9]号|[0-9]栋");

    @Override public Result scan(ScanSession session) throws Exception {
        if (SourceApp.DOUYIN_PROBLEM != null) throw new IOException(SourceApp.DOUYIN_PROBLEM);
        List<ScreenText> screen = openWaitingTab(session);
        ScreenText activeTab = waitingTab(screen);
        var count = TAB_COUNT.matcher(text(activeTab.text()));
        int expected = count.find() ? Integer.parseInt(count.group(1)) : -1;
        if (empty(screen) && expected <= 0) return new Result(List.of(), Map.of(), 0, true);
        // 抖音「待收货/使用」页会把团购待使用券混排显示；没有任何「查看物流」卡片且只有待使用券时视为无待收快递
        if (cards(screen).isEmpty() && !has(screen, "查看物流") && !has(screen, "物流详情") && !has(screen, "查物流")
            && (has(screen, "待使用") || has(screen, "可筛选包裹状态"))) {
            android.util.Log.i("JuYiScan", "DY_NO_PARCEL_ONLY_VOUCHERS");
            return new Result(List.of(), Map.of(), 0, true);
        }

        var orders = new ArrayList<Order>();
        var stations = new LinkedHashMap<String, Order.Station>();
        String previousPage = "";
        int unchanged = 0;
        boolean finished = false;
        for (int page = 0; page < 24; page++) {
            List<Card> cards = cards(screen);
            int overlap = overlap(orders, cards);
            for (int i = overlap; i < cards.size(); i++) {
                Card card = cards.get(i);
                session.progress("正在读取抖音物流 · 已读取 " + orders.size() + " 笔");
                if (card.station() != null && !card.order().code().isEmpty()) {
                    orders.add(card.order());
                    stations.put(card.order().code(), card.station());
                    continue;
                }
                Card current = cards(session.nodes()).stream().filter(item -> item.order().overlaps(card.order()))
                    .min(Comparator.comparingInt(item -> Math.abs(item.button().y() - card.button().y())))
                    .orElse(null);
                orders.add(current == null ? card.order() : readLogistics(session, current, stations));
            }
            if ((expected > 0 && orders.size() >= expected) || has(screen, "没有更多订单")
                || has(screen, "已展示全部订单") || has(screen, "没有更多了") || has(screen, "帮您查找订单")) {
                finished = true;
                break;
            }
            String signature = cards.stream().map(card -> card.order().title() + '@' + card.button().y())
                .reduce("", (left, right) -> left + '\n' + right);
            if (signature.equals(previousPage) && overlap == cards.size()) unchanged++; else unchanged = 0;
            if (unchanged >= 2) {
                finished = !signature.isEmpty();
                break;
            }
            previousPage = signature;
            session.scroll(445);
            SystemClock.sleep(550);
            screen = session.nodes();
            if (waitingTab(screen) == null) throw new IOException("已离开抖音待收货页面，请重新刷新。");
        }
        if (orders.isEmpty()) throw new IOException("抖音订单页有内容，暂未识别到快递订单。");
        boolean complete = finished && (expected < 0 || expected == orders.size())
            && orders.stream().noneMatch(order -> order.state() == Order.State.UNKNOWN);
        return new Result(List.copyOf(orders), Map.copyOf(stations), expected, complete);
    }

    private static List<ScreenText> openWaitingTab(ScanSession session) throws Exception {
        for (int attempt = 0; attempt < 12; attempt++) {
            SystemClock.sleep(attempt == 0 ? 780 : 600);
            if (attempt > 0 && session.dismissPopupIfAny()) continue;
            List<ScreenText> screen = session.nodes();
            ScreenText waiting = waitingTab(screen);
            if (waiting != null) return selectWaiting(session, waiting);

            ScreenText orders = named(screen, "我的订单", 240, 1440, 0, 430);
            if (orders != null) {
                session.click(orders);
                continue;
            }
            ScreenText profile = named(screen, "我", 1670, ShellHelper.HEIGHT, 800, ShellHelper.WIDTH);
            if (profile != null && (profile.node() == null || !profile.node().isSelected())) {
                session.click(profile);
                continue;
            }
            if (has(screen, "请先登录") || has(screen, "登录后查看订单")) throw new IOException("请先登录抖音，再刷新。");

            if (attempt >= 2) {
                List<ScreenText> picture = session.ocr();
                ScreenText tab = waitingTab(picture);
                if (tab != null) return selectWaiting(session, tab);
                ScreenText ordersEntry = named(picture, "我的订单", 240, 1440, 0, 430);
                if (ordersEntry != null) {
                    session.tap(ordersEntry);
                    continue;
                }
                ScreenText profileEntry = named(picture, "我", 1670, ShellHelper.HEIGHT, 800, ShellHelper.WIDTH);
                if (profileEntry != null && profile == null) session.tap(profileEntry);
            }
        }
        throw new IOException("没有找到抖音的「待收货/使用」入口。");
    }

    private static List<ScreenText> selectWaiting(ScanSession session, ScreenText waiting) throws Exception {
        session.click(waiting);
        for (int attempt = 0; attempt < 9; attempt++) {
            SystemClock.sleep(attempt == 0 ? 950 : 530);
            List<ScreenText> screen = session.nodes();
            ScreenText tab = waitingTab(screen);
            if (tab == null) continue;
            if (empty(screen)) return screen;
            if (!cards(screen).isEmpty() && (tab.x() != waiting.x() || onWaitingTab(screen, tab))) return screen;
            if (attempt == 4 && tab.x() == waiting.x() && !onWaitingTab(screen, tab)) session.click(tab);
        }
        List<ScreenText> ready = session.nodes();
        if (waitingTab(ready) != null) {
            ScreenText current = waitingTab(ready);
            if (onWaitingTab(ready, current)) return ready;
            List<ScreenText> picture = session.ocr();
            if (waitingTab(picture) != null && (empty(picture) || onWaitingTab(picture, waitingTab(picture)))) return picture;
        }
        try {
            android.util.Log.i("JuYiScan", LogConfig.logScreen("DY_WAITING_FAIL", ready));
            android.util.Log.i("JuYiScan", LogConfig.logScreen("DY_WAITING_FAIL_OCR", session.ocr()));
        } catch (Exception ignored) {}
        throw new IOException("已进入抖音订单页，但暂未确认「待收货/使用」列表加载完成。");
    }

    private static ScreenText waitingTab(List<ScreenText> lines) {
        if (!has(lines, "全部订单") && !has(lines, "订单、商品") && !has(lines, "订单、快递")) return null;
        return lines.stream().filter(line -> line.y() >= 310 && line.y() <= 690)
            .filter(line -> WAITING.matcher(text(line.text())).matches())
            .min(Comparator.<ScreenText, Boolean>comparing(line -> !text(line.text()).contains("使用"))
                .thenComparingInt(line -> line.bounds().width())).orElse(null);
    }

    private static boolean onWaitingTab(List<ScreenText> lines, ScreenText tab) {
        if (tab.node() != null && tab.node().isSelected()) return true;
        return tab.x() >= 300 && tab.x() <= 590 && named(lines, "全部", 335, 500, 0, 180) == null;
    }

    private static boolean empty(List<ScreenText> lines) {
        return lines.stream().filter(line -> line.y() > 510 && line.y() < 1280)
            .filter(line -> line.x() > 180 && line.x() < 740)
            .anyMatch(line -> EMPTY.matcher(text(line.text())).matches());
    }

    private static List<Card> cards(List<ScreenText> lines) {
        var cards = new ArrayList<Card>();
        int previousButton = 450;
        for (ScreenText button : lines) {
            if (!text(button.text()).matches("查看物流|物流详情|查物流") || button.y() <= previousButton + 35) continue;
            int start = previousButton;
            previousButton = button.y();
            String title = lines.stream().filter(line -> line.y() >= start + 45 && line.y() < button.y() - 95)
                .filter(line -> line.x() >= 180 && line.x() < 490 && line.bounds().width() > 175)
                .filter(line -> !text(line.text()).matches(".*(?:确认收货|预计|退款|实付|取件码|取货码|商品规格|联系商家).*"))
                .filter(line -> text(line.text()).length() >= 6)
                .min(Comparator.comparingInt(ScreenText::y).thenComparingInt(line -> line.text().length()))
                .map(line -> line.text().replace('\n', ' ').strip()).orElse("");
            if (title.isEmpty()) continue;
            ScreenText summary = lines.stream().filter(line -> line.y() > start && line.y() < button.y() && line.x() < 350)
                .filter(line -> state(line.text()) != Order.State.UNKNOWN)
                .max(Comparator.<ScreenText, Boolean>comparing(line -> !code(line.text()).isEmpty())
                    .thenComparingInt(ScreenText::y).thenComparingInt(line -> line.text().length())).orElse(null);
            String place = "";
            if (summary != null && state(summary.text()) == Order.State.PICKUP) {
                var deposited = DEPOSIT.matcher(text(summary.text()));
                if (deposited.find()) place = deposited.group(1).split("请(?:您|凭|及时)|联系电话|收货地址", 2)[0];
            }
            Order order = new Order(title, "", "", summary == null ? Order.State.UNKNOWN : state(summary.text()),
                summary == null ? "" : code(summary.text()), summary == null ? "" : clean(summary.text()));
            cards.add(new Card(order, button, place.isBlank() ? null : new Order.Station(place, "")));
        }
        return cards;
    }

    private static int overlap(List<Order> history, List<Card> page) {
        for (int count = Math.min(history.size(), page.size()); count > 0; count--) {
            boolean matches = true;
            for (int i = 0; i < count; i++) {
                if (!history.get(history.size() - count + i).overlaps(page.get(i).order())) {
                    matches = false;
                    break;
                }
            }
            if (matches) return count;
        }
        return 0;
    }

    private static Order readLogistics(ScanSession session, Card card, Map<String, Order.Station> stations) throws Exception {
        session.click(card.button());
        SystemClock.sleep(1200);
        List<ScreenText> screen = session.nodes();
        if (waitingTab(screen) != null) return card.order();
        boolean hasState = screen.stream().anyMatch(line -> state(line.text()) != Order.State.UNKNOWN);
        boolean needsCode = screen.stream().anyMatch(line -> state(line.text()) == Order.State.PICKUP) && pickup(screen) == null;
        if (!hasState || needsCode) {
            List<ScreenText> picture = session.ocr();
            if (!hasState || pickup(picture) != null) screen = picture;
        }
        Order order = parseLogistics(card.order(), screen, stations);
        session.back();
        for (int attempt = 0; attempt < 5; attempt++) {
            SystemClock.sleep(380);
            if (waitingTab(session.nodes()) != null) return order;
        }
        throw new IOException("无法从抖音物流详情返回待收货页面。");
    }

    private static Order parseLogistics(Order original, List<ScreenText> lines, Map<String, Order.Station> stations) {
        ScreenText status = lines.stream().filter(line -> line.x() < 380 && line.y() > 260 && line.y() < 1490)
            .filter(line -> state(line.text()) != Order.State.UNKNOWN).findFirst().orElse(null);
        PhoneInfo.Recipient recipientInfo = PhoneInfo.extractRecipient(lines);
        String courierPhone = PhoneInfo.extractCourierPhone(lines);
        Order.State deliveryState = status == null ? original.state() : state(status.text());
        String update = status == null ? original.logistics() : clean(status.text());
        String pickupCode = deliveryState == Order.State.PICKUP ? original.code() : "";
        if (deliveryState == Order.State.PICKUP) {
            Pickup pickup = pickup(lines);
            if (pickup != null) {
                pickupCode = pickup.code();
                List<ScreenText> block = lines.stream().filter(line -> Math.abs(line.y() - pickup.label().y()) < 180)
                    .filter(line -> !text(line.text()).matches(".*(?:收货地址|运单号|订单号|收件人|联系电话|您的快件|请凭).*"))
                    .collect(java.util.stream.Collectors.toList());
                String name = block.stream().filter(line -> text(line.text()).matches(".{3,45}(?:驿站|服务点|快递柜|自提点).*"))
                    .map(line -> clean(line.text())).findFirst().orElse("");
                if (!name.isEmpty()) {
                    String address = block.stream().map(line -> clean(line.text()))
                        .filter(line -> line.length() < 65 && !line.equals(name) && ADDRESS.matcher(line).find()).findFirst().orElse("");
                    stations.put(pickupCode, new Order.Station(name, address, PhoneInfo.extractStationPhone(lines)));
                }
            }
        }
        return new Order(original.title(), original.date(), original.price(), deliveryState, pickupCode, update,
            original.carrier(), original.trackingNo(), courierPhone, recipientInfo.name(), recipientInfo.phone());
    }

    private static Order.State state(String raw) {
        String label = text(raw);
        if (label.matches("(?:待取件|已到驿站|可取件|待自提).*") || !code(raw).isEmpty()) return Order.State.PICKUP;
        if (label.matches("(?:运输中|派送中|已揽收|运送中).*")) return Order.State.SHIPPING;
        if (label.matches("(?:已签收|已取件|已送达).*")) return Order.State.SIGNED;
        return Order.State.UNKNOWN;
    }

    private static String code(String raw) {
        var match = PICKUP_CODE.matcher(text(raw).replaceAll("[﹣–—−_]", "-"));
        return match.find() ? match.group(1) : "";
    }

    private static Pickup pickup(List<ScreenText> lines) {
        for (ScreenText label : lines) {
            String code = code(label.text());
            if (!code.isEmpty()) return new Pickup(code, label);
            if (!text(label.text()).matches("(?:取件码|取货码)[:：]?")) continue;
            for (ScreenText candidate : lines) {
                int distance = candidate.x() - label.bounds().right;
                if (distance < -8 || distance > 380 || Math.abs(candidate.y() - label.y()) > 32) continue;
                String value = text(candidate.text()).replaceAll("[﹣–—−_]", "-");
                if (value.matches(CODE_VALUE)) return new Pickup(value, label);
            }
        }
        return null;
    }

    private static ScreenText named(List<ScreenText> lines, String label, int top, int bottom, int left, int right) {
        return lines.stream().filter(line -> line.x() >= left && line.x() <= right && line.y() >= top && line.y() <= bottom)
            .filter(line -> text(line.text()).equals(label))
            .min(Comparator.comparingInt(line -> line.bounds().width())).orElse(null);
    }

    private static boolean has(List<ScreenText> lines, String value) {
        return lines.stream().anyMatch(line -> text(line.text()).contains(value));
    }

    private static String text(String value) { return ScreenText.compact(value); }

    private static String clean(String value) {
        String safe = value.replace('\n', ' ').replaceAll("[0-9]{10,}|[0-9]{3}[*＊]{3,}[0-9]{2,}", "[号码已隐藏]").strip();
        return safe.length() <= 150 ? safe : safe.substring(0, 149) + "…";
    }

    private record Card(Order order, ScreenText button, Order.Station station) {}
    private record Pickup(String code, ScreenText label) {}
}

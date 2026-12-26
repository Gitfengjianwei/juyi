package dev.codex.pickup;

import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class PinduoduoSource implements ScanSource {
    private static final Pattern TOTAL = Pattern.compile("全部[（(]?(\\d{1,3})[）)]?");
    private static final Pattern CODE = Pattern.compile("(?:取件码|取货码)[:：]?([A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|[0-9]{4,8})(?![0-9])");
    private static final Pattern ADDRESS = Pattern.compile("入口|[0-9一二三四五六]楼|[东西南北]门|[0-9]号|[0-9]栋");
    private static final Pattern PRIVATE_NUMBER = Pattern.compile("(?<![0-9])(?:[0-9]{10,}|[0-9]{3}[*＊]{3,}[0-9]{2,})(?![0-9])");
    private static final Pattern ARRIVED = Pattern.compile("(?:已到达|已到站|已存放在|已存放至|已暂存至|已暂存于|已放入|已送达)[:：]?");
    private static final Pattern STATION_TYPE = Pattern.compile("驿站|代收点|自提点|服务[点站]|快递柜|自提柜|取件点");
    private static final Pattern PLACE_END = Pattern.compile("[,，。;；!！\\n]|请(?:您|凭|及时|尽快)|取件码|取货码|联系(?:站点|电话|快递员)|联系电话");

    @Override public Result scan(ScanSession session) throws Exception {
        List<ScreenText> lines = openOrderTab(session);
        int expected = total(lines);
        if (expected == 0 || empty(lines)) {
            android.util.Log.i("JuYiScan", LogConfig.logScreen("PDD_EMPTY_Hit exp=" + expected + " empty=" + empty(lines), lines));
            if (expected == 0 && !empty(lines) && !has(lines, "暂无")) {
                // total() might be reading badge "0" from another tab; if no explicit empty text, don't assume empty immediately
                SystemClock.sleep(900);
                lines = session.nodes();
            }
            if (expected == 0 || empty(lines)) return new Result(List.of(), Map.of(), Math.max(0, expected), true);
        }

        var orders = new ArrayList<Order>();
        var stations = new LinkedHashMap<String, Order.Station>();
        String previous = "";
        for (int page = 0; page < 28; page++) {
            List<Card> items = orderCards(lines);
            String signature = items.stream().map(item -> item.order().title() + "|" + item.button().y())
                .reduce("", (left, right) -> left + '\n' + right);
            if (page > 0 && !signature.isEmpty() && signature.equals(previous)) break;
            previous = signature;
            int overlap = overlap(orders, items);
            for (int i = overlap; i < items.size(); i++) {
                Card card = items.get(i);
                session.progress("正在读取拼多多物流 · 已读取 " + orders.size() + " 笔");
                Order listed = card.order();
                if (card.hasPickupLocation() && !listed.code().isEmpty()) {
                    stations.put(listed.code(), card.station());
                    orders.add(listed);
                    continue;
                }
                Card current = orderCards(session.nodes()).stream()
                    .filter(candidate -> candidate.order().overlaps(card.order()))
                    .min(Comparator.comparingInt(candidate -> Math.abs(candidate.button().y() - card.button().y())))
                    .orElse(null);
                Order order = current == null ? card.order() : withDetails(session, current, stations);
                orders.add(order);
            }
            if (expected >= 0 && orders.size() >= expected) break;
            session.scroll(430);
            SystemClock.sleep(540);
            lines = session.nodes();
            if (!isOrderList(lines)) throw new IOException("已离开拼多多待收货页面，请重新刷新。");
        }
        return new Result(List.copyOf(orders), Map.copyOf(stations), expected, expected >= 0 && expected == orders.size()
            && orders.stream().noneMatch(order -> order.state() == Order.State.UNKNOWN));
    }

    private static List<ScreenText> openOrderTab(ScanSession session) throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            SystemClock.sleep(attempt == 0 ? 400 : 650);
            if (attempt > 0 && session.dismissPopupIfAny()) continue;
            List<ScreenText> screen = session.nodes();
            if (isOrderList(screen)) {
                ScreenText waiting = exact(screen, "待收货", 235, 350, 565);
                if (waiting != null && waiting.node() != null && !waiting.node().isSelected()) {
                    session.click(waiting);
                    continue;
                }
                if (total(screen) >= 0 || empty(screen)) return screen;
                continue;
            }
            ScreenText profileOrders = exact(screen, "待收货", 450, 720, 600);
            if (profileOrders != null && has(screen, "个人中心")) {
                session.click(profileOrders);
                continue;
            }
            ScreenText profile = exact(screen, "个人中心", 1740, ShellHelper.HEIGHT, 800);
            if (profile != null) {
                session.click(profile);
                continue;
            }
            if (has(screen, "登录后查看订单") || has(screen, "请登录")) {
                throw new IOException("请先登录拼多多，再刷新。");
            }
            if (has(screen, "物流详情") || has(screen, "物流服务") || detailAnchor(screen) != null) {
                session.back();
                continue;
            }
            if (attempt >= 3 && !screen.isEmpty()) {
                List<ScreenText> picture = session.ocr();
                ScreenText tab = exact(picture, "个人中心", 1740, ShellHelper.HEIGHT, 800);
                if (tab != null) session.tap(tab);
            }
        }
        throw new IOException("没有找到拼多多的「待收货」入口。");
    }

    private static boolean isOrderList(List<ScreenText> lines) {
        return exact(lines, "待收货", 235, 350, 565) != null
            && (has(lines, "我的订单") || (has(lines, "待付款") && has(lines, "全部")));
    }

    private static int total(List<ScreenText> lines) {
        for (ScreenText line : lines) {
            if (line.x() > 215 || line.y() < 355 || line.y() > 475) continue;
            var total = TOTAL.matcher(normalize(line.text()));
            if (total.matches()) return Integer.parseInt(total.group(1));
        }
        return -1;
    }

    private static boolean empty(List<ScreenText> lines) {
        return has(lines, "暂无相关订单") || has(lines, "没有相关订单") || has(lines, "暂无订单") || has(lines, "暂无待收货订单");
    }

    private static List<Card> orderCards(List<ScreenText> lines) {
        var result = new ArrayList<Card>();
        List<ScreenText> buttons = lines.stream().filter(line -> line.y() > 480 && line.x() > 280)
            .filter(line -> normalize(line.text()).equals("查看物流"))
            .collect(java.util.stream.Collectors.toList());
        int previous = 450;
        for (int i = 0; i < buttons.size(); i++) {
            ScreenText button = buttons.get(i);
            if (i > 0 && Math.abs(button.y() - buttons.get(i - 1).y()) < 32) continue;
            int lower = previous;
            previous = button.y();
            ScreenText header = lines.stream().filter(line -> line.x() > 810 && line.y() > lower && line.y() < button.y() - 95)
                .filter(line -> normalize(line.text()).matches("(?:待收货|已发货|待确认收货|待取件|已签收)(?:订单状态)?"))
                .max(Comparator.comparingInt(ScreenText::y)).orElse(null);
            if (header == null) continue;
            String title = product(lines, header.y(), button.y());
            if (title.isEmpty()) continue;
            int nextButton = i + 1 < buttons.size() ? buttons.get(i + 1).y() : ShellHelper.HEIGHT;
            int nextHeader = lines.stream().filter(line -> line.x() > 810 && line.y() > button.y() + 12 && line.y() < nextButton)
                .filter(line -> normalize(line.text()).matches("(?:待收货|已发货|待确认收货)(?:订单状态)?"))
                .mapToInt(ScreenText::y).min().orElse(nextButton);
            ScreenText summary = lines.stream().filter(line -> line.x() < 370 && line.y() >= button.y() + 28 && line.y() < nextHeader)
                .filter(line -> stateOf(line.text()) != Order.State.UNKNOWN)
                .findFirst().orElse(null);
            Order.State state = summary == null ? Order.State.UNKNOWN : stateOf(summary.text());
            String text = summary == null ? "" : summary.text();
            Order.Station station = state == Order.State.PICKUP ? listStation(text) : null;
            String pickupCode = state == Order.State.PICKUP ? code(text) : "";
            String logistics = station == null ? logisticsText(text) : "已到达" + station.name();
            result.add(new Card(new Order(title, "", "", state, pickupCode, logistics), button, station));
        }
        return result;
    }

    private static Order.Station listStation(String summary) {
        String text = normalize(summary);
        var arrived = ARRIVED.matcher(text);
        if (!arrived.find()) return null;
        String place = PLACE_END.split(text.substring(arrived.end()), 2)[0].strip();
        if (place.isEmpty() || place.length() > 96 || hasPersonalAddress(place) || PRIVATE_NUMBER.matcher(place).find()) return null;
        if (place.startsWith("[") || place.startsWith("【")) {
            int close = place.indexOf(place.startsWith("[") ? ']' : '】');
            if (close < 2) return null;
            String name = place.substring(1, close);
            String address = place.substring(close + 1).replaceFirst("^[:：]", "");
            if (STATION_TYPE.matcher(name).find()) return new Order.Station(name, address);
        }
        return STATION_TYPE.matcher(place).find() ? new Order.Station(place, "") : null;
    }

    private static String product(List<ScreenText> lines, int header, int button) {
        return lines.stream().filter(line -> line.x() >= 155 && line.x() < 405)
            .filter(line -> line.y() >= header + 46 && line.y() <= Math.min(header + 240, button - 58))
            .filter(line -> line.bounds().width() > 110 && !normalize(line.text()).matches("[0-9¥￥.,x×+%-]+"))
            .min(Comparator.comparingInt(ScreenText::y).thenComparingInt(line -> line.text().length()))
            .map(line -> line.text().replaceFirst("^商品名称[：: ]*", "").replace('\n', ' ').strip()).orElse("");
    }

    private static int overlap(List<Order> history, List<Card> page) {
        for (int count = Math.min(history.size(), page.size()); count > 0; count--) {
            boolean matches = true;
            for (int i = 0; i < count; i++) {
                if (!history.get(history.size() - count + i).overlaps(page.get(i).order())) { matches = false; break; }
            }
            if (matches) return count;
        }
        return 0;
    }

    private static Order withDetails(ScanSession session, Card card, Map<String, Order.Station> stations) throws Exception {
        session.click(card.button());
        List<ScreenText> detail = List.of();
        for (int attempt = 0; attempt < 5; attempt++) {
            SystemClock.sleep(attempt == 0 ? 900 : 380);
            detail = session.nodes();
            if (detailAnchor(detail) != null) break;
        }
        if (isOrderList(detail)) return card.order();
        if (detailAnchor(detail) == null) detail = session.ocr();
        ScreenText entry = detailAnchor(detail);
        Order result = entry == null ? card.order() : enrichOrder(card.order(), detail, entry, stations);
        if (card.station() != null && result.state() == Order.State.PICKUP && !result.code().isEmpty()
            && (card.order().code().isEmpty() || result.code().equals(card.order().code()))) {
            stations.putIfAbsent(result.code(), card.station());
        }
        session.back();
        for (int attempt = 0; attempt < 5; attempt++) {
            SystemClock.sleep(400);
            if (isOrderList(session.nodes())) return result;
        }
        throw new IOException("无法从拼多多物流详情返回待收货页面。");
    }

    private static ScreenText detailAnchor(List<ScreenText> screen) {
        if (isOrderList(screen)) return null;
        return screen.stream().filter(line -> line.x() < 340 && line.y() > 420 && line.y() < 1640)
            .filter(line -> stateOf(line.text()) != Order.State.UNKNOWN)
            .findFirst().orElse(null);
    }

    private static Order enrichOrder(Order original, List<ScreenText> screen, ScreenText status, Map<String, Order.Station> stations) {
        Order.State state = stateOf(status.text());
        List<ScreenText> section = screen.stream().filter(line -> line.x() >= 60 && line.x() < 460)
            .filter(line -> line.y() >= status.y() - 20 && line.y() < status.y() + 190)
            .filter(line -> !hasPersonalAddress(line.text())).collect(java.util.stream.Collectors.toList());
        String details = section.stream().filter(line -> line.y() > status.y() + 16 && line.x() < 290)
            .map(ScreenText::text).filter(text -> text.length() > 8 && !normalize(text).startsWith("展开"))
            .map(PinduoduoSource::logisticsText).filter(text -> !text.isEmpty()).findFirst().orElse(original.logistics());
        String code = original.code();
        if (state == Order.State.PICKUP) {
            String recognized = section.stream().map(ScreenText::text).map(PinduoduoSource::code)
                .filter(value -> !value.isEmpty()).findFirst().orElse("");
            if (!recognized.isEmpty()) code = recognized;
            String station = section.stream().map(ScreenText::text).filter(text -> text.length() < 58)
                .filter(text -> text.matches(".*(?:驿站|服务点|快递柜|自提点).*"))
                .filter(text -> !text.matches(".*(?:联系电话|快件已|请凭|取件码).*"))
                .map(PinduoduoSource::logisticsText).findFirst().orElse("");
            if (!code.isEmpty() && !station.isEmpty()) {
                String address = section.stream().map(ScreenText::text).filter(text -> !text.equals(station))
                    .filter(text -> text.length() < 65 && ADDRESS.matcher(text).find())
                    .map(PinduoduoSource::logisticsText).findFirst().orElse("");
                stations.put(code, new Order.Station(station, address, PhoneInfo.extractStationPhone(screen)));
            }
        } else {
            code = "";
        }
        PhoneInfo.Recipient recipientInfo = PhoneInfo.extractRecipient(screen);
        String courierPhone = PhoneInfo.extractCourierPhone(screen);
        return new Order(original.title(), original.date(), original.price(), state, code, details,
            original.carrier(), original.trackingNo(), courierPhone,
            recipientInfo.name().isEmpty() ? original.recipient() : recipientInfo.name(),
            recipientInfo.phone().isEmpty() ? original.recipientPhone() : recipientInfo.phone());
    }

    private static boolean hasPersonalAddress(String text) {
        return text.contains("收货地址") || text.contains("下单人") || text.contains("订单号") || text.contains("运单号");
    }

    private static String logisticsText(String text) {
        String clean = PRIVATE_NUMBER.matcher(text.replace('\n', ' ')).replaceAll("[号码已隐藏]").strip();
        return clean.length() > 170 ? clean.substring(0, 169) + "…" : clean;
    }

    private static Order.State stateOf(String text) {
        String value = normalize(text);
        if (value.startsWith("待取件") || value.startsWith("可取件") || value.startsWith("已到驿站")) return Order.State.PICKUP;
        if (value.startsWith("已签收") || value.startsWith("已取件") || value.startsWith("已送达")) return Order.State.SIGNED;
        if (value.startsWith("运输中") || value.startsWith("派送中") || value.startsWith("已揽收") || value.startsWith("在路上")) return Order.State.SHIPPING;
        return Order.State.UNKNOWN;
    }

    private static String code(String text) {
        var match = CODE.matcher(normalize(text));
        return match.find() ? match.group(1) : "";
    }

    private static String normalize(String text) { return ScreenText.compact(text).replaceAll("[﹣–—−_]", "-"); }

    private static boolean has(List<ScreenText> lines, String text) {
        return lines.stream().anyMatch(line -> normalize(line.text()).contains(text));
    }

    private static ScreenText exact(List<ScreenText> lines, String text, int top, int bottom, int left) {
        return lines.stream().filter(line -> line.y() >= top && line.y() <= bottom && line.x() >= left)
            .filter(line -> normalize(line.text()).equals(text))
            .min(Comparator.comparingInt(line -> line.bounds().width())).orElse(null);
    }

    private record Card(Order order, ScreenText button, Order.Station station) {
        boolean hasPickupLocation() {
            return station != null && (!station.address().isBlank()
                || !station.name().matches("(?:妈妈|菜鸟|兔喜)?(?:驿站|代收点|自提点|服务[点站]|快递柜|自提柜|取件点)"));
        }
    }
}

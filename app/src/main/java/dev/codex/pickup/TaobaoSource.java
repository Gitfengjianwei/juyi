package dev.codex.pickup;

import android.graphics.Rect;
import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class TaobaoSource implements ScanSource {
    private static final Pattern PICKUP_CODE = Pattern.compile(
        "(?:取件码|取货码)[:：]?([A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|[0-9]{4,8})(?![0-9])");
    private static final Pattern PRICE = Pattern.compile("(?:实付款|实付|¥|￥)[¥￥]?([0-9]+(?:\\.[0-9]{1,2})?)");
    private static final Pattern DATE = Pattern.compile("(?<![0-9])((?:0?[1-9]|1[0-2])\\.[0-3]?[0-9])(?![0-9])");
    private static final Pattern ORDER_BADGE = Pattern.compile("(?:待收货)([0-9]{1,3})(?:笔|单|个)?$");
    private static final Pattern ADDRESS = Pattern.compile("入口|一楼|[0-9一二三四五六七八九十]楼|[东西南北]门|[0-9A-Za-z]+(?:号|栋|座|层|单元|室|幢|期)|路|街|巷|弄|道|园区|广场|中心|大厦");
    private static final Rect VIEWPORT = new Rect(0, 0, ShellHelper.WIDTH, ShellHelper.HEIGHT);
    private static final int PROFILE_SETTLE_MS = 2500;

    @Override public Result scan(ScanSession session) throws Exception {
        List<ScreenText> list = openOrders(session);
        int expected = headerCount;
        var orders = new ArrayList<Order>();
        boolean end = false;
        int stationary = 0;
        int pagesWithoutNewOrders = 0;
        String previousPage = "";
        for (int page = 0; page < 32; page++) {
            session.progress("正在读取淘宝订单 · 已读取 " + orders.size() + " 笔" + (expected < 0 ? "" : " / " + expected));
            if (page == 0) logScreen("taobao_list", list);
            Page current = parse(list);
            List<Card> cards = current.orders();
            if (cards.stream().anyMatch(TaobaoSource::needsPicture)) cards = enrichFromPicture(cards, session.ocr());
            int previousCount = orders.size();
            merge(orders, cards);
            {
                StringBuilder dbg = new StringBuilder("TB_PAGE " + page + " cards=" + cards.size() + " total=" + orders.size() + " :: ");
                for (Card c : cards) dbg.append(c.order().date()).append('/').append(c.order().price()).append('/').append(c.order().state()).append('/').append(c.order().code()).append('/').append(c.order().title().length()).append('/').append(c.order().logistics() == null ? '-' : c.order().logistics().length()).append(" | ");
                android.util.Log.i("JuYiScan", dbg.toString());
            }
            if (orders.size() == previousCount) pagesWithoutNewOrders++; else pagesWithoutNewOrders = 0;
            if (cards.isEmpty()) {
                if (pagesWithoutNewOrders >= 2) { end = true; break; }
            }
            if (current.footer() || current.empty()) {
                end = true;
                break;
            }
            if (!current.signature().isEmpty() && current.signature().equals(previousPage)) stationary++; else stationary = 0;
            if (stationary >= 3) {
                end = expected >= 0 && expected == orders.size();
                break;
            }
            if (expected > 0 && orders.size() == expected && pagesWithoutNewOrders >= 3) {
                end = true;
                break;
            }
            previousPage = current.signature();
            session.scroll(470);
            SystemClock.sleep(480);
            list = session.nodes();
            if (!looksLikeOrders(list)) {
                SystemClock.sleep(450);
                list = session.nodes();
                if (!looksLikeOrders(list)) throw new IOException("没有留在淘宝待收货页面，已停止扫描。");
            }
        }
        var unique = new LinkedHashMap<String, Order>();
        for (Order o : orders) {
            if (!validDate(o)) {
                boolean covered = false;
                for (Order e : unique.values()) {
                    if (ScreenText.compact(e.title()).equals(ScreenText.compact(o.title())) && e.state() == o.state() && e.code().equals(o.code()) && validDate(e)) { covered = true; break; }
                }
                if (covered) continue;
            }
            String k = ScreenText.compact(o.title()) + "|" + o.state() + "|" + o.code() + "|" + (validDate(o) ? o.date() : "");
            Order prev = unique.get(k);
            if (prev == null) unique.put(k, o);
            else if (!validDate(prev) && validDate(o)) unique.put(k, o);
        }
        orders = new ArrayList<>(unique.values());
        boolean complete = end && (expected < 0 || orders.size() == expected) && (orders.isEmpty() || !orders.stream().allMatch(order -> order.state() == Order.State.UNKNOWN));
        android.util.Log.d("PickupQA", "Taobao list count=" + orders.size() + " expected=" + expected + " end=" + end);
        Map<String, Order.Station> stations = complete ? scanStations(session, orders) : Map.of();
        return new Result(List.copyOf(orders), Map.copyOf(stations), expected, complete);
    }

    private static String orderKey(Order o) {
        return ScreenText.compact(o.title()) + "|" + o.date() + "|" + o.price() + "|" + o.state() + "|" + o.code();
    }

    private static Map<String, Order.Station> scanStations(ScanSession session, List<Order> orders) {
        var stations = new LinkedHashMap<String, Order.Station>();
        var processed = new HashSet<String>();
        String previousPage = "";
        int total = orders.size();
        try {
            for (int page = 0; page < 32; page++) {
                Page current = parse(session.nodes());
                while (true) {
                    Card card = current.orders().stream()
                        .filter(item -> item.logistics() != null)
                        .filter(item -> !processed.contains(orderKey(item.order())))
                        .findFirst().orElse(null);
                    if (card == null) break;
                    Order target = card.order();
                    processed.add(orderKey(target));
                    session.progress("正在读取物流与驿站 · " + processed.size() + " / " + total);
                    Detail detail = readStation(session, card.logistics(), target.code());
                    if (detail != null) {
                        if (detail.station() != null && !target.code().isEmpty()) stations.put(target.code(), detail.station());
                        for (int i = 0; i < orders.size(); i++) {
                            Order o = orders.get(i);
                            if (!orderKey(o).equals(orderKey(target))) continue;
                            orders.set(i, new Order(o.title(), o.date(), o.price(), o.state(), o.code(),
                                detail.logistics().isEmpty() ? o.logistics() : detail.logistics(),
                                detail.carrier().isEmpty() ? o.carrier() : detail.carrier(),
                                detail.trackingNo().isEmpty() ? o.trackingNo() : detail.trackingNo(),
                                detail.contactPhone().isEmpty() ? o.contactPhone() : detail.contactPhone(),
                                detail.recipient().isEmpty() ? o.recipient() : detail.recipient(),
                                detail.recipientPhone().isEmpty() ? o.recipientPhone() : detail.recipientPhone()));
                            break;
                        }
                    }
                    current = parse(session.nodes());
                }
                if (processed.size() >= total || (!current.signature().isEmpty() && current.signature().equals(previousPage))) break;
                previousPage = current.signature();
                session.scroll(-475);
                SystemClock.sleep(460);
            }
        } catch (Exception unavailable) {
            android.util.Log.d("PickupQA", "Station extraction stopped: " + unavailable.getClass().getSimpleName());
        }
        android.util.Log.d("PickupQA", "Station extraction attempted=" + processed.size() + " parsed=" + stations.size());
        return stations;
    }
    private int headerCount = -1;

    private List<ScreenText> openOrders(ScanSession session) throws Exception {
        SystemClock.sleep(1050);
        for (int attempt = 0; attempt < 8; attempt++) {
            if (attempt > 0 && session.dismissPopupIfAny()) continue;
            List<ScreenText> nodes = session.nodes();
            if (looksLikeOrders(nodes)) {
                session.back();
                SystemClock.sleep(750);
                continue;
            }
            List<ScreenText> screen = nodes;
            ScreenText homeOrders = homeOrders(screen);
            ScreenText profile = first(screen, "我的淘宝", 1500, ShellHelper.HEIGHT);
            if (homeOrders == null) {
                screen = session.ocr();
                homeOrders = homeOrders(screen);
                if (profile == null) profile = first(screen, "我的淘宝", 1500, ShellHelper.HEIGHT);
            }
            if (homeOrders != null) {
                OrderEntry entry = awaitOrderBadge(session);
                if (entry == null) continue;
                headerCount = entry.count();
                session.tap(entry.button());
                SystemClock.sleep(1300);
                List<ScreenText> afterTap = session.nodes();
                if (looksLikeOrders(afterTap)) return scrollTop(session, afterTap);
            } else if (profile != null) {
                session.tap(profile);
                SystemClock.sleep(450);
            } else {
                if (contains(screen, "密码登录") || contains(screen, "立即登录")) throw new IOException("请先在淘宝登录，再刷新。");
                SystemClock.sleep(700);
            }
        }
        throw new IOException("没有找到淘宝的「待收货」入口。");
    }

    private record OrderEntry(ScreenText button, int count) {}

    private static OrderEntry awaitOrderBadge(ScanSession session) throws Exception {
        session.progress("正在等待淘宝更新待收货数量…");
        // Taobao initially exposes 待收货0 while the profile is still loading.
        SystemClock.sleep(PROFILE_SETTLE_MS);
        ScreenText button = null;
        int count = -1;
        for (int attempt = 0; attempt < 4; attempt++) {
            if (attempt > 0) SystemClock.sleep(550);
            session.requireTarget();
            List<ScreenText> nodes = session.nodes();
            button = homeOrders(nodes);
            count = button == null ? -1 : badge(nodes, button);
            if (count > 0) return new OrderEntry(button, count);
        }
        List<ScreenText> picture = session.ocr();
        ScreenText visualButton = homeOrders(picture);
        if (visualButton != null) button = visualButton;
        if (button == null) return null;
        int visualCount = badge(picture, button);
        return new OrderEntry(button, visualCount >= 0 ? visualCount : count);
    }

    private static List<ScreenText> scrollTop(ScanSession session, List<ScreenText> list) throws Exception {
        ScreenText top = first(list, "顶部", 800, ShellHelper.HEIGHT);
        if (top == null && !startsAtFirstCard(list)) top = first(session.ocr(), "顶部", 800, ShellHelper.HEIGHT);
        if (top != null && top.x() > 800) {
            session.tap(top);
            SystemClock.sleep(700);
            return session.nodes();
        }
        if (startsAtFirstCard(list)) return list;
        String previous = parse(list).signature();
        for (int step = 0; step < 26; step++) {
            session.scroll(-810);
            SystemClock.sleep(415);
            list = session.nodes();
            if (startsAtFirstCard(list)) return list;
            String signature = parse(list).signature();
            if (!signature.isEmpty() && previous.equals(signature)) return list;
            previous = signature;
        }
        return list;
    }

    private static boolean startsAtFirstCard(List<ScreenText> list) {
        int tabsBottom = list.stream().filter(line -> line.y() < 570 && orderTab(line.text()))
            .mapToInt(line -> line.bounds().bottom).max().orElse(450);
        List<ScreenText> headers = headers(list, tabsBottom);
        if (headers.isEmpty()) return contains(list, "暂无相关订单") || contains(list, "暂无订单");
        return headers.get(0).y() <= tabsBottom + 95 && !contains(list, "顶部");
    }

    private static ScreenText homeOrders(List<ScreenText> lines) {
        if (!contains(lines, "我的订单") || !contains(lines, "待发货")) return null;
        return lines.stream().filter(line -> line.y() > 470 && line.y() < 1500 && line.x() > 185 && line.x() < 810)
            .filter(line -> orderTab(line.text()))
            .min(Comparator.comparingInt(line -> line.bounds().width())).orElse(null);
    }

    private static boolean orderTab(String text) {
        String value = ScreenText.compact(text);
        return value.equals("待收货") || ORDER_BADGE.matcher(value).find();
    }

    private static int badge(List<ScreenText> lines, ScreenText waiting) {
        int embeddedCount = -1;
        for (ScreenText line : lines) {
            String text = ScreenText.compact(line.text());
            if (Math.abs(line.bounds().centerX() - waiting.bounds().centerX()) > 100) continue;
            if (Math.abs(line.y() - waiting.y()) > 160) continue;
            var badge = ORDER_BADGE.matcher(text);
            if (badge.find()) embeddedCount = Math.max(embeddedCount, Integer.parseInt(badge.group(1)));
            if (line.y() < waiting.y() - 20 && line.bounds().centerX() >= waiting.bounds().centerX() + 12 && text.matches("[1-9][0-9]?")) {
                return Integer.parseInt(text);
            }
        }
        return embeddedCount;
    }

    private static boolean looksLikeOrders(List<ScreenText> screen) {
        boolean tabs = screen.stream().anyMatch(line -> line.y() < 550 && orderTab(line.text()));
        return tabs && (contains(screen, "搜索订单") || contains(screen, "全部订单") || contains(screen, "待发货"));
    }

    private static Page parse(List<ScreenText> text) {
        int listTop = text.stream().filter(line -> line.y() < 570 && orderTab(line.text()))
            .mapToInt(line -> line.bounds().bottom).max().orElse(450);
        List<ScreenText> logistics = anchors(text, "查看物流", listTop);
        var rows = localStatuses(text, listTop);
        var cards = new ArrayList<Card>();
        List<ScreenText> headers = headers(text, listTop);
        for (int i = 0; i < headers.size(); i++) {
            int from = headers.get(i).y();
            int next = i + 1 == headers.size() ? VIEWPORT.bottom : headers.get(i + 1).y();
            ScreenText button = logistics.stream().filter(line -> line.y() > from + 50 && line.y() < next).findFirst().orElse(null);
            int bottom = button == null ? next : button.bounds().bottom;
            Status status = lastStatus(rows, from + 40, button == null ? next : button.y());
            int end = status == null ? (button == null ? from : button.y() - 65) : status.y() - 12;
            String title = title(text, from, end);
            if (!title.isEmpty()) cards.add(card(text, title, status, from, bottom, button));
        }
        boolean footer = contains(text, "没有找到订单") && (contains(text, "切换账号") || contains(text, "查看全部"));
        boolean empty = contains(text, "暂无相关订单") || contains(text, "没有相关订单") || contains(text, "暂无订单");
        String signature = text.stream().filter(line -> line.y() > listTop + 20 && line.y() < 1600)
            .map(line -> line.y() + ":" + ScreenText.compact(line.text())).limit(45)
            .reduce("", (left, right) -> left + "\n" + right);
        return new Page(cards, footer, empty, signature);
    }

    private static List<ScreenText> headers(List<ScreenText> lines, int minY) {
        var headers = new ArrayList<ScreenText>();
        for (ScreenText line : lines) {
            if (line.x() < 670 || line.y() < minY + 5 || line.y() > 1870) continue;
            String value = ScreenText.compact(line.text());
            if (!value.matches("(?:卖家已发货|已发货|已签收[,，]?待确认收货|待确认收货|部分发货|商家已发货)")) continue;
            if (headers.isEmpty() || line.y() - headers.get(headers.size() - 1).y() > 35) headers.add(line);
        }
        return headers;
    }

    private static Card card(List<ScreenText> text, String title, Status status, int start, int end, ScreenText button) {
        String date = "", price = "";
        int details = status == null ? start + 35 : status.y() + 20;
        for (ScreenText line : text) {
            if (line.y() < details || line.y() > end || line.x() < 620) continue;
            String value = ScreenText.compact(line.text());
            var priceMatcher = PRICE.matcher(value);
            var dateMatcher = DATE.matcher(value);
            if (price.isEmpty() && priceMatcher.find()) price = priceMatcher.group(1);
            if (date.isEmpty() && !value.contains("¥") && !value.contains("￥") && !value.contains("实付") && dateMatcher.find()) date = dateMatcher.group(1);
        }
        Order order = new Order(title, date, price, status == null ? Order.State.UNKNOWN : status.state(), status == null ? "" : status.code(), status == null ? "" : status.text());
        return new Card(order, button, start, end);
    }

    private static String title(List<ScreenText> text, int from, int end) {
        return text.stream()
            .filter(line -> line.y() >= from + 30 && line.y() <= end && line.x() >= 135 && line.x() <= 340)
            .filter(line -> usableTitle(line.text()))
            .min(Comparator.comparingInt(ScreenText::y).thenComparingInt(ScreenText::x))
            .map(ScreenText::text).map(value -> value.replace('\n', ' ').trim()).orElse("");
    }

    private static boolean usableTitle(String text) {
        String value = ScreenText.compact(text);
        if (value.length() < 2 || value.matches("[0-9.¥￥%xX×-]+")) return false;
        for (String part : List.of("取件码", "已签收", "待取件", "运输中", "买家", "查看物流", "确认收货", "实付款", "先用后付", "延长", "红包", "加入购物车",
            "预计", "退货宝", "价保", "天无理由", "破损包退", "商家承诺", "骑士", "已发货", "正品保障", "催物流", "去支付", "暂无", "预计", "查看订单", "订单编号")) {
            if (value.contains(part)) return false;
        }
        return !value.equals("更多") && !value.equals("小贴士") && !value.contains("返现");
    }

    private static List<ScreenText> anchors(List<ScreenText> screen, String value, int min) {
        var unique = new ArrayList<ScreenText>();
        for (ScreenText line : screen) {
            if (line.y() < min || line.y() > 1890 || !ScreenText.compact(line.text()).equals(value)) continue;
            int old = -1;
            for (int i = 0; i < unique.size(); i++) if (Math.abs(unique.get(i).y() - line.y()) <= 28) { old = i; break; }
            if (old < 0) unique.add(line);
            else if (line.node() != null && line.node().isClickable()) unique.set(old, line);
        }
        return unique;
    }

    private static List<Status> localStatuses(List<ScreenText> text, int min) {
        var statuses = new ArrayList<Status>();
        for (ScreenText line : text) {
            if (line.y() < min + 8 || line.y() > 1895 || line.x() > 450) continue;
            String value = normalized(line.text());
            String code = code(value);
            Order.State state = null;
            if (value.startsWith("待取件") || !code.isEmpty()) state = Order.State.PICKUP;
            else if (value.startsWith("运输中") || value.startsWith("派送中")) state = Order.State.SHIPPING;
            else if (value.startsWith("已签收")) state = Order.State.SIGNED;
            if (state == null) continue;
            int same = -1;
            for (int i = 0; i < statuses.size(); i++) if (Math.abs(statuses.get(i).y() - line.y()) < 35) { same = i; break; }
            String summary = line.text().replace('\n', ' ').strip();
            if (same < 0) statuses.add(new Status(line.y(), state, code, summary));
            else if (!code.isEmpty() || summary.length() > statuses.get(same).text().length()) statuses.set(same, new Status(line.y(), state, code, summary));
        }
        statuses.sort(Comparator.comparingInt(Status::y));
        return statuses;
    }

    private static Status lastStatus(List<Status> statuses, int from, int to) {
        Status selected = null;
        for (Status status : statuses) if (status.y() > from && status.y() < to - 25) selected = status;
        return selected;
    }

    private static void merge(List<Order> orders, List<Card> cards) {
        if (cards.isEmpty()) return;
        int overlap = Math.min(orders.size(), cards.size());
        for (; overlap > 0; overlap--) {
            int start = orders.size() - overlap;
            boolean same = true;
            for (int i = 0; i < overlap; i++) if (!orders.get(start + i).overlaps(cards.get(i).order())) { same = false; break; }
            if (same) break;
        }
        int start = orders.size() - overlap;
        for (int i = 0; i < overlap; i++) {
            Order old = orders.get(start + i), updated = cards.get(i).order();
            orders.set(start + i, new Order(old.title(), old.date().isEmpty() ? updated.date() : old.date(),
                old.price().isEmpty() ? updated.price() : old.price(),
                old.state() == Order.State.UNKNOWN ? updated.state() : old.state(),
                old.code().isEmpty() ? updated.code() : old.code(),
                old.logistics().isEmpty() ? updated.logistics() : old.logistics(),
                old.carrier().isEmpty() ? updated.carrier() : old.carrier(),
                old.trackingNo().isEmpty() ? updated.trackingNo() : old.trackingNo(),
                old.contactPhone().isEmpty() ? updated.contactPhone() : old.contactPhone(),
                old.recipient().isEmpty() ? updated.recipient() : old.recipient(),
                old.recipientPhone().isEmpty() ? updated.recipientPhone() : old.recipientPhone()));
        }
        for (int i = overlap; i < cards.size(); i++) {
            Order candidate = cards.get(i).order();
            boolean duplicate = false;
            for (int j = 0; j < orders.size(); j++) {
                Order existing = orders.get(j);
                if (!ScreenText.compact(existing.title()).equals(ScreenText.compact(candidate.title()))
                    || existing.state() != candidate.state()
                    || !existing.code().equals(candidate.code())) continue;
                if (!existing.date().equals(candidate.date()) && validDate(existing) && validDate(candidate)) continue;
                duplicate = true;
                if (!validDate(existing) && validDate(candidate)) {
                    orders.set(j, new Order(existing.title(), candidate.date(), existing.price().isEmpty() ? candidate.price() : existing.price(),
                        existing.state(), existing.code(), existing.logistics().isEmpty() ? candidate.logistics() : existing.logistics()));
                }
                break;
            }
            if (!duplicate) orders.add(candidate);
        }
    }

    private static boolean validDate(Order o) {
        return !o.date().isEmpty() && !o.date().equals(o.price());
    }

    private static boolean needsPicture(Card card) {
        return card.order().state() == Order.State.UNKNOWN
            || (card.order().state() == Order.State.PICKUP && card.order().code().isEmpty());
    }

    private static List<Card> enrichFromPicture(List<Card> cards, List<ScreenText> picture) {
        List<Status> candidates = localStatuses(picture, 460);
        var enriched = new ArrayList<Card>();
        for (Card card : cards) {
            Order order = card.order();
            if (needsPicture(card)) {
                int bottom = card.logistics() == null ? card.end() : card.logistics().y();
                Status status = lastStatus(candidates, card.start() + 40, bottom);
                if (status != null && (order.state() == Order.State.UNKNOWN || order.state() == status.state())) {
                    order = new Order(order.title(), order.date(), order.price(), status.state(), status.code(), status.text());
                }
            }
            enriched.add(new Card(order, card.logistics(), card.start(), card.end()));
        }
        return enriched;
    }

    private record Detail(Order.Station station, String carrier, String trackingNo, String contactPhone,
                          String recipient, String recipientPhone, String logistics) {}

    private static Detail readStation(ScanSession session, ScreenText action, String expected) throws Exception {
        session.click(action);
        SystemClock.sleep(1450);
        List<ScreenText> screen = session.ocr();
        logScreen("taobao_detail_ocr", screen);
        boolean details = details(screen);
        if (!details) {
            SystemClock.sleep(850);
            screen = session.ocr();
            logScreen("taobao_detail_ocr2", screen);
            details = details(screen);
        }
        if (!details) {
            if (!looksLikeOrders(screen)) {
                session.back();
                SystemClock.sleep(570);
                if (!looksLikeOrders(session.nodes())) throw new IOException("无法返回待收货页面。");
            }
            return null;
        }
        List<ScreenText> original = screen;
        ScreenText expand = screen.stream().filter(line -> ScreenText.compact(line.text()).contains("查看更多物流明细")).findFirst().orElse(null);
        if (expand != null) {
            session.tap(expand);
            SystemClock.sleep(1100);
            List<ScreenText> expanded = session.ocr();
            logScreen("taobao_detail_expanded", expanded);
            if (expanded.size() >= screen.size() - 3) screen = expanded;
        }
        Detail detail = parseDetail(screen, original, expected);
        session.back();
        SystemClock.sleep(570);
        for (int back = 0; back < 3 && !looksLikeOrders(session.nodes()); back++) {
            session.back();
            SystemClock.sleep(550);
        }
        if (!looksLikeOrders(session.nodes())) throw new IOException("未能从物流详情返回待收货页面。");
        return detail;
    }

    private static boolean details(List<ScreenText> screen) {
        return contains(screen, "送至") || contains(screen, "物流明细") || contains(screen, "找人帮取")
            || contains(screen, "查看更多物流明细") || contains(screen, "快递员") || contains(screen, "派送中")
            || contains(screen, "运输中") || contains(screen, "待取件") || contains(screen, "已签收") || contains(screen, "运单号");
    }

    private static final Pattern PHONE_MOBILE = Pattern.compile("(?<![0-9])1[3-9][0-9]{9}(?![0-9])");
    private static final Pattern PHONE_MASKED = Pattern.compile("(?<![0-9*＊])1[0-9]{2}[*＊]{3,}[0-9]{2,4}(?![0-9*＊])|[0-9]{3}[*＊]{3,}[0-9]{2,4}");
    private static final Pattern PHONE_LANDLINE = Pattern.compile("(?<![0-9])0[0-9]{2,3}-?[0-9]{7,8}(?![0-9])");
    private static final Pattern PHONE_HOTLINE = Pattern.compile("(?<![0-9])[49]00-?[0-9]{3}-?[0-9]{4}(?![0-9])|(?<![0-9])95[0-9]{3,5}(?![0-9])");
    private static final Pattern TRACKING_LIKE = Pattern.compile("(?<![0-9A-Za-z])(?=[0-9A-Za-z]{9,22}(?![0-9A-Za-z]))(?=[0-9A-Za-z]*[0-9])[0-9A-Za-z]{9,22}");
    private static final Pattern CARRIER_NAME = Pattern.compile("(?:韵达快递|申通快递|圆通速递|中通快递|极兔速递|德邦快递|京东物流|菜鸟速递|邮政快递包裹|中国邮政|顺丰速运|顺丰|圆通|中通|申通|韵达|极兔|京东|德邦|菜鸟|邮政|EMS|百世|天天|跨越|安能|丰网|丹鸟|宅急送|优速|全峰|国通|速尔|信丰|中铁|民航)");

    private static Detail parseDetail(List<ScreenText> screen, List<ScreenText> original, String expected) {
        String carrier = "", trackingNo = "", contactPhone = "", courierPhone = "", recipient = "", recipientPhone = "", logistics = "";

        // 1) carrier + number line (e.g. 韵达快递 4312345678901)
        for (ScreenText line : screen) {
            String raw = line.text().replace('\n', ' ').strip();
            String compact = ScreenText.compact(raw);
            if (compact.length() < 4 || compact.length() > 44) continue;
            if (compact.contains("查看物流") || compact.contains("快递员") || compact.contains("物流明细") || compact.contains("快递公司")) continue;
            java.util.regex.Matcher cm = CARRIER_NAME.matcher(compact);
            if (!cm.find()) continue;
            String name = cm.group();
            String rest = compact.substring(cm.end()).replaceAll("^[:：]?", "");
            if (carrier.isEmpty()) carrier = name;
            String digits = rest.replaceAll("[^0-9A-Za-z*＊-]", "");
            if (trackingNo.isEmpty() && digits.length() >= 9 && digits.matches("[0-9A-Za-z]+") && !isPhoneLike(digits)) trackingNo = digits;
            if (contactPhone.isEmpty() && isPhoneLike(digits)) contactPhone = digits;
            break;
        }

        // 2) timeline / courier phone from expanded screen
        for (ScreenText line : screen) {
            String raw = line.text().replace('\n', ' ').strip();
            String compact = ScreenText.compact(raw);
            boolean courierLine = compact.contains("快递员") || compact.contains("派件员") || compact.contains("递员") || compact.contains("正在为您派送") || compact.contains("为您派送");
            if (courierLine) {
                String p = firstPhone(raw);
                if (!p.isEmpty() && courierPhone.isEmpty()) courierPhone = p;
            }
            if (compact.contains("联系电话") || compact.contains("驿站电话") || compact.contains("快递员电话") || compact.contains("手机号")) {
                String p = firstPhone(raw);
                if (!p.isEmpty() && contactPhone.isEmpty()) contactPhone = p;
            }
        }
        if (!courierPhone.isEmpty()) contactPhone = courierPhone;
        if (contactPhone.isEmpty()) {
            for (ScreenText line : screen) {
                if (line.y() > 1650) continue;
                String p = firstPhone(line.text());
                if (!p.isEmpty()) { contactPhone = p; break; }
            }
        }

        // 3) recipient block from the non-expanded screen (bottom area)
        List<ScreenText> base = original == null ? screen : original;
        for (ScreenText line : base) {
            if (line.y() < 1580) continue;
            String raw = line.text().replace('\n', ' ').strip();
            String compact = ScreenText.compact(raw);
            if (compact.contains("号码保护") || compact.contains("虚拟号") || compact.contains("送至") || compact.contains("收货地址") || compact.contains("展开")) continue;
            if (recipient.isEmpty() && compact.matches("[\\u4e00-\\u9fa5]{2,5}")
                && !compact.matches(".*(?:送达|签收|快递|驿站|代收|自提|地址|电话|联系|号码|复制|物流|详情|上门|配送|运单|订单).*")) {
                recipient = compact;
            }
            if (recipientPhone.isEmpty() && !recipient.isEmpty()) {
                String p = firstPhone(raw);
                if (!p.isEmpty()) recipientPhone = p;
                else if (raw.length() <= 24 && (raw.contains("*") || raw.contains("＊"))) recipientPhone = raw;
            }
        }

        // 4) logistics summary from original detail header
        for (ScreenText line : base) {
            String compact = ScreenText.compact(line.text());
            if (compact.contains("您的快件已") || compact.contains("快件已由") || compact.contains("代收点地址") || compact.contains("已放入")) {
                String text = line.text().replace('\n', ' ').strip();
                if (text.length() > logistics.length()) logistics = text;
            }
        }
        if (logistics.isEmpty()) {
            for (ScreenText line : base) {
                if (line.y() < 700 || line.y() > 1100) continue;
                String compact = ScreenText.compact(line.text());
                if (compact.startsWith("待取件") || compact.startsWith("运输中") || compact.startsWith("派送中") || compact.startsWith("已签收")) {
                    logistics = line.text().replace('\n', ' ').strip();
                    break;
                }
            }
        }

        // 5) latest timeline node from expanded screen (y > 1350)
        String timeline = timelineLatest(screen);
        if (!timeline.isEmpty()) logistics = logistics.isEmpty() ? timeline : logistics + " · " + timeline;

        Order.Station station = station(base, screen, expected, contactPhone);
        return new Detail(station, carrier, trackingNo, contactPhone, recipient, recipientPhone, logistics);
    }

    private static String timelineLatest(List<ScreenText> screen) {
        String[] states = {"派送中", "运输中", "已签收", "待取件", "已揽收", "已到达", "派件中", "已发出", "已收件"};
        ScreenText head = null;
        for (ScreenText line : screen) {
            if (line.y() < 1350 || line.y() > 1850) continue;
            String compact = ScreenText.compact(line.text());
            for (String st : states) {
                if (compact.startsWith(st)) { head = line; break; }
            }
            if (head != null) break;
        }
        if (head == null) return "";
        StringBuilder sb = new StringBuilder(head.text().replace('\n', ' ').strip());
        int baseY = head.y();
        for (ScreenText line : screen) {
            if (line.y() <= baseY + 20 || line.y() > baseY + 130) continue;
            if (line.x() > 430) continue;
            String raw = line.text().replace('\n', ' ').strip();
            if (raw.length() < 4) continue;
            if (raw.matches(".*(?:找人帮取|查看更多|如遇物流问题|无需找商家|客服|投诉|复制|展开).*")) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(raw);
        }
        String result = sb.toString().replaceAll("\\s+", " ").strip();
        return result.length() <= 120 ? result : result.substring(0, 119) + "…";
    }

    private static boolean isPhoneLike(String value) {
        return PHONE_MOBILE.matcher(value).matches() || PHONE_MASKED.matcher(value).matches()
            || PHONE_LANDLINE.matcher(value).matches() || PHONE_HOTLINE.matcher(value).matches();
    }

    private static String firstPhone(String raw) {
        String text = raw.replace('\n', ' ').strip();
        java.util.regex.Matcher m = PHONE_MOBILE.matcher(text);
        if (m.find()) return m.group();
        m = PHONE_MASKED.matcher(text);
        if (m.find()) return m.group();
        m = PHONE_LANDLINE.matcher(text);
        if (m.find()) return m.group();
        m = PHONE_HOTLINE.matcher(text);
        if (m.find()) return m.group();
        return "";
    }

    private static Order.Station station(List<ScreenText> base, List<ScreenText> screen, String expected, String tel) {
        ScreenText codeLabel = null;
        for (ScreenText line : base) {
            if (line.y() < 600 || line.y() > 1760 || line.x() > 520) continue;
            String compact = normalized(line.text());
            if (compact.startsWith("取件码") || compact.startsWith("取货码")) {
                if (!compact.contains("查看") && (codeLabel == null || line.y() > codeLabel.y())) codeLabel = line;
            }
        }
        int anchorY = -1;
        if (codeLabel != null) anchorY = codeLabel.y();
        else {
            for (ScreenText line : base) {
                if (line.y() < 600 || line.y() > 1760 || line.x() > 520) continue;
                if (!expected.isEmpty() && normalized(line.text()).contains(expected)) { anchorY = Math.max(anchorY, line.y()); }
            }
        }
        if (anchorY < 0) return null;

        // station name from summary line "您的快件已由XXX代收"
        String summaryName = "";
        for (ScreenText line : base) {
            String compact = ScreenText.compact(line.text());
            java.util.regex.Matcher m = Pattern.compile("已由(.{2,40}?)(?:代收|代存|存放)").matcher(compact);
            if (m.find()) { summaryName = m.group(1); break; }
        }

        // rows above code label
        List<String> rows = new ArrayList<>();
        List<Integer> rowYs = new ArrayList<>();
        List<ScreenText> candidates = new ArrayList<>();
        for (ScreenText line : base) {
            if (line.y() < anchorY - 320 || line.y() > anchorY - 14) continue;
            if (line.x() < 70 || line.x() > 620) continue;
            String raw = line.text().replace('\n', ' ').strip();
            String compact = ScreenText.compact(raw);
            if (compact.length() < 2) continue;
            if (compact.contains("您的快件") || compact.contains("快件已由") || compact.contains("代收点地址") || compact.contains("展开")
                || compact.contains("查看更多") || compact.contains("联系电话") || compact.contains("客服") || compact.contains("复制") || compact.contains("打电话")) continue;
            candidates.add(line);
        }
        candidates.sort(Comparator.comparingInt(ScreenText::y).thenComparingInt(ScreenText::x));
        for (ScreenText line : candidates) {
            String raw = line.text().replace('\n', ' ').strip();
            if (!rowYs.isEmpty() && Math.abs(line.y() - rowYs.get(rowYs.size() - 1)) <= 22) {
                rows.set(rows.size() - 1, rows.get(rows.size() - 1) + raw);
            } else {
                rowYs.add(line.y());
                rows.add(raw);
            }
        }
        int addressIdx = -1;
        for (int i = rows.size() - 1; i >= 0; i--) {
            String row = rows.get(i);
            if (row.length() >= 6 && ADDRESS.matcher(row).find() && !row.matches(".*(?:代收点|驿站|自提点|快递柜|快递员|取件码|取货码|验证|保护).*")) {
                addressIdx = i;
                break;
            }
        }
        String address = addressIdx >= 0 ? rows.get(addressIdx) : "";
        String name = summaryName;
        if (name.isEmpty() && addressIdx > 0) {
            for (int i = addressIdx - 1; i >= 0; i--) {
                String row = rows.get(i);
                if (row.length() >= 3 && row.length() <= 48) { name = row; break; }
            }
        }
        if (name.isEmpty() && addressIdx < 0) {
            for (int i = rows.size() - 1; i >= 0; i--) {
                String row = rows.get(i);
                if (row.matches(".*(?:柜|驿站|代收点|自提点|服务点|店|中心|超市|便利店|站).*") && row.length() >= 3) { name = row; break; }
            }
        }
        if (name.isEmpty() && address.isEmpty()) return null;
        if (name.isEmpty()) name = "取件点";
        return new Order.Station(name, address, tel == null ? "" : tel);
    }
    private static void logScreen(String tag, List<ScreenText> lines) {
        android.util.Log.i("JuYiScan", LogConfig.logScreen(tag, lines));
    }

    private static String code(String text) {
        var candidate = PICKUP_CODE.matcher(text);
        return candidate.find() ? candidate.group(1) : "";
    }

    private static String normalized(String text) { return ScreenText.compact(text).replaceAll("[﹣–—−_]", "-"); }

    private static ScreenText first(List<ScreenText> screen, String query, int minY, int maxY) {
        return screen.stream().filter(line -> line.y() >= minY && line.y() <= maxY)
            .filter(line -> ScreenText.compact(line.text()).equals(query))
            .min(Comparator.comparingInt(line -> line.bounds().width())).orElse(null);
    }

    private static boolean contains(List<ScreenText> screen, String value) {
        return screen.stream().anyMatch(line -> ScreenText.compact(line.text()).contains(value));
    }

    private record Status(int y, Order.State state, String code, String text) {}
    private record Card(Order order, ScreenText logistics, int start, int end) {}
    private record Page(List<Card> orders, boolean footer, boolean empty, String signature) {}
}

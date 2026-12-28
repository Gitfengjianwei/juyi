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
 * JD (京东) order & pickup-code scanner for VirtualDisplay (1080x1920).
 * Follows the same defensive node-first + OCR-fallback pattern as DouyinSource.
 * Coordinates are anchored relative to card headers/buttons rather than fixed
 * screen positions wherever possible.
 */
final class JingdongSource implements ScanSource {
    private static final String CODE_VALUE = "[A-Za-z0-9]{1,6}(?:-[A-Za-z0-9]{1,8}){1,3}|(?=[A-Za-z0-9]*[0-9])[A-Za-z0-9]{4,8}";
    private static final Pattern LABELED_CODE = Pattern.compile(
        "(?:取件码|取货码|提货码|自提码|取件凭证)[:：]?\\s*(" + CODE_VALUE + ")(?![0-9])");
    private static final Pattern EXACT_CODE = Pattern.compile(CODE_VALUE);
    private static final Pattern PICKUP_TAB = Pattern.compile("待收货(?:\\d{1,3})?|待收货/使用");
    private static final Pattern TAB_STATE = Pattern.compile("(?:全部|待付款|待收货|已完成|待评价)(?:\\d{1,3})?");
    private static final Pattern PLACE_TYPE = Pattern.compile("驿站|自提点|自提柜|快递柜|服务[点站]|取件点|提货点");
    private static final Pattern ADDRESS = Pattern.compile("入口|[0-9一二三四五六]楼|[东西南北]门|[0-9]号|[0-9]栋|路|街|巷|[0-9]+层");
    private static final Pattern BUTTON_TEXT = Pattern.compile("查看物流|物流详情|查看物流信息|查物流|物流跟踪");

    @Override public Result scan(ScanSession session) throws Exception {
        List<ScreenText> screen = openWaitingTab(session);
        int expected = tabCount(screen);
        if (empty(screen) && expected <= 0) return new Result(List.of(), Map.of(), Math.max(0, expected), true);

        var orders = new ArrayList<Order>();
        var stations = new LinkedHashMap<String, Order.Station>();
        String previousSignature = "";
        int unchanged = 0;

        for (int page = 0; page < 20; page++) {
            if (cards(screen).isEmpty()) {
                try {
                    List<ScreenText> picture = session.ocr();
                    logScreen("jd_page_ocr_" + page, picture);
                    if (!cards(picture).isEmpty()) screen = picture;
                } catch (Exception ignored) {}
            }
            List<Card> cards = cards(screen);
            if (page == 0 || page == 4) logScreen("jd_page_" + page + " cards=" + cards.size(), screen);
            int overlap = overlap(orders, cards);
            for (int i = overlap; i < cards.size(); i++) {
                Card card = cards.get(i);
                session.progress("正在读取京东物流 · 已读取 " + orders.size() + " 笔");
                if (card.order().state() == Order.State.PICKUP && !card.order().code().isEmpty() && card.station() != null) {
                    orders.add(card.order());
                    stations.putIfAbsent(card.order().code(), card.station());
                    continue;
                }
                Card current = cards(readScreen(session)).stream()
                    .filter(item -> item.order().overlaps(card.order()))
                    .min(Comparator.comparingInt(item -> Math.abs(item.button().y() - card.button().y())))
                    .orElse(null);
                orders.add(current == null ? card.order() : readLogistics(session, current, stations));
            }

            if (has(screen, "没有更多了") || has(screen, "已加载全部") || has(screen, "到底了")) break;
            String signature = cards.stream().map(card -> card.order().title() + '@' + card.button().y())
                .reduce("", (left, right) -> left + '\n' + right);
            if (signature.equals(previousSignature) && overlap == cards.size() && !cards.isEmpty()) unchanged++;
            else unchanged = 0;
            if (unchanged >= 2) break;
            previousSignature = signature;

            session.scroll(450);
            SystemClock.sleep(560);
            screen = readScreen(session);
            if (!isOrderList(screen)) throw new IOExceptionSafe("已离开京东待收货页面，请重新刷新。");
            if ((expected > 0 && orders.size() >= expected) && overlap >= cards.size() - 1) break;
        }

        if (orders.isEmpty() && !empty(screen)) {
            logScreen("jd_list_unparsed", screen);
            throw new java.io.IOException("京东待收货页有内容，暂未识别到物流卡片，已记录屏幕文字供适配。");
        }
        boolean complete = expected < 0 || expected == orders.size()
            || orders.size() >= expected;
        return new Result(List.copyOf(orders), Map.copyOf(stations), expected, complete);
    }

    private static List<ScreenText> openWaitingTab(ScanSession session) throws Exception {
        boolean tappedWaiting = false;
        for (int attempt = 0; attempt < 14; attempt++) {
            SystemClock.sleep(attempt == 0 ? 1400 : 850);
            if (attempt > 0 && session.dismissPopupIfAny()) continue;
            List<ScreenText> screen = readScreen(session);
            List<ScreenText> use = screen.size() >= 6 ? screen : session.ocr();
            if (use.isEmpty() && !screen.isEmpty()) use = screen;

            android.util.Log.i("JuYiScan", "JD_TRY " + attempt + " orderList=" + isOrderList(use) + " tapped=" + tappedWaiting + " cards=" + cards(use).size() + " empty=" + empty(use) + " lines=" + use.size());
            if (isOrderList(use)) {
                if (!tappedWaiting) {
                    // 列表页可能停在「全部/已完成」等别的标签，空文案不能直接当空；先精确点一次「待收货」
                    ScreenText target = findWaitingTarget(use);
                    if (target != null) {
                        tapSubText(session, target, "待收货", "侍收货");
                        tappedWaiting = true;
                        SystemClock.sleep(1200);
                        continue;
                    }
                    if (empty(use)) return use;
                    // 非空列表但没有待收货标签：退回上一级，从「我的」页入口进入
                    session.back();
                    SystemClock.sleep(800);
                    continue;
                }
                if (!cards(use).isEmpty() || empty(use) || attempt >= 5) return use;
                // 多点后仍空：再读一次等网络数据
                SystemClock.sleep(800);
                List<ScreenText> retry = readScreen(session);
                if (retry.size() < 6) retry = session.ocr();
                return (isOrderList(retry) || !retry.isEmpty()) ? retry : use;
            }

            // Not on list page yet: find 待收货 entry or bottom 我的
            ScreenText entry = entryNode(use);
            if (entry != null && entry.y() < 1680) {
                tapSubText(session, entry, "待收货", "侍收货");
                tappedWaiting = true;
                SystemClock.sleep(1200);
                continue;
            }
            if (has(use, "登录后查看") || has(use, "请先登录")) {
                throw new java.io.IOException("请先登录京东 App，再点击刷新。");
            }
            ScreenText mine = use.stream().filter(line -> kw(line.text()).equals("我的"))
                .filter(line -> line.y() >= ShellHelper.HEIGHT - 270)
                .max(Comparator.comparingInt(ScreenText::x)).orElse(null);
            if (mine != null) { session.tap(mine); SystemClock.sleep(900); continue; }

            if (attempt >= 12 && mine == null) {
                try {
                    ScreenText byPicture = session.ocr().stream().filter(line -> kw(line.text()).equals("我的"))
                        .filter(line -> line.y() >= ShellHelper.HEIGHT - 270).max(Comparator.comparingInt(ScreenText::x)).orElse(null);
                    if (byPicture != null) { session.tap(byPicture); SystemClock.sleep(900); continue; }
                } catch (Exception ignored) {}
            }
            if (attempt <= 2 || attempt == 6 || attempt == 11) logScreen("jd_nav_p" + attempt + " mine=" + (mine == null ? "null" : mine.bounds().toShortString()), use);
        }
        logScreen("jd_nav_final_fail", session.nodes());
        try { logScreen("jd_nav_final_ocr", session.ocr()); } catch (Exception ignored) {}
        throw new java.io.IOException("没有找到京东的「待收货」入口，请确认京东已登录后重试。");
    }

    private static ScreenText findWaitingTarget(List<ScreenText> use) {
        ScreenText exact = use.stream().filter(line -> kw(line.text()).matches("待收货[0-9]{0,3}"))
            .filter(line -> line.y() > 180 && line.y() < 1000)
            .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
        if (exact != null) return exact;
        return use.stream().filter(line -> kw(line.text()).contains("待收货") && kw(line.text()).length() <= 12)
            .filter(line -> line.y() > 180 && line.y() < 1000)
            .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
    }

    private static void tapSubText(ScanSession session, ScreenText line, String... keys) throws java.io.IOException {
        String full = kw(line.text());
        for (String key : keys) {
            int idx = full.indexOf(key);
            if (idx >= 0 && line.node() != null && kw(line.text()).equals(key)) {
                session.click(line);
                return;
            }
            if (idx >= 0) {
                float ratio = (idx + key.length() / 2.0f) / Math.max(1, full.length());
                int tx = (int) (line.bounds().left + line.bounds().width() * ratio);
                int ty = line.bounds().centerY();
                // Use helper tap via session helper: emulate by tapping a tiny proxy item with bounds
                android.graphics.Rect r = new android.graphics.Rect(tx - 2, ty - 2, tx + 2, ty + 2);
                android.util.Log.i("JuYiScan", "JD_TAP key=" + key + " at " + tx + "," + ty);
                session.tap(new ScreenText(key, r, null));
                return;
            }
        }
        session.tap(line);
    }
    private static List<ScreenText> readScreen(ScanSession session) throws Exception {
        List<ScreenText> nodes = session.nodes();
        if (nodes.size() >= 6) return nodes;
        try { return session.ocr(); } catch (Exception ignored) { return nodes; }
    }
    private static ScreenText entryNode(List<ScreenText> lines) {
        return lines.stream()
            .filter(line -> kw(line.text()).matches("待收货[0-9]{0,3}|待收货订单"))
            .filter(line -> line.y() > 200 && line.y() < 1650)
            .filter(line -> line.bounds().width() < 340)
            .min(Comparator.comparingInt(line -> Math.abs(line.y() - 650) + (line.node() != null ? 0 : 80)))
            .orElse(null);
    }
    private static List<Card> cards(List<ScreenText> lines) {
        var result = new ArrayList<Card>();
        List<ScreenText> buttons = lines.stream()
            .filter(line -> BUTTON_TEXT.matcher(text(line.text())).matches())
            .filter(line -> line.y() > 360)
            .sorted(Comparator.comparingInt(ScreenText::y)).toList();

        int previousButtonY = 300;
        int lastHeaderY = -1;
        for (int i = 0; i < buttons.size(); i++) {
            ScreenText button = buttons.get(i);
            if (i > 0 && Math.abs(button.y() - buttons.get(i - 1).y()) < 34) continue;

            int nextButtonY = i + 1 < buttons.size() ? buttons.get(i + 1).y() : ShellHelper.HEIGHT;
            final int lowerBoundY = previousButtonY;
            ScreenText header = lines.stream()
                .filter(line -> line.y() > lowerBoundY && line.y() < button.y())
                .filter(line -> state(line.text()) != Order.State.UNKNOWN)
                .max(Comparator.comparingInt(ScreenText::y)).orElse(null);

            // Fallback header from summary line just under the button (some JD card layouts place summary below)
            if (header == null) {
                header = lines.stream()
                    .filter(line -> line.y() >= button.y() && line.y() < Math.min(button.y() + 240, nextButtonY))
                    .filter(line -> line.x() < 560)
                    .filter(line -> state(line.text()) != Order.State.UNKNOWN || !code(line.text()).isEmpty())
                    .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
            }
            if (header == null) continue;
            if (header.y() == lastHeaderY) continue;
            lastHeaderY = header.y();

            int regionEnd = i + 1 < buttons.size()
                ? Math.min(button.y() + 320, nextButtonY)
                : Math.min(button.y() + 320, ShellHelper.HEIGHT);

            final int headerY = header.y();
            String title = lines.stream()
                .filter(line -> line.y() > headerY + 12 && line.y() < button.y() - 24)
                .filter(line -> line.x() >= 150 && line.x() < 900 && line.bounds().width() > 115)
                .filter(line -> !line.text().matches(".*(?:查看物流|物流详情|确认收货|申请售后|退款|售后|评价|实付|运费|取件码|取货码).*"))
                .filter(line -> line.text().length() >= 5)
                .min(Comparator.comparingInt(ScreenText::y).thenComparingInt(line -> line.text().length()))
                .map(line -> line.text().replace('\n', ' ').strip()).orElse("");

            StringBuilder summaryBuilder = new StringBuilder();
            for (ScreenText line : lines) {
                if (line.y() < header.y() - 12 || line.y() > regionEnd) continue;
                if (line.x() > 680 || BUTTON_TEXT.matcher(text(line.text())).matches()) continue;
                String s = text(line.text());
                if (state(s) != Order.State.UNKNOWN || !code(s).isEmpty() || PLACE_TYPE.matcher(s).find()
                    || s.contains("已到达") || s.contains("已放入") || s.contains("存放")) {
                    if (summaryBuilder.length() > 0) summaryBuilder.append(' ');
                    summaryBuilder.append(s);
                }
            }
            String summary = summaryBuilder.toString();
            Order.State state = state(summary);
            if (state == Order.State.UNKNOWN) state = state(header.text());
            if (state == Order.State.UNKNOWN) state = state(button.text());

            String pickupCode = state == Order.State.PICKUP ? code(summary) : "";
            String stationName = state == Order.State.PICKUP ? stationFromText(summary) : "";
            String address = state == Order.State.PICKUP ? addressFromText(lines, header.y(), regionEnd) : "";
            Order.Station station = !stationName.isEmpty() ? new Order.Station(stationName, address) : null;
            if (title.isEmpty()) title = pickupCode.isEmpty() ? "京东订单包裹" : "京东包裹（取件码 " + pickupCode + "）";
            String logistics = summary.isEmpty() ? clean(header.text()) : clean(summary);
            result.add(new Card(new Order(title, "", "", state, pickupCode, logistics), button, station));
            previousButtonY = button.y();
        }
        return result;
    }

    private static Order readLogistics(ScanSession session, Card card, Map<String, Order.Station> stations) throws Exception {
        session.click(card.button());
        List<ScreenText> detail = List.of();
        for (int attempt = 0; attempt < 6; attempt++) {
            SystemClock.sleep(attempt == 0 ? 1000 : 450);
            detail = readScreen(session);
            if (isOrderList(detail)) continue;
            if (hasLogisticsAnchor(detail)) break;
        }

        if (isOrderList(detail) || !hasLogisticsAnchor(detail)) {
            // Try OCR once before giving up on the detail page
            List<ScreenText> picture = session.ocr();
            if (hasLogisticsAnchor(picture) || pickup(picture) != null) detail = picture;
            else {
                session.back();
                SystemClock.sleep(400);
                return card.order();
            }
        }

        boolean needOcr = (stateOfScreen(detail) == Order.State.PICKUP || card.order().state() == Order.State.PICKUP)
            && pickup(detail) == null;
        if (needOcr) {
            List<ScreenText> picture = session.ocr();
            if (pickup(picture) != null || stateOfScreen(picture) != Order.State.UNKNOWN) detail = picture;
        }

        Order result = parseDetail(card.order(), detail, stations);
        session.back();
        for (int attempt = 0; attempt < 6; attempt++) {
            SystemClock.sleep(380);
            if (isOrderList(readScreen(session))) return result;
        }
        throw new java.io.IOException("无法从京东物流详情返回待收货列表，请重新刷新。");
    }

    private static Order parseDetail(Order original, List<ScreenText> lines, Map<String, Order.Station> stations) {
        Order.State state = stateOfScreen(lines);
        if (state == Order.State.UNKNOWN) state = original.state();
        PhoneInfo.Recipient recipientInfo = PhoneInfo.extractRecipient(lines);
        String courierPhone = PhoneInfo.extractCourierPhone(lines);
        String update = lines.stream().filter(line -> state(line.text()) != Order.State.UNKNOWN)
            .min(Comparator.comparingInt(ScreenText::y))
            .map(line -> clean(line.text())).orElse(original.logistics());

        if (state != Order.State.PICKUP) {
            return new Order(original.title(), original.date(), original.price(), state, "", update,
                original.carrier(), original.trackingNo(), courierPhone, recipientInfo.name(), recipientInfo.phone());
        }

        String code = original.code();
        String stationName = "";
        String address = "";
        Pickup hit = pickup(lines);
        if (hit != null) {
            code = hit.code();
            int anchorY = hit.anchor().y();
            stationName = lines.stream()
                .filter(line -> Math.abs(line.y() - anchorY) < 260)
                .filter(line -> line.text().length() < 58)
                .filter(line -> PLACE_TYPE.matcher(line.text()).find())
                .filter(line -> !line.text().matches(".*(?:联系电话|请凭|取件码|取货码|提货码|运单号|订单号|您的快件).*"))
                .min(Comparator.comparingInt(line -> Math.abs(line.y() - anchorY)))
                .map(line -> clean(line.text())).orElse("");
            final String foundStationName = stationName;
            address = lines.stream()
                .filter(line -> Math.abs(line.y() - anchorY) < 280 && line.text().length() < 75)
                .filter(line -> ADDRESS.matcher(line.text()).find())
                .filter(line -> !line.text().equals(foundStationName) && !line.text().matches(".*(?:运单号|订单号|联系电话|收件人).*"))
                .min(Comparator.comparingInt(line -> Math.abs(line.y() - anchorY)))
                .map(line -> clean(line.text())).orElse("");
        }
        if (!code.isEmpty() && !stationName.isEmpty()) {
            stations.put(code, new Order.Station(stationName, address, PhoneInfo.extractStationPhone(lines)));
        } else if (!code.isEmpty() && original.logistics().length() > 0) {
            update = original.logistics();
        }
        return new Order(original.title(), original.date(), original.price(), Order.State.PICKUP, code, update,
            original.carrier(), original.trackingNo(), courierPhone, recipientInfo.name(), recipientInfo.phone());
    }

    private static Order.State stateOfScreen(List<ScreenText> lines) {
        ScreenText hit = lines.stream().filter(line -> line.x() < 520 && line.y() > 180 && line.y() < 1600)
            .filter(line -> state(line.text()) != Order.State.UNKNOWN)
            .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
        if (hit != null) return state(hit.text());
        for (ScreenText line : lines) {
            if (!code(line.text()).isEmpty()) return Order.State.PICKUP;
        }
        return Order.State.UNKNOWN;
    }

    private static boolean hasLogisticsAnchor(List<ScreenText> lines) {
        return has(lines, "物流详情") || has(lines, "包裹详情") || has(lines, "配送信息") || has(lines, "物流跟踪")
            || has(lines, "运单号") || stateOfScreen(lines) != Order.State.UNKNOWN || pickup(lines) != null;
    }

    private static boolean isOrderList(List<ScreenText> lines) {
        if (lines.isEmpty()) return false;
        boolean topBar = lines.stream().anyMatch(line -> line.y() < 680 &&
            (kw(line.text()).contains("待付款") || kw(line.text()).contains("智能筛选") || kw(line.text()).contains("搜索我的订单")));
        boolean hasWait = lines.stream().anyMatch(line -> line.y() < 680 && kw(line.text()).contains("待收货"));
        return topBar && hasWait && (has(lines, "全部") || has(lines, "待使用") || has(lines, "待付款"));
    }

    private static ScreenText waitingTab(List<ScreenText> lines) {
        if (!isOrderList(lines)) return null;
        return lines.stream().filter(line -> line.y() > 150 && line.y() < 960)
            .filter(line -> kw(line.text()).contains("待收货") && kw(line.text()).length() < 14)
            .min(Comparator.comparingInt(ScreenText::y)).orElse(null);
    }

    private static int tabCount(List<ScreenText> lines) {
        for (ScreenText line : lines) {
            if (line.y() > 760) continue;
            String s = text(line.text());
            var m = Pattern.compile("待收货\\(?([0-9]{1,3})\\)?").matcher(s);
            if (m.find()) return Integer.parseInt(m.group(1));
        }
        return -1;
    }

    private static ScreenText bottomMine(List<ScreenText> lines) {
        return lines.stream().filter(line -> line.y() >= ShellHelper.HEIGHT - 230)
            .filter(line -> text(line.text()).equals("我的"))
            .max(Comparator.comparingInt(ScreenText::x)).orElse(null);
    }

    private static boolean isProfile(List<ScreenText> lines) {
        return (has(lines, "我的订单") || has(lines, "我的钱包") || has(lines, "常用工具"))
            && !isOrderList(lines);
    }

    private static boolean empty(List<ScreenText> lines) {
        return has(lines, "暂无订单") || has(lines, "暂无相关订单") || has(lines, "没有相关订单") || has(lines, "还没有相关订单") || has(lines, "没有订单") || has(lines, "找不到订单") || has(lines, "空空如也");
    }

    private static Order.State state(String raw) {
        String s = kw(raw);
        if (s.startsWith("待自提") || s.startsWith("待取件") || s.contains("已到驿站") || s.contains("可自提") || s.contains("凭取件码")) {
            return Order.State.PICKUP;
        }
        if (s.startsWith("已签收") || s.startsWith("已完成") || s.startsWith("已取件") || s.startsWith("已送达")) return Order.State.SIGNED;
        if (s.startsWith("运输中") || s.startsWith("派送中") || s.startsWith("配送中") || s.startsWith("已出库") || s.startsWith("已揽收")) return Order.State.SHIPPING;
        if (s.startsWith("待收货") || s.startsWith("已发货")) return Order.State.SHIPPING;
        if (LABELED_CODE.matcher(s).find()) return Order.State.PICKUP;
        return Order.State.UNKNOWN;
    }

    private static String code(String raw) {
        var match = LABELED_CODE.matcher(text(raw).replaceAll("[﹣–—−_]", "-"));
        return match.find() ? match.group(1) : "";
    }

    private static Pickup pickup(List<ScreenText> lines) {
        for (ScreenText label : lines) {
            String inline = code(label.text());
            if (!inline.isEmpty()) return new Pickup(inline, label);
            if (!text(label.text()).matches("(?:取件码|取货码|提货码|自提码)[:：]?")) continue;
            for (ScreenText candidate : lines) {
                if (candidate == label) continue;
                int dx = candidate.x() - label.bounds().right;
                boolean beside = dx >= -12 && dx <= 360 && Math.abs(candidate.y() - label.y()) < 38;
                boolean below = Math.abs(candidate.x() - label.x()) < 220 && candidate.y() > label.y() && candidate.y() - label.y() < 115;
                if (!beside && !below) continue;
                String value = text(candidate.text()).replaceAll("[﹣–—−_]", "-");
                if (EXACT_CODE.matcher(value).matches()) return new Pickup(value, label);
            }
        }
        return null;
    }

    private static String stationFromText(String summary) {
        String s = text(summary);
        var m = Pattern.compile("(?:已到达|已放入|存放于|存放在|暂存至|已放至)[:：]?([^,，。;；!！]{2,56})").matcher(s);
        if (m.find()) {
            String part = m.group(1).split("请(?:您|凭|及时)|联系电话|取件码", 2)[0];
            if (part.length() >= 2) return part;
        }
        for (String piece : s.split("[,，。;；!！]")) {
            if (PLACE_TYPE.matcher(piece).find() && piece.length() < 48 && !piece.contains("联系电话")) return piece;
        }
        return "";
    }

    private static String addressFromText(List<ScreenText> lines, int fromY, int toY) {
        return lines.stream().filter(line -> line.y() >= fromY && line.y() <= toY && line.x() < 560)
            .filter(line -> line.text().length() < 70 && ADDRESS.matcher(line.text()).find())
            .filter(line -> !line.text().contains("收货地址") && !line.text().contains("运单号"))
            .map(line -> clean(line.text())).findFirst().orElse("");
    }

    private static List<ScreenText> lines(List<ScreenText> all, String label) {
        return all.stream().filter(line -> text(line.text()).equals(label) || text(line.text()).equals(label + "订单"))
            .sorted(Comparator.comparingInt(ScreenText::y)).toList();
    }

    private static String text(String value) { return ScreenText.compact(value).replaceAll("[﹣–—−_]", "-"); }

    private static String clean(String value) {
        String safe = value.replace('\n', ' ').replaceAll("[0-9]{10,}|[0-9]{3}[*＊]{3,}[0-9]{2,}", "[号码已隐藏]").strip();
        return safe.length() <= 150 ? safe : safe.substring(0, 149) + "…";
    }

    private static boolean has(List<ScreenText> lines, String value) {
        return lines.stream().anyMatch(line -> kw(line.text()).contains(value));
    }

    private static String kw(String value) {
        return text(value).replace('侍', '待').replace("便用", "使用");
    }

    private static void logScreen(String tag, List<ScreenText> lines) {
        Log.i("JuYiScan", LogConfig.logScreen(tag, lines));
    }

    private record Card(Order order, ScreenText button, Order.Station station) {}
    private record Pickup(String code, ScreenText anchor) {}

    private static final class IOExceptionSafe extends java.io.IOException {
        IOExceptionSafe(String message) { super(message); }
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
}

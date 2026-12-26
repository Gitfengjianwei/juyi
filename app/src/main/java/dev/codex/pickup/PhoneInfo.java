package dev.codex.pickup;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 统一收件人手机号 / 快递员手机号 / 驿站电话的解析和展示。
 * 收件人手机号只做展示用脱敏（138****1234），不接受纯尾号来伪造前三位。
 */
final class PhoneInfo {
    record Recipient(String name, String phone) {}

    private static final Pattern MOBILE = Pattern.compile("(?<![0-9])1[3-9][0-9]{9}(?![0-9])");
    private static final Pattern MASKED = Pattern.compile("(?<![0-9])(?:1[3-9][0-9][*＊]{2,}[0-9]{1,4}|[0-9]{3}[*＊]{3,}[0-9]{2,4})(?![0-9])");
    private static final Pattern LANDLINE = Pattern.compile("(?<![0-9])0[0-9]{2,3}-?[0-9]{7,8}(?![0-9])");
    private static final Pattern HOTLINE = Pattern.compile("(?<![0-9])[49]00-?[0-9]{3}-?[0-9]{4}(?![0-9])|(?<![0-9])95[0-9]{3,5}(?![0-9])");
    private static final Pattern TAIL_ONLY = Pattern.compile("(?:手机尾号|手机号后四位|手机号后4位|手机后四位|尾号|后四位|后4位)[:：]?([0-9]{4})(?![0-9])");
    private static final Pattern RECIPIENT_LABEL = Pattern.compile("(?:收件人|收货人|联系人)");
    private static final Pattern COURIER = Pattern.compile("(?:快递员|派件员|派送员|递员|快递小哥|配送员|正在为您派送|为您派送)");
    private static final Pattern STATION_LABEL = Pattern.compile("(?:驿站|站点|网点|门店|自提点|服务点|代收点|取件点|快递柜)(?:联系)?电话");
    private static final Pattern EXCLUDE_CONTEXT = Pattern.compile("(?:快递员|派件员|派送员|递员|快递小哥|驿站|网点|门店|自提点|服务点|代收点|客服|团长|店长|商家|寄件人|发件人|退货|售后|投诉|联系电话|服务电话|客服电话|揽收|揽件|取件点)");
    private static final Pattern NAME_STOP = Pattern.compile(".*(?:送达|签收|快递|驿站|代收|自提|地址|电话|联系|号码|复制|物流|详情|上门|配送|运单|订单|实付|运费|合计|商品|数量|服务|售后|退款|展开|更多|保护|虚拟|查看|完成|待收|已收|确认|评价|发票|备注|寄件|收件|收货|联系人|姓名|手机|信息|隐私).*");

    private PhoneInfo() {}

    /** 把完整手机号或各大平台常见脱敏格式统一成 138****1234；只有尾号时显示为 尾号1234。 */
    static String canonicalRecipientPhone(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String text = normalize(raw);
        String squash = text.replaceAll("\\s+", "");
        Matcher m = MASKED.matcher(text);
        if (!m.find()) {
            m = MASKED.matcher(squash);
            if (!m.find()) m = null;
        }
        if (m != null) return normalizeMasked(m.group());
        Matcher mobile = MOBILE.matcher(squash);
        if (!mobile.find()) {
            mobile = MOBILE.matcher(squash.replaceAll("^(?:\\+?86|0086)[\\s-]*", ""));
            if (!mobile.find()) mobile = null;
        }
        if (mobile != null) return maskFull(mobile.group());
        m = TAIL_ONLY.matcher(compact(text));
        if (m.find()) return "尾号" + m.group(1);
        return "";
    }

    /** 给界面展示用：前三位****后四位。 */
    static String displayRecipientPhone(String raw) {
        return canonicalRecipientPhone(raw);
    }

    /** 取尾号（4 位优先），用于“尾号核对”。 */
    static String tail(String raw) {
        String canonical = canonicalRecipientPhone(raw);
        if (canonical.isEmpty()) return "";
        Matcher m = Pattern.compile("([0-9]{4})$").matcher(canonical);
        return m.find() ? m.group(1) : "";
    }

    /**
     * 从屏幕文字中提取“收件人”信息。
     * 关键约束：快递员 / 驿站 / 网点 / 自提点电话不可被当成收件人手机。
     */
    static Recipient extractRecipient(List<ScreenText> lines) {
        if (lines == null || lines.isEmpty()) return new Recipient("", "");
        List<ScreenText> rows = new ArrayList<>(lines);
        rows.sort(Comparator.comparingInt(ScreenText::y).thenComparingInt(ScreenText::x));
        String name = "", phone = "";
        ScreenText phoneLine = null, labelLine = null;

        // 1) 带「收件人 / 收货人 / 联系人」标签的行优先，可接受完整 11 位、脱敏号或尾号
        for (ScreenText line : rows) {
            String raw = normalize(line.text());
            String compact = compact(raw);
            Matcher label = RECIPIENT_LABEL.matcher(compact);
            if (!label.find()) continue;
            if (labelLine == null) labelLine = line;
            if (name.isEmpty()) name = nameAfter(compact, label.end());
            if (phone.isEmpty()) {
                String p = recipientPhoneIn(raw);
                if (p.isEmpty()) p = nearbyPhone(rows, line, 140, true);
                if (!p.isEmpty()) { phone = canonicalRecipientPhone(p); phoneLine = line; }
            }
        }

        // 2) 没有标签时，脱敏手机号行可独立作为收件人手机（必须不在快递员/驿站上下文里）
        if (phone.isEmpty()) {
            for (ScreenText line : rows) {
                String raw = normalize(line.text());
                String compact = compact(raw);
                if (EXCLUDE_CONTEXT.matcher(compact).find()) continue;
                Matcher m = MASKED.matcher(raw);
                if (!m.find()) continue;
                if (hasNeighborContext(rows, line, COURIER, 100)) continue;
                phone = canonicalRecipientPhone(m.group());
                phoneLine = line;
                break;
            }
        }

        // 3) 只有「尾号1234 / 手机号后四位1234」的兜底
        if (phone.isEmpty()) {
            for (ScreenText line : rows) {
                String compact = compact(normalize(line.text()));
                if (EXCLUDE_CONTEXT.matcher(compact).find()) continue;
                Matcher m = TAIL_ONLY.matcher(compact);
                if (!m.find()) continue;
                if (hasNeighborContext(rows, line, COURIER, 100)) continue;
                phone = "尾号" + m.group(1);
                phoneLine = line;
                break;
            }
        }

        // 4) 姓名只有单独一行（如「张三」）时，在手机号附近找 2-5 个汉字
        if (name.isEmpty() && phoneLine != null) {
            ScreenText best = null;
            for (ScreenText line : rows) {
                if (line == phoneLine) continue;
                int dy = line.y() - phoneLine.y();
                if (dy < -70 || dy > 100) continue;
                if (Math.abs(line.x() - phoneLine.x()) > 650 && Math.abs(dy) > 35) continue;
                String compact = compact(normalize(line.text()));
                if (!looksLikeName(compact)) continue;
                if (best == null || Math.abs(dy) < Math.abs(best.y() - phoneLine.y())) best = line;
            }
            if (best != null) name = compact(normalize(best.text()));
        }
        if (name.isEmpty() && labelLine != null) {
            // label 行本身只有「收件人」，姓名可能在下一行附近
            ScreenText best = null;
            for (ScreenText line : rows) {
                if (line == labelLine) continue;
                int dy = line.y() - labelLine.y();
                if (dy < -25 || dy > 110) continue;
                String compact = compact(normalize(line.text()));
                if (!looksLikeName(compact)) continue;
                if (best == null || Math.abs(dy) < Math.abs(best.y() - labelLine.y())) best = line;
            }
            if (best != null) name = compact(normalize(best.text()));
        }
        return new Recipient(safeName(name), phone);
    }

    /** 快递员电话：只认与快递员/派件员/派送员同一行或紧邻的电话，绝不从收件人区域兜底。 */
    static String extractCourierPhone(List<ScreenText> lines) {
        if (lines == null || lines.isEmpty()) return "";
        List<ScreenText> rows = sorted(lines);
        for (int i = 0; i < rows.size(); i++) {
            ScreenText line = rows.get(i);
            String raw = normalize(line.text());
            String compact = compact(raw);
            if (!COURIER.matcher(compact).find()) continue;
            String p = anyPhone(raw);
            if (p.isEmpty()) p = nearbyPhone(rows, line, 110, false);
            if (!p.isEmpty()) return p;
        }
        return "";
    }

    /** 驿站/代收点电话：只认带「驿站电话 / 联系电话」且不在快递员上下文的号码。 */
    static String extractStationPhone(List<ScreenText> lines) {
        if (lines == null || lines.isEmpty()) return "";
        List<ScreenText> rows = sorted(lines);
        for (ScreenText line : rows) {
            String raw = normalize(line.text());
            String compact = compact(raw);
            boolean explicit = STATION_LABEL.matcher(compact).find();
            boolean generic = compact.contains("联系电话") || compact.contains("服务电话");
            if (!explicit && !generic) continue;
            if (compact.contains("收件人") || compact.contains("收货人")) continue;
            if (!explicit && hasNeighborContext(rows, line, COURIER, 80)) continue;
            String p = anyPhone(raw);
            if (p.isEmpty()) {
                for (ScreenText other : rows) {
                    if (other == line) continue;
                    int dy = other.y() - line.y();
                    if (dy < -25 || dy > 85 || Math.abs(other.x() - line.x()) > 650) continue;
                    String oc = compact(normalize(other.text()));
                    if (EXCLUDE_CONTEXT.matcher(oc).find() && !other.text().matches(".*(?:驿站|网点|门店|服务点|代收点).*")) continue;
                    String q = anyPhone(normalize(other.text()));
                    if (!q.isEmpty()) { p = q; break; }
                }
            }
            if (!p.isEmpty()) return p;
        }
        return "";
    }

    private static List<ScreenText> sorted(List<ScreenText> lines) {
        List<ScreenText> rows = new ArrayList<>(lines);
        rows.sort(Comparator.comparingInt(ScreenText::y).thenComparingInt(ScreenText::x));
        return rows;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replace('\n', ' ').replace('＊', '*').strip();
    }

    private static String compact(String value) {
        return value == null ? "" : value.replaceAll("[\\s\\p{Z}]+", "");
    }

    private static String anyPhone(String raw) {
        if (raw == null) return "";
        String text = normalize(raw);
        String squash = text.replaceAll("\\s+", "");
        // 去掉国际区号后再匹配国内 11 位手机号
        String noCountry = squash.replaceAll("^(?:\\+?86|0086)[\\s-]*", "");
        Matcher m = MASKED.matcher(text);
        if (!m.find()) {
            m = MASKED.matcher(squash);
            if (!m.find()) m = null;
        }
        if (m != null) return m.group();
        m = MOBILE.matcher(noCountry);
        if (m.find()) return m.group();
        m = LANDLINE.matcher(text);
        if (m.find()) return m.group();
        m = HOTLINE.matcher(text);
        if (m.find()) return m.group();
        return "";
    }

    private static String recipientPhoneIn(String raw) {
        if (raw == null) return "";
        String text = normalize(raw);
        String squash = text.replaceAll("\\s+", "");
        Matcher m = MASKED.matcher(text);
        if (!m.find()) {
            m = MASKED.matcher(squash);
            if (!m.find()) m = null;
        }
        if (m != null) return m.group();
        m = MOBILE.matcher(squash.replaceAll("^(?:\\+?86|0086)[\\s-]*", ""));
        if (m.find()) return m.group();
        m = TAIL_ONLY.matcher(compact(text));
        if (m.find()) return "尾号" + m.group(1);
        return "";
    }

    private static String normalizeMasked(String masked) {
        String value = masked.replace('＊', '*').replace(" ", "");
        int star = value.indexOf('*');
        if (star <= 0) return value;
        String first = value.substring(0, star).replaceAll("[^0-9]", "");
        String last = value.substring(star).replaceAll("[^0-9]", "");
        if (first.length() >= 3 && !last.isEmpty()) {
            return first.substring(0, 3) + "****" + (last.length() > 4 ? last.substring(last.length() - 4) : last);
        }
        return value;
    }

    private static String maskFull(String digits) {
        String value = digits.replaceAll("[^0-9]", "");
        if (value.length() == 11) return value.substring(0, 3) + "****" + value.substring(7);
        return value;
    }

    private static boolean hasNeighborContext(List<ScreenText> rows, ScreenText line, Pattern pattern, int range) {
        for (ScreenText other : rows) {
            if (other == line) continue;
            int dy = other.y() - line.y();
            if (Math.abs(dy) > range) continue;
            if (Math.abs(other.x() - line.x()) > 650 && Math.abs(dy) > 35) continue;
            if (pattern.matcher(compact(normalize(other.text()))).find()) return true;
        }
        return false;
    }

    private static String nearbyPhone(List<ScreenText> rows, ScreenText anchor, int maxDy, boolean recipient) {
        String best = "";
        int bestDy = Integer.MAX_VALUE;
        for (ScreenText other : rows) {
            if (other == anchor) continue;
            int dy = other.y() - anchor.y();
            if (dy < -35 || dy > maxDy) continue;
            if (Math.abs(other.x() - anchor.x()) > 700 && Math.abs(dy) > 35) continue;
            String raw = normalize(other.text());
            String compact = compact(raw);
            if (recipient) {
                if (EXCLUDE_CONTEXT.matcher(compact).find()) continue;
                String p = recipientPhoneIn(raw);
                if (p.isEmpty() || (p.startsWith("尾号") && !compact.contains("尾号"))) continue;
                if (Math.abs(dy) < bestDy) { best = p; bestDy = Math.abs(dy); }
            } else {
                if (compact.contains("收件人") || compact.contains("收货人")) continue;
                String p = anyPhone(raw);
                if (!p.isEmpty() && Math.abs(dy) < bestDy) { best = p; bestDy = Math.abs(dy); }
            }
        }
        return best;
    }

    private static String nameAfter(String compact, int labelEnd) {
        String rest = compact.substring(labelEnd).replaceFirst("^[:：]", "");
        // 手机号之前的部分才是姓名
        Matcher p = Pattern.compile("1[3-9][0-9][*＊0-9]{2,}[0-9]{0,4}|[0-9]{3}[*＊]{3,}[0-9]{2,4}|(?:手机尾号|尾号|后四位)[:：]?[0-9]{2,4}|[0-9]{4,}").matcher(rest);
        if (p.find()) rest = rest.substring(0, p.start());
        rest = rest.replaceAll("(?:姓名|手机号|手机尾号|联系电话|电话|号码|尾号|收货地址|地址|信息|详情|公开|保护)", "")
            .replaceAll("[^\\u4e00-\\u9fa5·*＊]", "");
        if (rest.length() >= 2 && rest.length() <= 8 && !NAME_STOP.matcher(rest).matches()) return rest;
        return "";
    }

    private static boolean looksLikeName(String compact) {
        return compact.length() >= 2 && compact.length() <= 6 && compact.matches("[\\u4e00-\\u9fa5·]{1,5}[*＊]{0,3}") && !NAME_STOP.matcher(compact).matches();
    }

    private static String safeName(String value) {
        if (value == null || value.isBlank()) return "";
        String name = value.strip();
        return name.length() <= 12 ? name : name.substring(0, 12);
    }
}

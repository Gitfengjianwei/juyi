package dev.codex.pickup;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class ScanSession implements AutoCloseable {
    private final ParcelAccess service;
    private final HelperConnection helper;
    private final SourceApp source;
    private final TextRecognizer recognizer;

    ScanSession(ParcelAccess service, SourceApp source) throws IOException {
        this.service = service;
        this.source = source;
        helper = new HelperConnection(service, source);
        recognizer = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
    }

    List<ScreenText> nodes() {
        if (android.os.Build.VERSION.SDK_INT >= 33) service.clearCache();
        return ScreenText.fromNodes(service.root(helper.display, source.packageName));
    }

    List<ScreenText> ocr() throws Exception {
        requireTarget();
        Bitmap bitmap = helper.screenshot();
        try {
            var result = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 8, TimeUnit.SECONDS);
            var lines = new ArrayList<ScreenText>();
            for (var block : result.getTextBlocks()) {
                for (var line : block.getLines()) {
                    Rect box = line.getBoundingBox();
                    String raw = line.getText();
                    if (box == null || raw == null) continue;
                    String trimmed = raw.trim();
                    if (trimmed.isEmpty()) continue;
                    var elements = line.getElements();
                    if (elements != null && elements.size() > 1) {
                        boolean used = false;
                        for (var element : elements) {
                            String et = element.getText();
                            android.graphics.Rect eb = element.getBoundingBox();
                            if (et != null && eb != null && !et.trim().isEmpty()) {
                                lines.add(new ScreenText(et.trim(), eb, null));
                                used = true;
                            }
                        }
                        if (used) continue;
                    }
                    String[] parts = trimmed.split("\\s+");
                    if (parts.length <= 1) {
                        lines.add(new ScreenText(trimmed, box, null));
                    } else {
                        int total = 0;
                        for (String p : parts) total += p.length();
                        int consumed = 0;
                        for (String p : parts) {
                            int left = box.left + (int) ((long) box.width() * consumed / total);
                            int right = box.left + (int) ((long) box.width() * (consumed + p.length()) / total);
                            lines.add(new ScreenText(p, new Rect(left, box.top, right, box.bottom), null));
                            consumed += p.length();
                        }
                    }
                }
            }
            lines.sort(Comparator.comparingInt(ScreenText::y).thenComparingInt(ScreenText::x));
            return lines;
        } finally {
            bitmap.recycle();
        }
    }

    void tap(ScreenText item) throws IOException {
        requireTarget();
        // OCR 偶尔给出屏幕外坐标（如 x<0 的边缘字），直接下发会被 Helper 判为非法坐标，这里钳制到虚拟屏内。
        int tx = Math.max(0, Math.min(ShellHelper.WIDTH - 1, item.bounds().centerX()));
        int ty = Math.max(0, Math.min(ShellHelper.HEIGHT - 1, item.bounds().centerY()));
        helper.tap(tx, ty);
    }

    void click(ScreenText item) throws IOException {
        requireTarget();
        if (item.node() != null && item.node().isClickable()
            && item.node().performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)) return;
        tap(item);
    }

    void scroll(int distance) throws IOException { requireTarget(); helper.scroll(distance); }
    void back() throws IOException { requireTarget(); helper.back(); }

    void progress(String message) { service.progress(message); }

    void requireTarget() throws IOException {
        if (service.cancelled()) throw new IOException("已取消本次刷新。");
        // 冷启动（如换包名后首次拉起抖音商城）首帧可能要几秒，最多等约 6 秒
        for (int tries = 0; tries < 60; tries++) {
            if (service.root(helper.display, source.packageName) != null) return;
            SystemClock.sleep(110);
        }
        throw new IOException(source.label + "已离开虚拟屏，请保持手机解锁，再重试刷新。");
    }

    private static final String[] POPUP_TEXTS = {
        "跳过", "跳过广告", "关闭", "关闭广告", "×", "✕", "我知道了", "知道了", "以后再说", "暂不", "暂不需要",
        "下次再说", "不再提示", "不再提醒", "暂不开启", "同意并继续", "同意", "放弃福利", "残忍离开", "留在当前", "继续使用"
    };

    /**
     * 通用弹窗/广告页处理：识别「跳过 / 关闭 / 我知道了 / 以后再说」等可关闭文案并点击。
     * 返回 true 表示点掉了一个弹窗，调用方应稍后重读屏幕。
     */
    boolean dismissPopupIfAny() {
        try {
            List<ScreenText> lines = nodes();
            if (lines.size() < 6) {
                try { lines = ocr(); } catch (Exception ignored) { lines = nodes(); }
            }
            ScreenText hit = findDismissTarget(lines);
            if (hit == null) return false;
            progress("发现弹窗，正在关闭…");
            android.util.Log.i("JuYiScan", "POPUP_DISMISS at " + hit.bounds().centerX() + "," + hit.bounds().centerY());
            tap(hit);
            SystemClock.sleep(700);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static ScreenText findDismissTarget(List<ScreenText> lines) {
        ScreenText best = null;
        int bestScore = Integer.MAX_VALUE;
        for (ScreenText line : lines) {
            String raw = line.text();
            if (raw == null) continue;
            String compact = ScreenText.compact(raw);
            if (compact.isEmpty() || compact.length() > 14) continue;
            if (compact.contains("不同意")) continue;
            for (String key : POPUP_TEXTS) {
                boolean match = compact.equals(key) || compact.startsWith(key)
                    || (key.length() >= 3 && compact.contains(key));
                if (!match) continue;
                int score = line.bounds().width() + (compact.equals(key) ? 0 : 600);
                if (score < bestScore) {
                    bestScore = score;
                    best = line;
                }
            }
        }
        return best;
    }
    @Override public void close() throws IOException {
        try { recognizer.close(); } finally { helper.close(); }
    }
}

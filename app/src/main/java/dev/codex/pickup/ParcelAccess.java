package dev.codex.pickup;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

public final class ParcelAccess extends AccessibilityService {
    private static volatile ParcelAccess current;
    private static volatile boolean busy;
    private static volatile String message;
    private static volatile SourceApp lastSource;
    private static volatile Runnable observer;
    private volatile boolean cancelled;

    static ParcelAccess current() { return current; }
    static boolean busy() { return busy; }
    static String message(SourceApp source) { return source == lastSource ? message : null; }
    static void observe(Runnable listener) { observer = listener; }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        current = this;
        notifyObserver();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() { cancelled = true; }

    @Override public void onDestroy() {
        cancelled = true;
        if (current == this) current = null;
        notifyObserver();
        super.onDestroy();
    }

    boolean cancelled() { return cancelled; }

    void cancel() {
        cancelled = true;
        progress("正在取消…");
    }

    synchronized void start(SourceApp source) {
        if (busy || current != this) return;
        cancelled = false;
        busy = true;
        lastSource = source;
        writeStatus(source, true, null, null);
        android.util.Log.i("JuYiScan", "START " + source.name());
        progress("正在打开" + source.label + "…");
        new Thread(() -> {
            try (ScanSession session = new ScanSession(this, source)) {
                ScanSource.Result result = source.scanner().scan(session);
                if (cancelled) throw new IllegalStateException("已取消刷新。");
                if (result.orders().isEmpty() && !result.complete()) {
                    throw new IllegalStateException("这次没有读到订单，已保留上次结果。");
                }
                if (!result.complete() && hasCompleteOrders(source)) {
                    throw new IllegalStateException("本次只读到 " + result.orders().size() + " 笔订单，已保留上次完整清单。");
                }
                save(source, result);
                message = result.complete() ? null : "本次扫描未确认完整，显示已读到的订单。";
                writeStatus(source, false, message, result);
                android.util.Log.i("JuYiScan", "OK " + source.name() + " orders=" + result.orders().size() + " complete=" + result.complete());
            } catch (Exception error) {
                message = cancelled ? "已取消刷新。" : explain(source, error);
                writeStatus(source, false, message, null);
                android.util.Log.w("JuYiScan", "ERR " + source.name() + " -> " + message);
            } finally {
                busy = false;
                notifyObserver();
            }
        }, "Pickup scan").start();
    }

    AccessibilityNodeInfo root(int displayId, String targetPackage) {
        if (displayId <= 0) return null;
        SparseArray<List<AccessibilityWindowInfo>> all = getWindowsOnAllDisplays();
        List<AccessibilityWindowInfo> windows = all == null ? null : all.get(displayId);
        if (windows == null) return null;
        for (AccessibilityWindowInfo window : windows) {
            AccessibilityNodeInfo node = window.getRoot();
            if (node != null && targetPackage.equals(String.valueOf(node.getPackageName()))) return node;
        }
        return null;
    }

    void progress(String value) {
        message = value;
        notifyObserver();
    }

    private static void notifyObserver() {
        new Handler(Looper.getMainLooper()).post(() -> {
            Runnable listener = observer;
            if (listener != null) listener.run();
        });
    }

    static JSONObject snapshot(Context context, SourceApp source) {
        try {
            String value = context.getSharedPreferences("orders", MODE_PRIVATE).getString(source.snapshotKey, null);
            return value == null ? null : new JSONObject(value);
        } catch (Exception ignored) { return null; }
    }

    private boolean hasCompleteOrders(SourceApp source) {
        JSONObject previous = snapshot(this, source);
        JSONArray orders = previous == null ? null : previous.optJSONArray("orders");
        return orders != null && orders.length() > 0 && previous.optBoolean("complete");
    }

    private void writeStatus(SourceApp source, boolean running, String msg, ScanSource.Result result) {
        try {
            JSONObject json = new JSONObject()
                .put("time", System.currentTimeMillis())
                .put("running", running)
                .put("message", msg == null ? JSONObject.NULL : msg);
            if (result != null) {
                json.put("orders", result.orders().size())
                    .put("expected", result.expected())
                    .put("complete", result.complete());
            }
            getSharedPreferences("scan_status", MODE_PRIVATE).edit()
                .putString(source.name(), json.toString()).apply();
        } catch (Exception ignored) {}
    }

    private void save(SourceApp source, ScanSource.Result result) throws Exception {
        JSONArray orders = new JSONArray();
        for (Order order : result.orders()) orders.put(order.json());
        JSONObject stations = new JSONObject();
        for (var entry : result.stations().entrySet()) stations.put(entry.getKey(), entry.getValue().json());
        JSONObject snapshot = new JSONObject().put("orders", orders).put("stations", stations)
            .put("expected", result.expected()).put("complete", result.complete()).put("time", System.currentTimeMillis());
        if (!getSharedPreferences("orders", MODE_PRIVATE).edit().putString(source.snapshotKey, snapshot.toString()).commit()) {
            throw new IllegalStateException("订单清单保存失败。");
        }
    }

    private static String explain(SourceApp source, Exception error) {
        if (error instanceof java.net.SocketTimeoutException) return "Helper 响应超时，请重试。";
        if (error instanceof java.io.EOFException) return "Helper 授权失效或已退出，请重新激活。";
        String detail = error.getMessage();
        return detail == null || detail.isBlank() ? "未能读取" + source.label + "，请重试。" : detail;
    }
}

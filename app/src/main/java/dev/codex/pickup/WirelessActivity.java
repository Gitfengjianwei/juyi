package dev.codex.pickup;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.codex.pickup.PickupVisual.Action;
import dev.codex.pickup.PickupVisual.AmbientAurora;
import dev.codex.pickup.PickupVisual.Icon;
import dev.codex.pickup.PickupVisual.Symbol;
import dev.codex.pickup.PickupVisual.Theme;
import io.github.muntashirakon.adb.android.AdbMdns;

public final class WirelessActivity extends Activity {
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;

    private final Handler main = new Handler(Looper.getMainLooper());
    private Theme theme;
    private AmbientAurora aurora;
    private EditText code, pairPort, connectPort;
    private Action pair, start;
    private TextView status;
    private Thread worker;
    private int operation;
    private final Runnable timeout = () -> {
        cancelOperation();
        message("连接超时。请核对无线调试页面的端口后重试。");
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Configuration config = getResources().getConfiguration();
        theme = new Theme((config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        int horizontal = dp(config.screenWidthDp >= 560 ? 28 : 18);
        int railWidth = config.screenWidthDp > 760 ? dp(680) : MATCH;

        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);

        FrameLayout root = new FrameLayout(this);
        setContentView(root);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
        }
        aurora = new AmbientAurora(this, theme);
        root.addView(aurora, new FrameLayout.LayoutParams(MATCH, MATCH));

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        FrameLayout.LayoutParams scrollPos = new FrameLayout.LayoutParams(railWidth, MATCH, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        root.addView(scroll, scrollPos);

        LinearLayout page = column();
        scroll.addView(page, new ScrollView.LayoutParams(MATCH, WRAP));

        // Top bar
        LinearLayout header = row();
        LinearLayout.LayoutParams hSize = lp(MATCH, WRAP);
        hSize.bottomMargin = dp(18);
        page.addView(header, hSize);

        Action back = new Action(this);
        back.setContentDescription("返回");
        back.setBackground(PickupVisual.surface(this, 14, theme.panel, theme.panelEnd, theme.line));
        back.addView(new Icon(this, Symbol.BACK, theme.ink), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        back.setOnClickListener(v -> finish());
        header.addView(back, lp(dp(42), dp(42)));

        LinearLayout titles = column();
        titles.addView(type("后台助手连接", 21, theme.ink, true));
        titles.addView(type("重启手机后可在此重新唤醒虚拟屏助手", 12, theme.muted, false));
        LinearLayout.LayoutParams tSize = new LinearLayout.LayoutParams(0, WRAP, 1);
        tSize.leftMargin = dp(12);
        header.addView(titles, tSize);

        // Status Card
        LinearLayout statusCard = card(page);
        status = type("", 13, theme.accent, true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusCard.addView(status);
        Action openDev = button("打开系统开发者选项", false, () -> {
            Intent settings = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
            try { startActivity(settings); }
            catch (android.content.ActivityNotFoundException unavailable) { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
        });
        LinearLayout.LayoutParams devSize = lp(MATCH, dp(46));
        devSize.topMargin = dp(12);
        statusCard.addView(openDev, devSize);

        // Activation Card (most frequent action first)
        LinearLayout activateCard = card(page);
        activateCard.addView(type("一键激活助手", 16, theme.ink, true));
        TextView actSub = type("连接 Wi-Fi 并打开「无线调试」，已配对设备直接点下面按钮即可。自动发现失败时填写连接端口。", 12, theme.muted, false);
        actSub.setPadding(0, dp(4), 0, dp(10));
        activateCard.addView(actSub);
        connectPort = field(activateCard, "连接端口（留空自动发现）", 5, false);
        start = button("激活后台助手", true, () -> begin(false));
        LinearLayout.LayoutParams stSize = lp(MATCH, dp(48));
        stSize.topMargin = dp(10);
        activateCard.addView(start, stSize);

        // First-time Pairing Card
        LinearLayout pairCard = card(page);
        pairCard.addView(type("首次配对本机", 16, theme.ink, true));
        TextView pairSub = type("仅首次需要：分屏打开「无线调试 → 使用配对码配对设备」，保持弹窗打开并输入六位码。", 12, theme.muted, false);
        pairSub.setPadding(0, dp(4), 0, dp(10));
        pairCard.addView(pairSub);
        code = field(pairCard, "六位配对码", 6, true);
        pairPort = field(pairCard, "配对端口（自动发现失败时填写）", 5, false);
        pair = button("配对本机", false, () -> begin(true));
        LinearLayout.LayoutParams prSize = lp(MATCH, dp(46));
        prSize.topMargin = dp(10);
        pairCard.addView(pair, prSize);

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var sys = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            page.setPadding(horizontal + sys.left, sys.top + dp(16), horizontal + sys.right, sys.bottom + dp(28));
            return insets;
        });

        message(getSharedPreferences("wireless", MODE_PRIVATE).getBoolean("paired", false) ? "本机已完成配对，可直接点「激活后台助手」。" : "首次使用请先完成下方本机配对。");
    }

    @Override protected void onResume() {
        super.onResume();
        if (aurora != null) aurora.setRunning(true);
    }

    @Override protected void onPause() {
        if (aurora != null) aurora.setRunning(false);
        super.onPause();
    }

    private void begin(boolean pairFirst) {
        if (worker != null) return;
        String digits = code.getText().toString().trim();
        if (pairFirst && !digits.matches("[0-9]{6}")) {
            code.setError("请输入六位配对码");
            return;
        }
        EditText input = pairFirst ? pairPort : connectPort;
        String raw = input.getText().toString().trim();
        int port = raw.isEmpty() ? 0 : Integer.parseInt(raw);
        if (!raw.isEmpty() && (port < 1 || port > 65535)) {
            input.setError("端口范围为 1–65535");
            return;
        }
        int id = ++operation;
        setButtonsEnabled(false);
        message(pairFirst ? "正在配对本机…" : "正在连接本机无线调试…");
        worker = new Thread(() -> {
            WirelessActivation client = null;
            String result;
            boolean paired = false;
            try {
                int endpoint = port == 0 ? WirelessActivation.localPort(this, pairFirst
                    ? AdbMdns.SERVICE_TYPE_TLS_PAIRING : AdbMdns.SERVICE_TYPE_TLS_CONNECT) : port;
                if (endpoint == 0) throw new NoPort();
                client = new WirelessActivation(WirelessActivity.this);
                if (Thread.currentThread().isInterrupted()) return;
                if (pairFirst) {
                    if (!client.pair("127.0.0.1", endpoint, digits)) throw new IllegalStateException();
                    paired = true;
                    result = "配对成功。关闭系统配对弹窗，然后点「激活后台助手」。";
                } else {
                    client.activate(endpoint);
                    result = "助手已启动，可以返回聚驿刷新。";
                }
            } catch (NoPort e) {
                result = pairFirst ? "未发现配对端口。保持系统配对弹窗打开，填写弹窗里的端口后重试。"
                    : "未发现连接端口。请开启无线调试，填写主页显示的连接端口后重试。";
            } catch (Exception | LinkageError e) {
                result = pairFirst ? "配对失败。请核对当前弹窗的六位码和配对端口。"
                    : "激活失败。请核对连接端口，并确认系统的已配对设备中有 Tianji。";
            } finally {
                if (client != null) try { client.disconnect(); } catch (Exception ignored) {}
            }
            boolean success = paired;
            String outcome = result;
            main.post(() -> {
                if (id != operation || isDestroyed()) return;
                main.removeCallbacks(timeout);
                worker = null;
                setButtonsEnabled(true);
                if (success) {
                    getSharedPreferences("wireless", MODE_PRIVATE).edit().putBoolean("paired", true).apply();
                    code.setText("");
                    pairPort.setText("");
                }
                message(outcome);
            });
        }, pairFirst ? "Tianji pairing" : "Tianji activation");
        worker.start();
        main.postDelayed(timeout, 30000);
    }

    private void setButtonsEnabled(boolean enabled) {
        pair.setEnabled(enabled);
        start.setEnabled(enabled);
        pair.setAlpha(enabled ? 1f : 0.5f);
        start.setAlpha(enabled ? 1f : 0.5f);
    }

    private void cancelOperation() {
        operation++;
        main.removeCallbacks(timeout);
        if (worker != null) worker.interrupt();
        worker = null;
        setButtonsEnabled(true);
    }

    @Override protected void onDestroy() {
        cancelOperation();
        super.onDestroy();
    }

    private void message(String value) { status.setText(value); }
    private int dp(float value) { return PickupVisual.dp(this, value); }
    private static LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(PickupVisual.surface(this, 24, theme.panel, theme.panelEnd, theme.line));
        card.setElevation(dp(3));
        LinearLayout.LayoutParams size = lp(MATCH, WRAP);
        size.bottomMargin = dp(14);
        parent.addView(card, size);
        return card;
    }

    private TextView type(String label, int size, int color, boolean strong) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private EditText field(LinearLayout parent, String hint, int max, boolean secret) {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setInputType(secret
            ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
            : InputType.TYPE_CLASS_NUMBER);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        field.setHint(hint);
        field.setTextSize(14);
        field.setTextColor(theme.ink);
        field.setHintTextColor(theme.subtle);
        field.setPadding(dp(14), dp(12), dp(14), dp(12));
        field.setBackground(PickupVisual.surface(this, 14, theme.inputBg, theme.inputBg, theme.rule));
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        LinearLayout.LayoutParams size = lp(MATCH, WRAP);
        size.topMargin = dp(8);
        parent.addView(field, size);
        return field;
    }

    private Action button(String label, boolean primary, Runnable action) {
        Action btn = new Action(this);
        btn.setContentDescription(label);
        if (primary) {
            btn.setBackground(PickupVisual.surface(this, 16, 0xff6e5eff, 0xff2899e8, 0x80d8d0ff));
        } else {
            btn.setBackground(PickupVisual.surface(this, 16, theme.accentSoft, theme.accentSoft, theme.accentBorder));
        }
        TextView tv = type(label, 14, primary ? 0xffffffff : theme.accent, true);
        tv.setGravity(Gravity.CENTER);
        tv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        btn.addView(tv, new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER));
        btn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            action.run();
        });
        return btn;
    }

    private static final class NoPort extends Exception {}
}

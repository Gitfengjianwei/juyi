package dev.codex.pickup;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;

import dev.codex.pickup.PickupVisual.Action;
import dev.codex.pickup.PickupVisual.AmbientAurora;
import dev.codex.pickup.PickupVisual.Glass;
import dev.codex.pickup.PickupVisual.HeroPrism;
import dev.codex.pickup.PickupVisual.Icon;
import dev.codex.pickup.PickupVisual.Symbol;
import dev.codex.pickup.PickupVisual.Theme;
import io.github.muntashirakon.adb.android.AdbMdns;
import dev.codex.pickup.PickupVisual.TicketCard;

public final class MainActivity extends Activity {
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final int HERO_TEXT = 0xffffffff;
    private static final int HERO_SUB = 0xffc7c5ea;
    private static final int HERO_LAVENDER = 0xffcfc6ff;
    private static final int HERO_CYAN = 0xff7ce9ff;
    private static final int HERO_MINT = 0xff74f0b5;

    private enum Scope {
        ALL("全部", null, Symbol.ALL),
        TAOBAO("淘宝", SourceApp.TAOBAO, Symbol.BAG),
        JINGDONG("京东", SourceApp.JINGDONG, Symbol.TRUCK),
        PINDUODUO("拼多多", SourceApp.PINDUODUO, Symbol.STACK),
        DOUYIN("抖音", SourceApp.DOUYIN, Symbol.PLAY),
        DOUYIN_MALL("抖音商城", SourceApp.DOUYIN_MALL, Symbol.PLAY),
        MAICAI("多多买菜", SourceApp.MAICAI, Symbol.PARCEL);

        final String label;
        final SourceApp app;
        final Symbol symbol;

        Scope(String label, SourceApp app, Symbol symbol) {
            this.label = label;
            this.app = app;
            this.symbol = symbol;
        }
    }

    private final EnumMap<Scope, Tab> tabs = new EnumMap<>(Scope.class);
    private final Set<String> expandedGroups = new HashSet<>();
    private final EnumMap<Scope, Boolean> otherExpanded = new EnumMap<>(Scope.class);
    private final WeakHashMap<View, ValueAnimator> disclosureMotions = new WeakHashMap<>();
    private final ArrayDeque<SourceApp> batchQueue = new ArrayDeque<>();
    private int batchTotal;
    private int batchIndex;
    private boolean wasBusy;

    private Theme theme;
    private Scope scope;
    private String renderedKey = "";
    private FrameLayout root;
    private AmbientAurora aurora;
    private HeroPrism heroPrism;
    private ImageView heroPortrait;
    private ScrollView scroll;
    private LinearLayout page;
    private LinearLayout list;
    private LinearLayout statusStrip;
    private TextView timeLabel;
    private TextView syncStatusView;
    private LinearLayout guideCard;
    private TextView guideStatus;
    private Action guideAction;
    private boolean autoActivating;
    private View statusDot;
    private TextView status;
    private Action permission;
    private Action helperSetup;
    private Action backgroundSetup;
    private ProgressBar progress;
    private Action refresh;
    private Icon refreshIcon;
    private TextView refreshLabel;
    private Glass glassTabs;
    private HorizontalScrollView tabScroll;
    private Glass glassRefresh;
    private View tabLens;
    private ValueAnimator lensMotion;
    private ObjectAnimator spinAnim;
    private ValueAnimator dotPulse;
    private FrameLayout sheetOverlay;
    private LinearLayout sheetCard;

    private int horizontal;
    private int railWidth;
    private boolean wide;
    private int bottomInset;
    private long resumedAt;
    private final Runnable checkConnection = this::render;
    private volatile boolean helperAlive = true;
    private volatile boolean helperProbeRunning;
    private long helperProbedAt;
    private boolean autoHelperTried;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        SourceApp.resolveInstalled(this);
        LogConfig.setVerbose(getSharedPreferences("diag", MODE_PRIVATE).getBoolean("verbose_log", false));
        String saved = getPreferences(MODE_PRIVATE).getString("scope", Scope.ALL.name());
        try {
            scope = Scope.valueOf(saved);
        } catch (IllegalArgumentException invalid) {
            scope = Scope.ALL;
        }

        Configuration config = getResources().getConfiguration();
        theme = new Theme((config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES);
        horizontal = dp(config.screenWidthDp >= 560 ? 24 : 16);
        wide = config.screenWidthDp >= 560 && config.fontScale <= 1.15f;
        railWidth = config.screenWidthDp > 860 ? dp(820) : MATCH;

        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarContrastEnforced(false);

        root = new FrameLayout(this);
        setContentView(root);
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            controller.setSystemBarsAppearance(theme.dark ? 0 : mask, mask);
        }

        FrameLayout content = new FrameLayout(this);
        root.addView(content, frame(MATCH, MATCH, Gravity.TOP));
        aurora = new AmbientAurora(this, theme);
        content.addView(aurora, frame(MATCH, MATCH, Gravity.TOP));

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroll.setFillViewport(false);
        content.addView(scroll, frame(railWidth, MATCH, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        page = column();
        page.setClipChildren(false);
        page.setClipToPadding(false);
        scroll.addView(page, new ScrollView.LayoutParams(MATCH, WRAP));

        buildHeader();
        list = column();
        list.setClipChildren(false);
        list.setClipToPadding(false);
        page.addView(list, rowParams(MATCH, WRAP, 0));

        View dockFade = new View(this);
        dockFade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        dockFade.setBackground(new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{theme.canvasEnd & 0x00ffffff, theme.canvasEnd}));
        FrameLayout.LayoutParams fadePosition = frame(MATCH, dp(96), Gravity.BOTTOM);
        root.addView(dockFade, fadePosition);

        LinearLayout dock = buildDock(content);
        FrameLayout.LayoutParams dockPosition = frame(railWidth, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        root.addView(dock, dockPosition);

        root.setOnApplyWindowInsetsListener((view, insets) -> {
            var system = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            bottomInset = system.bottom;
            page.setPadding(horizontal + system.left, system.top + dp(14), horizontal + system.right, dp(112) + system.bottom);
            dock.setPadding(horizontal + system.left, 0, horizontal + system.right, 0);
            dockPosition.bottomMargin = system.bottom + dp(14);
            dock.setLayoutParams(dockPosition);
            fadePosition.height = system.bottom + dp(96);
            dockFade.setLayoutParams(fadePosition);
            refreshGlass();
            return insets;
        });

        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> {
            if (heroPrism != null) {
                float p = Math.min(1f, y / (float) dp(240));
                heroPrism.setParallax(p);
                if (heroPortrait != null && PickupVisual.motion()) {
                    heroPortrait.setTranslationY(p * dp(10));
                }
            }
            refreshGlass();
        });
    }

    private void buildHeader() {
        LinearLayout header = row();
        LinearLayout.LayoutParams size = rowParams(MATCH, WRAP, 0);
        size.bottomMargin = dp(16);
        page.addView(header, size);

        // Tianji Avatar in glowing squircle frame — tap opens clean protection & tools sheet
        Action avatarHit = new Action(this);
        avatarHit.setContentDescription("聚驿设置与防掉线保护");
        avatarHit.setBackground(PickupVisual.surface(this, 16,
            theme.dark ? 0xff1e2246 : 0xffffffff,
            theme.dark ? 0xff141834 : 0xfff0eeff,
            theme.accentBorder));
        avatarHit.setElevation(dp(4));
        avatarHit.setClipToOutline(true);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.parcel_logo);
        mark.setScaleType(ImageView.ScaleType.CENTER_CROP);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatarHit.addView(mark, frame(MATCH, MATCH, Gravity.CENTER));
        avatarHit.setOnClickListener(v -> {
            tapFeedback(v);
            openSheet();
        });
        header.addView(avatarHit, rowParams(dp(46), dp(46), 0));

        LinearLayout brand = column();
        TextView title = type(getString(R.string.app_name), 24, theme.ink, true);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setAccessibilityHeading(true);
        brand.addView(title);
        TextView purpose = type("全平台取件聚合", 11, theme.muted, false);
        purpose.setSingleLine(true);
        purpose.setLetterSpacing(0.06f);
        brand.addView(purpose);
        LinearLayout.LayoutParams titleSize = rowParams(0, WRAP, 1);
        titleSize.leftMargin = dp(12);
        header.addView(brand, titleSize);

        // Floating status pill — tap also opens protection & tools sheet
        Action statusPill = new Action(this);
        statusPill.setContentDescription("同步状态与设置");
        statusPill.setBackground(PickupVisual.surface(this, 999, theme.panel, theme.panelEnd, theme.line));
        LinearLayout badge = row();
        badge.setPadding(dp(11), dp(7), dp(12), dp(7));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        statusDot = new View(this);
        LinearLayout.LayoutParams dotSize = rowParams(dp(7), dp(7), 0);
        dotSize.rightMargin = dp(7);
        badge.addView(statusDot, dotSize);
        timeLabel = type("未刷新", 11, theme.muted, true);
        timeLabel.setMaxLines(1);
        badge.addView(timeLabel);
        statusPill.addView(badge, frame(WRAP, WRAP, Gravity.CENTER));
        statusPill.setOnClickListener(v -> {
            tapFeedback(v);
            openSheet();
        });
        LinearLayout.LayoutParams badgeSize = rowParams(WRAP, WRAP, 0);
        badgeSize.leftMargin = dp(8);
        header.addView(statusPill, badgeSize);

        // Status / Guidance Banner (only visible when needed)
        statusStrip = column();
        statusStrip.setPadding(dp(15), dp(12), dp(14), dp(12));
        statusStrip.setBackground(PickupVisual.surface(this, 20, theme.panel, theme.panelEnd, theme.accentBorder));
        LinearLayout.LayoutParams statusSize = rowParams(MATCH, WRAP, 0);
        statusSize.bottomMargin = dp(14);
        page.addView(statusStrip, statusSize);

        LinearLayout statusRow = row();
        statusStrip.addView(statusRow, rowParams(MATCH, WRAP, 0));
        status = type("", 13, theme.ink, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statusRow.addView(status, rowParams(0, WRAP, 1));

        permission = pillAction("开启无障碍", Symbol.SHIELD, 0xffffffff, 0xff6b5bff, 0xff4c8dff, Color.TRANSPARENT);
        permission.setOnClickListener(view -> {
            tapFeedback(view);
            openAccessSettings();
        });
        LinearLayout.LayoutParams grantSize = rowParams(WRAP, dp(42), 0);
        grantSize.leftMargin = dp(10);
        statusRow.addView(permission, grantSize);

        helperSetup = pillAction("启动助手", Symbol.SETTINGS, theme.accent, theme.accentSoft, theme.accentSoft, theme.accentBorder);
        helperSetup.setOnClickListener(view -> {
            tapFeedback(view);
            startActivity(new Intent(this, WirelessActivity.class));
        });
        LinearLayout.LayoutParams helperSize = rowParams(WRAP, dp(42), 0);
        helperSize.leftMargin = dp(8);
        statusRow.addView(helperSetup, helperSize);

        backgroundSetup = pillAction("划掉后失效？设置后台自启动", Symbol.SHIELD, theme.accent, theme.accentSoft, theme.accentSoft, theme.accentBorder);
        backgroundSetup.setOnClickListener(view -> {
            tapFeedback(view);
            openAutoStartSettings();
        });
        LinearLayout.LayoutParams bgSize = rowParams(WRAP, dp(40), 0);
        bgSize.topMargin = dp(9);
        statusStrip.addView(backgroundSetup, bgSize);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setIndeterminateTintList(ColorStateList.valueOf(theme.accent));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams barSize = rowParams(MATCH, dp(3), 0);
        barSize.topMargin = dp(9);
        statusStrip.addView(progress, barSize);

        // 一页式激活引导：只显示当前缺的那一步，一键直达，不需要自己翻系统设置
        guideCard = column();
        guideCard.setPadding(dp(16), dp(13), dp(16), dp(13));
        guideCard.setBackground(PickupVisual.surface(this, 20, theme.panel, theme.panelEnd, theme.accentBorder));
        LinearLayout.LayoutParams guideSize = rowParams(MATCH, WRAP, 0);
        guideSize.bottomMargin = dp(14);
        page.addView(guideCard, guideSize);
        LinearLayout guideRow = row();
        guideCard.addView(guideRow, rowParams(MATCH, WRAP, 0));
        guideStatus = type("", 13, theme.ink, true);
        guideRow.addView(guideStatus, rowParams(0, WRAP, 1));
        guideAction = pillAction("一键开启", Symbol.SHIELD, 0xffffffff, 0xff6b5bff, 0xff4c8dff, Color.TRANSPARENT);
        LinearLayout.LayoutParams gaSize = rowParams(WRAP, dp(40), 0);
        gaSize.leftMargin = dp(10);
        guideRow.addView(guideAction, gaSize);

        syncStatusView = type("", 11, theme.muted, false);
        syncStatusView.setPadding(dp(4), dp(2), dp(4), dp(8));
        syncStatusView.setLineSpacing(dp(3), 1.05f);
        page.addView(syncStatusView, rowParams(MATCH, WRAP, 0));
    }

    private LinearLayout buildDock(View content) {
        LinearLayout dock = row();
        dock.setClipChildren(false);
        dock.setClipToPadding(false);

        glassTabs = new Glass(this, theme, content, 32);
        dock.addView(glassTabs, rowParams(0, dp(66), 1));

        tabLens = new View(this);
        tabLens.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tabLens.setVisibility(View.GONE);

        LinearLayout cells = row();
        cells.setPadding(dp(5), dp(5), dp(5), dp(5));
        tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        tabScroll.addView(cells, new HorizontalScrollView.LayoutParams(WRAP, MATCH));
        glassTabs.addView(tabScroll, frame(MATCH, MATCH, Gravity.CENTER));

        for (Scope item : Scope.values()) {
            Action hit = new Action(this);
            hit.setContentDescription(item.label);
            LinearLayout stack = column();
            stack.setGravity(Gravity.CENTER);
            stack.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            Icon glyph = new Icon(this, item.symbol, theme.muted);
            stack.addView(glyph, rowParams(dp(20), dp(20), 0));
            TextView caption = type(item.label, 11, theme.muted, true);
            caption.setSingleLine(true);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams captionSize = rowParams(MATCH, WRAP, 0);
            captionSize.topMargin = dp(2);
            stack.addView(caption, captionSize);
            hit.addView(stack, frame(MATCH, MATCH, Gravity.CENTER));
            cells.addView(hit, rowParams(dp(76), MATCH, 0));
            tabs.put(item, new Tab(hit, glyph, caption, item.symbol));
            hit.setOnClickListener(view -> choose(item, hit));
        }

        glassTabs.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (tabs.get(scope) != null && tabScroll != null) {
                tabScroll.post(() -> {
                    Tab selectedTab = tabs.get(scope);
                    if (selectedTab != null) tabScroll.smoothScrollTo(Math.max(0, selectedTab.hit().getLeft() - dp(60)), 0);
                });
            }
        });

        // Floating luminous Refresh Orb
        glassRefresh = new Glass(this, theme, content, 33);
        LinearLayout.LayoutParams buttonSize = rowParams(dp(66), dp(66), 0);
        buttonSize.leftMargin = dp(10);
        dock.addView(glassRefresh, buttonSize);

        refresh = new Action(this);
        refresh.setBackground(PickupVisual.surface(this, 28, 0xff6e5eff, 0xff2899e8, 0x99d9d2ff));
        glassRefresh.addView(refresh, frame(dp(56), dp(56), Gravity.CENTER));

        LinearLayout controls = column();
        controls.setGravity(Gravity.CENTER);
        controls.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        refresh.addView(controls, frame(MATCH, MATCH, Gravity.CENTER));
        refreshIcon = new Icon(this, Symbol.REFRESH, 0xffffffff);
        controls.addView(refreshIcon, rowParams(dp(21), dp(21), 0));
        refreshLabel = type("刷新", 10, 0xfff3f2ff, true);
        refreshLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams rlSize = rowParams(WRAP, WRAP, 0);
        rlSize.topMargin = dp(1);
        controls.addView(refreshLabel, rlSize);

        refresh.setOnClickListener(view -> {
            tapFeedback(view);
            ParcelAccess access = ParcelAccess.current();
            if (access == null) {
                openAccessSettings();
            } else if (ParcelAccess.busy()) {
                batchQueue.clear();
                batchTotal = 0;
                access.cancel();
            } else if (scope == Scope.ALL) {
                startBatchRefresh(access);
            } else {
                batchQueue.clear();
                batchTotal = 0;
                access.start(scope.app);
            }
        });
        return dock;
    }

    private void startBatchRefresh(ParcelAccess access) {
        batchQueue.clear();
        for (SourceApp app : enabledSources()) batchQueue.addLast(app);
        batchTotal = batchQueue.size();
        batchIndex = 1;
        SourceApp first = batchQueue.pollFirst();
        if (first != null) {
            access.start(first);
        } else {
            batchTotal = 0;
            Toast.makeText(this, "请先在设置中开启要查询的平台", Toast.LENGTH_SHORT).show();
        }
    }

    private void choose(Scope next, View view) {
        if (scope == next || ParcelAccess.busy()) return;
        if (next.app != null && !isPlatformEnabled(next.app)) return;
        tapFeedback(view);
        int direction = next.ordinal() > scope.ordinal() ? 1 : -1;
        scope = next;
        getPreferences(MODE_PRIVATE).edit().putString("scope", next.name()).apply();
        scroll.scrollTo(0, 0);
        render();
        if (tabScroll != null) {
            Tab selectedTab = tabs.get(scope);
            if (selectedTab != null) tabScroll.smoothScrollTo(Math.max(0, selectedTab.hit().getLeft() - dp(60)), 0);
        }
        if (PickupVisual.motion()) {
            list.animate().cancel();
            list.setAlpha(0.68f);
            list.setTranslationX(direction * dp(14));
            list.animate().alpha(1f).translationX(0f).setDuration(270)
                .setInterpolator(PickupVisual.SPRING_GENTLE)
                .withEndAction(this::refreshGlass).start();
        }
    }

    private void moveLens(boolean animate) {
        Tab targetTab = tabs.get(scope);
        if (targetTab == null) return;
        Action target = targetTab.hit();
        if (target.getWidth() <= 0) return;
        int width = target.getWidth();
        FrameLayout.LayoutParams shape = (FrameLayout.LayoutParams) tabLens.getLayoutParams();
        if (shape.width != width || shape.topMargin != dp(5)) {
            shape.width = width;
            shape.height = dp(56);
            shape.topMargin = dp(5);
            tabLens.setLayoutParams(shape);
        }
        float position = target.getLeft();
        if (lensMotion != null) lensMotion.cancel();
        if (!animate || !PickupVisual.motion()) {
            tabLens.setTranslationX(position);
            tabLens.setScaleX(1f);
            return;
        }
        lensMotion = ValueAnimator.ofFloat(0f, 1f);
        float start = tabLens.getTranslationX();
        lensMotion.setDuration(350);
        lensMotion.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            tabLens.setTranslationX(start + (position - start) * PickupVisual.SPRING_SNAPPY.getInterpolation(t));
            tabLens.setScaleX(1f + (float) Math.sin(Math.PI * t) * 0.14f);
        });
        lensMotion.start();
    }

    @Override protected void onResume() {
        super.onResume();
        resumedAt = SystemClock.uptimeMillis();
        if (aurora != null) aurora.setRunning(true);
        if (heroPrism != null) heroPrism.setRunning(true);
        ParcelAccess.observe(this::render);
        autoHelperTried = false;
        requestHelperProbe(true);
        render();
        handleAutoScanIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleAutoScanIntent(intent);
    }

    private void handleAutoScanIntent(Intent intent) {
        if (intent == null) return;
        if (intent.hasExtra("manifest_url")) {
            UpdateChecker.setManifest(this, intent.getStringExtra("manifest_url"));
            intent.removeExtra("manifest_url");
        }
        if (intent.hasExtra("update_repo")) {
            UpdateChecker.setRepo(this, intent.getStringExtra("update_repo"));
            intent.removeExtra("update_repo");
        }
        if (intent.hasExtra("verbose_log")) {
            boolean v = intent.getBooleanExtra("verbose_log", false);
            getSharedPreferences("diag", MODE_PRIVATE).edit().putBoolean("verbose_log", v).apply();
            LogConfig.setVerbose(v);
            intent.removeExtra("verbose_log");
        }
        if (intent.hasExtra("check_update")) {
            intent.removeExtra("check_update");
            Toast.makeText(this, "正在检查更新…", Toast.LENGTH_SHORT).show();
            new Thread(() -> UpdateChecker.check(this, (message, release) ->
                runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_LONG).show())), "JuYiAutoUpdate").start();
        }
        if (!intent.hasExtra("scan")) return;
        final String name = intent.getStringExtra("scan");
        intent.removeExtra("scan");
        if (name == null) return;
        final int[] tries = {0};
        final Runnable task = new Runnable() {
            @Override public void run() {
                ParcelAccess access = ParcelAccess.current();
                if (access != null && !ParcelAccess.busy()) {
                    if ("ALL".equals(name)) {
                        scope = Scope.ALL;
                        render();
                        startBatchRefresh(access);
                    } else {
                        try {
                            SourceApp target = SourceApp.valueOf(name);
                            for (Scope s : Scope.values()) if (s.app == target) scope = s;
                            render();
                            access.start(target);
                        } catch (IllegalArgumentException ignored) {}
                    }
                    return;
                }
                if (tries[0]++ < 15) getWindow().getDecorView().postDelayed(this, 800);
            }
        };
        getWindow().getDecorView().postDelayed(task, 500);
    }

    @Override protected void onPause() {
        refresh.removeCallbacks(checkConnection);
        ParcelAccess.observe(null);
        if (aurora != null) aurora.setRunning(false);
        if (heroPrism != null) heroPrism.setRunning(false);
        stopBusyMotion();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (sheetOverlay != null) {
            closeSheet();
            return;
        }
        super.onBackPressed();
    }

    private boolean serviceEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        ComponentName own = new ComponentName(this, ParcelAccess.class);
        for (String service : enabled.split(":")) {
            if (own.equals(ComponentName.unflattenFromString(service))) return true;
        }
        return false;
    }

    private boolean openSystemPage(Intent intent) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }

    private void openAccessSettings() {
        String service = new ComponentName(this, ParcelAccess.class).flattenToString();
        Intent detail = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
            .setPackage("com.android.settings").putExtra(Intent.EXTRA_COMPONENT_NAME, service);
        if (!openSystemPage(detail)) {
            Intent settings = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .putExtra(":settings:fragment_args_key", service);
            if (!openSystemPage(settings)) {
                Toast.makeText(this, "请打开系统设置中的无障碍服务，选择聚驿。", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void openAutoStartSettings() {
        Intent intent = new Intent("miui.intent.action.OP_AUTO_START").setPackage("com.miui.securitycenter");
        if (!openSystemPage(intent)) {
            openSystemPage(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", getPackageName(), null)));
        }
    }

    private SharedPreferences pickedPrefs() {
        return getSharedPreferences("picked_codes", MODE_PRIVATE);
    }

    private static final String PLATFORM_PREFS = "platform_prefs";

    private boolean isPlatformEnabled(SourceApp app) {
        return app == null || getSharedPreferences(PLATFORM_PREFS, MODE_PRIVATE)
            .getBoolean("enabled_" + app.name(), true);
    }

    private List<SourceApp> enabledSources() {
        List<SourceApp> result = new ArrayList<>();
        for (SourceApp app : SourceApp.values()) if (isPlatformEnabled(app)) result.add(app);
        return result;
    }

    private String enabledSummary() {
        List<SourceApp> on = enabledSources();
        int total = SourceApp.values().length;
        if (on.size() == total) return "全部 " + total + " 个平台已开启 · 点击可按需关闭";
        StringBuilder sb = new StringBuilder("已开启 " + on.size() + "/" + total + "：");
        for (int i = 0; i < on.size(); i++) {
            if (i > 0) sb.append('、');
            sb.append(on.get(i).label);
        }
        return sb.toString();
    }

    private boolean isPicked(SourceApp app, String code) {
        if (code == null || code.isEmpty()) return false;
        return pickedPrefs().getBoolean(app.name() + ":" + code, false);
    }

    private void togglePicked(SourceApp app, String code) {
        if (code == null || code.isEmpty()) return;
        String key = app.name() + ":" + code;
        boolean next = !pickedPrefs().getBoolean(key, false);
        SharedPreferences.Editor editor = pickedPrefs().edit();
        if (next) editor.putBoolean(key, true); else editor.remove(key);
        editor.apply();
        renderedKey = "";
        render();
    }

    private int pickedCount() {
        return pickedPrefs().getAll().size();
    }

    private void clearPicked() {
        pickedPrefs().edit().clear().apply();
        renderedKey = "";
        render();
    }

    private void render() {
        if (scope.app != null && !isPlatformEnabled(scope.app)) {
            scope = Scope.ALL;
            getPreferences(MODE_PRIVATE).edit().putString("scope", scope.name()).apply();
        }
        boolean connected = ParcelAccess.current() != null;
        boolean binding = !connected && serviceEnabled();
        boolean waiting = binding && SystemClock.uptimeMillis() - resumedAt < 6000;
        refresh.removeCallbacks(checkConnection);
        if (waiting) refresh.postDelayed(checkConnection, 600);

        boolean busy = ParcelAccess.busy();
        // Drive sequential "Refresh All" queue safely when previous platform finishes
        if (wasBusy && !busy && !batchQueue.isEmpty()) {
            ParcelAccess access = ParcelAccess.current();
            if (access != null && !access.cancelled()) {
                batchIndex++;
                SourceApp next = batchQueue.pollFirst();
                if (next != null) {
                    access.start(next);
                    busy = ParcelAccess.busy();
                }
            } else {
                batchQueue.clear();
                batchTotal = 0;
            }
        }
        if (!busy && batchQueue.isEmpty()) batchTotal = 0;
        wasBusy = busy;

        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        final boolean lockTabs = busy;
        tabs.forEach((item, tab) -> {
            boolean allowed = item.app == null || isPlatformEnabled(item.app);
            tab.hit().setVisibility(allowed ? View.VISIBLE : View.GONE);
            boolean selected = item == scope;
            tab.hit().setEnabled(!lockTabs);
            tab.hit().setSelected(selected);
            int color = selected ? (theme.dark ? 0xffffffff : theme.accent) : theme.muted;
            tab.caption().setTextColor(color);
            tab.icon().show(tab.symbol(), color);
            tab.hit().setBackground(PickupVisual.pill(this,
                selected ? (theme.dark ? 0x38ffffff : 0x186e5eff) : 0x00000000,
                selected ? theme.accentBorder : 0x00000000));
        });

        refresh.setEnabled(!waiting);
        String unavailable = waiting ? "正在连接无障碍" : binding ? "查看无障碍设置" : "开启无障碍";
        String caption = waiting ? "连接中" : binding ? "设置" : "授权";
        refresh.setContentDescription(connected ? (busy ? "取消刷新" : "刷新" + scope.label) : unavailable);
        refreshLabel.setText(connected ? (busy ? "取消" : "刷新") : caption);
        refreshIcon.show(!connected ? Symbol.SHIELD : busy ? Symbol.CLOSE : Symbol.REFRESH, 0xffffffff);
        setBusyMotion(busy);

        DashboardData data = buildDashboard(scope);
        String message = activeMessage(scope);
        if (busy && batchTotal > 1 && message != null) {
            message = "(" + batchIndex + "/" + batchTotal + ") " + message;
        }
        boolean xiaomi = "Xiaomi".equalsIgnoreCase(android.os.Build.MANUFACTURER);
        boolean helperDown = connected && !busy && HelperConnection.NOT_RUNNING.equals(message);
        if (helperDown) helperAlive = false;
        if (connected && !busy && !helperAlive) requestHelperProbe(false);
        helperSetup.setVisibility(helperDown ? View.VISIBLE : View.GONE);
        backgroundSetup.setVisibility(xiaomi && !connected && !waiting ? View.VISIBLE : View.GONE);

        timeLabel.setText(busy ? "同步中" : data.latestTime == 0 ? "未刷新" : dateLabel(data.latestTime));
        int dotColor = busy ? theme.cyan : (!connected ? theme.warning : (data.latestTime == 0 ? theme.subtle : theme.mint));
        statusDot.setBackground(PickupVisual.shape(this, 99, dotColor));

        permission.setVisibility(connected || waiting ? View.GONE : View.VISIBLE);
        TextView permLabel = permission.findViewWithTag("caption");
        if (permLabel != null) permLabel.setText(binding ? "重开无障碍" : "开启无障碍");
        progress.setVisibility(busy && PickupVisual.motion() ? View.VISIBLE : View.GONE);

        if (binding) {
            message = waiting ? "无障碍已开启，正在连接…" : "无障碍连接已暂停，请关闭再重新打开「启用聚驿」即可恢复。";
        } else if (!connected) {
            message = xiaomi ? "在「已下载的应用」中选择「聚驿」，打开「启用聚驿」。" : "在无障碍设置中选择「聚驿」并启用。";
        }
        if (message == null && busy) message = "正在读取快递信息…";

        statusStrip.setVisibility(message == null ? View.GONE : View.VISIBLE);
        status.setText(message == null ? "" : message);
        status.setTextColor(connected && !busy ? theme.warning : theme.ink);
        updateSyncOverview();
        updateGuide(connected, helperDown, busy);

        if (!data.signature.equals(renderedKey)) {
            renderedKey = data.signature;
            renderList(data);
        }
        refreshGlass();
    }

    private String activeMessage(Scope currentScope) {
        if (currentScope.app != null) return ParcelAccess.message(currentScope.app);
        for (SourceApp app : enabledSources()) {
            String msg = ParcelAccess.message(app);
            if (msg != null) return msg;
        }
        return null;
    }

    private void setBusyMotion(boolean busy) {
        if (busy && PickupVisual.motion()) {
            if (dotPulse == null) {
                dotPulse = ValueAnimator.ofFloat(0.35f, 1f);
                dotPulse.setDuration(750);
                dotPulse.setRepeatMode(ValueAnimator.REVERSE);
                dotPulse.setRepeatCount(ValueAnimator.INFINITE);
                dotPulse.addUpdateListener(anim -> statusDot.setAlpha((float) anim.getAnimatedValue()));
                dotPulse.start();
            }
            if (spinAnim == null && refreshIcon != null) {
                spinAnim = ObjectAnimator.ofFloat(refreshIcon, View.ROTATION, 0f, 360f);
                spinAnim.setDuration(1400);
                spinAnim.setRepeatCount(ValueAnimator.INFINITE);
                spinAnim.setInterpolator(new LinearInterpolator());
                spinAnim.start();
            }
        } else {
            stopBusyMotion();
        }
    }

    private void stopBusyMotion() {
        if (dotPulse != null) {
            dotPulse.cancel();
            dotPulse = null;
        }
        if (statusDot != null) statusDot.setAlpha(1f);
        if (spinAnim != null) {
            spinAnim.cancel();
            spinAnim = null;
        }
        if (refreshIcon != null) refreshIcon.setRotation(0f);
    }

    private void updateGuide(boolean connected, boolean helperDown, boolean busy) {
        if (guideCard == null) return;
        String step;
        Runnable action;
        if (!connected) {
            step = "第 1 步 / 共 2 步：开启无障碍服务（系统设置里点一次开关）";
            action = () -> openAccessSettings();
        } else if (helperDown || helperMissing()) {
            step = "第 2 步 / 共 2 步：启动取件后台助手（仅首次需配对）";
            action = this::onGuideActivateHelper;
        } else {
            guideCard.setVisibility(View.GONE);
            return;
        }
        guideCard.setVisibility(View.VISIBLE);
        guideStatus.setText(step);
        guideAction.setEnabled(!busy);
        guideAction.setOnClickListener(v -> {
            tapFeedback(v);
            action.run();
        });
        // 无障碍已开、助手未运行时，若之前已完成无线配对，自动静默拉起一次
        if (connected && (helperDown || helperMissing()) && !busy && !autoActivating && !autoHelperTried
            && getSharedPreferences("wireless", MODE_PRIVATE).getBoolean("paired", false)) {
            autoActivating = true;
            autoHelperTried = true;
            new Thread(() -> {
                tryAutoActivateHelper();
                helperAlive = probeHelper();
                autoActivating = false;
                runOnUiThread(this::render);
            }, "JuYiAutoHelper").start();
        }
    }

    private boolean helperMissing() {
        return !helperAlive;
    }

    /** Local socket probe must never run on the main thread; NetworkOnMainThreadException would look like "missing". */
    private boolean probeHelper() {
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", ShellHelper.portFor(this)), 350);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void requestHelperProbe(boolean force) {
        if (helperProbeRunning) return;
        long now = SystemClock.uptimeMillis();
        if (!force && now - helperProbedAt < 2000) return;
        helperProbeRunning = true;
        helperProbedAt = now;
        new Thread(() -> {
            boolean alive = probeHelper();
            helperProbeRunning = false;
            if (alive != helperAlive) {
                helperAlive = alive;
                runOnUiThread(() -> { if (!isDestroyed()) render(); });
            }
        }, "JuYiHelperProbe").start();
    }

    private void onGuideActivateHelper() {
        if (getSharedPreferences("wireless", MODE_PRIVATE).getBoolean("paired", false)) {
            Toast.makeText(this, "正在自动启动后台助手…", Toast.LENGTH_SHORT).show();
            guideAction.setEnabled(false);
            new Thread(() -> {
                tryAutoActivateHelper();
                boolean missing = !probeHelper();
                helperAlive = !missing;
                runOnUiThread(() -> {
                    guideAction.setEnabled(true);
                    render();
                    if (missing) startActivity(new Intent(this, WirelessActivity.class));
                });
            }, "JuYiGuideHelper").start();
        } else {
            startActivity(new Intent(this, WirelessActivity.class));
        }
    }

    private void tryAutoActivateHelper() {
        WirelessActivation client = null;
        try {
            int port = WirelessActivation.localPort(this, AdbMdns.SERVICE_TYPE_TLS_CONNECT);
            if (port <= 0) return;
            client = new WirelessActivation(this);
            client.activate(port);
        } catch (Exception ignored) {
        } finally {
            if (client != null) try { client.disconnect(); } catch (Exception ignored) {}
        }
    }

    private static final long STALE_MS = 6L * 60 * 60 * 1000;

    private void updateSyncOverview() {
        if (syncStatusView == null) return;
        StringBuilder sb = new StringBuilder();
        boolean anyStale = false;
        SourceApp[] apps = scope.app == null ? enabledSources().toArray(new SourceApp[0]) : new SourceApp[]{scope.app};
        for (SourceApp app : apps) {
            JSONObject snap = ParcelAccess.snapshot(this, app);
            JSONObject st = null;
            try {
                String raw = getSharedPreferences("scan_status", MODE_PRIVATE).getString(app.name(), null);
                if (raw != null) st = new JSONObject(raw);
            } catch (Exception ignored) {}
            long snapTime = snap == null ? 0 : snap.optLong("time");
            boolean running = st != null && st.optBoolean("running");
            String msg = st == null || st.isNull("message") ? null : st.optString("message");
            if (sb.length() > 0) sb.append("   ");
            sb.append(app.label).append(' ');
            if (running) {
                sb.append("同步中…");
            } else if (snapTime == 0) {
                sb.append(msg != null ? "未同步·失败" : "未同步");
            } else if (msg != null) {
                sb.append("失败(数据 ").append(new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(snapTime))).append(')');
            } else {
                long age = System.currentTimeMillis() - snapTime;
                boolean stale = age > STALE_MS;
                if (stale) anyStale = true;
                sb.append(new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(snapTime))).append(stale ? " ⚠过期" : " ✓");
            }
        }
        syncStatusView.setText(sb.toString());
        syncStatusView.setTextColor(anyStale ? theme.warning : theme.muted);
    }

    private String dateLabel(long time) {
        Date date = new Date(time);
        SimpleDateFormat day = new SimpleDateFormat("MM-dd", Locale.CHINA);
        if (day.format(date).equals(day.format(new Date()))) {
            return "更新于 " + new SimpleDateFormat("HH:mm", Locale.CHINA).format(date);
        }
        return "更新于 " + day.format(date);
    }

    private DashboardData buildDashboard(Scope currentScope) {
        List<PickupGroup> pending = new ArrayList<>();
        List<PickupGroup> done = new ArrayList<>();
        List<OtherItem> others = new ArrayList<>();
        int pickup = 0, shipping = 0, signed = 0, unknown = 0;
        long latestTime = 0;
        int syncedPlatforms = 0;
        boolean loaded = false;
        StringBuilder sig = new StringBuilder(currentScope.name()).append('|');

        SourceApp[] sources = currentScope.app == null
            ? enabledSources().toArray(new SourceApp[0]) : new SourceApp[]{currentScope.app};
        for (SourceApp app : sources) {
            JSONObject snapshot = ParcelAccess.snapshot(this, app);
            if (snapshot == null) {
                sig.append(app.name()).append(":0;");
                continue;
            }
            loaded = true;
            syncedPlatforms++;
            long t = snapshot.optLong("time");
            if (t > latestTime) latestTime = t;
            sig.append(app.name()).append(':').append(t).append(';');

            JSONObject stations = snapshot.optJSONObject("stations");
            LinkedHashMap<String, ArrayList<Order>> grouped = new LinkedHashMap<>();
            JSONArray orders = snapshot.optJSONArray("orders");
            if (orders != null) {
                for (int i = 0; i < orders.length(); i++) {
                    JSONObject item = orders.optJSONObject(i);
                    if (item == null) continue;
                    Order order = Order.fromJson(item);
                    switch (order.state()) {
                        case PICKUP -> {
                            pickup++;
                            grouped.computeIfAbsent(order.code(), k -> new ArrayList<>()).add(order);
                        }
                        case SHIPPING -> {
                            shipping++;
                            others.add(new OtherItem(app, order));
                        }
                        case SIGNED -> {
                            signed++;
                            others.add(new OtherItem(app, order));
                        }
                        case UNKNOWN -> {
                            unknown++;
                            others.add(new OtherItem(app, order));
                        }
                    }
                }
            }
            for (var entry : grouped.entrySet()) {
                String code = entry.getKey();
                JSONObject station = stations == null ? null : stations.optJSONObject(code);
                boolean picked = isPicked(app, code);
                if (picked) sig.append('P').append(app.ordinal()).append(code).append(',');
                PickupGroup pg = new PickupGroup(app, code, station, entry.getValue(), picked);
                if (picked) done.add(pg); else pending.add(pg);
            }
        }
        List<PickupGroup> allGroups = new ArrayList<>(pending.size() + done.size());
        allGroups.addAll(pending);
        allGroups.addAll(done);

        int remainingCodes = 0;
        int totalCodes = 0;
        for (PickupGroup g : allGroups) {
            if (!g.code.isEmpty()) {
                totalCodes++;
                if (!g.picked) remainingCodes++;
            }
        }

        return new DashboardData(allGroups, others, pickup, shipping, signed, unknown,
            pickup + shipping + signed + unknown, totalCodes, remainingCodes, syncedPlatforms,
            latestTime, loaded, sig.toString());
    }

    private void renderList(DashboardData data) {
        if (heroPrism != null) heroPrism.setRunning(false);
        heroPrism = null;
        heroPortrait = null;
        list.removeAllViews();

        list.addView(hero(data), rowParams(MATCH, WRAP, 0));

        if (!data.groups.isEmpty()) {
            String caption = data.remainingCodes == data.totalCodes
                ? data.totalCodes + " 组取件码"
                : "剩 " + data.remainingCodes + " / 共 " + data.totalCodes + " 组";
            section(list, "待取件", caption);

            int cardIndex = 0;
            if (wide) {
                LinearLayout grid = row();
                grid.setGravity(Gravity.TOP);
                grid.setClipChildren(false);
                LinearLayout left = column(), right = column();
                LinearLayout.LayoutParams lane = rowParams(0, WRAP, 1);
                lane.rightMargin = dp(12);
                grid.addView(left, lane);
                grid.addView(right, rowParams(0, WRAP, 1));
                list.addView(grid, rowParams(MATCH, WRAP, 0));
                for (PickupGroup group : data.groups) {
                    LinearLayout parent = (cardIndex % 2 == 0) ? left : right;
                    View card = addPickup(parent, group);
                    animateEntrance(card, cardIndex++);
                }
            } else {
                for (PickupGroup group : data.groups) {
                    View card = addPickup(list, group);
                    animateEntrance(card, cardIndex++);
                }
            }
        } else {
            emptyCard(data.loaded, data.others.isEmpty());
        }

        if (!data.others.isEmpty()) addOther(data.others, data.groups.isEmpty());
    }

    private void animateEntrance(View view, int index) {
        if (!PickupVisual.motion() || index >= 6) return;
        view.setAlpha(0f);
        view.setTranslationY(dp(16));
        view.animate()
            .alpha(1f)
            .translationY(0f)
            .setStartDelay(index * 38L)
            .setDuration(300)
            .setInterpolator(PickupVisual.SPRING_GENTLE)
            .start();
    }

    private FrameLayout hero(DashboardData data) {
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(PickupVisual.shape(this, 28, 0xff16173a));
        hero.setClipToOutline(true);
        hero.setElevation(dp(8));

        heroPrism = new HeroPrism(this);
        hero.addView(heroPrism, frame(MATCH, MATCH, Gravity.TOP));
        heroPrism.setRunning(true);

        // Tianji Dragon-Girl Q-version Portrait resting cleanly above the frosted telemetry bar
        heroPortrait = new ImageView(this);
        heroPortrait.setImageResource(R.drawable.parcel_logo);
        heroPortrait.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        heroPortrait.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int artSize = dp(wide ? 156 : 134);
        FrameLayout.LayoutParams portraitParams = frame(artSize, artSize, Gravity.TOP | Gravity.RIGHT);
        portraitParams.topMargin = dp(wide ? 12 : 14);
        portraitParams.rightMargin = dp(wide ? 20 : 8);
        hero.addView(heroPortrait, portraitParams);

        LinearLayout contents = column();
        contents.setPadding(dp(20), dp(18), dp(20), dp(16));
        hero.addView(contents, frame(MATCH, WRAP, Gravity.TOP));

        // Top scope pill
        LinearLayout topArea = column();
        LinearLayout.LayoutParams topAreaParams = rowParams(MATCH, WRAP, 0);
        topAreaParams.rightMargin = dp(wide ? 176 : 132);
        contents.addView(topArea, topAreaParams);

        LinearLayout scopePill = row();
        scopePill.setPadding(dp(10), dp(5), dp(11), dp(5));
        scopePill.setBackground(PickupVisual.pill(this, 0x33ffffff, 0x42dfd8ff));
        Icon spark = new Icon(this, Symbol.SPARK, HERO_LAVENDER);
        LinearLayout.LayoutParams spSize = rowParams(dp(12), dp(12), 0);
        spSize.rightMargin = dp(5);
        scopePill.addView(spark, spSize);
        String scopeText = scope == Scope.ALL ? "全部平台总览" : scope.label + " 取件概览";
        scopePill.addView(type(scopeText, 11, HERO_TEXT, true));
        topArea.addView(scopePill, rowParams(WRAP, WRAP, 0));

        LinearLayout lead = row();
        lead.setGravity(Gravity.BOTTOM);
        LinearLayout.LayoutParams leadSize = rowParams(MATCH, WRAP, 0);
        leadSize.topMargin = dp(10);
        topArea.addView(lead, leadSize);

        String displayCount = data.loaded ? String.valueOf(data.remainingCodes) : "–";
        TextView number = type(displayCount, wide ? 60 : 54, HERO_TEXT, false);
        number.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        number.setIncludeFontPadding(false);
        number.setLetterSpacing(-0.045f);
        lead.addView(number);

        TextView suffix = type(data.remainingCodes < data.totalCodes ? "组待取" : "组取件码", 14, HERO_LAVENDER, true);
        LinearLayout.LayoutParams suffixSize = rowParams(WRAP, WRAP, 0);
        suffixSize.leftMargin = dp(8);
        suffixSize.bottomMargin = dp(9);
        lead.addView(suffix, suffixSize);

        String subline;
        if (!data.loaded) {
            subline = "点右下角刷新，读取" + scope.label + "快递";
        } else if (data.remainingCodes < data.totalCodes) {
            int picked = data.totalCodes - data.remainingCodes;
            subline = "共 " + data.total + " 笔订单 · 已核销 " + picked + " 组";
        } else if (scope == Scope.ALL) {
            subline = "共 " + data.total + " 笔订单 · " + data.syncedPlatforms + " 个平台已同步";
        } else {
            subline = "共 " + data.total + " 笔订单";
        }
        TextView count = type(subline, 12, HERO_SUB, false);
        count.setPadding(0, dp(6), 0, dp(16));
        topArea.addView(count);

        // Frosted telemetry bar
        LinearLayout stats = row();
        stats.setBackground(PickupVisual.surface(this, 18, 0xb81a1d42, 0xc8121430, 0x45d5cdff));
        stats.setPadding(dp(6), dp(11), dp(6), dp(11));
        contents.addView(stats, rowParams(MATCH, WRAP, 0));

        stat(stats, "待取件", data.pickup, HERO_LAVENDER, data.loaded);
        statDivider(stats);
        stat(stats, "运输中", data.shipping, HERO_CYAN, data.loaded);
        statDivider(stats);
        stat(stats, "已签收", data.signed, HERO_MINT, data.loaded);

        if (data.unknown > 0) {
            TextView note = type(data.unknown + " 单状态待核对", 12, HERO_SUB, false);
            note.setPadding(dp(4), dp(8), 0, 0);
            contents.addView(note);
        }
        return hero;
    }

    private void stat(LinearLayout group, String label, int count, int tint, boolean loaded) {
        LinearLayout cell = column();
        cell.setPadding(dp(11), 0, dp(6), 0);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        TextView value = type(loaded ? Integer.toString(count) : "–", 22, HERO_TEXT, true);
        cell.addView(value);

        LinearLayout labelRow = row();
        LinearLayout.LayoutParams lrSize = rowParams(WRAP, WRAP, 0);
        lrSize.topMargin = dp(3);
        View dot = new View(this);
        dot.setBackground(PickupVisual.shape(this, 99, tint));
        LinearLayout.LayoutParams dSize = rowParams(dp(6), dp(6), 0);
        dSize.rightMargin = dp(5);
        labelRow.addView(dot, dSize);
        labelRow.addView(type(label, 11, HERO_SUB, false));
        cell.addView(labelRow, lrSize);

        group.addView(cell, rowParams(0, WRAP, 1));
    }

    private void statDivider(LinearLayout group) {
        View line = new View(this);
        line.setBackgroundColor(0x30c9c2ff);
        group.addView(line, rowParams(dp(1), dp(30), 0));
    }

    private void section(LinearLayout parent, String name, String caption) {
        LinearLayout heading = row();
        LinearLayout.LayoutParams size = rowParams(MATCH, WRAP, 0);
        size.topMargin = dp(22);
        size.bottomMargin = dp(11);
        parent.addView(heading, size);
        TextView title = type(name, 19, theme.ink, true);
        title.setAccessibilityHeading(true);
        heading.addView(title, rowParams(0, WRAP, 1));
        TextView badge = type(caption, 12, theme.muted, true);
        badge.setPadding(dp(10), dp(4), dp(10), dp(4));
        badge.setBackground(PickupVisual.pill(this, theme.accentSoft, theme.accentBorder));
        heading.addView(badge);
    }

    private View addPickup(LinearLayout parent, PickupGroup group) {
        int platformInk = theme.platformInk(group.app);
        int platformFill = theme.platformFill(group.app);

        TicketCard card = new TicketCard(this, theme, group.picked ? Color.TRANSPARENT : platformInk);
        card.setPadding(dp(17), dp(14), dp(17), dp(13));
        card.setAlpha(group.picked ? 0.54f : 1f);
        LinearLayout.LayoutParams cardSize = rowParams(MATCH, WRAP, 0);
        cardSize.bottomMargin = dp(12);
        parent.addView(card, cardSize);

        // Meta row: platform pill + "取件码" + "标为已取" toggle
        LinearLayout meta = row();
        card.addView(meta, rowParams(MATCH, WRAP, 0));

        TextView platformTag = type(group.app.label, 11, platformInk, true);
        platformTag.setPadding(dp(8), dp(3), dp(8), dp(3));
        platformTag.setBackground(PickupVisual.pill(this, platformFill, (platformInk & 0x00ffffff) | 0x44000000));
        LinearLayout.LayoutParams tagSize = rowParams(WRAP, WRAP, 0);
        tagSize.rightMargin = dp(8);
        meta.addView(platformTag, tagSize);

        TextView caption = type(group.picked ? "已核销" : "取件码", 11, theme.muted, true);
        meta.addView(caption, rowParams(0, WRAP, 1));

        if (!group.code.isEmpty()) {
            Action donePill = new Action(this);
            donePill.setContentDescription(group.picked ? "取消已取标记" : "标记为已取");
            donePill.setBackground(PickupVisual.pill(this,
                group.picked ? theme.controlActive : Color.TRANSPARENT,
                group.picked ? (theme.mint & 0x00ffffff) | 0x66000000 : theme.rule));
            LinearLayout inner = row();
            inner.setPadding(dp(9), dp(4), dp(10), dp(4));
            inner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            Icon check = new Icon(this, Symbol.CHECK, group.picked ? theme.mint : theme.muted);
            LinearLayout.LayoutParams icSize = rowParams(dp(13), dp(13), 0);
            icSize.rightMargin = dp(4);
            inner.addView(check, icSize);
            inner.addView(type(group.picked ? "已取" : "标为已取", 11, group.picked ? theme.mint : theme.muted, true));
            donePill.addView(inner, frame(WRAP, WRAP, Gravity.CENTER));
            donePill.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                togglePicked(group.app, group.code);
            });
            meta.addView(donePill, rowParams(WRAP, WRAP, 0));
        }

        // Primary row: monumental Pickup Code + tactile Copy pill
        LinearLayout primary = row();
        LinearLayout.LayoutParams primSize = rowParams(MATCH, WRAP, 0);
        primSize.topMargin = dp(7);
        card.addView(primary, primSize);

        TextView digits = type(group.code.isEmpty() ? "待核对" : group.code, 34, theme.strong, true);
        digits.setTypeface(Typeface.create(group.code.isEmpty() ? "sans-serif-medium" : "monospace", Typeface.BOLD));
        boolean longCode = group.code.length() > 13;
        digits.setMaxLines(longCode ? 2 : 1);
        digits.setHorizontallyScrolling(false);
        digits.setLetterSpacing(-0.035f);
        digits.setAutoSizeTextTypeUniformWithConfiguration(16, 36, 1, TypedValue.COMPLEX_UNIT_SP);
        if (group.picked) digits.setPaintFlags(digits.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
        primary.addView(digits, rowParams(0, dp(longCode ? 64 : 46), 1));

        if (!group.code.isEmpty()) {
            Action copy = pillAction("复制", Symbol.COPY, theme.accent, theme.accentSoft, theme.accentSoft, theme.accentBorder);
            copy.setContentDescription("复制取件码 " + group.code);
            LinearLayout.LayoutParams copySize = rowParams(dp(78), dp(38), 0);
            copySize.leftMargin = dp(10);
            primary.addView(copy, copySize);
            View.OnClickListener copyClick = v -> copyCode(copy, card, group.code);
            copy.setOnClickListener(copyClick);
            digits.setOnClickListener(copyClick);
        }

        // Perforated ticket notch anchor
        View notchAnchor = new View(this);
        notchAnchor.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams notchSize = rowParams(MATCH, dp(22), 0);
        card.addView(notchAnchor, notchSize);
        notchAnchor.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
            card.setNotchY(t + (b - t) * 0.5f));

        // Station & Address block
        if (group.station != null && !group.station.optString("name").isBlank()) {
            LinearLayout location = row();
            location.setGravity(Gravity.TOP);
            card.addView(location, rowParams(MATCH, WRAP, 0));

            FrameLayout pinBadge = new FrameLayout(this);
            pinBadge.setBackground(PickupVisual.pill(this, theme.accentSoft, Color.TRANSPARENT));
            pinBadge.addView(new Icon(this, Symbol.PIN, theme.accent), frame(dp(15), dp(15), Gravity.CENTER));
            LinearLayout.LayoutParams pinSize = rowParams(dp(28), dp(28), 0);
            pinSize.rightMargin = dp(10);
            location.addView(pinBadge, pinSize);

            LinearLayout place = column();
            location.addView(place, rowParams(0, WRAP, 1));
            place.addView(type(group.station.optString("name"), 14, theme.ink, true));
            String address = group.station.optString("address");
            if (!address.isBlank()) {
                TextView line = type(address, 12, theme.muted, false);
                line.setPadding(0, dp(2), 0, 0);
                place.addView(line);
            }
            String stationTel = group.station.optString("tel");
            if (!stationTel.isBlank()) {
                TextView phone = type("驿站电话 " + stationTel + " · 点按拨打", 12, theme.accent, true);
                phone.setPadding(0, dp(3), 0, 0);
                phone.setOnClickListener(v -> dialNumber(stationTel));
                place.addView(phone);
            }
        }

        // Order items
        if (group.orders.size() == 1) {
            Order only = group.orders.get(0);
            TextView title = type(only.title(), 13, theme.muted, false);
            title.setPadding(0, dp(9), 0, dp(2));
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(title);
            addOrderMeta(card, only, dp(8));
            return card;
        }

        String expandKey = group.app.name() + ':' + group.code;
        boolean shown = expandedGroups.contains(expandKey);
        Disclosure toggle = disclosure("同码包含 " + group.orders.size() + " 笔订单", shown, 13);
        LinearLayout.LayoutParams tSize = rowParams(MATCH, dp(42), 0);
        tSize.topMargin = dp(4);
        card.addView(toggle.action(), tSize);

        LinearLayout details = column();
        card.addView(details, rowParams(MATCH, WRAP, 0));
        for (int i = 0; i < group.orders.size(); i++) {
            Order order = group.orders.get(i);
            LinearLayout itemRow = row();
            itemRow.setGravity(Gravity.TOP);
            itemRow.setPadding(dp(2), dp(5), 0, dp(5));
            View bullet = new View(this);
            bullet.setBackground(PickupVisual.shape(this, 99, theme.accent));
            LinearLayout.LayoutParams bSize = rowParams(dp(5), dp(5), 0);
            bSize.topMargin = dp(7);
            bSize.rightMargin = dp(8);
            itemRow.addView(bullet, bSize);
            LinearLayout item = column();
            item.addView(type(order.title(), 13, theme.muted, false));
            String recPhone = PhoneInfo.displayRecipientPhone(order.recipientPhone());
            if (!recPhone.isBlank()) {
                TextView phone = type("收件人手机 · " + recPhone, 12, theme.accent, true);
                phone.setPadding(0, dp(2), 0, 0);
                item.addView(phone);
            }
            itemRow.addView(item, rowParams(0, WRAP, 1));
            details.addView(itemRow);
        }
        details.setVisibility(shown ? View.VISIBLE : View.GONE);
        toggle.action().setOnClickListener(view -> {
            tapFeedback(view);
            boolean expand = !expandedGroups.contains(expandKey);
            if (expand) expandedGroups.add(expandKey); else expandedGroups.remove(expandKey);
            reveal(toggle, details, expand);
        });
        return card;
    }

    private void addOther(List<OtherItem> orders, boolean initiallyOpen) {
        Scope selected = scope;
        LinearLayout panel = glassCard(list);
        LinearLayout.LayoutParams blockSize = (LinearLayout.LayoutParams) panel.getLayoutParams();
        blockSize.topMargin = dp(10);
        panel.setLayoutParams(blockSize);

        boolean shown = otherExpanded.getOrDefault(selected, initiallyOpen);
        Disclosure toggle = disclosure("其他订单 · " + orders.size(), shown, 15);
        panel.addView(toggle.action(), rowParams(MATCH, dp(46), 0));

        LinearLayout body = column();
        panel.addView(body, rowParams(MATCH, WRAP, 0));
        boolean first = true;
        for (OtherItem item : orders) {
            if (!first) divider(body, 10, 10);
            first = false;
            Order order = item.order;
            LinearLayout identity = row();
            identity.setGravity(Gravity.TOP);
            body.addView(identity, rowParams(MATCH, WRAP, 0));

            int badgeColor = order.state() == Order.State.SHIPPING ? theme.cyan : theme.muted;
            int badgeBg = order.state() == Order.State.SHIPPING ? (theme.cyan & 0x00ffffff) | 0x22000000 : theme.accentSoft;
            TextView badge = type(order.state().label, 11, badgeColor, true);
            badge.setPadding(dp(8), dp(4), dp(8), dp(4));
            badge.setBackground(PickupVisual.pill(this, badgeBg, Color.TRANSPARENT));
            LinearLayout.LayoutParams badgeSize = rowParams(WRAP, WRAP, 0);
            badgeSize.rightMargin = dp(9);
            identity.addView(badge, badgeSize);

            LinearLayout copy = column();
            identity.addView(copy, rowParams(0, WRAP, 1));

            if (scope == Scope.ALL) {
                TextView src = type(item.app.label, 10, theme.platformInk(item.app), true);
                src.setPadding(0, 0, 0, dp(2));
                copy.addView(src);
            }
            copy.addView(type(order.title(), 13, theme.ink, false));
            if (!order.logistics().isBlank()) {
                TextView news = type("物流 · " + order.logistics(), 12, theme.muted, false);
                news.setPadding(0, dp(4), 0, 0);
                copy.addView(news);
            }
            if (!order.carrier().isBlank() || !order.trackingNo().isBlank()) {
                TextView line = type("快递 · " + order.carrier() + (order.trackingNo().isBlank() ? "" : " " + order.trackingNo()), 12, theme.muted, false);
                line.setPadding(0, dp(3), 0, 0);
                copy.addView(line);
            }
            String recPhone = PhoneInfo.displayRecipientPhone(order.recipientPhone());
            if (!order.recipient().isBlank() || !recPhone.isBlank()) {
                String recText = "收件人" + (order.recipient().isBlank() ? "" : " · " + order.recipient())
                    + (recPhone.isBlank() ? "" : "  " + recPhone);
                TextView line = type(recText, 12, recPhone.isBlank() ? theme.muted : theme.accent, !recPhone.isBlank());
                line.setPadding(0, dp(3), 0, 0);
                copy.addView(line);
            }
            if (!order.contactPhone().isBlank()) {
                TextView line = type("快递员电话 · " + order.contactPhone() + " · 点按拨打", 12, theme.accent, true);
                line.setPadding(0, dp(3), 0, 0);
                line.setOnClickListener(v -> dialNumber(order.contactPhone()));
                copy.addView(line);
            }
        }
        body.setPadding(0, dp(4), 0, dp(4));
        body.setVisibility(shown ? View.VISIBLE : View.GONE);
        toggle.action().setOnClickListener(view -> {
            tapFeedback(view);
            boolean expand = !otherExpanded.getOrDefault(selected, initiallyOpen);
            otherExpanded.put(selected, expand);
            reveal(toggle, body, expand);
        });
    }

    private void emptyCard(boolean loaded, boolean noOrders) {
        LinearLayout card = glassCard(list);
        LinearLayout.LayoutParams space = (LinearLayout.LayoutParams) card.getLayoutParams();
        space.topMargin = dp(16);
        card.setLayoutParams(space);
        LinearLayout row = row();
        row.setPadding(0, dp(6), 0, dp(6));
        card.addView(row);

        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(PickupVisual.surface(this, 18, theme.accentSoft, theme.accentSoft, theme.accentBorder));
        tile.addView(new Icon(this, loaded && !noOrders ? Symbol.TRUCK : Symbol.PARCEL, theme.accent),
            frame(dp(24), dp(24), Gravity.CENTER));
        LinearLayout.LayoutParams tileSize = rowParams(dp(54), dp(54), 0);
        tileSize.rightMargin = dp(14);
        row.addView(tile, tileSize);

        LinearLayout words = column();
        row.addView(words, rowParams(0, WRAP, 1));
        words.addView(type(loaded ? "暂无待取件" : "还没有同步快递", 17, theme.ink, true));
        TextView sub = type(loaded
            ? (noOrders ? "当前没有待收货订单。" : "包裹到达驿站后，刷新即可自动提取取件码。")
            : "点右下角蓝色光球，立即读取" + scope.label + "订单。", 13, theme.muted, false);
        sub.setPadding(0, dp(4), 0, 0);
        words.addView(sub);
    }

    private LinearLayout glassCard(LinearLayout parent) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(13), dp(16), dp(13));
        card.setBackground(PickupVisual.surface(this, 24, theme.panel, theme.panelEnd, theme.line));
        card.setElevation(dp(theme.dark ? 2 : 3));
        LinearLayout.LayoutParams size = rowParams(MATCH, WRAP, 0);
        size.bottomMargin = dp(10);
        parent.addView(card, size);
        return card;
    }

    private void dialNumber(String tel) {
        if (tel == null || tel.isBlank()) return;
        try {
            startActivity(new Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + tel.replace(" ", ""))));
        } catch (Exception ignored) {}
    }

    private void addOrderMeta(LinearLayout card, Order order, int topDp) {
        LinearLayout meta = column();
        meta.setPadding(0, dp(topDp), 0, 0);
        boolean any = false;
        String recPhone = PhoneInfo.displayRecipientPhone(order.recipientPhone());
        if (!order.recipient().isBlank() || !recPhone.isBlank()) {
            String recText = "收件人" + (order.recipient().isBlank() ? "" : " · " + order.recipient())
                + (recPhone.isBlank() ? "" : "  " + recPhone);
            TextView tv = type(recText, 13, recPhone.isBlank() ? theme.muted : theme.accent, !recPhone.isBlank());
            meta.addView(tv);
            any = true;
        }
        if (!order.contactPhone().isBlank()) {
            TextView tv = type("快递员电话 · " + order.contactPhone() + " · 点按拨打", 12, theme.accent, true);
            tv.setPadding(0, dp(3), 0, 0);
            tv.setOnClickListener(v -> dialNumber(order.contactPhone()));
            meta.addView(tv);
            any = true;
        }
        if (!order.logistics().isBlank()) {
            TextView tv = type("物流 · " + order.logistics(), 12, theme.muted, false);
            tv.setPadding(0, any ? dp(3) : 0, 0, 0);
            tv.setMaxLines(3);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            meta.addView(tv);
            any = true;
        }
        if (!order.carrier().isBlank() || !order.trackingNo().isBlank()) {
            TextView tv = type("快递 · " + order.carrier() + (order.trackingNo().isBlank() ? "" : " " + order.trackingNo()), 12, theme.muted, false);
            tv.setPadding(0, any ? dp(3) : 0, 0, 0);
            meta.addView(tv);
            any = true;
        }
        if (any) card.addView(meta);
    }

    private void copyCode(Action button, TicketCard card, String code) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        ClipData clip = ClipData.newPlainText("取件码", code);
        PersistableBundle metadata = new PersistableBundle();
        metadata.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(metadata);
        clipboard.setPrimaryClip(clip);

        button.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        card.triggerShimmer();

        Icon glyph = button.findViewWithTag("glyph");
        TextView caption = button.findViewWithTag("caption");
        button.setBackground(PickupVisual.pill(this, theme.controlActive, (theme.mint & 0x00ffffff) | 0x80000000));
        if (glyph != null) glyph.show(Symbol.CHECK, theme.mint);
        if (caption != null) {
            caption.setText("已复制");
            caption.setTextColor(theme.mint);
        }
        button.setContentDescription("取件码已复制 " + code);
        button.announceForAccessibility("取件码已复制");

        if (button.getTag() instanceof Runnable previous) button.removeCallbacks(previous);
        Runnable reset = () -> {
            button.setBackground(PickupVisual.surface(this, 999, theme.accentSoft, theme.accentSoft, theme.accentBorder));
            if (glyph != null) glyph.show(Symbol.COPY, theme.accent);
            if (caption != null) {
                caption.setText("复制");
                caption.setTextColor(theme.accent);
            }
            button.setContentDescription("复制取件码 " + code);
            button.setTag(null);
        };
        button.setTag(reset);
        button.postDelayed(reset, 1500);
    }

    private void showUpdateSheet() {
        if (sheetOverlay != null) return;
        sheetOverlay = new FrameLayout(this);
        sheetOverlay.setBackgroundColor(theme.scrim);
        sheetOverlay.setClickable(true);
        sheetOverlay.setOnClickListener(v -> closeSheet());
        sheetCard = column();
        sheetCard.setClickable(true);
        sheetCard.setPadding(dp(20), dp(14), dp(20), dp(22) + bottomInset);
        sheetCard.setBackground(PickupVisual.surface(this, 28, theme.sheetBg, theme.sheetBg, theme.line));
        sheetCard.setElevation(dp(18));

        View handle = new View(this);
        handle.setBackground(PickupVisual.shape(this, 99, theme.rule));
        LinearLayout.LayoutParams hSize = rowParams(dp(40), dp(4), 0);
        hSize.gravity = Gravity.CENTER_HORIZONTAL;
        hSize.bottomMargin = dp(16);
        sheetCard.addView(handle, hSize);

        LinearLayout head = row();
        head.addView(type("检查更新", 18, theme.ink, true), rowParams(0, WRAP, 1));
        Action closeBtn = new Action(this);
        closeBtn.setContentDescription("关闭");
        closeBtn.setBackground(PickupVisual.pill(this, theme.accentSoft, Color.TRANSPARENT));
        closeBtn.addView(new Icon(this, Symbol.CLOSE, theme.muted), frame(dp(16), dp(16), Gravity.CENTER));
        closeBtn.setOnClickListener(v -> closeSheet());
        head.addView(closeBtn, rowParams(dp(34), dp(34), 0));
        sheetCard.addView(head, rowParams(MATCH, WRAP, 0));

        EditText repoInput = new EditText(this);
        repoInput.setText(UpdateChecker.repo(this));
        repoInput.setHint("owner/repo，例如 Gitfengjianwei/juyi");
        repoInput.setTextSize(13);
        repoInput.setTextColor(theme.ink);
        repoInput.setSingleLine(true);
        repoInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        repoInput.setBackground(PickupVisual.surface(this, 12, theme.inputBg, theme.inputBg, theme.line));
        LinearLayout.LayoutParams rSize = rowParams(MATCH, WRAP, 0);
        rSize.topMargin = dp(12);
        sheetCard.addView(repoInput, rSize);

        EditText manifestInput = new EditText(this);
        manifestInput.setText(UpdateChecker.manifest(this));
        manifestInput.setHint("可选：直连更新清单 update.json 的 https 地址");
        manifestInput.setTextSize(13);
        manifestInput.setTextColor(theme.ink);
        manifestInput.setSingleLine(true);
        manifestInput.setPadding(dp(12), dp(8), dp(12), dp(8));
        manifestInput.setBackground(PickupVisual.surface(this, 12, theme.inputBg, theme.inputBg, theme.line));
        LinearLayout.LayoutParams mSize = rowParams(MATCH, WRAP, 0);
        mSize.topMargin = dp(8);
        sheetCard.addView(manifestInput, mSize);

        TextView result = type("点下方按钮检查 GitHub Releases 的最新版 APK。", 12, theme.muted, false);
        result.setPadding(0, dp(10), 0, dp(4));
        sheetCard.addView(result);

        LinearLayout buttons = row();
        buttons.setPadding(0, dp(10), 0, 0);
        sheetCard.addView(buttons, rowParams(MATCH, WRAP, 0));
        Action save = pillAction("保存仓库", Symbol.CHECK, theme.accent, theme.accentSoft, theme.accentSoft, theme.accentBorder);
        save.setOnClickListener(v -> {
            String value = repoInput.getText().toString().trim();
            if (value.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
                UpdateChecker.setRepo(this, value);
                Toast.makeText(this, "已保存仓库 " + value, Toast.LENGTH_SHORT).show();
            }
            String m = manifestInput.getText().toString().trim();
            if (m.isEmpty() || m.startsWith("https://") || m.startsWith("http://")) {
                UpdateChecker.setManifest(this, m);
                Toast.makeText(this, m.isEmpty() ? "已改用 GitHub Releases" : "已保存直连地址", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "直连地址需以 https:// 开头", Toast.LENGTH_SHORT).show();
            }
        });
        buttons.addView(save, rowParams(0, dp(44), 1));
        Action check = pillAction("立即检查更新", Symbol.REFRESH, 0xffffffff, 0xff6b5bff, 0xff4c8dff, Color.TRANSPARENT);
        LinearLayout.LayoutParams cSize = rowParams(0, dp(44), 1);
        cSize.leftMargin = dp(10);
        buttons.addView(check, cSize);
        check.setOnClickListener(v -> {
            String value = repoInput.getText().toString().trim();
            if (value.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) UpdateChecker.setRepo(this, value);
            String m = manifestInput.getText().toString().trim();
            if (m.isEmpty() || m.startsWith("https://") || m.startsWith("http://")) UpdateChecker.setManifest(this, m);
            check.setEnabled(false);
            result.setText("正在检查 GitHub Releases…");
            UpdateChecker.check(this, (message, release) -> {
                result.setText(message);
                check.setEnabled(true);
            });
        });

        FrameLayout.LayoutParams cardPos = frame(railWidth, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sheetOverlay.addView(sheetCard, cardPos);
        root.addView(sheetOverlay, frame(MATCH, MATCH, Gravity.TOP));
        if (PickupVisual.motion()) {
            sheetOverlay.setAlpha(0f);
            sheetCard.setTranslationY(dp(240));
            sheetOverlay.animate().alpha(1f).setDuration(200).start();
            sheetCard.animate().translationY(0f).setDuration(320).setInterpolator(PickupVisual.SPRING_GENTLE).start();
        }
    }

    /** Clean modal bottom sheet for protection settings, Xiaomi auto-start, and clearing picked marks. */
    private void openSheet() {
        if (sheetOverlay != null) return;
        sheetOverlay = new FrameLayout(this);
        sheetOverlay.setBackgroundColor(theme.scrim);
        sheetOverlay.setClickable(true);
        sheetOverlay.setOnClickListener(v -> closeSheet());

        sheetCard = column();
        sheetCard.setClickable(true);
        sheetCard.setPadding(dp(20), dp(14), dp(20), dp(22) + bottomInset);
        sheetCard.setBackground(PickupVisual.surface(this, 28, theme.sheetBg, theme.sheetBg, theme.line));
        sheetCard.setElevation(dp(18));

        View handle = new View(this);
        handle.setBackground(PickupVisual.shape(this, 99, theme.rule));
        LinearLayout.LayoutParams hSize = rowParams(dp(40), dp(4), 0);
        hSize.gravity = Gravity.CENTER_HORIZONTAL;
        hSize.bottomMargin = dp(16);
        sheetCard.addView(handle, hSize);

        LinearLayout head = row();
        head.addView(type("聚驿 · 保护与工具", 18, theme.ink, true), rowParams(0, WRAP, 1));
        Action closeBtn = new Action(this);
        closeBtn.setContentDescription("关闭");
        closeBtn.setBackground(PickupVisual.pill(this, theme.accentSoft, Color.TRANSPARENT));
        closeBtn.addView(new Icon(this, Symbol.CLOSE, theme.muted), frame(dp(16), dp(16), Gravity.CENTER));
        closeBtn.setOnClickListener(v -> closeSheet());
        head.addView(closeBtn, rowParams(dp(34), dp(34), 0));
        sheetCard.addView(head, rowParams(MATCH, WRAP, 0));

        boolean connected = ParcelAccess.current() != null;
        addSheetRow(sheetCard, Symbol.SHIELD, "无障碍服务",
            connected ? "运行正常 · 点击可查看系统开关" : "尚未连接 · 点击前往开启聚驿无障碍",
            connected ? theme.mint : theme.warning, () -> {
                closeSheet();
                openAccessSettings();
            });

        addSheetRow(sheetCard, Symbol.ALL, "查询平台（按需开启）",
            enabledSummary(), theme.accent, () -> {
                closeSheet();
                showPlatformSheet();
            });

        if ("Xiaomi".equalsIgnoreCase(android.os.Build.MANUFACTURER)) {
            addSheetRow(sheetCard, Symbol.SPARK, "小米防掉线 · 后台自启动",
                "开启后划掉后台不会掉无障碍", theme.accent, () -> {
                    closeSheet();
                    openAutoStartSettings();
                });
        }

        int picked = pickedCount();
        if (picked > 0) {
            addSheetRow(sheetCard, Symbol.CHECK, "重置已取标记 (" + picked + ")",
                "恢复所有已核销的取件码为待取状态", theme.cyan, () -> {
                    clearPicked();
                    closeSheet();
                    Toast.makeText(this, "已恢复全部取件码状态", Toast.LENGTH_SHORT).show();
                });
        }

        addSheetRow(sheetCard, Symbol.REFRESH, "检查更新（GitHub Releases）",
            "仓库：" + UpdateChecker.repo(this) + " · 点此检查新版本", theme.accent, () -> {
                closeSheet();
                showUpdateSheet();
            });

        addSheetRow(sheetCard, Symbol.SETTINGS, "后台助手连接（高级）",
            "仅在重启手机提示助手未启动时使用", theme.muted, () -> {
                closeSheet();
                startActivity(new Intent(this, WirelessActivity.class));
            });

        FrameLayout.LayoutParams cardPos = frame(railWidth, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sheetOverlay.addView(sheetCard, cardPos);
        root.addView(sheetOverlay, frame(MATCH, MATCH, Gravity.TOP));

        if (PickupVisual.motion()) {
            sheetOverlay.setAlpha(0f);
            sheetCard.setTranslationY(dp(240));
            sheetOverlay.animate().alpha(1f).setDuration(200).start();
            sheetCard.animate().translationY(0f).setDuration(320).setInterpolator(PickupVisual.SPRING_GENTLE).start();
        }
    }

    /** Per-platform query switches: disabled platforms are skipped by batch refresh and hidden from tabs/totals. */
    private void showPlatformSheet() {
        if (sheetOverlay != null) return;
        sheetOverlay = new FrameLayout(this);
        sheetOverlay.setBackgroundColor(theme.scrim);
        sheetOverlay.setClickable(true);
        sheetOverlay.setOnClickListener(v -> closeSheet());

        sheetCard = column();
        sheetCard.setClickable(true);
        sheetCard.setPadding(dp(20), dp(14), dp(20), dp(22) + bottomInset);
        sheetCard.setBackground(PickupVisual.surface(this, 28, theme.sheetBg, theme.sheetBg, theme.line));
        sheetCard.setElevation(dp(18));

        View handle = new View(this);
        handle.setBackground(PickupVisual.shape(this, 99, theme.rule));
        LinearLayout.LayoutParams hSize = rowParams(dp(40), dp(4), 0);
        hSize.gravity = Gravity.CENTER_HORIZONTAL;
        hSize.bottomMargin = dp(16);
        sheetCard.addView(handle, hSize);

        LinearLayout head = row();
        head.addView(type("查询平台", 18, theme.ink, true), rowParams(0, WRAP, 1));
        Action closeBtn = new Action(this);
        closeBtn.setContentDescription("关闭");
        closeBtn.setBackground(PickupVisual.pill(this, theme.accentSoft, Color.TRANSPARENT));
        closeBtn.addView(new Icon(this, Symbol.CLOSE, theme.muted), frame(dp(16), dp(16), Gravity.CENTER));
        closeBtn.setOnClickListener(v -> closeSheet());
        head.addView(closeBtn, rowParams(dp(34), dp(34), 0));
        sheetCard.addView(head, rowParams(MATCH, WRAP, 0));

        TextView hint = type("开启后「全部」刷新只查询已选平台；关闭的平台会从总览和底部标签中隐藏。至少保留一个。", 12, theme.muted, false);
        hint.setPadding(0, dp(8), 0, dp(4));
        sheetCard.addView(hint, rowParams(MATCH, WRAP, 0));

        for (Scope item : Scope.values()) {
            if (item.app != null) addPlatformToggle(sheetCard, item);
        }

        FrameLayout.LayoutParams cardPos = frame(railWidth, WRAP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sheetOverlay.addView(sheetCard, cardPos);
        root.addView(sheetOverlay, frame(MATCH, MATCH, Gravity.TOP));

        if (PickupVisual.motion()) {
            sheetOverlay.setAlpha(0f);
            sheetCard.setTranslationY(dp(240));
            sheetOverlay.animate().alpha(1f).setDuration(200).start();
            sheetCard.animate().translationY(0f).setDuration(320).setInterpolator(PickupVisual.SPRING_GENTLE).start();
        }
    }

    private void addPlatformToggle(LinearLayout parent, Scope item) {
        SourceApp app = item.app;
        Action rowAction = new Action(this);
        rowAction.setBackground(PickupVisual.surface(this, 18, theme.panel, theme.panelEnd, theme.rule));

        LinearLayout row = row();
        row.setPadding(dp(14), dp(12), dp(14), dp(12));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(PickupVisual.pill(this, (theme.accent & 0x00ffffff) | 0x22000000, Color.TRANSPARENT));
        badge.addView(new Icon(this, item.symbol, theme.accent), frame(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams bSize = rowParams(dp(38), dp(38), 0);
        bSize.rightMargin = dp(12);
        row.addView(badge, bSize);

        LinearLayout texts = column();
        texts.addView(type(item.label, 14, theme.ink, true));
        TextView state = type("", 12, theme.muted, false);
        state.setPadding(0, dp(2), 0, 0);
        texts.addView(state);
        row.addView(texts, rowParams(0, WRAP, 1));

        Icon check = new Icon(this, Symbol.CHECK, theme.mint);
        row.addView(check, rowParams(dp(22), dp(22), 0));

        Runnable refreshState = () -> {
            boolean on = isPlatformEnabled(app);
            state.setText(on ? "已开启 · 「全部」刷新时查询" : "已关闭 · 不查询也不显示");
            state.setTextColor(on ? theme.mint : theme.subtle);
            check.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
            rowAction.setAlpha(on ? 1f : 0.72f);
            rowAction.setSelected(on);
            rowAction.setContentDescription(item.label + (on ? "，已开启" : "，已关闭"));
        };
        refreshState.run();

        rowAction.addView(row, frame(MATCH, WRAP, Gravity.CENTER));
        rowAction.setOnClickListener(v -> {
            tapFeedback(v);
            boolean next = !isPlatformEnabled(app);
            if (!next && enabledSources().size() <= 1) {
                Toast.makeText(this, "至少保留一个查询平台", Toast.LENGTH_SHORT).show();
                return;
            }
            getSharedPreferences(PLATFORM_PREFS, MODE_PRIVATE).edit()
                .putBoolean("enabled_" + app.name(), next).apply();
            if (!next && scope.app == app) {
                scope = Scope.ALL;
                getPreferences(MODE_PRIVATE).edit().putString("scope", scope.name()).apply();
            }
            refreshState.run();
            renderedKey = "";
            render();
        });

        LinearLayout.LayoutParams size = rowParams(MATCH, WRAP, 0);
        size.topMargin = dp(8);
        parent.addView(rowAction, size);
    }

    private void addSheetRow(LinearLayout parent, Symbol icon, String title, String subtitle, int tint, Runnable onClick) {
        Action item = new Action(this);
        item.setBackground(PickupVisual.surface(this, 18, theme.panel, theme.panelEnd, theme.rule));
        LinearLayout.LayoutParams size = rowParams(MATCH, WRAP, 0);
        size.topMargin = dp(10);
        LinearLayout row = row();
        row.setPadding(dp(14), dp(13), dp(14), dp(13));
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        FrameLayout badge = new FrameLayout(this);
        badge.setBackground(PickupVisual.pill(this, (tint & 0x00ffffff) | 0x22000000, Color.TRANSPARENT));
        badge.addView(new Icon(this, icon, tint), frame(dp(18), dp(18), Gravity.CENTER));
        LinearLayout.LayoutParams bSize = rowParams(dp(38), dp(38), 0);
        bSize.rightMargin = dp(12);
        row.addView(badge, bSize);

        LinearLayout texts = column();
        texts.addView(type(title, 14, theme.ink, true));
        TextView sub = type(subtitle, 12, theme.muted, false);
        sub.setPadding(0, dp(2), 0, 0);
        texts.addView(sub);
        row.addView(texts, rowParams(0, WRAP, 1));

        Icon arrow = new Icon(this, Symbol.ARROW, theme.subtle);
        arrow.setRotation(-90f);
        row.addView(arrow, rowParams(dp(18), dp(18), 0));

        item.addView(row, frame(MATCH, WRAP, Gravity.CENTER));
        item.setOnClickListener(v -> {
            tapFeedback(v);
            onClick.run();
        });
        parent.addView(item, size);
    }

    private void closeSheet() {
        if (sheetOverlay == null) return;
        final FrameLayout overlay = sheetOverlay;
        final LinearLayout card = sheetCard;
        sheetOverlay = null;
        sheetCard = null;
        if (!PickupVisual.motion()) {
            root.removeView(overlay);
            return;
        }
        overlay.animate().alpha(0f).setDuration(180).start();
        card.animate().translationY(dp(220)).setDuration(200).setInterpolator(new DecelerateInterpolator())
            .withEndAction(() -> root.removeView(overlay)).start();
    }

    private Action pillAction(String label, Symbol symbol, int ink, int topBg, int bottomBg, int edge) {
        Action action = new Action(this);
        action.setContentDescription(label);
        action.setBackground(PickupVisual.surface(this, 999, topBg, bottomBg, edge));
        LinearLayout inner = row();
        inner.setGravity(Gravity.CENTER);
        inner.setPadding(dp(13), 0, dp(14), 0);
        inner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        Icon glyph = new Icon(this, symbol, ink);
        glyph.setTag("glyph");
        inner.addView(glyph, rowParams(dp(16), dp(16), 0));
        TextView caption = type(label, 12, ink, true);
        caption.setSingleLine(true);
        caption.setTag("caption");
        LinearLayout.LayoutParams spacing = rowParams(WRAP, WRAP, 0);
        spacing.leftMargin = dp(5);
        inner.addView(caption, spacing);
        action.addView(inner, frame(WRAP, MATCH, Gravity.CENTER));
        return action;
    }

    private Disclosure disclosure(String label, boolean expanded, int size) {
        Action action = new Action(this);
        action.setContentDescription(label);
        action.setStateDescription(expanded ? "已展开" : "已收起");
        LinearLayout row = row();
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        row.addView(type(label, size, theme.ink, true), rowParams(0, WRAP, 1));
        Icon chevron = new Icon(this, Symbol.ARROW, theme.muted);
        chevron.setRotation(expanded ? 180f : 0f);
        row.addView(chevron, rowParams(dp(20), dp(20), 0));
        action.addView(row, frame(MATCH, MATCH, Gravity.CENTER));
        return new Disclosure(action, chevron);
    }

    private void reveal(Disclosure toggle, View body, boolean expand) {
        ValueAnimator previous = disclosureMotions.remove(body);
        if (previous != null) previous.cancel();
        toggle.action().setStateDescription(expand ? "已展开" : "已收起");
        body.setImportantForAccessibility(expand ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        LinearLayout host = (LinearLayout) body.getParent();
        int width = host.getWidth() - host.getPaddingLeft() - host.getPaddingRight();
        if (!PickupVisual.motion() || width <= 0) {
            toggle.icon().setRotation(expand ? 180f : 0f);
            commitReveal(body, expand);
            return;
        }
        int start = body.getVisibility() == View.VISIBLE ? body.getHeight() : 0;
        body.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int naturalHeight = body.getMeasuredHeight();
        int end = expand ? naturalHeight : 0;
        if (naturalHeight == 0 || start == end) {
            commitReveal(body, expand);
            return;
        }
        toggle.icon().animate().rotation(expand ? 180f : 0f).setInterpolator(PickupVisual.SPRING_SNAPPY).setDuration(260).start();
        body.setVisibility(View.VISIBLE);
        body.getLayoutParams().height = start;
        body.requestLayout();
        body.setAlpha(start == 0 ? 0.35f : 1f);
        ValueAnimator change = ValueAnimator.ofInt(start, end);
        disclosureMotions.put(body, change);
        change.setDuration(250);
        change.setInterpolator(new DecelerateInterpolator(1.6f));
        change.addUpdateListener(anim -> {
            int height = (int) anim.getAnimatedValue();
            body.getLayoutParams().height = height;
            body.requestLayout();
            body.setAlpha(0.35f + 0.65f * Math.min(1f, height / (float) naturalHeight));
            refreshGlass();
        });
        change.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ignored) {
                if (disclosureMotions.get(body) == change) {
                    disclosureMotions.remove(body);
                    commitReveal(body, expand);
                }
            }
        });
        change.start();
    }

    private void commitReveal(View body, boolean expand) {
        body.getLayoutParams().height = WRAP;
        body.setVisibility(expand ? View.VISIBLE : View.GONE);
        body.setAlpha(1f);
        body.requestLayout();
        refreshGlass();
    }

    private void divider(LinearLayout parent, int above, int below) {
        View line = new View(this);
        line.setBackgroundColor(theme.rule);
        LinearLayout.LayoutParams size = rowParams(MATCH, dp(1), 0);
        size.topMargin = dp(above);
        size.bottomMargin = dp(below);
        parent.addView(line, size);
    }

    private void refreshGlass() {
        if (glassTabs == null || glassRefresh == null) return;
        glassTabs.refreshBackdrop();
        glassRefresh.refreshBackdrop();
    }

    private void tapFeedback(View view) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private int dp(float value) {
        return PickupVisual.dp(this, value);
    }

    private static FrameLayout.LayoutParams frame(int w, int h, int gravity) {
        return new FrameLayout.LayoutParams(w, h, gravity);
    }

    private static LinearLayout.LayoutParams rowParams(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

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

    private TextView type(String value, int size, int color, boolean strong) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setFontFeatureSettings("tnum");
        text.setIncludeFontPadding(false);
        text.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        if (strong) text.setLetterSpacing(-0.012f);
        text.setLineSpacing(dp(2), 1f);
        return text;
    }

    private record Tab(Action hit, Icon icon, TextView caption, Symbol symbol) {}
    private record Disclosure(Action action, Icon icon) {}
    private record PickupGroup(SourceApp app, String code, JSONObject station, ArrayList<Order> orders, boolean picked) {}
    private record OtherItem(SourceApp app, Order order) {}
    private record DashboardData(List<PickupGroup> groups, List<OtherItem> others,
                                 int pickup, int shipping, int signed, int unknown, int total,
                                 int totalCodes, int remainingCodes, int syncedPlatforms,
                                 long latestTime, boolean loaded, String signature) {}
}

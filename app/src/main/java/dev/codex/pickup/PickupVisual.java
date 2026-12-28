package dev.codex.pickup;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.Interpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

final class PickupVisual {
    static final Interpolator SPRING_SNAPPY = fraction -> {
        if (fraction >= 1f) return 1f;
        return (float) (1d - Math.exp(-7.5d * fraction) * Math.cos(fraction * 8.2d));
    };

    static final Interpolator SPRING_GENTLE = fraction -> {
        if (fraction >= 1f) return 1f;
        return (float) (1d - Math.exp(-6.2d * fraction) * Math.cos(fraction * 5.2d));
    };

    private PickupVisual() {}

    static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static float dpf(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }

    static boolean motion() {
        return ValueAnimator.areAnimatorsEnabled();
    }

    static GradientDrawable shape(Context context, float radius, int color) {
        return surface(context, radius, color, color, Color.TRANSPARENT);
    }

    static GradientDrawable surface(Context context, float radius, int top, int bottom, int edge) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{top, bottom});
        shape.setCornerRadius(dpf(context, radius));
        if (edge != Color.TRANSPARENT) shape.setStroke(Math.max(1, dp(context, 0.85f)), edge);
        return shape;
    }

    static GradientDrawable pill(Context context, int fill, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dpf(context, 999));
        shape.setColor(fill);
        if (stroke != Color.TRANSPARENT) shape.setStroke(Math.max(1, dp(context, 0.85f)), stroke);
        return shape;
    }

    static void press(View view) {
        view.setOnTouchListener((target, event) -> {
            if (!target.isEnabled() || !motion()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                target.animate().cancel();
                target.animate().scaleX(0.955f).scaleY(0.955f).setDuration(90).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                target.animate().cancel();
                target.animate().scaleX(1f).scaleY(1f).setInterpolator(SPRING_SNAPPY).setDuration(290).start();
            }
            return false;
        });
    }

    static final class Theme {
        final boolean dark;
        final int canvas;
        final int canvasEnd;
        final int ink;
        final int muted;
        final int subtle;
        final int accent;
        final int accentSoft;
        final int accentBorder;
        final int cyan;
        final int mint;
        final int strong;
        final int panel;
        final int panelEnd;
        final int panelHighlight;
        final int line;
        final int rule;
        final int control;
        final int controlActive;
        final int warning;
        final int warningBg;
        final int inputBg;
        final int sheetBg;
        final int scrim;

        Theme(boolean dark) {
            this.dark = dark;
            canvas = dark ? 0xff070916 : 0xfff5f4fc;
            canvasEnd = dark ? 0xff0d1124 : 0xffedf1fa;
            ink = dark ? 0xfff4f5ff : 0xff15152b;
            muted = dark ? 0xff98a2c8 : 0xff5f6587;
            subtle = dark ? 0xff6b749c : 0xff8c92b0;
            accent = dark ? 0xffafa3ff : 0xff6253e8;
            accentSoft = dark ? 0x28a79bff : 0x166253e8;
            accentBorder = dark ? 0x52c4baff : 0x336253e8;
            cyan = dark ? 0xff5ce1ff : 0xff0284c7;
            mint = dark ? 0xff4ade80 : 0xff10b981;
            strong = dark ? 0xffffffff : 0xff191642;
            panel = dark ? 0xd4141933 : 0xebffffff;
            panelEnd = dark ? 0xe60e1226 : 0xdcf6f7ff;
            panelHighlight = dark ? 0x38d8d0ff : 0xffffffff;
            line = dark ? 0x30c6beff : 0x99d2d6ef;
            rule = dark ? 0x24b4beff : 0x22363d6e;
            control = dark ? 0x24a79bff : 0x146253e8;
            controlActive = dark ? 0x384ade80 : 0x1f10b981;
            warning = dark ? 0xfffdba74 : 0xffb45309;
            warningBg = dark ? 0x22fb923c : 0x14f59e0b;
            inputBg = dark ? 0xff151a33 : 0xffffffff;
            sheetBg = dark ? 0xf513172e : 0xfafafaff;
            scrim = dark ? 0x9903040b : 0x5212132a;
        }

        int platformInk(SourceApp app) {
            if (app == null) return accent;
            return switch (app) {
                case TAOBAO -> dark ? 0xffff985c : 0xffea580c;
                case PINDUODUO -> dark ? 0xffff7393 : 0xffe11d48;
                case DOUYIN -> dark ? 0xff4ce8ff : 0xff0284c7;
                case DOUYIN_MALL -> dark ? 0xfff472b6 : 0xffdb2777;
                case JINGDONG -> dark ? 0xffff7b72 : 0xffd9251d;
                case MAICAI -> dark ? 0xff4ade80 : 0xff16a34a;
            };
        }

        int platformFill(SourceApp app) {
            if (app == null) return accentSoft;
            return switch (app) {
                case TAOBAO -> dark ? 0x29ff7a2f : 0x18ff6d00;
                case PINDUODUO -> dark ? 0x29ff4d79 : 0x16e11d48;
                case DOUYIN -> dark ? 0x2425d8f5 : 0x160ea5e9;
                case DOUYIN_MALL -> dark ? 0x24f472b6 : 0x16db2777;
                case JINGDONG -> dark ? 0x29ff4d42 : 0x16e1251b;
                case MAICAI -> dark ? 0x244ade80 : 0x1616a34a;
            };
        }
    }

    /**
     * Full-bleed celestial silk aurora canvas using AGSL RuntimeShader on Android 13+
     * with a layered multi-bloom fallback for API 30-32.
     */
    static final class AmbientAurora extends View {
        private static final String AGSL = """
            uniform float2 uRes;
            uniform float uTime;
            uniform float uDark;

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / max(uRes, float2(1.0));
                float t = uTime;

                float2 p1 = float2(0.78 + 0.14 * sin(t * 0.55), 0.14 + 0.08 * cos(t * 0.42));
                float2 p2 = float2(0.16 + 0.12 * cos(t * 0.48), 0.34 + 0.10 * sin(t * 0.37));
                float2 p3 = float2(0.62 + 0.16 * sin(t * 0.33 + 1.4), 0.78 + 0.09 * cos(t * 0.41));

                float d1 = length((uv - p1) * float2(1.0, 1.35));
                float d2 = length((uv - p2) * float2(1.15, 1.0));
                float d3 = length((uv - p3) * float2(1.0, 1.25));

                float b1 = exp(-d1 * d1 * 4.4);
                float b2 = exp(-d2 * d2 * 4.8);
                float b3 = exp(-d3 * d3 * 3.8);

                float wave = 0.5 + 0.5 * sin(uv.x * 5.2 + uv.y * 3.4 - t * 0.7 + sin(uv.y * 4.1 + t * 0.45) * 0.9);
                float ribbon = smoothstep(0.55, 0.98, wave) * exp(-abs(uv.y - 0.24 - 0.06 * sin(uv.x * 3.0 + t * 0.5)) * 4.8);

                if (uDark > 0.5) {
                    float3 base = mix(float3(0.027, 0.035, 0.086), float3(0.055, 0.067, 0.145), uv.y);
                    float3 violet = float3(0.36, 0.27, 0.78);
                    float3 cyan = float3(0.13, 0.52, 0.76);
                    float3 iris = float3(0.56, 0.46, 0.94);
                    float3 col = base + violet * (b1 * 0.42) + cyan * (b2 * 0.24) + iris * (b3 * 0.18 + ribbon * 0.16);
                    return half4(half3(col), 1.0);
                } else {
                    float3 base = mix(float3(0.965, 0.960, 0.992), float3(0.925, 0.945, 0.985), uv.y);
                    float3 lilac = float3(0.84, 0.80, 1.00);
                    float3 sky = float3(0.75, 0.90, 1.00);
                    float3 pearl = float3(1.00, 0.95, 0.99);
                    float3 col = mix(base, lilac, b1 * 0.55);
                    col = mix(col, sky, b2 * 0.36);
                    col = mix(col, pearl, b3 * 0.30 + ribbon * 0.22);
                    return half4(half3(col), 1.0);
                }
            }
            """;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Theme theme;
        private RuntimeShader runtimeShader;
        private Shader fallbackBase;
        private Shader fallbackBloomA;
        private Shader fallbackBloomB;
        private ValueAnimator clock;
        private float time = 0.6f;
        private long lastDrawMs;

        AmbientAurora(Context context, Theme theme) {
            super(context);
            this.theme = theme;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    runtimeShader = new RuntimeShader(AGSL);
                    runtimeShader.setFloatUniform("uDark", theme.dark ? 1f : 0f);
                    runtimeShader.setFloatUniform("uTime", time);
                } catch (Throwable ignored) {
                    runtimeShader = null;
                }
            }
        }

        void setRunning(boolean running) {
            if (runtimeShader == null || !motion()) {
                stopClock();
                return;
            }
            if (running && clock == null) {
                clock = ValueAnimator.ofFloat(0f, (float) (Math.PI * 20));
                clock.setDuration(72000L);
                clock.setRepeatCount(ValueAnimator.INFINITE);
                clock.setInterpolator(new LinearInterpolator());
                clock.addUpdateListener(anim -> {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastDrawMs < 42L) return;
                    lastDrawMs = now;
                    time = (float) anim.getAnimatedValue();
                    if (runtimeShader != null) runtimeShader.setFloatUniform("uTime", time);
                    invalidate();
                });
                clock.start();
            } else if (!running) {
                stopClock();
            }
        }

        private void stopClock() {
            if (clock != null) {
                clock.cancel();
                clock = null;
            }
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w <= 0 || h <= 0) return;
            if (Build.VERSION.SDK_INT >= 33 && runtimeShader != null) {
                runtimeShader.setFloatUniform("uRes", (float) w, (float) h);
            } else {
                fallbackBase = new LinearGradient(0, 0, w * 0.25f, h,
                    new int[]{theme.canvas, theme.canvasEnd}, null, Shader.TileMode.CLAMP);
                fallbackBloomA = new RadialGradient(w * 0.80f, h * 0.14f, Math.max(w * 0.85f, h * 0.46f),
                    theme.dark ? 0x555b46d9 : 0x80d8cffc, 0x00000000, Shader.TileMode.CLAMP);
                fallbackBloomB = new RadialGradient(w * 0.14f, h * 0.36f, Math.max(w * 0.72f, h * 0.40f),
                    theme.dark ? 0x382890c4 : 0x66bae6fd, 0x00000000, Shader.TileMode.CLAMP);
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            if (Build.VERSION.SDK_INT >= 33 && runtimeShader != null) {
                paint.setShader(runtimeShader);
                canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
                paint.setShader(null);
            } else {
                paint.setShader(fallbackBase);
                canvas.drawPaint(paint);
                paint.setShader(fallbackBloomA);
                canvas.drawPaint(paint);
                paint.setShader(fallbackBloomB);
                canvas.drawPaint(paint);
                paint.setShader(null);
            }
        }

        @Override protected void onDetachedFromWindow() {
            stopClock();
            super.onDetachedFromWindow();
        }
    }

    /**
     * Starlight vault backdrop inside the Hero Dashboard Card:
     * AGSL prism caustic light + geometric celestial astrolabe rings matching Tianji's diamond motif.
     */
    static final class HeroPrism extends View {
        private static final String HERO_AGSL = """
            uniform float2 uRes;
            uniform float uTime;
            uniform float uShift;

            half4 main(float2 fragCoord) {
                float2 uv = fragCoord / max(uRes, float2(1.0));
                float t = uTime;

                float3 deep = float3(0.075, 0.078, 0.195);
                float3 royal = float3(0.165, 0.140, 0.385);
                float3 mist = float3(0.110, 0.255, 0.420);
                float3 col = mix(deep, royal, uv.x * 0.78 + (1.0 - uv.y) * 0.22);
                col = mix(col, mist, smoothstep(0.25, 1.0, uv.x) * (1.0 - uv.y) * 0.55);

                float2 haloCenter = float2(0.79, 0.42 + uShift * 0.04);
                float halo = exp(-dot((uv - haloCenter) * float2(1.35, 1.0), (uv - haloCenter) * float2(1.35, 1.0)) * 7.5);
                col += float3(0.46, 0.38, 0.92) * halo * 0.65;

                float2 cyanCenter = float2(0.20 + 0.08 * sin(t * 0.6), 0.85);
                float cyanGlow = exp(-dot(uv - cyanCenter, uv - cyanCenter) * 5.2);
                col += float3(0.14, 0.60, 0.88) * cyanGlow * 0.28;

                float sweep = exp(-pow((uv.x * 0.85 + uv.y * 0.42) - (0.35 + 0.32 * sin(t * 0.45)), 2.0) * 18.0);
                col += float3(0.76, 0.72, 1.0) * sweep * 0.11;

                return half4(half3(col), 1.0);
            }
            """;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path diamond = new Path();
        private final RectF ringRect = new RectF();
        private RuntimeShader shader;
        private Shader fallbackBg;
        private Shader fallbackHalo;
        private Shader rimShader;
        private ValueAnimator orbit;
        private float phase;
        private float parallax;
        private long lastOrbitMs;

        HeroPrism(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    shader = new RuntimeShader(HERO_AGSL);
                    shader.setFloatUniform("uTime", 0.5f);
                    shader.setFloatUniform("uShift", 0f);
                } catch (Throwable ignored) {
                    shader = null;
                }
            }
        }

        void setParallax(float normalized) {
            parallax = Math.max(-1f, Math.min(1f, normalized));
            if (Build.VERSION.SDK_INT >= 33 && shader != null) {
                shader.setFloatUniform("uShift", parallax);
            }
            invalidate();
        }

        void setRunning(boolean running) {
            if (!motion()) {
                stopOrbit();
                return;
            }
            if (running && orbit == null) {
                orbit = ValueAnimator.ofFloat(0f, (float) (Math.PI * 20));
                orbit.setDuration(64000L);
                orbit.setRepeatCount(ValueAnimator.INFINITE);
                orbit.setInterpolator(new LinearInterpolator());
                orbit.addUpdateListener(anim -> {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastOrbitMs < 42L) return;
                    lastOrbitMs = now;
                    phase = (float) anim.getAnimatedValue();
                    if (Build.VERSION.SDK_INT >= 33 && shader != null) {
                        shader.setFloatUniform("uTime", phase);
                    }
                    invalidate();
                });
                orbit.start();
            } else if (!running) {
                stopOrbit();
            }
        }

        private void stopOrbit() {
            if (orbit != null) {
                orbit.cancel();
                orbit = null;
            }
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w <= 0 || h <= 0) return;
            if (Build.VERSION.SDK_INT >= 33 && shader != null) {
                shader.setFloatUniform("uRes", (float) w, (float) h);
            }
            fallbackBg = new LinearGradient(0, h, w, 0,
                new int[]{0xff131432, 0xff272160, 0xff1c3a62},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
            fallbackHalo = new RadialGradient(w * 0.79f, h * 0.42f, Math.max(w * 0.42f, h * 0.75f),
                0xaa7f6dff, 0x00272160, Shader.TileMode.CLAMP);
            rimShader = new LinearGradient(0, 0, w * 0.7f, h,
                new int[]{0x75e4deff, 0x3582c8ff, 0x18ffffff},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            paint.setStyle(Paint.Style.FILL);
            if (Build.VERSION.SDK_INT >= 33 && shader != null) {
                paint.setShader(shader);
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            } else {
                paint.setShader(fallbackBg);
                canvas.drawPaint(paint);
                paint.setShader(fallbackHalo);
                canvas.drawPaint(paint);
                paint.setShader(null);
            }

            // Celestial astrolabe rings behind Tianji portrait on the right
            float cx = w * 0.80f;
            float cy = h * 0.42f + parallax * dpf(getContext(), 6f);
            float rOuter = Math.min(w * 0.34f, h * 0.62f);
            float rInner = rOuter * 0.74f;

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dpf(getContext(), 0.9f));
            paint.setColor(0x36d7ceff);
            canvas.drawCircle(cx, cy, rOuter, paint);

            int save = canvas.save();
            canvas.rotate((float) Math.toDegrees(phase * 0.25f), cx, cy);
            paint.setColor(0x2867e8f9);
            ringRect.set(cx - rInner, cy - rInner, cx + rInner, cy + rInner);
            canvas.drawArc(ringRect, 18f, 128f, false, paint);
            canvas.drawArc(ringRect, 200f, 118f, false, paint);

            // Delicate 4-point star / diamond sparkles echoing Tianji's tassel
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x99efeaff);
            drawSpark(canvas, cx - rOuter * 0.72f, cy - rOuter * 0.52f, dpf(getContext(), 4.2f));
            paint.setColor(0x8867e8f9);
            drawSpark(canvas, cx - rInner * 1.15f, cy + rInner * 0.28f, dpf(getContext(), 3.2f));
            paint.setColor(0x70ffffff);
            drawSpark(canvas, cx + rOuter * 0.56f, cy - rOuter * 0.68f, dpf(getContext(), 2.8f));
            canvas.restoreToCount(save);

            // Glass inner top rim sheen
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dpf(getContext(), 1.15f));
            paint.setShader(rimShader);
            float rad = dpf(getContext(), 28f);
            ringRect.set(dpf(getContext(), 0.6f), dpf(getContext(), 0.6f),
                w - dpf(getContext(), 0.6f), h - dpf(getContext(), 0.6f));
            canvas.drawRoundRect(ringRect, rad, rad, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
        }

        private void drawSpark(Canvas canvas, float x, float y, float r) {
            diamond.rewind();
            diamond.moveTo(x, y - r);
            diamond.quadTo(x, y, x + r, y);
            diamond.quadTo(x, y, x, y + r);
            diamond.quadTo(x, y, x - r, y);
            diamond.quadTo(x, y, x, y - r);
            diamond.close();
            canvas.drawPath(diamond, paint);
        }

        @Override protected void onDetachedFromWindow() {
            stopOrbit();
            super.onDetachedFromWindow();
        }
    }

    /**
     * Genuine frosted Liquid Glass surface using hardware RenderNode blur + prismatic specular rim + touch caustic.
     */
    static final class Glass extends FrameLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF bounds = new RectF();
        private final Path clip = new Path();
        private final Path glint = new Path();
        private final int[] location = new int[2];
        private final int[] contentLocation = new int[2];
        private final Theme theme;
        private final float radius;
        private final View content;
        private RenderNode backdrop;
        private Shader coating;
        private Shader edge;
        private boolean backdropDirty = true;
        private float pointerX;
        private float touchGlow;
        private ValueAnimator touchFade;

        Glass(Context context, Theme theme, View content, float radius) {
            super(context);
            this.theme = theme;
            this.content = content;
            this.radius = dpf(context, radius);
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), Glass.this.radius);
                    outline.setAlpha(theme.dark ? 0.45f : 0.48f);
                }
            });
            setElevation(dp(context, 10));
        }

        void refreshBackdrop() {
            backdropDirty = true;
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w <= 0 || h <= 0) return;
            bounds.set(0.6f, 0.6f, w - 0.6f, h - 0.6f);
            clip.rewind();
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW);
            coating = new LinearGradient(0, 0, w * 0.25f, h,
                theme.dark ? 0xba1c2142 : 0xd8ffffff,
                theme.dark ? 0xd910142c : 0xcceef1fc,
                Shader.TileMode.CLAMP);
            edge = new LinearGradient(0, 0, w * 0.72f, h,
                theme.dark ? new int[]{0x99d6cdff, 0x555ce1ff, 0x267580b5} : new int[]{0xffffffff, 0x99c8c0ff, 0x80a5b4d6},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
            glint.rewind();
            glint.moveTo(radius * 0.68f, dpf(getContext(), 2.2f));
            glint.quadTo(w * 0.44f, dpf(getContext(), 0.7f), w - radius * 0.68f, dpf(getContext(), 2.2f));
            if (Build.VERSION.SDK_INT >= 31 && content != null) {
                backdrop = new RenderNode("Tianji liquid glass");
                backdrop.setPosition(0, 0, w, h);
                float blur = dpf(getContext(), 24f);
                backdrop.setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP));
            }
            backdropDirty = true;
        }

        @Override protected void onDraw(Canvas canvas) {
            if (bounds.isEmpty()) return;
            int save = canvas.save();
            canvas.clipPath(clip);
            if (backdrop != null && canvas.isHardwareAccelerated() && content.getWidth() > 0) {
                if (backdropDirty || !backdrop.hasDisplayList()) captureBackdrop();
                canvas.drawRenderNode(backdrop);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(coating);
            canvas.drawRect(bounds, paint);
            paint.setShader(null);
            if (touchGlow > 0.01f) {
                paint.setShader(new RadialGradient(pointerX, dpf(getContext(), 14f),
                    Math.max(radius, getHeight() * 1.7f),
                    theme.dark ? 0xffb8acff : 0xffffffff, Color.TRANSPARENT, Shader.TileMode.CLAMP));
                paint.setAlpha((int) (touchGlow * 125));
                canvas.drawRect(bounds, paint);
                paint.setAlpha(255);
                paint.setShader(null);
            }
            canvas.restoreToCount(save);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dpf(getContext(), 1.05f));
            paint.setShader(edge);
            canvas.drawPath(clip, paint);
            paint.setShader(null);
            paint.setStrokeWidth(dpf(getContext(), 0.9f));
            paint.setColor(theme.dark ? 0x6ceae4ff : 0xe8ffffff);
            canvas.drawPath(glint, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        private void captureBackdrop() {
            getLocationInWindow(location);
            content.getLocationInWindow(contentLocation);
            RecordingCanvas canvas = backdrop.beginRecording(getWidth(), getHeight());
            try {
                canvas.translate(contentLocation[0] - location[0], contentLocation[1] - location[1]);
                content.draw(canvas);
            } finally {
                backdrop.endRecording();
            }
            backdropDirty = false;
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN && motion()) {
                if (touchFade != null) touchFade.cancel();
                pointerX = event.getX();
                touchGlow = 1f;
                invalidate();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (touchGlow > 0f) {
                    touchFade = ValueAnimator.ofFloat(touchGlow, 0f);
                    touchFade.setDuration(340);
                    touchFade.addUpdateListener(animation -> {
                        touchGlow = (float) animation.getAnimatedValue();
                        invalidate();
                    });
                    touchFade.start();
                }
            }
            return super.dispatchTouchEvent(event);
        }

        @Override protected void onDetachedFromWindow() {
            if (touchFade != null) touchFade.cancel();
            if (backdrop != null) backdrop.discardDisplayList();
            super.onDetachedFromWindow();
        }
    }

    /**
     * Boarding-pass style frosted ticket card with semicircular side notches,
     * specular top-left glass rim, and animated copy-shimmer light sweep.
     */
    static final class TicketCard extends LinearLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outlinePath = new Path();
        private final RectF rect = new RectF();
        private final Theme theme;
        private final int accentStripColor;
        private final float radius;
        private final float notchRadius;
        private float notchY = -1f;
        private Shader fillShader;
        private Shader borderShader;
        private float shimmerProgress = -1f;
        private ValueAnimator shimmerAnim;

        TicketCard(Context context, Theme theme, int accentStripColor) {
            super(context);
            this.theme = theme;
            this.accentStripColor = accentStripColor;
            this.radius = dpf(context, 24f);
            this.notchRadius = dpf(context, 7.5f);
            setOrientation(VERTICAL);
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            dashPaint.setStyle(Paint.Style.STROKE);
            dashPaint.setStrokeWidth(dpf(context, 1f));
            dashPaint.setColor(theme.rule);
            dashPaint.setPathEffect(new DashPathEffect(new float[]{dpf(context, 5f), dpf(context, 4.5f)}, 0f));
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                    outline.setAlpha(theme.dark ? 0.36f : 0.32f);
                }
            });
            setElevation(dp(context, theme.dark ? 3 : 4));
        }

        void setNotchY(float y) {
            if (Math.abs(notchY - y) > 0.5f) {
                notchY = y;
                rebuildPath(getWidth(), getHeight());
                invalidate();
            }
        }

        void triggerShimmer() {
            if (!motion()) return;
            if (shimmerAnim != null) shimmerAnim.cancel();
            shimmerAnim = ValueAnimator.ofFloat(-0.35f, 1.35f);
            shimmerAnim.setDuration(560);
            shimmerAnim.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
            shimmerAnim.addUpdateListener(anim -> {
                shimmerProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            shimmerAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    shimmerProgress = -1f;
                    invalidate();
                }
            });
            shimmerAnim.start();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            if (w <= 0 || h <= 0) return;
            fillShader = new LinearGradient(0, 0, w * 0.35f, h,
                theme.panel, theme.panelEnd, Shader.TileMode.CLAMP);
            borderShader = new LinearGradient(0, 0, w * 0.65f, h,
                new int[]{theme.panelHighlight, theme.line, theme.dark ? 0x168090c0 : 0x55c4cae6},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
            rebuildPath(w, h);
        }

        private void rebuildPath(int w, int h) {
            outlinePath.rewind();
            if (w <= 0 || h <= 0) return;
            float inset = dpf(getContext(), 0.7f);
            float l = inset, t = inset, r = w - inset, b = h - inset;
            boolean hasNotch = notchY > radius + notchRadius + 4 && notchY < h - radius - notchRadius - 4;
            if (!hasNotch) {
                rect.set(l, t, r, b);
                outlinePath.addRoundRect(rect, radius, radius, Path.Direction.CW);
                return;
            }
            outlinePath.moveTo(l + radius, t);
            outlinePath.lineTo(r - radius, t);
            rect.set(r - 2 * radius, t, r, t + 2 * radius);
            outlinePath.arcTo(rect, -90, 90, false);
            outlinePath.lineTo(r, notchY - notchRadius);
            rect.set(r - notchRadius, notchY - notchRadius, r + notchRadius, notchY + notchRadius);
            outlinePath.arcTo(rect, -90, -180, false);
            outlinePath.lineTo(r, b - radius);
            rect.set(r - 2 * radius, b - 2 * radius, r, b);
            outlinePath.arcTo(rect, 0, 90, false);
            outlinePath.lineTo(l + radius, b);
            rect.set(l, b - 2 * radius, l + 2 * radius, b);
            outlinePath.arcTo(rect, 90, 90, false);
            outlinePath.lineTo(l, notchY + notchRadius);
            rect.set(l - notchRadius, notchY - notchRadius, l + notchRadius, notchY + notchRadius);
            outlinePath.arcTo(rect, 90, -180, false);
            outlinePath.lineTo(l, t + radius);
            rect.set(l, t, l + 2 * radius, t + 2 * radius);
            outlinePath.arcTo(rect, 180, 90, false);
            outlinePath.close();
        }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0 || outlinePath.isEmpty()) return;

            int save = canvas.save();
            canvas.clipPath(outlinePath);

            // Frosted base fill
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(fillShader);
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            // Subtle top-left accent corner glow
            if (accentStripColor != Color.TRANSPARENT) {
                paint.setShader(new RadialGradient(dpf(getContext(), 28f), dpf(getContext(), 18f),
                    w * 0.48f, (accentStripColor & 0x00ffffff) | (theme.dark ? 0x24000000 : 0x14000000),
                    0x00000000, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }

            // Copy shimmer light sweep
            if (shimmerProgress >= -0.35f) {
                float sx = shimmerProgress * w;
                float band = w * 0.34f;
                paint.setShader(new LinearGradient(sx - band, 0, sx + band, h * 0.55f,
                    new int[]{0x00ffffff, theme.dark ? 0x38d8d0ff : 0x55ffffff, 0x00ffffff},
                    new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
            }

            // Perforated dashed ticket line aligned with side notches
            if (notchY > radius + notchRadius + 4 && notchY < h - radius - notchRadius - 4) {
                canvas.drawLine(notchRadius + dpf(getContext(), 8f), notchY,
                    w - notchRadius - dpf(getContext(), 8f), notchY, dashPaint);
            }

            canvas.restoreToCount(save);

            // Specular glass border
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dpf(getContext(), 1f));
            paint.setShader(borderShader);
            canvas.drawPath(outlinePath, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override protected void onDetachedFromWindow() {
            if (shimmerAnim != null) shimmerAnim.cancel();
            super.onDetachedFromWindow();
        }
    }

    static final class Action extends FrameLayout {
        Action(Context context) {
            super(context);
            setFocusable(true);
            setClickable(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            press(this);
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName(android.widget.Button.class.getName());
        }
    }

    enum Symbol {
        ALL, PARCEL, COPY, CHECK, PIN, ARROW, REFRESH, CLOSE, BAG, STACK, PLAY, TRUCK, SETTINGS, SHIELD, BACK, SPARK
    }

    static final class Icon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private Symbol kind;
        private int color;

        Icon(Context context, Symbol kind, int color) {
            super(context);
            this.kind = kind;
            this.color = color;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void show(Symbol kind, int color) {
            if (this.kind == kind && this.color == color) return;
            this.kind = kind;
            this.color = color;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            int save = canvas.save();
            canvas.translate((getWidth() - size) * 0.5f, (getHeight() - size) * 0.5f);
            canvas.scale(size / 24f, size / 24f);
            paint.setColor(color);
            paint.setStrokeWidth(1.75f);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStyle(Paint.Style.STROKE);
            switch (kind) {
                case ALL -> {
                    round(canvas, 4, 4, 10.5f, 10.5f, 2.4f);
                    round(canvas, 13.5f, 4, 20, 10.5f, 2.4f);
                    round(canvas, 4, 13.5f, 10.5f, 20, 2.4f);
                    round(canvas, 13.5f, 13.5f, 20, 20, 2.4f);
                }
                case PARCEL -> {
                    line(canvas, 4, 7.5f, 12, 3.2f, 20, 7.5f, 20, 16.8f, 12, 21, 4, 16.8f, 4, 7.5f);
                    line(canvas, 4, 7.5f, 12, 11.8f, 20, 7.5f);
                    line(canvas, 12, 11.8f, 12, 21);
                    line(canvas, 8, 5.4f, 16, 9.6f, 16, 13.5f);
                }
                case COPY -> {
                    round(canvas, 9, 8, 20, 20, 2.5f);
                    line(canvas, 15, 5, 6, 5, 6, 16);
                }
                case CHECK -> line(canvas, 5, 12.5f, 9.8f, 17.2f, 19.2f, 7.5f);
                case PIN -> {
                    path.rewind();
                    path.moveTo(12, 21);
                    path.cubicTo(10, 19, 5, 14, 5, 10);
                    path.cubicTo(5, 1.5f, 19, 1.5f, 19, 10);
                    path.cubicTo(19, 14, 14, 19, 12, 21);
                    canvas.drawPath(path, paint);
                    canvas.drawCircle(12, 10, 2.3f, paint);
                }
                case ARROW -> line(canvas, 7, 10, 12, 15, 17, 10);
                case BACK -> line(canvas, 15, 6, 9, 12, 15, 18);
                case REFRESH -> {
                    canvas.drawArc(4.2f, 4.2f, 19.8f, 19.8f, 24, 290, false, paint);
                    line(canvas, 19.4f, 4.2f, 19.4f, 9.2f, 14.4f, 9.2f);
                }
                case CLOSE -> {
                    line(canvas, 7, 7, 17, 17);
                    line(canvas, 17, 7, 7, 17);
                }
                case BAG -> {
                    round(canvas, 5, 8.2f, 19, 20, 2.6f);
                    canvas.drawArc(9, 4, 15, 12.5f, 180, 180, false, paint);
                }
                case STACK -> {
                    line(canvas, 4, 8.2f, 12, 4.2f, 20, 8.2f, 12, 12.2f, 4, 8.2f);
                    line(canvas, 4, 12.4f, 12, 16.4f, 20, 12.4f);
                    line(canvas, 4, 16.6f, 12, 20.6f, 20, 16.6f);
                }
                case PLAY -> {
                    round(canvas, 4, 5, 20, 19, 4.2f);
                    line(canvas, 10, 9, 15.5f, 12, 10, 15, 10, 9);
                }
                case TRUCK -> {
                    line(canvas, 6, 16, 3, 16, 3, 6, 14, 6, 14, 16, 11, 16);
                    line(canvas, 14, 9, 18, 9, 21, 12, 21, 16, 20, 16);
                    canvas.drawCircle(8, 17, 2, paint);
                    canvas.drawCircle(18, 17, 2, paint);
                }
                case SETTINGS -> {
                    line(canvas, 5, 8, 19, 8);
                    line(canvas, 5, 16, 19, 16);
                    canvas.drawCircle(9, 8, 2.1f, paint);
                    canvas.drawCircle(15, 16, 2.1f, paint);
                }
                case SHIELD -> {
                    path.rewind();
                    path.moveTo(12, 3.2f);
                    path.lineTo(19, 6.2f);
                    path.lineTo(19, 11.8f);
                    path.cubicTo(19, 16.2f, 15.8f, 19.2f, 12, 21);
                    path.cubicTo(8.2f, 19.2f, 5, 16.2f, 5, 11.8f);
                    path.lineTo(5, 6.2f);
                    path.close();
                    canvas.drawPath(path, paint);
                    line(canvas, 9.2f, 12.2f, 11.2f, 14.2f, 15.2f, 10f);
                }
                case SPARK -> {
                    path.rewind();
                    path.moveTo(12, 3.5f);
                    path.quadTo(12, 12, 20.5f, 12);
                    path.quadTo(12, 12, 12, 20.5f);
                    path.quadTo(12, 12, 3.5f, 12);
                    path.quadTo(12, 12, 12, 3.5f);
                    path.close();
                    canvas.drawPath(path, paint);
                }
            }
            canvas.restoreToCount(save);
        }

        private void line(Canvas canvas, float... points) {
            path.rewind();
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            canvas.drawPath(path, paint);
        }

        private void round(Canvas canvas, float left, float top, float right, float bottom, float radius) {
            canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
        }
    }
}

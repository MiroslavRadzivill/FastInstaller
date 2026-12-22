package com.custom.fastinstaller;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.WallpaperColors;
import android.app.WallpaperManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.drawable.shapes.RoundRectShape;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.Switch;

import java.util.Arrays;

public final class GlassUi {

    private static final OvershootInterpolator SPRING = new OvershootInterpolator(1.6f);

    private GlassUi() {}

    public static final class ThemePalette {
        public final boolean dark;
        public final int accent;
        public final int accentBright;
        public final int accentDeep;
        public final int orb1;
        public final int orb2;
        public final int orb3;
        public final int bgTop;
        public final int bgMid;
        public final int bgBot;

        ThemePalette(boolean dark, int accent, int accentBright, int accentDeep,
                     int orb1, int orb2, int orb3, int bgTop, int bgMid, int bgBot) {
            this.dark = dark;
            this.accent = accent;
            this.accentBright = accentBright;
            this.accentDeep = accentDeep;
            this.orb1 = orb1;
            this.orb2 = orb2;
            this.orb3 = orb3;
            this.bgTop = bgTop;
            this.bgMid = bgMid;
            this.bgBot = bgBot;
        }
    }

    public static boolean isDark(Context ctx) {
        return (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    public static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    public static int textPrimary(boolean dark) {
        return dark ? 0xFFF8FAFC : 0xFF0F172A;
    }

    public static int textSecondary(boolean dark) {
        return dark ? 0xFFB0BDD0 : 0xFF526075;
    }

    public static int accent(Context ctx) {
        return resolvePalette(ctx).accent;
    }

    public static int success(boolean dark) {
        return dark ? 0xFF34D399 : 0xFF059669;
    }

    public static int danger(boolean dark) {
        return dark ? 0xFFF87171 : 0xFFDC2626;
    }

    /**
     * Extracts dynamic Monet (API 31+) & WallpaperColors (API 27+) palette matching the phone's wallpaper and theme.
     */
    public static ThemePalette resolvePalette(Context ctx) {
        boolean dark = isDark(ctx);
        int baseAccent = dark ? 0xFF3B82F6 : 0xFF2563EB;
        int bright = dark ? 0xFF60A5FA : 0xFF3B82F6;
        int deep = dark ? 0xFF1D4ED8 : 0xFF1D4ED8;
        int o1 = baseAccent;
        int o2 = 0xFF06B6D4;
        int o3 = 0xFF6366F1;
        int bgTop = dark ? 0xFF060B16 : 0xFFE6EEFF;
        int bgMid = dark ? 0xFF0B1324 : 0xFFF2F6FC;
        int bgBot = dark ? 0xFF050811 : 0xFFE3ECFA;

        if (Build.VERSION.SDK_INT >= 31) {
            try {
                int sysAcc = ctx.getColor(dark ? android.R.color.system_accent1_400 : android.R.color.system_accent1_600);
                int sysBright = ctx.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_400);
                int sysDeep = ctx.getColor(dark ? android.R.color.system_accent1_600 : android.R.color.system_accent1_700);
                int sys2 = ctx.getColor(android.R.color.system_accent2_400);
                int sys3 = ctx.getColor(android.R.color.system_accent3_400);
                baseAccent = sysAcc;
                bright = sysBright;
                deep = sysDeep;
                o1 = sysAcc;
                o2 = sys2;
                o3 = sys3;
                if (dark) {
                    int n900 = ctx.getColor(android.R.color.system_neutral1_900);
                    bgTop = blendColors(n900, 0xFF000000, 0.55f);
                    bgMid = blendColors(n900, sysAcc, 0.08f);
                    bgBot = blendColors(n900, 0xFF000000, 0.70f);
                } else {
                    int n50 = ctx.getColor(android.R.color.system_neutral1_50);
                    bgTop = blendColors(n50, sysAcc, 0.12f);
                    bgMid = n50;
                    bgBot = blendColors(n50, sys2, 0.14f);
                }
            } catch (Throwable ignored) {}
        }

        if (Build.VERSION.SDK_INT >= 27) {
            try {
                WallpaperManager wm = WallpaperManager.getInstance(ctx);
                WallpaperColors wc = wm != null ? wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM) : null;
                if (wc != null) {
                    o1 = wc.getPrimaryColor().toArgb();
                    if (wc.getSecondaryColor() != null) {
                        o2 = wc.getSecondaryColor().toArgb();
                    }
                    if (wc.getTertiaryColor() != null) {
                        o3 = wc.getTertiaryColor().toArgb();
                    }
                }
            } catch (Throwable ignored) {}
        }

        return new ThemePalette(dark, baseAccent, bright, deep, o1, o2, o3, bgTop, bgMid, bgBot);
    }

    /**
     * Enables edge-to-edge layout before setContentView.
     */
    public static void applyEdgeToEdge(Activity activity) {
        try {
            Window window = activity.getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
            } else {
                window.getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
            }
            if (Build.VERSION.SDK_INT >= 21) {
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                window.setStatusBarContrastEnforced(false);
                window.setNavigationBarContrastEnforced(false);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Configures light/dark status and navigation bar icon contrast. Must be called AFTER setContentView.
     */
    public static void applySystemBarsAppearance(Activity activity, boolean dark) {
        try {
            Window window = activity.getWindow();
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = window.getInsetsController();
                if (ctrl != null) {
                    int lightFlag = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ctrl.setSystemBarsAppearance(dark ? 0 : lightFlag, lightFlag);
                }
            } else if (Build.VERSION.SDK_INT >= 23 && !dark) {
                int vis = window.getDecorView().getSystemUiVisibility();
                window.getDecorView().setSystemUiVisibility(vis | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        } catch (Throwable ignored) {}
    }

    /**
     * Builds an ambient colorful backdrop using the user's wallpaper/Monet palette, blurred on API 31+.
     */
    public static View createAmbientBackdrop(Context ctx) {
        ThemePalette pal = resolvePalette(ctx);
        FrameLayout layer = new FrameLayout(ctx);

        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{pal.bgTop, pal.bgMid, pal.bgBot}
        );
        layer.setBackground(base);

        addOrb(ctx, layer, pal.orb1, pal.dark ? 0x6E : 0x52, 360, 200,
                Gravity.TOP | Gravity.START, -90, -70, 0, 0);
        addOrb(ctx, layer, pal.orb2, pal.dark ? 0x55 : 0x42, 320, 180,
                Gravity.CENTER_VERTICAL | Gravity.END, 0, 0, -110, 0);
        addOrb(ctx, layer, pal.orb3, pal.dark ? 0x5C : 0x45, 340, 180,
                Gravity.BOTTOM | Gravity.START, -60, 0, 0, -80);

        if (Build.VERSION.SDK_INT >= 31) {
            layer.setRenderEffect(RenderEffect.createBlurEffect(96f, 96f, Shader.TileMode.CLAMP));
        }
        return layer;
    }

    private static void addOrb(Context ctx, FrameLayout parent, int rgbColor, int alphaByte,
                               int sizeDp, int radiusDp, int gravity,
                               int leftDp, int topDp, int rightDp, int bottomDp) {
        View orb = new View(ctx);
        int start = withAlpha(rgbColor, alphaByte);
        int end = withAlpha(rgbColor, 0);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColors(new int[]{start, end});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(dp(ctx, radiusDp));
        orb.setBackground(g);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp));
        lp.gravity = gravity;
        lp.leftMargin = dp(ctx, leftDp);
        lp.topMargin = dp(ctx, topDp);
        lp.rightMargin = dp(ctx, rightDp);
        lp.bottomMargin = dp(ctx, bottomDp);
        parent.addView(orb, lp);
    }

    public static Drawable makeLiquidGlass(Context ctx, int radiusDp, boolean popup, boolean floatingBar) {
        boolean dark = isDark(ctx);
        int r = dp(ctx, radiusDp);
        int borderPx = Math.max(1, dp(ctx, 1));

        GradientDrawable rim = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0x80FFFFFF, 0x1AFFFFFF, 0x40FFFFFF}
                     : new int[]{0xFFFFFFFF, 0x4D94A3B8, 0xB3FFFFFF}
        );
        rim.setCornerRadius(r);

        int bodyColor;
        if (popup) {
            bodyColor = dark ? 0xB3121826 : 0xD4FFFFFF;
        } else if (floatingBar) {
            bodyColor = dark ? 0xCC131A29 : 0xDEFFFFFF;
        } else {
            bodyColor = dark ? 0x73182236 : 0xA6FFFFFF;
        }
        GradientDrawable body = new GradientDrawable();
        body.setColor(bodyColor);
        body.setCornerRadius(Math.max(0, r - borderPx));

        GradientDrawable sheen = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{0x1CFFFFFF, 0x00FFFFFF}
                     : new int[]{0x4DFFFFFF, 0x00FFFFFF}
        );
        sheen.setCornerRadius(Math.max(0, r - borderPx));

        LayerDrawable ld = new LayerDrawable(new Drawable[]{rim, body, sheen});
        ld.setLayerInset(1, borderPx, borderPx, borderPx, borderPx);
        ld.setLayerInset(2, borderPx, borderPx, borderPx, borderPx);
        return ld;
    }

    public static Drawable makeSubSurface(Context ctx, int radiusDp) {
        boolean dark = isDark(ctx);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(dark ? 0x401E293B : 0x73E2E8F0);
        gd.setStroke(Math.max(1, dp(ctx, 1)), dark ? 0x26FFFFFF : 0x55FFFFFF);
        gd.setCornerRadius(dp(ctx, radiusDp));
        return gd;
    }

    public static Drawable makeTintedGlassPill(Context ctx, int radiusDp) {
        ThemePalette pal = resolvePalette(ctx);
        int r = dp(ctx, radiusDp);
        int borderPx = Math.max(1, dp(ctx, 1));

        GradientDrawable rim = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{
                        withAlpha(pal.accentBright, pal.dark ? 0xB3 : 0xCC),
                        withAlpha(pal.accent, 0x33),
                        withAlpha(pal.accentBright, 0x80)
                }
        );
        rim.setCornerRadius(r);

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{
                        withAlpha(pal.accent, pal.dark ? 0xD9 : 0xEB),
                        withAlpha(pal.accentDeep, pal.dark ? 0xBF : 0xE0)
                }
        );
        fill.setCornerRadius(Math.max(0, r - borderPx));

        LayerDrawable ld = new LayerDrawable(new Drawable[]{rim, fill});
        ld.setLayerInset(1, borderPx, borderPx, borderPx, borderPx);

        return wrapRipple(ctx, ld, r);
    }

    public static Drawable makeClearGlassPill(Context ctx, int radiusDp) {
        boolean dark = isDark(ctx);
        int r = dp(ctx, radiusDp);
        int borderPx = Math.max(1, dp(ctx, 1));

        GradientDrawable rim = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                dark ? new int[]{0x66FFFFFF, 0x1AFFFFFF, 0x33FFFFFF}
                     : new int[]{0xE6FFFFFF, 0x4D94A3B8, 0x99FFFFFF}
        );
        rim.setCornerRadius(r);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(dark ? 0x4D243249 : 0x99FFFFFF);
        fill.setCornerRadius(Math.max(0, r - borderPx));

        LayerDrawable ld = new LayerDrawable(new Drawable[]{rim, fill});
        ld.setLayerInset(1, borderPx, borderPx, borderPx, borderPx);

        return wrapRipple(ctx, ld, r);
    }

    public static Drawable makeBadgePill(Context ctx, int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setStroke(Math.max(1, dp(ctx, 1)), strokeColor);
        gd.setCornerRadius(dp(ctx, radiusDp));
        return gd;
    }

    private static Drawable wrapRipple(Context ctx, Drawable content, int radiusPx) {
        float[] radii = new float[8];
        Arrays.fill(radii, radiusPx);
        ShapeDrawable mask = new ShapeDrawable(new RoundRectShape(radii, null, null));
        mask.getPaint().setColor(Color.WHITE);
        int rippleColor = isDark(ctx) ? 0x33FFFFFF : 0x22000000;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static void styleGlassSwitch(Context ctx, Switch sw, boolean dark) {
        ThemePalette pal = resolvePalette(ctx);
        int trackW = dp(ctx, 48);
        int trackH = dp(ctx, 28);
        int thumbD = dp(ctx, 22);
        int inset = dp(ctx, 3);

        GradientDrawable trackOn = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{withAlpha(pal.accent, dark ? 0xE0 : 0xFF), withAlpha(pal.accentDeep, dark ? 0xCC : 0xFF)}
        );
        trackOn.setCornerRadius(trackH / 2f);
        trackOn.setStroke(Math.max(1, dp(ctx, 1)), withAlpha(pal.accentBright, 0x80));
        trackOn.setSize(trackW, trackH);

        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setColor(dark ? 0x59334155 : 0x5994A3B8);
        trackOff.setCornerRadius(trackH / 2f);
        trackOff.setStroke(Math.max(1, dp(ctx, 1)), dark ? 0x33FFFFFF : 0x66FFFFFF);
        trackOff.setSize(trackW, trackH);

        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, trackOn);
        track.addState(new int[]{}, trackOff);

        GradientDrawable thumbShape = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFFFFFFFF, 0xFFF1F5F9}
        );
        thumbShape.setShape(GradientDrawable.OVAL);
        thumbShape.setSize(thumbD, thumbD);
        LayerDrawable thumb = new LayerDrawable(new Drawable[]{thumbShape});
        thumb.setLayerInset(0, inset, inset, inset, inset);

        sw.setTrackDrawable(track);
        sw.setThumbDrawable(thumb);
        sw.setThumbTintList(null);
        sw.setTrackTintList(null);
        if (Build.VERSION.SDK_INT >= 23) {
            sw.setShowText(false);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    public static void attachSquish(View v) {
        v.setOnTouchListener((view, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(220)
                            .setInterpolator(SPRING).start();
                    break;
            }
            return false;
        });
    }

    public static int withAlpha(int color, int alphaByte) {
        return (color & 0x00FFFFFF) | ((alphaByte & 0xFF) << 24);
    }

    private static int blendColors(int c1, int c2, float ratio) {
        float inv = 1f - ratio;
        int r = Math.round(Color.red(c1) * inv + Color.red(c2) * ratio);
        int g = Math.round(Color.green(c1) * inv + Color.green(c2) * ratio);
        int b = Math.round(Color.blue(c1) * inv + Color.blue(c2) * ratio);
        return Color.rgb(r, g, b);
    }
}

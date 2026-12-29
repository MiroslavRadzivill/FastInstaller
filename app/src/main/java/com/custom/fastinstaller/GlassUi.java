package com.custom.fastinstaller;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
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
import android.widget.TextView;

import java.util.Arrays;

public final class GlassUi {

    private static final OvershootInterpolator SPRING = new OvershootInterpolator(1.5f);

    private GlassUi() {}

    public static final class ThemePalette {
        public final boolean dark;
        public final boolean oled;
        public final int accent;
        public final int accentBright;
        public final int accentDeep;
        public final int orb1;
        public final int orb2;
        public final int orb3;
        public final int bgTop;
        public final int bgMid;
        public final int bgBot;
        public final int surface;

        ThemePalette(boolean dark, boolean oled, int accent, int accentBright, int accentDeep,
                     int orb1, int orb2, int orb3, int bgTop, int bgMid, int bgBot, int surface) {
            this.dark = dark;
            this.oled = oled;
            this.accent = accent;
            this.accentBright = accentBright;
            this.accentDeep = accentDeep;
            this.orb1 = orb1;
            this.orb2 = orb2;
            this.orb3 = orb3;
            this.bgTop = bgTop;
            this.bgMid = bgMid;
            this.bgBot = bgBot;
            this.surface = surface;
        }
    }

    public static boolean isDark(Context ctx) {
        return !"light".equals(PrefsHelper.getThemeMode(ctx));
    }

    public static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    public static int textPrimary(boolean dark) {
        return dark ? 0xFFF5F7FB : 0xFF0F172A;
    }

    public static int textSecondary(boolean dark) {
        return dark ? 0xFF94A3B8 : 0xFF526075;
    }

    public static int accent(Context ctx) {
        return resolvePalette(ctx).accent;
    }

    public static int canvasColor(Context ctx) {
        return resolvePalette(ctx).bgMid;
    }

    public static int surfaceColor(Context ctx) {
        return resolvePalette(ctx).surface;
    }

    public static int accentContrast(Context ctx) {
        return contrastOn(resolvePalette(ctx).accent);
    }

    public static int contrastOn(int bgColor) {
        double r = Color.red(bgColor) / 255.0;
        double g = Color.green(bgColor) / 255.0;
        double b = Color.blue(bgColor) / 255.0;
        double lum = 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
        return lum > 0.42 ? 0xFF090D16 : Color.WHITE;
    }

    private static double lin(double c) {
        return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    public static int success(boolean dark) {
        return dark ? 0xFF34D399 : 0xFF059669;
    }

    public static int warning(boolean dark) {
        return dark ? 0xFFFBBF24 : 0xFFB45309;
    }

    public static int danger(boolean dark) {
        return dark ? 0xFFF87171 : 0xFFDC2626;
    }

    public static void applyTnum(TextView tv) {
        if (tv != null && Build.VERSION.SDK_INT >= 21) {
            tv.setFontFeatureSettings("tnum");
        }
    }

    /**
     * Resolves Obsidian / OLED / Porcelain Light theme with selectable Ice / Indigo / Emerald / Dynamic accent.
     */
    public static ThemePalette resolvePalette(Context ctx) {
        String mode = PrefsHelper.getThemeMode(ctx);
        String accentStyle = PrefsHelper.getAccentStyle(ctx);
        boolean dark = !"light".equals(mode);
        boolean oled = "oled".equals(mode);

        int bgTop;
        int bgMid;
        int bgBot;
        int surface;
        if (oled) {
            bgTop = 0xFF040508;
            bgMid = 0xFF000000;
            bgBot = 0xFF000000;
            surface = 0xFF0E1015;
        } else if (dark) {
            bgTop = 0xFF0E1118;
            bgMid = 0xFF0C0E14;
            bgBot = 0xFF090B10;
            surface = 0xFF151822;
        } else {
            bgTop = 0xFFF8FAFC;
            bgMid = 0xFFF5F6FA;
            bgBot = 0xFFECEFF5;
            surface = 0xFFFFFFFF;
        }

        int baseAccent;
        int bright;
        int deep;
        if ("indigo".equals(accentStyle)) {
            baseAccent = dark ? 0xFF818CF8 : 0xFF4F46E5;
            bright = dark ? 0xFFA5B4FC : 0xFF6366F1;
            deep = dark ? 0xFF4F46E5 : 0xFF3730A3;
        } else if ("emerald".equals(accentStyle)) {
            baseAccent = dark ? 0xFF34D399 : 0xFF059669;
            bright = dark ? 0xFF6EE7B7 : 0xFF10B981;
            deep = dark ? 0xFF059669 : 0xFF047857;
        } else {
            baseAccent = dark ? 0xFF5EC8FF : 0xFF0284C7;
            bright = dark ? 0xFF93DCFF : 0xFF38BDF8;
            deep = dark ? 0xFF0EA5E9 : 0xFF0369A1;
        }

        if ("dynamic".equals(accentStyle) && Build.VERSION.SDK_INT >= 31) {
            try {
                baseAccent = ctx.getColor(dark ? android.R.color.system_accent1_400 : android.R.color.system_accent1_600);
                bright = ctx.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_400);
                deep = ctx.getColor(dark ? android.R.color.system_accent1_600 : android.R.color.system_accent1_700);
            } catch (Throwable ignored) {}
        }

        return new ThemePalette(dark, oled, baseAccent, bright, deep, baseAccent, deep, bright, bgTop, bgMid, bgBot, surface);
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
     * Builds a crisp Obsidian / OLED / Porcelain canvas with a single subtle top radial accent glow.
     */
    public static View createAmbientBackdrop(Context ctx) {
        ThemePalette pal = resolvePalette(ctx);
        FrameLayout layer = new FrameLayout(ctx);

        GradientDrawable base = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{pal.bgTop, pal.bgMid, pal.bgBot}
        );
        layer.setBackground(base);

        View topGlow = new View(ctx);
        int start = withAlpha(pal.accent, pal.oled ? 0x10 : (pal.dark ? 0x18 : 0x14));
        int end = withAlpha(pal.accent, 0);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColors(new int[]{start, end});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(dp(ctx, 260));
        topGlow.setBackground(g);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(ctx, 480), dp(ctx, 320));
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.topMargin = -dp(ctx, 160);
        layer.addView(topGlow, lp);
        return layer;
    }

    public static Drawable makeLiquidGlass(Context ctx, int radiusDp, boolean popup, boolean floatingBar) {
        ThemePalette pal = resolvePalette(ctx);
        int r = dp(ctx, radiusDp);
        int borderPx = Math.max(1, dp(ctx, 1));

        int bodyColor;
        int borderColor;
        if (popup) {
            bodyColor = pal.dark ? withAlpha(pal.surface, 0xF2) : 0xFCFFFFFF;
            borderColor = pal.dark ? 0x24FFFFFF : 0x180F172A;
        } else if (floatingBar) {
            bodyColor = pal.dark ? withAlpha(pal.surface, 0xE6) : 0xF5FFFFFF;
            borderColor = pal.dark ? 0x22FFFFFF : 0x180F172A;
        } else {
            bodyColor = pal.dark ? withAlpha(pal.surface, 0xEB) : 0xFFFFFFFF;
            borderColor = pal.dark ? 0x18FFFFFF : 0x120F172A;
        }

        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bodyColor);
        gd.setCornerRadius(r);
        gd.setStroke(borderPx, borderColor);
        return gd;
    }

    public static Drawable makeSheetSurface(Context ctx, int topRadiusDp) {
        ThemePalette pal = resolvePalette(ctx);
        float r = dp(ctx, topRadiusDp);
        int borderPx = Math.max(1, dp(ctx, 1));
        float[] outer = new float[]{r, r, r, r, 0, 0, 0, 0};

        GradientDrawable rim = new GradientDrawable();
        rim.setColor(pal.dark ? 0x24FFFFFF : 0x1A0F172A);
        rim.setCornerRadii(outer);

        float ri = Math.max(0, r - borderPx);
        GradientDrawable body = new GradientDrawable();
        body.setColor(pal.dark ? withAlpha(pal.surface, 0xFA) : 0xFFFFFFFF);
        body.setCornerRadii(new float[]{ri, ri, ri, ri, 0, 0, 0, 0});

        LayerDrawable ld = new LayerDrawable(new Drawable[]{rim, body});
        ld.setLayerInset(1, borderPx, borderPx, borderPx, 0);
        return ld;
    }

    public static Drawable makeSubSurface(Context ctx, int radiusDp) {
        ThemePalette pal = resolvePalette(ctx);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(pal.oled ? 0xFF14171F : (pal.dark ? 0xFF1B202C : 0xFFF1F4F9));
        gd.setStroke(Math.max(1, dp(ctx, 1)), pal.dark ? 0x14FFFFFF : 0x120F172A);
        gd.setCornerRadius(dp(ctx, radiusDp));
        return gd;
    }

    public static Drawable makeTintedGlassPill(Context ctx, int radiusDp) {
        ThemePalette pal = resolvePalette(ctx);
        int r = dp(ctx, radiusDp);

        GradientDrawable fill = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{pal.accent, blendColors(pal.accent, pal.accentDeep, 0.35f)}
        );
        fill.setCornerRadius(r);
        fill.setStroke(Math.max(1, dp(ctx, 1)), withAlpha(pal.accentBright, pal.dark ? 0x55 : 0x33));
        return wrapRipple(ctx, fill, r);
    }

    public static Drawable makeClearGlassPill(Context ctx, int radiusDp) {
        ThemePalette pal = resolvePalette(ctx);
        int r = dp(ctx, radiusDp);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(pal.oled ? 0xFF161922 : (pal.dark ? 0xFF1F2533 : 0xFFF1F4F9));
        fill.setStroke(Math.max(1, dp(ctx, 1)), pal.dark ? 0x1FFFFFFF : 0x1A0F172A);
        fill.setCornerRadius(r);
        return wrapRipple(ctx, fill, r);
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
        int rippleColor = isDark(ctx) ? 0x2EFFFFFF : 0x1A0F172A;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    public static void styleGlassSwitch(Context ctx, Switch sw, boolean dark) {
        ThemePalette pal = resolvePalette(ctx);
        int trackW = dp(ctx, 48);
        int trackH = dp(ctx, 28);
        int thumbD = dp(ctx, 22);
        int inset = dp(ctx, 3);

        GradientDrawable trackOn = new GradientDrawable();
        trackOn.setColor(pal.accent);
        trackOn.setCornerRadius(trackH / 2f);
        trackOn.setStroke(Math.max(1, dp(ctx, 1)), withAlpha(pal.accentBright, 0x44));
        trackOn.setSize(trackW, trackH);

        GradientDrawable trackOff = new GradientDrawable();
        trackOff.setColor(dark ? 0xFF282F3E : 0xFFCBD5E1);
        trackOff.setCornerRadius(trackH / 2f);
        trackOff.setStroke(Math.max(1, dp(ctx, 1)), dark ? 0x1AFFFFFF : 0x220F172A);
        trackOff.setSize(trackW, trackH);

        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, trackOn);
        track.addState(new int[]{}, trackOff);

        GradientDrawable thumbShape = new GradientDrawable();
        thumbShape.setColor(0xFFFFFFFF);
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
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(85).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(200)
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

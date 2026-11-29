/*
 * T04 新增：深浅色外观的保存、应用与切换动画。
 */

package com.example.android.notepad;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Region;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.LocaleList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.SeekBar;
import android.widget.Switch;

import java.util.Locale;

/**
 * 管理应用内的深浅色外观。
 *
 * 外观不引入 AppCompat：各 Activity 在 attachBaseContext 中把 uiMode 的夜间位覆盖为用户选择，
 * 系统随后自动选用 values-night、drawable-night 中的资源，布局和图形只需引用同名颜色。
 * 选择保存在 SharedPreferences 中，默认跟随系统。
 */
final class ThemeHelper {

    // 外观选择的保存位置与三种取值。
    private static final String PREFS_NAME = "appearance";
    private static final String KEY_MODE = "theme_mode";
    // 纸张样式独立于昼夜模式，切换主题时沿用同一种纸张。
    private static final String KEY_WARM_PAPER = "warm_paper";
    // 应用内语言偏好，独立于系统语言设置。
    private static final String KEY_LANGUAGE = "app_language";
    // T21 主题强调色偏好：默认星雨青绿（celadon），支持六套文化配色一键切换。
    static final String KEY_ACCENT = "theme_accent";
    static final int MODE_SYSTEM = 0;
    static final int MODE_LIGHT = 1;
    static final int MODE_DARK = 2;
    static final String LANG_SYSTEM = "system";
    static final String LANG_ZH = "zh";
    static final String LANG_EN = "en";
    static final String LANG_JA = "ja";
    static final String ACCENT_CRIMSON = "crimson";
    static final String ACCENT_CELADON = "celadon";
    static final String ACCENT_OCHRE = "ochre";
    static final String ACCENT_SLATE = "slate";
    static final String ACCENT_LOTUS = "lotus";
    static final String ACCENT_JACARANDA = "jacaranda";
    static final String[] ACCENT_KEYS = {
            ACCENT_CRIMSON, ACCENT_CELADON, ACCENT_OCHRE,
            ACCENT_SLATE, ACCENT_LOTUS, ACCENT_JACARANDA
    };

    // 切换外观前截下的旧界面及揭示动画圆心，供重建后的 Activity 播放过渡动画。
    private static Bitmap sRevealBitmap;
    private static float sRevealX;
    private static float sRevealY;

    private ThemeHelper() {
    }

    static int getMode(Context context) {
        return prefs(context).getInt(KEY_MODE, MODE_SYSTEM);
    }

    static void setMode(Context context, int mode) {
        // 重建 Activity 时会从同一个内存中的偏好对象读取，apply 足以保证立即可见。
        prefs(context).edit().putInt(KEY_MODE, mode).apply();
    }

    /** 所有笔记共用纸张选择，首次打开使用白纸。 */
    static boolean usesWarmPaper(Context context) {
        String paper = prefs(context).getString(EditorStylePrefs.KEY_PAPER_STYLE, null);
        if (paper != null) {
            return EditorStylePrefs.PAPER_WARM.equals(paper);
        }
        return prefs(context).getBoolean(KEY_WARM_PAPER, false);
    }

    static void setWarmPaper(Context context, boolean warm) {
        prefs(context).edit()
                .putBoolean(KEY_WARM_PAPER, warm)
                .putString(EditorStylePrefs.KEY_PAPER_STYLE,
                        warm ? EditorStylePrefs.PAPER_WARM : EditorStylePrefs.PAPER_WHITE)
                .apply();
    }

    /** 读取当前语言设置。还没选过语言时用简体中文，不跟着英文系统走。 */
    static String getLanguage(Context context) {
        return prefs(context).getString(KEY_LANGUAGE, LANG_ZH);
    }

    /** 保存用户选择的语言编码（system / zh / en / ja）。 */
    static void setLanguage(Context context, String language) {
        String normalized = language == null ? LANG_SYSTEM : language;
        prefs(context).edit().putString(KEY_LANGUAGE, normalized).apply();
    }

    /** 根据语言编码返回对应 Locale；跟随系统时返回当前资源配置中的首选 Locale。 */
    @SuppressWarnings("deprecation")
    static Locale resolveLocale(Context context) {
        String code = getLanguage(context);
        Locale explicit = localeForCode(code);
        if (explicit != null) {
            return explicit;
        }
        Configuration config = context.getResources().getConfiguration();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !config.getLocales().isEmpty()) {
            return config.getLocales().get(0);
        }
        return config.locale != null ? config.locale : Locale.getDefault();
    }

    static Locale localeForCode(String code) {
        if (LANG_ZH.equals(code)) {
            return Locale.SIMPLIFIED_CHINESE;
        } else if (LANG_EN.equals(code)) {
            return Locale.US;
        } else if (LANG_JA.equals(code)) {
            return Locale.JAPAN;
        }
        return null;
    }

    /**
     * 在 Activity.attachBaseContext 中调用。将深浅色 uiMode 与应用内语言 Locale 合并到同一次
     * Configuration 覆盖中，避免多次调用冲突并保持 fontScale 不覆盖系统字号。
     */
    @SuppressWarnings("deprecation")
    static void applyNightMode(Activity activity, Context base) {
        int mode = getMode(base);
        String language = getLanguage(base);
        Locale targetLocale = localeForCode(language);

        // 当跟随系统且系统首选语言为中文时，单列中文 Locale 防止多语言列表意外命中 values-en。
        if (targetLocale == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            Configuration baseConfig = base.getResources().getConfiguration();
            if (!baseConfig.getLocales().isEmpty()) {
                Locale primary = baseConfig.getLocales().get(0);
                if ("zh".equals(primary.getLanguage())) {
                    targetLocale = primary;
                }
            }
        }

        if (mode == MODE_SYSTEM && targetLocale == null) {
            return;
        }
        Configuration override = new Configuration();
        // API 25 及以下 new Configuration() 会把字号设为 1.0，置 0 表示不覆盖系统字号。
        override.fontScale = 0f;
        if (mode != MODE_SYSTEM) {
            int type = base.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_TYPE_MASK;
            int night = mode == MODE_DARK
                    ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO;
            override.uiMode = type | night;
        }
        if (targetLocale != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                override.setLocales(new LocaleList(targetLocale));
            } else {
                override.setLocale(targetLocale);
            }
            override.setLayoutDirection(targetLocale);
        }
        activity.applyOverrideConfiguration(override);
    }

    /** 当前上下文实际使用的是否为深色资源。 */
    static boolean isNight(Context context) {
        return (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /** 系统本身是否处于深色模式，用于“跟随系统”时判断切换后是否需要重建。 */
    static boolean isSystemNight(Context context) {
        return isNight(context.getApplicationContext());
    }

    /**
     * 设置系统栏。drawBehind 为 true 时内容延伸到状态栏和导航栏下方（列表页），
     * 否则系统栏使用页面底色（编辑器）。浅色模式下的深色图标由主题属性 windowLightStatusBar 提供。
     */
    @SuppressWarnings("deprecation")
    static void setupSystemBars(Activity activity, boolean drawBehind) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) {
            return;
        }
        Window window = activity.getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        boolean light = !isNight(activity);
        // API 23 前状态栏图标只能是白色，API 26 前导航栏图标只能是白色，浅色模式下需加半透明遮罩。
        int scrim = activity.getResources().getColor(R.color.np_bar_scrim);
        // 编辑器系统栏衔接纸面以外的底色，列表仍使用透明系统栏。
        int background = activity.getResources().getColor(R.color.np_editor_background);
        int statusColor;
        int navColor;
        if (drawBehind) {
            statusColor = light && Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    ? scrim : Color.TRANSPARENT;
            navColor = light && Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    ? scrim : Color.TRANSPARENT;
        } else {
            statusColor = light && Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    ? scrim : background;
            navColor = light && Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    ? scrim : background;
        }
        window.setStatusBarColor(statusColor);
        window.setNavigationBarColor(navColor);

        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        if (drawBehind) {
            flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        }
        if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        }
        if (light && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        decor.setSystemUiVisibility(flags);
        if (drawBehind && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 去掉系统为透明导航栏自动添加的白色遮罩，让极光背景延伸到底部。
            window.setNavigationBarContrastEnforced(false);
        }
    }

    /**
     * 切换外观前调用：截下当前窗口，记录揭示圆心（窗口坐标）。
     * 截图失败（如内存不足）时直接跳过动画，不影响切换本身。
     */
    static void captureForReveal(Activity activity, float centerX, float centerY) {
        releaseReveal();
        View decor = activity.getWindow().getDecorView();
        if (decor.getWidth() == 0 || decor.getHeight() == 0) {
            return;
        }
        try {
            Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(),
                    Bitmap.Config.ARGB_8888);
            decor.draw(new Canvas(bitmap));
            sRevealBitmap = bitmap;
            sRevealX = centerX;
            sRevealY = centerY;
        } catch (OutOfMemoryError e) {
            sRevealBitmap = null;
        }
    }

    /** 重建后是否有待播放的揭示动画。 */
    static boolean hasPendingReveal() {
        return sRevealBitmap != null;
    }

    /**
     * 在新 Activity 的 setContentView 之后调用：把旧界面截图盖在最上层，
     * 首帧绘制前开始从圆心向外“挖空”，新外观随圆形扩散逐渐显露。
     */
    static void playPendingReveal(Activity activity) {
        final Bitmap bitmap = sRevealBitmap;
        if (bitmap == null) {
            return;
        }
        sRevealBitmap = null;
        final ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        final RevealOverlay overlay = new RevealOverlay(activity, bitmap, sRevealX, sRevealY);
        decor.addView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        overlay.getViewTreeObserver().removeOnPreDrawListener(this);
                        overlay.start(decor);
                        return true;
                    }
                });
    }

    private static void releaseReveal() {
        if (sRevealBitmap != null) {
            sRevealBitmap.recycle();
            sRevealBitmap = null;
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 将未知或旧版键名规范为默认「星雨青绿」（celadon）。 */
    static String normalizeAccentKey(String key) {
        if (key != null) {
            for (String item : ACCENT_KEYS) {
                if (item.equals(key)) {
                    return item;
                }
            }
        }
        return ACCENT_CELADON;
    }

    static String getAccentKey(Context context) {
        return normalizeAccentKey(prefs(context).getString(KEY_ACCENT, ACCENT_CELADON));
    }

    static void setAccentKey(Context context, String key) {
        prefs(context).edit().putString(KEY_ACCENT, normalizeAccentKey(key)).apply();
    }

    /** 色卡预览圆点纯色（直观呈现六套配色的代表色泽）。 */
    static int accentSwatchColor(String key) {
        String normalized = normalizeAccentKey(key);
        if (ACCENT_CRIMSON.equals(normalized)) return 0xFFA42433;
        if (ACCENT_OCHRE.equals(normalized)) return 0xFFB6664B;
        if (ACCENT_SLATE.equals(normalized)) return 0xFF446B65;
        if (ACCENT_LOTUS.equals(normalized)) return 0xFFE28EA7;
        if (ACCENT_JACARANDA.equals(normalized)) return 0xFF8885D2;
        return 0xFF529A85;
    }

    static int accentLabelRes(String key) {
        String normalized = normalizeAccentKey(key);
        if (ACCENT_CRIMSON.equals(normalized)) return R.string.accent_crimson;
        if (ACCENT_OCHRE.equals(normalized)) return R.string.accent_ochre;
        if (ACCENT_SLATE.equals(normalized)) return R.string.accent_slate;
        if (ACCENT_LOTUS.equals(normalized)) return R.string.accent_lotus;
        if (ACCENT_JACARANDA.equals(normalized)) return R.string.accent_jacaranda;
        return R.string.accent_celadon;
    }

    /** 当前昼夜外观下的主强调色，用于新建按钮、选中高亮、激活标签与图标着色。 */
    static int accentColor(Context context) {
        String key = getAccentKey(context);
        boolean night = isNight(context);
        if (ACCENT_CRIMSON.equals(key)) return night ? 0xFFE06875 : 0xFFA42433;
        if (ACCENT_OCHRE.equals(key)) return night ? 0xFFE29072 : 0xFFB46347;
        if (ACCENT_SLATE.equals(key)) return night ? 0xFF7BAEA6 : 0xFF3F6862;
        if (ACCENT_LOTUS.equals(key)) return night ? 0xFFEDA2BA : 0xFFCF6F8E;
        if (ACCENT_JACARANDA.equals(key)) return night ? 0xFFAAA8EA : 0xFF7A77C7;
        return night ? 0xFF6CC4AC : 0xFF4A9580;
    }

    /** 用于数字胶囊、计数标签、次级按钮的深对比度同色系文字颜色。 */
    static int accentMarkColor(Context context) {
        String key = getAccentKey(context);
        boolean night = isNight(context);
        if (ACCENT_CRIMSON.equals(key)) return night ? 0xFFF49EA7 : 0xFF881B28;
        if (ACCENT_OCHRE.equals(key)) return night ? 0xFFF5B8A2 : 0xFF8E472F;
        if (ACCENT_SLATE.equals(key)) return night ? 0xFFA9D4CD : 0xFF2B4E49;
        if (ACCENT_LOTUS.equals(key)) return night ? 0xFFF8C6D6 : 0xFF9E4463;
        if (ACCENT_JACARANDA.equals(key)) return night ? 0xFFCECCF7 : 0xFF5552A3;
        return night ? 0xFF9BE0CC : 0xFF2F7562;
    }

    /** 实色强调按钮（FAB、确认按钮）上的高对比前景色。 */
    static int onAccentColor(Context context) {
        if (!isNight(context)) {
            return 0xFFFFFFFF;
        }
        String key = getAccentKey(context);
        if (ACCENT_CRIMSON.equals(key)) return 0xFF26070B;
        if (ACCENT_OCHRE.equals(key)) return 0xFF260F07;
        if (ACCENT_SLATE.equals(key)) return 0xFF091F1C;
        if (ACCENT_LOTUS.equals(key)) return 0xFF290B15;
        if (ACCENT_JACARANDA.equals(key)) return 0xFF121130;
        return 0xFF07241D;
    }

    static int accentSoftColor(Context context) {
        return withAlpha(accentColor(context), isNight(context) ? 0x29 : 0x24);
    }

    static int accentHighlightColor(Context context) {
        return withAlpha(accentColor(context), isNight(context) ? 0x52 : 0x42);
    }

    static int patternCrossColor(Context context) {
        return withAlpha(accentColor(context), isNight(context) ? 0x36 : 0x2E);
    }

    static int pinnedStrokeColor(Context context) {
        return withAlpha(accentColor(context), isNight(context) ? 0x4D : 0x40);
    }

    static int pinnedFillColor(Context context) {
        int base = context.getResources().getColor(R.color.np_glass);
        return blendColor(base, accentColor(context), isNight(context) ? 0.08f : 0.04f);
    }

    /** 在 Activity.onCreate 早期叠加当前强调色主题层，联动原生高亮、水波纹与焦点光标色。 */
    static void applyAccentOverlay(Activity activity) {
        String key = getAccentKey(activity);
        boolean night = isNight(activity);
        int overlayRes;
        if (ACCENT_CRIMSON.equals(key)) {
            overlayRes = night ? R.style.ThemeOverlay_NotePad_Accent_Dark_Crimson
                    : R.style.ThemeOverlay_NotePad_Accent_Crimson;
        } else if (ACCENT_OCHRE.equals(key)) {
            overlayRes = night ? R.style.ThemeOverlay_NotePad_Accent_Dark_Ochre
                    : R.style.ThemeOverlay_NotePad_Accent_Ochre;
        } else if (ACCENT_SLATE.equals(key)) {
            overlayRes = night ? R.style.ThemeOverlay_NotePad_Accent_Dark_Slate
                    : R.style.ThemeOverlay_NotePad_Accent_Slate;
        } else if (ACCENT_LOTUS.equals(key)) {
            overlayRes = night ? R.style.ThemeOverlay_NotePad_Accent_Dark_Lotus
                    : R.style.ThemeOverlay_NotePad_Accent_Lotus;
        } else if (ACCENT_JACARANDA.equals(key)) {
            overlayRes = night ? R.style.ThemeOverlay_NotePad_Accent_Dark_Jacaranda
                    : R.style.ThemeOverlay_NotePad_Accent_Jacaranda;
        } else {
            overlayRes = night ? R.style.ThemeOverlay_NotePad_Accent_Dark_Celadon
                    : R.style.ThemeOverlay_NotePad_Accent_Celadon;
        }
        activity.getTheme().applyStyle(overlayRes, true);
    }

    /** 动态构造悬浮新建按钮圆形背景（兼容 API 19），避免 XML drawable 中使用主题属性崩溃。 */
    static Drawable makeFabDrawable(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int accent = accentColor(context);
        int pressedColor = blendColor(accent, isNight(context) ? Color.WHITE : Color.BLACK, 0.14f);
        int strokePx = Math.max(1, Math.round(density));

        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.OVAL);
        normal.setColor(accent);
        normal.setStroke(strokePx, 0x33FFFFFF);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setShape(GradientDrawable.OVAL);
        pressed.setColor(pressedColor);
        pressed.setStroke(strokePx, 0x44FFFFFF);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, pressed);
        states.addState(new int[] {}, normal);
        return states;
    }

    /** 构造随主题强调色变化的圆角主操作按钮底色（含按压反馈）。 */
    static Drawable makeAccentPillDrawable(Context context, float radiusDp) {
        float density = context.getResources().getDisplayMetrics().density;
        int accent = accentColor(context);
        int pressedColor = blendColor(accent, isNight(context) ? Color.WHITE : Color.BLACK, 0.14f);

        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setCornerRadius(radiusDp * density);
        normal.setColor(accent);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setShape(GradientDrawable.RECTANGLE);
        pressed.setCornerRadius(radiusDp * density);
        pressed.setColor(pressedColor);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, pressed);
        states.addState(new int[] {}, normal);
        return states;
    }

    /** 构造浅色强调背景微胶囊（条数徽标、文档徽标、语言/云备份胶囊等）。 */
    static Drawable makeSoftBadgeDrawable(Context context, float radiusDp) {
        float density = context.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(radiusDp * density);
        bg.setColor(accentSoftColor(context));
        return bg;
    }

    /** 构造随主题强调色切换聚焦描边的首页搜索框背景。 */
    static Drawable makeSearchBoxDrawable(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        int fieldColor = context.getResources().getColor(R.color.np_field);
        int strokeNormal = context.getResources().getColor(R.color.np_glass_stroke);

        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(26f * density);
        focused.setColor(fieldColor);
        focused.setStroke(Math.max(1, Math.round(1.5f * density)), accentColor(context));

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(26f * density);
        normal.setColor(fieldColor);
        normal.setStroke(Math.max(1, Math.round(density)), strokeNormal);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] {}, normal);
        return states;
    }

    /** 构造带主题焦点描边的圆角输入框背景（用于改标题与 WebDAV 配置表单）。 */
    static Drawable makeFocusedFieldDrawable(Context context, float radiusDp) {
        float density = context.getResources().getDisplayMetrics().density;
        int fieldBg = context.getResources().getColor(R.color.np_glass);
        int strokeNormal = context.getResources().getColor(R.color.np_glass_stroke);

        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(radiusDp * density);
        focused.setColor(accentSoftColor(context));
        focused.setStroke(Math.max(1, Math.round(1.5f * density)), accentColor(context));

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(radiusDp * density);
        normal.setColor(fieldBg);
        normal.setStroke(Math.max(1, Math.round(density)), strokeNormal);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_focused }, focused);
        states.addState(new int[] {}, normal);
        return states;
    }

    /** 构造置顶卡片专属背景，微调卡片底色与描边随当前主题色统一呼应。 */
    static Drawable makePinnedCardDrawable(Context context) {
        float density = context.getResources().getDisplayMetrics().density;
        float radius = 22f * density;
        int strokePx = Math.max(1, Math.round(density));

        GradientDrawable pressed = new GradientDrawable();
        pressed.setCornerRadius(radius);
        pressed.setColor(context.getResources().getColor(R.color.np_glass_pressed));
        pressed.setStroke(strokePx, accentSoftColor(context));

        GradientDrawable normal = new GradientDrawable();
        normal.setCornerRadius(radius);
        normal.setColor(pinnedFillColor(context));
        normal.setStroke(strokePx, pinnedStrokeColor(context));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] { android.R.attr.state_pressed }, pressed);
        states.addState(new int[] {}, normal);
        return states;
    }

    /** 为样式面板中的开关轨道与字号/行距滑块动态应用当前主题强调色。 */
    static void tintSwitchAndSeekBar(Context context, Switch sw, SeekBar... seeks) {
        int accent = accentColor(context);
        float density = context.getResources().getDisplayMetrics().density;
        if (sw != null) {
            GradientDrawable onTrack = new GradientDrawable();
            onTrack.setShape(GradientDrawable.RECTANGLE);
            onTrack.setCornerRadius(14f * density);
            onTrack.setColor(accent);
            onTrack.setSize(Math.round(46f * density), Math.round(28f * density));

            GradientDrawable offTrack = new GradientDrawable();
            offTrack.setShape(GradientDrawable.RECTANGLE);
            offTrack.setCornerRadius(14f * density);
            offTrack.setColor(context.getResources().getColor(R.color.np_chip));
            offTrack.setSize(Math.round(46f * density), Math.round(28f * density));

            StateListDrawable track = new StateListDrawable();
            track.addState(new int[] { android.R.attr.state_checked }, onTrack);
            track.addState(new int[] {}, offTrack);
            sw.setTrackDrawable(track);
        }
        if (seeks != null) {
            for (SeekBar sb : seeks) {
                if (sb == null) {
                    continue;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    ColorStateList csl = ColorStateList.valueOf(accent);
                    sb.setProgressTintList(csl);
                    sb.setThumbTintList(csl);
                } else if (sb.getProgressDrawable() != null) {
                    sb.getProgressDrawable().setColorFilter(accent, PorterDuff.Mode.SRC_IN);
                }
            }
        }
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int blendColor(int base, int overlay, float ratio) {
        float clamped = Math.max(0f, Math.min(1f, ratio));
        int r = Math.round(Color.red(base) * (1f - clamped) + Color.red(overlay) * clamped);
        int g = Math.round(Color.green(base) * (1f - clamped) + Color.green(overlay) * clamped);
        int b = Math.round(Color.blue(base) * (1f - clamped) + Color.blue(overlay) * clamped);
        return Color.argb(Color.alpha(base), r, g, b);
    }

    /**
     * 统一配置贴底抽屉窗口：背景直接延伸至屏幕物理最底沿，避免全面屏手势导航栏处漏出底层内容，
     * 同时把系统栏底部插槽安全叠加到抽屉根布局下内边距，避免手势横条遮挡按钮。
     */
    static void setupBottomSheetWindow(Activity host, Dialog dialog, final View sheetRoot) {
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setWindowAnimations(R.style.NotePad_BottomSheetAnimation);
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        lp.gravity = Gravity.BOTTOM;
        lp.dimAmount = 0.32f;
        window.setAttributes(lp);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setNavigationBarColor(host.getResources().getColor(R.color.np_surface));
            if (!isNight(host) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                View decor = window.getDecorView();
                decor.setSystemUiVisibility(
                        decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Api30.setDecorFitsSystemWindows(window, false);
        }
        if (sheetRoot != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            final int baseBottom = sheetRoot.getPaddingBottom();
            sheetRoot.setOnApplyWindowInsetsListener((v, insets) -> {
                v.setPadding(v.getPaddingLeft(), v.getPaddingTop(),
                        v.getPaddingRight(), baseBottom + insets.getSystemWindowInsetBottom());
                return insets;
            });
        }
    }

    /**
     * 将居中圆角弹窗（删除确认、语言选择等）限制在舒适阅读宽度内，防止宽屏过宽或窄屏换行突兀。
     */
    static void constrainDialogWidth(Context context, Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        float density = context.getResources().getDisplayMetrics().density;
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        int maxW = Math.round(360 * density);
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.width = Math.min(maxW, Math.round(screenW * 0.88f));
        window.setAttributes(lp);
    }

    /** 隔离 API 30 才有的 Window.setDecorFitsSystemWindows，防止低版本系统类校验告警。 */
    private static final class Api30 {
        static void setDecorFitsSystemWindows(Window window, boolean decorFits) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(decorFits);
            }
        }
    }

    /**
     * 绘制旧界面截图，并在其中挖去一个不断扩大的圆。
     */
    private static final class RevealOverlay extends View {
        private final Bitmap mBitmap;
        private final float mCenterX;
        private final float mCenterY;
        private final Path mHole = new Path();
        private float mRadius;

        RevealOverlay(Context context, Bitmap bitmap, float centerX, float centerY) {
            super(context);
            mBitmap = bitmap;
            mCenterX = centerX;
            mCenterY = centerY;
        }

        void start(final ViewGroup parent) {
            // 半径需覆盖到离圆心最远的屏幕角。
            float dx = Math.max(mCenterX, getWidth() - mCenterX);
            float dy = Math.max(mCenterY, getHeight() - mCenterY);
            float maxRadius = (float) Math.hypot(dx, dy);
            ValueAnimator animator = ValueAnimator.ofFloat(0f, maxRadius);
            animator.setDuration(620);
            animator.setInterpolator(new DecelerateInterpolator(1.6f));
            animator.addUpdateListener(animation -> {
                mRadius = (float) animation.getAnimatedValue();
                invalidate();
            });
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    parent.removeView(RevealOverlay.this);
                    mBitmap.recycle();
                }
            });
            animator.start();
        }

        @Override
        @SuppressWarnings("deprecation")
        protected void onDraw(Canvas canvas) {
            if (mBitmap.isRecycled()) {
                return;
            }
            mHole.reset();
            mHole.addCircle(mCenterX, mCenterY, mRadius, Path.Direction.CW);
            canvas.save();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                canvas.clipOutPath(mHole);
            } else {
                canvas.clipPath(mHole, Region.Op.DIFFERENCE);
            }
            canvas.drawBitmap(mBitmap, 0, 0, null);
            canvas.restore();
        }
    }
}

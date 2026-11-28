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
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Region;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.LocaleList;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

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
    static final int MODE_SYSTEM = 0;
    static final int MODE_LIGHT = 1;
    static final int MODE_DARK = 2;
    static final String LANG_SYSTEM = "system";
    static final String LANG_ZH = "zh";
    static final String LANG_EN = "en";
    static final String LANG_JA = "ja";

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

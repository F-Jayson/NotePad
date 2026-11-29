package com.example.android.notepad;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;

/**
 * 统一管理编辑器的本机样式偏好（信纸材质、横线/格纹、字体、字号、墨色与行距）。
 * 所有键值仅存于本机 SharedPreferences，不触碰笔记数据库结构与修改时间。
 */
final class EditorStylePrefs {

    private static final String PREFS_NAME = "appearance";
    static final String KEY_PAPER_STYLE = "editor_paper_style";
    static final String KEY_RULE_STYLE = "editor_rule_style";
    // Markdown 模式独立记忆线格样式（默认无横线），避免代码块或放大标题被正文横线穿过。
    static final String KEY_MD_RULE_STYLE = "editor_md_rule_style";
    static final String KEY_FONT_FAMILY = "editor_font_family";
    static final String KEY_FONT_SIZE_SP = "editor_font_size_sp";
    static final String KEY_INK_COLOR = "editor_ink_color";
    static final String KEY_LINE_SPACING = "editor_line_spacing";
    // 旧的全局 Markdown 开关。编辑和列表已改为按笔记读取 markdown 列，此键不再影响界面。
    static final String KEY_MARKDOWN_ENABLED = "editor_markdown_enabled";

    // 六种信纸材质标识，默认沿用白纸并兼容旧版 warm_paper 键。
    static final String PAPER_WHITE = "white";
    static final String PAPER_WARM = "warm";
    static final String PAPER_SAGE = "sage";
    static final String PAPER_SKY = "sky";
    static final String PAPER_BLUSH = "blush";
    static final String PAPER_KRAFT = "kraft";

    static final String[] ALL_PAPERS = {
            PAPER_WHITE, PAPER_WARM, PAPER_SAGE, PAPER_SKY, PAPER_BLUSH, PAPER_KRAFT
    };

    // 八种文字底部横线与纸面格纹样式。
    static final String RULE_SOLID = "solid";
    static final String RULE_DASHED = "dashed";
    static final String RULE_DOTTED = "dotted";
    static final String RULE_DOUBLE = "double";
    static final String RULE_MARGIN = "margin";
    static final String RULE_GRID = "grid";
    static final String RULE_DOT_GRID = "dot_grid";
    static final String RULE_NONE = "none";

    static final String[] ALL_RULES = {
            RULE_SOLID, RULE_DASHED, RULE_DOTTED, RULE_DOUBLE,
            RULE_MARGIN, RULE_GRID, RULE_DOT_GRID, RULE_NONE
    };

    // 四种字体族：系统无衬线、经典衬线、等宽与轻盈细体。
    static final String FONT_SANS = "sans";
    static final String FONT_SERIF = "serif";
    static final String FONT_MONO = "mono";
    static final String FONT_LIGHT = "light";
    static final String[] ALL_FONTS = { FONT_SANS, FONT_SERIF, FONT_MONO, FONT_LIGHT };

    // 字号范围（sp），默认保持 18sp。
    static final int MIN_FONT_SIZE_SP = 14;
    static final int MAX_FONT_SIZE_SP = 24;
    static final int DEFAULT_FONT_SIZE_SP = 18;

    // 字体颜色：随信纸默认 + 6 种昼夜自适应护眼墨色。
    static final String INK_AUTO = "auto";
    static final String INK_CHARCOAL = "charcoal";
    static final String INK_NAVY = "navy";
    static final String INK_PINE = "pine";
    static final String INK_CARAMEL = "caramel";
    static final String INK_WINE = "wine";
    static final String INK_PLUM = "plum";
    static final String[] ALL_INKS = {
            INK_AUTO, INK_CHARCOAL, INK_NAVY, INK_PINE, INK_CARAMEL, INK_WINE, INK_PLUM
    };

    // 三档行距（对应 lineSpacingExtra 的 sp 值）。
    static final String SPACING_COMPACT = "compact";
    static final String SPACING_NORMAL = "normal";
    static final String SPACING_RELAXED = "relaxed";
    static final String[] ALL_SPACINGS = { SPACING_COMPACT, SPACING_NORMAL, SPACING_RELAXED };

    private EditorStylePrefs() {
    }

    static String getPaperStyle(Context context) {
        SharedPreferences sp = prefs(context);
        String saved = sp.getString(KEY_PAPER_STYLE, null);
        if (saved != null && isValidPaper(saved)) {
            return saved;
        }
        // 兼容 T05 旧版仅保存 warm_paper 的记录。
        return ThemeHelper.usesWarmPaper(context) ? PAPER_WARM : PAPER_WHITE;
    }

    static void setPaperStyle(Context context, String paper) {
        String normalized = isValidPaper(paper) ? paper : PAPER_WHITE;
        prefs(context).edit()
                .putString(KEY_PAPER_STYLE, normalized)
                .putBoolean("warm_paper", PAPER_WARM.equals(normalized))
                .apply();
    }

    static String getRuleStyle(Context context) {
        String saved = prefs(context).getString(KEY_RULE_STYLE, RULE_SOLID);
        return isValidRule(saved) ? saved : RULE_SOLID;
    }

    static void setRuleStyle(Context context, String rule) {
        String normalized = isValidRule(rule) ? rule : RULE_SOLID;
        prefs(context).edit().putString(KEY_RULE_STYLE, normalized).apply();
    }

    /** 读取开启 Markdown 时的线格样式，默认无横线以免多字号块级排版被横线穿插。 */
    static String getMarkdownRuleStyle(Context context) {
        String saved = prefs(context).getString(KEY_MD_RULE_STYLE, RULE_NONE);
        return isValidRule(saved) ? saved : RULE_NONE;
    }

    /** 保存开启 Markdown 时的独立线格样式，不覆盖普通纯文本笔记偏好。 */
    static void setMarkdownRuleStyle(Context context, String rule) {
        String normalized = isValidRule(rule) ? rule : RULE_NONE;
        prefs(context).edit().putString(KEY_MD_RULE_STYLE, normalized).apply();
    }

    /** 按笔记当前是否开启 Markdown 返回对应线格样式。 */
    static String getRuleStyleForMode(Context context, boolean markdownEnabled) {
        return markdownEnabled ? getMarkdownRuleStyle(context) : getRuleStyle(context);
    }

    /** 按笔记当前是否开启 Markdown 分别保存对应线格样式。 */
    static void setRuleStyleForMode(Context context, boolean markdownEnabled, String rule) {
        if (markdownEnabled) {
            setMarkdownRuleStyle(context, rule);
        } else {
            setRuleStyle(context, rule);
        }
    }

    static String getFontFamily(Context context) {
        String saved = prefs(context).getString(KEY_FONT_FAMILY, FONT_SANS);
        return isValidIn(saved, ALL_FONTS) ? saved : FONT_SANS;
    }

    static void setFontFamily(Context context, String font) {
        String normalized = isValidIn(font, ALL_FONTS) ? font : FONT_SANS;
        prefs(context).edit().putString(KEY_FONT_FAMILY, normalized).apply();
    }

    static int getFontSizeSp(Context context) {
        int saved = prefs(context).getInt(KEY_FONT_SIZE_SP, DEFAULT_FONT_SIZE_SP);
        return Math.max(MIN_FONT_SIZE_SP, Math.min(MAX_FONT_SIZE_SP, saved));
    }

    static void setFontSizeSp(Context context, int sizeSp) {
        int clamped = Math.max(MIN_FONT_SIZE_SP, Math.min(MAX_FONT_SIZE_SP, sizeSp));
        prefs(context).edit().putInt(KEY_FONT_SIZE_SP, clamped).apply();
    }

    static String getInkColor(Context context) {
        String saved = prefs(context).getString(KEY_INK_COLOR, INK_AUTO);
        return isValidIn(saved, ALL_INKS) ? saved : INK_AUTO;
    }

    static void setInkColor(Context context, String ink) {
        String normalized = isValidIn(ink, ALL_INKS) ? ink : INK_AUTO;
        prefs(context).edit().putString(KEY_INK_COLOR, normalized).apply();
    }

    static String getLineSpacing(Context context) {
        String saved = prefs(context).getString(KEY_LINE_SPACING, SPACING_NORMAL);
        return isValidIn(saved, ALL_SPACINGS) ? saved : SPACING_NORMAL;
    }

    static void setLineSpacing(Context context, String spacing) {
        String normalized = isValidIn(spacing, ALL_SPACINGS) ? spacing : SPACING_NORMAL;
        prefs(context).edit().putString(KEY_LINE_SPACING, normalized).apply();
    }

    /** 一键将本机纸张与排版样式全部恢复为出厂默认值，不影响笔记正文与 Markdown 列。 */
    static void resetToDefaults(Context context) {
        prefs(context).edit()
                .putString(KEY_PAPER_STYLE, PAPER_WHITE)
                .putBoolean("warm_paper", false)
                .putString(KEY_RULE_STYLE, RULE_SOLID)
                .putString(KEY_MD_RULE_STYLE, RULE_NONE)
                .putString(KEY_FONT_FAMILY, FONT_SANS)
                .putInt(KEY_FONT_SIZE_SP, DEFAULT_FONT_SIZE_SP)
                .putString(KEY_INK_COLOR, INK_AUTO)
                .putString(KEY_LINE_SPACING, SPACING_NORMAL)
                .apply();
    }

    /** 是否由用户手动开启了 Markdown 语法支持，默认关闭。 */
    static boolean isMarkdownEnabled(Context context) {
        return prefs(context).getBoolean(KEY_MARKDOWN_ENABLED, false);
    }

    static void setMarkdownEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_MARKDOWN_ENABLED, enabled).apply();
    }

    /** 将字体族键解析为 Android 原生 Typeface（兼容 API 19+）。 */
    static Typeface resolveTypeface(String font) {
        if (FONT_SERIF.equals(font)) return Typeface.SERIF;
        if (FONT_MONO.equals(font)) return Typeface.MONOSPACE;
        if (FONT_LIGHT.equals(font)) return Typeface.create("sans-serif-light", Typeface.NORMAL);
        return Typeface.SANS_SERIF;
    }

    static int fontLabelRes(String font) {
        if (FONT_SERIF.equals(font)) return R.string.font_serif;
        if (FONT_MONO.equals(font)) return R.string.font_mono;
        if (FONT_LIGHT.equals(font)) return R.string.font_light;
        return R.string.font_sans;
    }

    /** 解析最终文字墨色资源：选择“默认”时随当前信纸配色，否则按所选护眼色板取昼夜适配色。 */
    static int resolvedInkColorRes(String ink, String paper) {
        if (INK_CHARCOAL.equals(ink)) return R.color.np_ink_charcoal;
        if (INK_NAVY.equals(ink)) return R.color.np_ink_navy;
        if (INK_PINE.equals(ink)) return R.color.np_ink_pine;
        if (INK_CARAMEL.equals(ink)) return R.color.np_ink_caramel;
        if (INK_WINE.equals(ink)) return R.color.np_ink_wine;
        if (INK_PLUM.equals(ink)) return R.color.np_ink_plum;
        return paperInkRes(paper);
    }

    static int inkLabelRes(String ink) {
        if (INK_CHARCOAL.equals(ink)) return R.string.ink_charcoal;
        if (INK_NAVY.equals(ink)) return R.string.ink_navy;
        if (INK_PINE.equals(ink)) return R.string.ink_pine;
        if (INK_CARAMEL.equals(ink)) return R.string.ink_caramel;
        if (INK_WINE.equals(ink)) return R.string.ink_wine;
        if (INK_PLUM.equals(ink)) return R.string.ink_plum;
        return R.string.ink_auto;
    }

    static float lineSpacingExtraSp(String spacing) {
        if (SPACING_COMPACT.equals(spacing)) return 3f;
        if (SPACING_RELAXED.equals(spacing)) return 11f;
        return 6f;
    }

    static int spacingLabelRes(String spacing) {
        if (SPACING_COMPACT.equals(spacing)) return R.string.spacing_compact;
        if (SPACING_RELAXED.equals(spacing)) return R.string.spacing_relaxed;
        return R.string.spacing_normal;
    }

    /** 对应信纸的底色资源 ID。 */
    static int paperColorRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.color.np_paper_warm;
        if (PAPER_SAGE.equals(paper)) return R.color.np_paper_sage;
        if (PAPER_SKY.equals(paper)) return R.color.np_paper_sky;
        if (PAPER_BLUSH.equals(paper)) return R.color.np_paper_blush;
        if (PAPER_KRAFT.equals(paper)) return R.color.np_paper_kraft;
        return R.color.np_paper_white;
    }

    /** 对应信纸在编辑器外框与顶栏的低饱和呼应底色资源 ID，消除冷灰顶栏配暖纸的割裂感。 */
    static int paperOuterColorRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.color.np_paper_warm_outer;
        if (PAPER_SAGE.equals(paper)) return R.color.np_paper_sage_outer;
        if (PAPER_SKY.equals(paper)) return R.color.np_paper_sky_outer;
        if (PAPER_BLUSH.equals(paper)) return R.color.np_paper_blush_outer;
        if (PAPER_KRAFT.equals(paper)) return R.color.np_paper_kraft_outer;
        return R.color.np_paper_white_outer;
    }

    /** 对应信纸的默认墨色资源 ID。 */
    static int paperInkRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.color.np_paper_warm_ink;
        if (PAPER_SAGE.equals(paper)) return R.color.np_paper_sage_ink;
        if (PAPER_SKY.equals(paper)) return R.color.np_paper_sky_ink;
        if (PAPER_BLUSH.equals(paper)) return R.color.np_paper_blush_ink;
        if (PAPER_KRAFT.equals(paper)) return R.color.np_paper_kraft_ink;
        return R.color.np_editor_ink;
    }

    /** 对应信纸的横线/边框色资源 ID。 */
    static int paperLineRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.color.np_paper_warm_line;
        if (PAPER_SAGE.equals(paper)) return R.color.np_paper_sage_line;
        if (PAPER_SKY.equals(paper)) return R.color.np_paper_sky_line;
        if (PAPER_BLUSH.equals(paper)) return R.color.np_paper_blush_line;
        if (PAPER_KRAFT.equals(paper)) return R.color.np_paper_kraft_line;
        return R.color.np_editor_line;
    }

    /** 对应信纸的书签点缀色资源 ID。 */
    static int paperTabRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.color.np_paper_warm_tab;
        if (PAPER_SAGE.equals(paper)) return R.color.np_paper_sage_tab;
        if (PAPER_SKY.equals(paper)) return R.color.np_paper_sky_tab;
        if (PAPER_BLUSH.equals(paper)) return R.color.np_paper_blush_tab;
        if (PAPER_KRAFT.equals(paper)) return R.color.np_paper_kraft_tab;
        return R.color.np_paper_white_tab;
    }

    /** 对应信纸的名称文案资源 ID。 */
    static int paperLabelRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.string.paper_warm;
        if (PAPER_SAGE.equals(paper)) return R.string.paper_sage;
        if (PAPER_SKY.equals(paper)) return R.string.paper_sky;
        if (PAPER_BLUSH.equals(paper)) return R.string.paper_blush;
        if (PAPER_KRAFT.equals(paper)) return R.string.paper_kraft;
        return R.string.paper_white;
    }

    /** 对应横线/格纹样式的名称文案资源 ID。 */
    static int ruleLabelRes(String rule) {
        if (RULE_DASHED.equals(rule)) return R.string.rule_dashed;
        if (RULE_DOTTED.equals(rule)) return R.string.rule_dotted;
        if (RULE_DOUBLE.equals(rule)) return R.string.rule_double;
        if (RULE_MARGIN.equals(rule)) return R.string.rule_margin;
        if (RULE_GRID.equals(rule)) return R.string.rule_grid;
        if (RULE_DOT_GRID.equals(rule)) return R.string.rule_dot_grid;
        if (RULE_NONE.equals(rule)) return R.string.rule_none;
        return R.string.rule_solid;
    }

    private static boolean isValidPaper(String value) {
        return isValidIn(value, ALL_PAPERS);
    }

    private static boolean isValidRule(String value) {
        return isValidIn(value, ALL_RULES);
    }

    private static boolean isValidIn(String value, String[] allowed) {
        if (value == null) return false;
        for (String item : allowed) {
            if (item.equals(value)) return true;
        }
        return false;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}

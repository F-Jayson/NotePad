package com.example.android.notepad;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 统一管理编辑器的本机样式偏好（信纸材质、横线/格纹样式及后续排版参数）。
 * 所有键值仅存于本机 SharedPreferences，不触碰笔记数据库结构与修改时间。
 */
final class EditorStylePrefs {

    private static final String PREFS_NAME = "appearance";
    static final String KEY_PAPER_STYLE = "editor_paper_style";
    static final String KEY_RULE_STYLE = "editor_rule_style";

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

    /** 对应信纸的底色资源 ID。 */
    static int paperColorRes(String paper) {
        if (PAPER_WARM.equals(paper)) return R.color.np_paper_warm;
        if (PAPER_SAGE.equals(paper)) return R.color.np_paper_sage;
        if (PAPER_SKY.equals(paper)) return R.color.np_paper_sky;
        if (PAPER_BLUSH.equals(paper)) return R.color.np_paper_blush;
        if (PAPER_KRAFT.equals(paper)) return R.color.np_paper_kraft;
        return R.color.np_paper_white;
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
        for (String item : ALL_PAPERS) {
            if (item.equals(value)) return true;
        }
        return false;
    }

    private static boolean isValidRule(String value) {
        for (String item : ALL_RULES) {
            if (item.equals(value)) return true;
        }
        return false;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}

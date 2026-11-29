package com.example.android.notepad;

import android.content.Context;
import android.text.format.DateFormat;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 按当前应用语言动态格式化封面日期与笔记最后修改时间。
 * 兼容 API 19+，并正确处理跨年“昨天”边界。
 */
final class LocaleDateFormatter {

    private LocaleDateFormatter() {
    }

    /** 格式化首页顶部封面日期，随语言切换呈现本地惯用顺序与星期写法。 */
    static String formatHeaderDate(Calendar now, Locale locale) {
        Locale safeLocale = locale != null ? locale : Locale.getDefault();
        String lang = safeLocale.getLanguage();
        String pattern;
        if ("zh".equals(lang)) {
            pattern = "M月d日 · EEEE";
        } else if ("ja".equals(lang)) {
            pattern = "M月d日（E）";
        } else {
            pattern = DateFormat.getBestDateTimePattern(safeLocale, "EEEMMMd");
        }
        return formatWithPattern(now.getTime(), pattern, safeLocale, now);
    }

    /**
     * 插入到正文里的绝对时间。中文和日文用 24 小时的年月日时刻，其他语言用该区域的日期和时刻。
     */
    static String formatInsertedTimestamp(Context context) {
        Locale locale = ThemeHelper.resolveLocale(context);
        Locale safeLocale = locale != null ? locale : Locale.getDefault();
        Calendar now = Calendar.getInstance();
        String lang = safeLocale.getLanguage();
        String pattern = "zh".equals(lang) || "ja".equals(lang)
                ? "yyyy-MM-dd HH:mm"
                : DateFormat.getBestDateTimePattern(safeLocale, "yMMMdjm");
        return formatWithPattern(now.getTime(), pattern, safeLocale, now);
    }

    /** 使用当前 Activity 的语言资源格式化笔记修改时间。 */
    static String formatModified(Context context, long millis) {
        Locale locale = ThemeHelper.resolveLocale(context);
        Calendar now = Calendar.getInstance();
        return formatModified(
                millis,
                now,
                locale,
                context.getString(R.string.time_today),
                context.getString(R.string.time_yesterday));
    }

    /**
     * 按给定当前时刻、语言与相对日期模板格式化修改时间，供界面与自动化测试共用。
     */
    static String formatModified(
            long millis,
            Calendar now,
            Locale locale,
            String todayFormat,
            String yesterdayFormat) {
        Locale safeLocale = locale != null ? locale : Locale.getDefault();
        String lang = safeLocale.getLanguage();
        Calendar time = (Calendar) now.clone();
        time.setTimeInMillis(millis);

        // 中文与日文保持 24 小时制，英文等采用区域习惯的 12 小时制（含 AM/PM）。
        boolean cjk = "zh".equals(lang) || "ja".equals(lang);
        String clockPattern = cjk
                ? "HH:mm"
                : DateFormat.getBestDateTimePattern(safeLocale, "jm");
        String clock = formatWithPattern(time.getTime(), clockPattern, safeLocale, now);

        if (isSameDay(time, now)) {
            return String.format(safeLocale, todayFormat, clock);
        }
        Calendar yesterday = (Calendar) now.clone();
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        if (isSameDay(time, yesterday)) {
            return String.format(safeLocale, yesterdayFormat, clock);
        }

        if (time.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            if (cjk) {
                return formatWithPattern(time.getTime(), "M月d日 HH:mm", safeLocale, now);
            }
            String datePattern = DateFormat.getBestDateTimePattern(safeLocale, "MMMd");
            return formatWithPattern(time.getTime(), datePattern, safeLocale, now) + ", " + clock;
        }

        if (cjk) {
            return formatWithPattern(time.getTime(), "yyyy年M月d日 HH:mm", safeLocale, now);
        }
        String fullDatePattern = DateFormat.getBestDateTimePattern(safeLocale, "yMMMd");
        return formatWithPattern(time.getTime(), fullDatePattern, safeLocale, now) + ", " + clock;
    }

    private static boolean isSameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    private static String formatWithPattern(Date date, String pattern, Locale locale, Calendar tzSource) {
        SimpleDateFormat sdf = new SimpleDateFormat(pattern, locale);
        sdf.setTimeZone(tzSource.getTimeZone());
        return sdf.format(date);
    }
}

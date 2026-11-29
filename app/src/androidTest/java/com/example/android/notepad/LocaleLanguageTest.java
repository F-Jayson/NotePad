package com.example.android.notepad;

import android.content.Context;
import android.test.ActivityInstrumentationTestCase2;
import android.widget.EditText;
import android.widget.TextView;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/** 验证 T11 多语言偏好切换、界面文案生效及封面日期/修改时间格式联动。 */
public class LocaleLanguageTest extends ActivityInstrumentationTestCase2<NotesList> {
    private Context targetContext;
    private String previousLanguage;

    public LocaleLanguageTest() {
        super(NotesList.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        previousLanguage = ThemeHelper.getLanguage(targetContext);
    }

    /** 校验中文、英文与日文下的封面日期与当天/昨天/当年/跨年时间格式。 */
    public void testLocalizedDateAndTimeFormats() {
        Calendar now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        now.set(2026, Calendar.NOVEMBER, 23, 18, 30, 0);
        now.set(Calendar.MILLISECOND, 0);

        String zhHeader = LocaleDateFormatter.formatHeaderDate(now, Locale.SIMPLIFIED_CHINESE);
        String enHeader = LocaleDateFormatter.formatHeaderDate(now, Locale.US);
        String jaHeader = LocaleDateFormatter.formatHeaderDate(now, Locale.JAPAN);
        assertTrue("中文封面应含月日与星期: " + zhHeader, zhHeader.contains("11月23日") && zhHeader.contains("星期一"));
        assertTrue("英文封面应含英文月份与日期: " + enHeader, enHeader.contains("Nov") && enHeader.contains("23"));
        assertTrue("日文封面应含月日与括号星期: " + jaHeader, jaHeader.contains("11月23日") && jaHeader.contains("月"));

        // 当天
        Calendar today = (Calendar) now.clone();
        today.set(Calendar.HOUR_OF_DAY, 14);
        today.set(Calendar.MINUTE, 5);
        assertEquals("今天 14:05", LocaleDateFormatter.formatModified(
                today.getTimeInMillis(), now, Locale.SIMPLIFIED_CHINESE, "今天 %1$s", "昨天 %1$s"));
        String enToday = LocaleDateFormatter.formatModified(
                today.getTimeInMillis(), now, Locale.US, "Today, %1$s", "Yesterday, %1$s");
        assertTrue("英文当天应含 Today 与 PM: " + enToday, enToday.startsWith("Today, ") && enToday.contains("2:05"));
        assertEquals("今日 14:05", LocaleDateFormatter.formatModified(
                today.getTimeInMillis(), now, Locale.JAPAN, "今日 %1$s", "昨日 %1$s"));

        // 跨年“昨天”：1月1日查看上年12月31日
        Calendar jan1 = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        jan1.set(2026, Calendar.JANUARY, 1, 9, 0, 0);
        Calendar dec31 = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai"));
        dec31.set(2025, Calendar.DECEMBER, 31, 22, 15, 0);
        assertEquals("昨天 22:15", LocaleDateFormatter.formatModified(
                dec31.getTimeInMillis(), jan1, Locale.SIMPLIFIED_CHINESE, "今天 %1$s", "昨天 %1$s"));

        // 当年较早日期与跨年日期
        Calendar earlier = (Calendar) now.clone();
        earlier.set(2026, Calendar.MAY, 6, 8, 20, 0);
        assertEquals("5月6日 08:20", LocaleDateFormatter.formatModified(
                earlier.getTimeInMillis(), now, Locale.SIMPLIFIED_CHINESE, "今天 %1$s", "昨天 %1$s"));
        String enEarlier = LocaleDateFormatter.formatModified(
                earlier.getTimeInMillis(), now, Locale.US, "Today, %1$s", "Yesterday, %1$s");
        assertTrue("英文当年日期应含 May 与 6: " + enEarlier, enEarlier.contains("May") && enEarlier.contains("6"));

        Calendar lastYear = (Calendar) now.clone();
        lastYear.set(2025, Calendar.OCTOBER, 1, 9, 5, 0);
        assertEquals("2025年10月1日 09:05", LocaleDateFormatter.formatModified(
                lastYear.getTimeInMillis(), now, Locale.SIMPLIFIED_CHINESE, "今天 %1$s", "昨天 %1$s"));
        String enLastYear = LocaleDateFormatter.formatModified(
                lastYear.getTimeInMillis(), now, Locale.US, "Today, %1$s", "Yesterday, %1$s");
        assertTrue("英文跨年日期应含 Oct 与 2025: " + enLastYear, enLastYear.contains("Oct") && enLastYear.contains("2025"));
    }

    /** 切换为英文后启动列表页，应直接加载英文搜索提示与英文封面日期。 */
    public void testEnglishLanguageAppliesToNotesList() throws Throwable {
        ThemeHelper.setLanguage(targetContext, ThemeHelper.LANG_EN);
        NotesList activity = getActivity();
        runTestOnUiThread(() -> {
            EditText search = activity.findViewById(R.id.search_input);
            TextView headerDate = activity.findViewById(R.id.header_date);
            assertEquals("Search titles or notes", search.getHint().toString());
            assertFalse("英文封面不应包含中文“月”字", headerDate.getText().toString().contains("月"));
        });
    }

    /** 切换为日文后启动列表页，应加载日文搜索提示与日文封面日期。 */
    public void testJapaneseLanguageAppliesToNotesList() throws Throwable {
        ThemeHelper.setLanguage(targetContext, ThemeHelper.LANG_JA);
        NotesList activity = getActivity();
        runTestOnUiThread(() -> {
            EditText search = activity.findViewById(R.id.search_input);
            TextView headerDate = activity.findViewById(R.id.header_date);
            assertEquals("タイトルまたは本文を検索", search.getHint().toString());
            assertTrue("日文封面应含全角括号星期", headerDate.getText().toString().contains("（"));
        });
    }

    @Override
    protected void tearDown() throws Exception {
        Context context = targetContext;
        String restore = previousLanguage;
        try {
            super.tearDown();
        } finally {
            if (context != null) {
                ThemeHelper.setLanguage(context, restore);
            }
        }
    }
}

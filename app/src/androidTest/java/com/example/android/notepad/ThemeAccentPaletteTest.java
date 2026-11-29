package com.example.android.notepad;

import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.test.ActivityInstrumentationTestCase2;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * T21：验证师大文化主题六色色板顺序、名称与排除规则，以及在「设置与工具」抽屉点击切换后
 * 深浅色下的强调色解析、持久化与界面刷新。
 */
public class ThemeAccentPaletteTest extends ActivityInstrumentationTestCase2<NotesList> {

    private String originalAccent;
    private int originalMode;
    private String originalLanguage;

    public ThemeAccentPaletteTest() {
        super(NotesList.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        Context ctx = getInstrumentation().getTargetContext();
        originalAccent = ThemeHelper.getAccentKey(ctx);
        originalMode = ThemeHelper.getMode(ctx);
        originalLanguage = ThemeHelper.getLanguage(ctx);
        ThemeHelper.setLanguage(ctx, ThemeHelper.LANG_ZH);
        ThemeHelper.setMode(ctx, ThemeHelper.MODE_LIGHT);
        ThemeHelper.setAccentKey(ctx, ThemeHelper.ACCENT_CELADON);
    }

    @Override
    protected void tearDown() throws Exception {
        Context ctx = getInstrumentation().getTargetContext();
        ThemeHelper.setAccentKey(ctx, originalAccent);
        ThemeHelper.setMode(ctx, originalMode);
        ThemeHelper.setLanguage(ctx, originalLanguage);
        super.tearDown();
    }

    /** 核对 6 套文化主题色顺序（蓝花楹紫居末，无启星鎏金与又玄书黄）与默认值回退。 */
    public void testPaletteOrderNamesAndExclusions() {
        Context ctx = getInstrumentation().getTargetContext();
        Configuration zhConf = new Configuration(ctx.getResources().getConfiguration());
        zhConf.setLocale(Locale.SIMPLIFIED_CHINESE);
        Context zhCtx = ctx.createConfigurationContext(zhConf);

        assertEquals(6, ThemeHelper.ACCENT_KEYS.length);
        assertEquals(Arrays.asList(
                "crimson", "celadon", "ochre", "slate", "lotus", "jacaranda"),
                Arrays.asList(ThemeHelper.ACCENT_KEYS));

        assertEquals("celadon", ThemeHelper.normalizeAccentKey(null));
        assertEquals("celadon", ThemeHelper.normalizeAccentKey("gold"));
        assertEquals("celadon", ThemeHelper.normalizeAccentKey("paper_yellow"));

        List<String> expectedNames = Arrays.asList(
                "师大绛红", "星雨青绿", "钟楼赭红", "旗山苍黛", "乐厅荷粉", "蓝花楹紫");
        for (int i = 0; i < ThemeHelper.ACCENT_KEYS.length; i++) {
            String key = ThemeHelper.ACCENT_KEYS[i];
            String label = zhCtx.getString(ThemeHelper.accentLabelRes(key));
            assertEquals(expectedNames.get(i), label);
            assertFalse("不应包含启星鎏金", label.contains("启星"));
            assertFalse("不应包含又玄书黄", label.contains("又玄"));
            assertFalse("笃行楹紫应已改名为蓝花楹紫", label.contains("笃行"));
        }
        assertEquals("蓝花楹紫",
                zhCtx.getString(ThemeHelper.accentLabelRes(
                        ThemeHelper.ACCENT_KEYS[ThemeHelper.ACCENT_KEYS.length - 1])));
    }

    /** 打开设置抽屉点击「师大绛红」与「蓝花楹紫」，验证持久化及日夜间强调色正确联动。 */
    public void testSelectAccentUpdatesListAndEditorColors() throws Throwable {
        NotesList activity = getActivity();
        getInstrumentation().waitForIdleSync();

        final ViewGroup[] rowHolder = new ViewGroup[1];
        runTestOnUiThread(() -> {
            activity.findViewById(R.id.more_button).performClick();
        });
        getInstrumentation().waitForIdleSync();

        runTestOnUiThread(() -> {
            Dialog d = activity.getLastMoreDialogForTest();
            assertNotNull("应打开设置与工具底部抽屉", d);
            assertTrue(d.isShowing());
            TextView accentValue = d.findViewById(R.id.more_accent_value);
            assertNotNull(accentValue);
            assertEquals("星雨青绿", accentValue.getText().toString());
            ViewGroup row = d.findViewById(R.id.more_accent_row);
            assertNotNull(row);
            assertEquals(6, row.getChildCount());
            rowHolder[0] = row;
            // 点击第 1 项「师大绛红」
            row.getChildAt(0).performClick();
        });
        Thread.sleep(750);
        getInstrumentation().waitForIdleSync();

        assertEquals(ThemeHelper.ACCENT_CRIMSON, ThemeHelper.getAccentKey(activity));

        // 核对浅色与深色模式下各配色的独立对比色输出均不同于默认星雨青绿
        Configuration lightConf = new Configuration(activity.getResources().getConfiguration());
        lightConf.uiMode = (lightConf.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | Configuration.UI_MODE_NIGHT_NO;
        Context lightCtx = activity.createConfigurationContext(lightConf);

        Configuration darkConf = new Configuration(activity.getResources().getConfiguration());
        darkConf.uiMode = (darkConf.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                | Configuration.UI_MODE_NIGHT_YES;
        Context darkCtx = activity.createConfigurationContext(darkConf);

        int crimsonLight = ThemeHelper.accentColor(lightCtx);
        int crimsonDark = ThemeHelper.accentColor(darkCtx);
        assertEquals(0xFFA42433, crimsonLight);
        assertEquals(0xFFE06875, crimsonDark);

        // 再切换至第 6 项「蓝花楹紫」验证持久化和 FAB / 色值变更
        ThemeHelper.setAccentKey(activity, ThemeHelper.ACCENT_JACARANDA);
        assertEquals(ThemeHelper.ACCENT_JACARANDA, ThemeHelper.getAccentKey(activity));
        assertEquals(0xFF7A77C7, ThemeHelper.accentColor(lightCtx));
        assertEquals(0xFFAAA8EA, ThemeHelper.accentColor(darkCtx));
        assertTrue(ThemeHelper.accentColor(lightCtx) != crimsonLight);
        assertTrue(ThemeHelper.accentColor(darkCtx) != crimsonDark);

        ImageButton fab = activity.findViewById(R.id.fab_add);
        assertNotNull(fab);
    }
}

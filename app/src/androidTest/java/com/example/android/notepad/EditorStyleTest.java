package com.example.android.notepad;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.test.ActivityInstrumentationTestCase2;
import android.text.Editable;
import android.widget.EditText;
import android.widget.TextView;

/** 验证 T12/T13 信纸材质、横线/格纹、字体、字号、墨色与行距的持久化、实时保态与不推进修改时间。 */
public class EditorStyleTest extends ActivityInstrumentationTestCase2<NoteEditor> {
    private Context targetContext;
    private Uri testNote;
    private String prevPaper;
    private String prevRule;
    private String prevMdRule;
    private String prevFont;
    private int prevSize;
    private String prevInk;
    private String prevSpacing;

    public EditorStyleTest() {
        super(NoteEditor.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        prevPaper = EditorStylePrefs.getPaperStyle(targetContext);
        prevRule = EditorStylePrefs.getRuleStyle(targetContext);
        prevMdRule = EditorStylePrefs.getMarkdownRuleStyle(targetContext);
        prevFont = EditorStylePrefs.getFontFamily(targetContext);
        prevSize = EditorStylePrefs.getFontSizeSp(targetContext);
        prevInk = EditorStylePrefs.getInkColor(targetContext);
        prevSpacing = EditorStylePrefs.getLineSpacing(targetContext);
    }

    /** 校验 6 种信纸与 8 种横线样式均能读写，非法值安全回退默认项。 */
    public void testPaperAndRulePrefsPersistence() {
        for (String paper : EditorStylePrefs.ALL_PAPERS) {
            EditorStylePrefs.setPaperStyle(targetContext, paper);
            assertEquals(paper, EditorStylePrefs.getPaperStyle(targetContext));
        }
        EditorStylePrefs.setPaperStyle(targetContext, "unknown_paper");
        assertEquals(EditorStylePrefs.PAPER_WHITE, EditorStylePrefs.getPaperStyle(targetContext));

        for (String rule : EditorStylePrefs.ALL_RULES) {
            EditorStylePrefs.setRuleStyle(targetContext, rule);
            assertEquals(rule, EditorStylePrefs.getRuleStyle(targetContext));
        }
        EditorStylePrefs.setRuleStyle(targetContext, "unknown_rule");
        assertEquals(EditorStylePrefs.RULE_SOLID, EditorStylePrefs.getRuleStyle(targetContext));

        // 恢复默认后普通模式保持细实线、Markdown 模式默认无横线，且二者互不覆盖。
        EditorStylePrefs.resetToDefaults(targetContext);
        assertEquals(EditorStylePrefs.RULE_SOLID,
                EditorStylePrefs.getRuleStyleForMode(targetContext, false));
        assertEquals(EditorStylePrefs.RULE_NONE,
                EditorStylePrefs.getRuleStyleForMode(targetContext, true));
        EditorStylePrefs.setRuleStyleForMode(targetContext, true, EditorStylePrefs.RULE_DOT_GRID);
        assertEquals(EditorStylePrefs.RULE_DOT_GRID,
                EditorStylePrefs.getRuleStyleForMode(targetContext, true));
        assertEquals(EditorStylePrefs.RULE_SOLID,
                EditorStylePrefs.getRuleStyleForMode(targetContext, false));

        // T13：字体、字号边界夹紧、墨色与行距持久化检查。
        for (String font : EditorStylePrefs.ALL_FONTS) {
            EditorStylePrefs.setFontFamily(targetContext, font);
            assertEquals(font, EditorStylePrefs.getFontFamily(targetContext));
        }
        EditorStylePrefs.setFontSizeSp(targetContext, 8);
        assertEquals(EditorStylePrefs.MIN_FONT_SIZE_SP, EditorStylePrefs.getFontSizeSp(targetContext));
        EditorStylePrefs.setFontSizeSp(targetContext, 40);
        assertEquals(EditorStylePrefs.MAX_FONT_SIZE_SP, EditorStylePrefs.getFontSizeSp(targetContext));
        EditorStylePrefs.setFontSizeSp(targetContext, 22);
        assertEquals(22, EditorStylePrefs.getFontSizeSp(targetContext));

        for (String ink : EditorStylePrefs.ALL_INKS) {
            EditorStylePrefs.setInkColor(targetContext, ink);
            assertEquals(ink, EditorStylePrefs.getInkColor(targetContext));
        }
        for (String spacing : EditorStylePrefs.ALL_SPACINGS) {
            EditorStylePrefs.setLineSpacing(targetContext, spacing);
            assertEquals(spacing, EditorStylePrefs.getLineSpacing(targetContext));
        }
    }

    /** T13：实时切换字体、字号、自定义墨色与行距后生效，底部统计正确且不改数据库时间戳。 */
    public void testTypographyAndInkChangesPreserveDraftAndTimestamp() throws Throwable {
        long originalTime = 1730001500000L;
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, "排版测试");
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, "第一行正文\n第二行正文");
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, originalTime);
        testNote = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, testNote));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        TextView stats = activity.findViewById(R.id.editor_stats);
        runTestOnUiThread(() -> {
            Editable buffer = editor.getText();
            EditorStylePrefs.setFontFamily(activity, EditorStylePrefs.FONT_MONO);
            EditorStylePrefs.setFontSizeSp(activity, 22);
            EditorStylePrefs.setInkColor(activity, EditorStylePrefs.INK_WINE);
            EditorStylePrefs.setLineSpacing(activity, EditorStylePrefs.SPACING_RELAXED);
            activity.applyEditorStyle();

            assertSame(buffer, editor.getText());
            assertEquals(activity.getResources().getColor(R.color.np_ink_wine), editor.getCurrentTextColor());
            float expectedPx = 22f * activity.getResources().getDisplayMetrics().scaledDensity;
            assertTrue(Math.abs(editor.getTextSize() - expectedPx) < 1.5f);
            assertTrue("统计栏应反映 3 行文本", stats.getText().toString().contains("3"));
        });

        try (Cursor cursor = targetContext.getContentResolver().query(
                testNote,
                new String[] { NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE },
                null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals(originalTime, cursor.getLong(0));
        }
    }

    /** 连续切换多种信纸（含牛皮纸纹）与多种横线/格纹，不丢草稿、选区、滚动位置，也不写库。 */
    public void testSwitchPapersAndRulesKeepsEditingState() throws Throwable {
        StringBuilder body = new StringBuilder();
        for (int i = 1; i <= 100; i++) {
            body.append("第").append(i).append("行：信纸与横线样式回归测试。\n");
        }
        String title = "T12 信纸与格纹测试";
        String saved = body.toString();
        String expectedCombined = NoteEditor.combineTitleAndNote(title, saved);
        long originalTime = 1730001000000L;
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, title);
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, saved);
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, originalTime);
        testNote = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, testNote));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        int start = expectedCombined.indexOf("第70行");
        runTestOnUiThread(() -> {
            editor.requestFocus();
            editor.append("未保存内容");
            editor.setSelection(start, start + 4);
            editor.bringPointIntoView(start + 4);
        });
        getInstrumentation().waitForIdleSync();

        runTestOnUiThread(() -> {
            Editable buffer = editor.getText();
            int scroll = editor.getScrollY();
            assertTrue("长文应处于滚动状态", scroll > 0);
            String[] papers = {
                    EditorStylePrefs.PAPER_SAGE,
                    EditorStylePrefs.PAPER_SKY,
                    EditorStylePrefs.PAPER_BLUSH,
                    EditorStylePrefs.PAPER_KRAFT
            };
            String[] rules = {
                    EditorStylePrefs.RULE_DASHED,
                    EditorStylePrefs.RULE_DOTTED,
                    EditorStylePrefs.RULE_DOUBLE,
                    EditorStylePrefs.RULE_MARGIN,
                    EditorStylePrefs.RULE_GRID,
                    EditorStylePrefs.RULE_DOT_GRID,
                    EditorStylePrefs.RULE_NONE
            };
            for (String p : papers) {
                EditorStylePrefs.setPaperStyle(activity, p);
                activity.applyEditorStyle();
            }
            for (String r : rules) {
                EditorStylePrefs.setRuleStyle(activity, r);
                activity.applyEditorStyle();
            }
            assertSame(buffer, editor.getText());
            assertEquals(expectedCombined + "未保存内容", buffer.toString());
            assertEquals(start, editor.getSelectionStart());
            assertEquals(start + 4, editor.getSelectionEnd());
            assertEquals(scroll, editor.getScrollY());
        });

        try (Cursor cursor = targetContext.getContentResolver().query(
                testNote,
                new String[] { NotePad.Notes.COLUMN_NAME_NOTE, NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE },
                null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals(saved, cursor.getString(0));
            assertEquals(originalTime, cursor.getLong(1));
        }
    }

    @Override
    protected void tearDown() throws Exception {
        Context context = targetContext;
        Uri noteToDelete = testNote;
        String restorePaper = prevPaper;
        String restoreRule = prevRule;
        String restoreMdRule = prevMdRule;
        String restoreFont = prevFont;
        int restoreSize = prevSize;
        String restoreInk = prevInk;
        String restoreSpacing = prevSpacing;
        Instrumentation runner = getInstrumentation();
        try {
            super.tearDown();
        } finally {
            if (context != null) {
                runner.waitForIdleSync();
                if (noteToDelete != null) {
                    context.getContentResolver().delete(noteToDelete, null, null);
                }
                EditorStylePrefs.setPaperStyle(context, restorePaper);
                EditorStylePrefs.setRuleStyle(context, restoreRule);
                EditorStylePrefs.setMarkdownRuleStyle(context, restoreMdRule);
                EditorStylePrefs.setFontFamily(context, restoreFont);
                EditorStylePrefs.setFontSizeSp(context, restoreSize);
                EditorStylePrefs.setInkColor(context, restoreInk);
                EditorStylePrefs.setLineSpacing(context, restoreSpacing);
            }
        }
    }
}

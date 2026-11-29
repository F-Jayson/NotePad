package com.example.android.notepad;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.test.ActivityInstrumentationTestCase2;
import android.text.Editable;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;

/** 验证 T14 用户手动开关 Markdown 语法、实时高亮、阅读预览、待办回写与列表摘要去标记。 */
public class MarkdownModeTest extends ActivityInstrumentationTestCase2<NoteEditor> {
    private Context targetContext;
    private Uri testNote;
    private boolean prevMarkdown;
    private String prevRule;
    private String prevMdRule;

    public MarkdownModeTest() {
        super(NoteEditor.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        prevMarkdown = EditorStylePrefs.isMarkdownEnabled(targetContext);
        prevRule = EditorStylePrefs.getRuleStyle(targetContext);
        prevMdRule = EditorStylePrefs.getMarkdownRuleStyle(targetContext);
    }

    /** 校验列表摘要剥离常见 Markdown 语法符号后保留纯文字内容。 */
    public void testStripSyntaxForPreview() {
        String raw = "## 项目周报\n- [ ] 完成 **Markdown** 与 `代码` 测试\n> 参考 [文档](https://example.com)";
        String stripped = MarkdownRenderer.stripSyntaxForPreview(raw);
        assertFalse(stripped.contains("##"));
        assertFalse(stripped.contains("**"));
        assertFalse(stripped.contains("- [ ]"));
        assertTrue(stripped.contains("项目周报"));
        assertTrue(stripped.contains("Markdown"));
        assertTrue(stripped.contains("文档"));
    }

    /** 关闭 Markdown 时保持纯文本无语法高亮与格式栏且保留细实线；开启后自动切为默认无横线并启用高亮、格式栏与预览，且不改动时间戳。 */
    public void testMarkdownToggleOffVsOn() throws Throwable {
        EditorStylePrefs.setRuleStyle(targetContext, EditorStylePrefs.RULE_SOLID);
        EditorStylePrefs.setMarkdownRuleStyle(targetContext, EditorStylePrefs.RULE_NONE);
        long originalTime = 1730002000000L;
        String body = "## 今日计划\n包含 **加粗**、`代码` 和 ~~删除~~\n> 一句摘录\n- [ ] 待办事项";
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, "Markdown 开关测试");
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, body);
        values.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 0);
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, originalTime);
        testNote = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, testNote));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        View toolbar = activity.findViewById(R.id.markdown_toolbar_scroll);
        View insertBar = activity.findViewById(R.id.insert_toolbar_scroll);
        View previewScroll = activity.findViewById(R.id.markdown_preview_scroll);
        TextView previewText = activity.findViewById(R.id.markdown_preview);

        runTestOnUiThread(() -> {
            // 关闭态：无 Markdown span，隐藏快捷格式条，使用普通细实线，无法进入预览态。
            Editable text = editor.getText();
            NoteEditor.LinedEditText linedEditor = (NoteEditor.LinedEditText) editor;
            assertEquals(EditorStylePrefs.RULE_SOLID, linedEditor.getRuleStyle());
            assertEquals(0, text.getSpans(0, text.length(), MarkdownStyler.MdSpan.class).length);
            assertEquals(View.GONE, toolbar.getVisibility());
            assertEquals(View.VISIBLE, insertBar.getVisibility());
            activity.setPreviewMode(true);
            assertFalse(activity.isPreviewMode());
            assertEquals(View.GONE, previewScroll.getVisibility());

            // 手动开启 Markdown：自动切换为默认无横线，产生实时高亮 span 并显示底部快捷格式条。
            activity.setMarkdownEnabled(true);
            assertEquals(EditorStylePrefs.RULE_NONE, linedEditor.getRuleStyle());
            assertTrue(text.getSpans(0, text.length(), MarkdownStyler.MdSpan.class).length > 0);
            assertEquals(View.VISIBLE, toolbar.getVisibility());
            assertEquals(View.GONE, insertBar.getVisibility());
            try (android.database.Cursor onCursor = targetContext.getContentResolver().query(
                    testNote,
                    new String[] {
                            NotePad.Notes.COLUMN_NAME_MARKDOWN,
                            NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE
                    },
                    null, null, null)) {
                assertTrue(onCursor.moveToFirst());
                assertEquals(1, onCursor.getInt(0));
                assertEquals(originalTime, onCursor.getLong(1));
            }

            // 切至阅读预览态：隐藏原始符号并渲染复选框。
            activity.setPreviewMode(true);
            assertTrue(activity.isPreviewMode());
            assertEquals(View.VISIBLE, previewScroll.getVisibility());
            assertEquals(View.GONE, toolbar.getVisibility());
            String rendered = previewText.getText().toString();
            assertFalse("预览态不应保留 ** 标记", rendered.contains("**"));
            assertTrue("预览态应渲染未勾选待办", rendered.contains("☐"));

            // 再次手动关闭 Markdown：立即退回纯文本编辑态、恢复细实线并清理全部 Markdown span。
            activity.setMarkdownEnabled(false);
            assertEquals(EditorStylePrefs.RULE_SOLID, linedEditor.getRuleStyle());
            assertFalse(activity.isPreviewMode());
            assertEquals(View.VISIBLE, editor.getVisibility());
            assertEquals(View.GONE, toolbar.getVisibility());
            assertEquals(View.VISIBLE, insertBar.getVisibility());
            assertEquals(0, text.getSpans(0, text.length(), MarkdownStyler.MdSpan.class).length);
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

    public void testPlainPreviewKeepsMarkers() {
        assertTrue(NotesList.previewSource("**粗**", false).contains("**"));
        assertFalse(NotesList.previewSource("**粗**", true).contains("**"));
    }

    /** 未打开 Markdown 时也能插入时间和待办，保存后正文含这些字符。 */
    public void testInsertTimeAndTaskWithoutMarkdown() throws Throwable {
        long originalTime = 1730002200000L;
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, "插入测试");
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, "正文");
        values.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 0);
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, originalTime);
        testNote = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, testNote));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        String stamp = LocaleDateFormatter.formatInsertedTimestamp(activity);
        runTestOnUiThread(() -> {
            activity.insertTimestamp();
            activity.insertTaskLine();
            activity.insertBulletLine();
            String text = editor.getText().toString();
            assertTrue(text.startsWith("插入测试\n"));
            assertTrue(text.contains(stamp));
            assertTrue(text.contains("- [ ] "));
            assertTrue(text.contains("• "));
            assertEquals(0, editor.getText().getSpans(
                    0, text.length(), MarkdownStyler.MdSpan.class).length);
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0));
        });
        getInstrumentation().waitForIdleSync();
        long deadline = System.currentTimeMillis() + 10000L;
        while (!activity.isDestroyed() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L);
            getInstrumentation().waitForIdleSync();
        }

        try (android.database.Cursor cursor = targetContext.getContentResolver().query(
                testNote,
                new String[] {
                        NotePad.Notes.COLUMN_NAME_NOTE,
                        NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE,
                        NotePad.Notes.COLUMN_NAME_MARKDOWN
                },
                null, null, null)) {
            assertTrue(cursor.moveToFirst());
            assertTrue(cursor.getString(0).contains("- [ ] "));
            assertTrue(cursor.getString(0).contains("• "));
            assertTrue(cursor.getString(0).contains(stamp));
            assertTrue(cursor.getLong(1) > originalTime);
            assertEquals(0, cursor.getInt(2));
        }
    }

    /** 阅读态点击待办项应回写源文本（- [ ] -> - [x]），保存后持久化到数据库。 */
    public void testPreviewTaskToggleWritesBackSourceText() throws Throwable {
        EditorStylePrefs.setRuleStyle(targetContext, EditorStylePrefs.RULE_SOLID);
        EditorStylePrefs.setMarkdownRuleStyle(targetContext, EditorStylePrefs.RULE_NONE);
        long originalTime = 1730002100000L;
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, "待办清单");
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, "- [ ] 准备演示样本\n- [x] 已完成项");
        values.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 1);
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, originalTime);
        testNote = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, testNote));

        NoteEditor activity = getActivity();
        NoteEditor.LinedEditText editor = activity.findViewById(R.id.note);
        TextView previewText = activity.findViewById(R.id.markdown_preview);
        runTestOnUiThread(() -> {
            assertEquals("直接打开已开启 Markdown 笔记应默认无横线",
                    EditorStylePrefs.RULE_NONE, editor.getRuleStyle());
            activity.setPreviewMode(true);
            // 第 0 行为标题，第 1 行为“- [ ] 准备演示样本”。
            activity.toggleTaskLineFromPreview(1);
            assertTrue("勾选后预览应更新为 ☑", previewText.getText().toString().contains("☑  准备演示样本"));
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0));
        });
        long deadline = System.currentTimeMillis() + 10000L;
        getInstrumentation().waitForIdleSync();
        while (!activity.isDestroyed() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L);
            getInstrumentation().waitForIdleSync();
        }
        assertTrue(activity.isDestroyed());

        try (Cursor cursor = targetContext.getContentResolver().query(
                testNote,
                new String[] { NotePad.Notes.COLUMN_NAME_NOTE, NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE },
                null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("- [x] 准备演示样本\n- [x] 已完成项", cursor.getString(0));
            assertTrue("勾选待办后应推进修改时间", cursor.getLong(1) > originalTime);
        }
    }

    @Override
    protected void tearDown() throws Exception {
        Context context = targetContext;
        Uri noteToDelete = testNote;
        boolean restoreMd = prevMarkdown;
        String restoreRule = prevRule;
        String restoreMdRule = prevMdRule;
        Instrumentation runner = getInstrumentation();
        try {
            super.tearDown();
        } finally {
            if (context != null) {
                runner.waitForIdleSync();
                if (noteToDelete != null) {
                    context.getContentResolver().delete(noteToDelete, null, null);
                }
                EditorStylePrefs.setMarkdownEnabled(context, restoreMd);
                EditorStylePrefs.setRuleStyle(context, restoreRule);
                EditorStylePrefs.setMarkdownRuleStyle(context, restoreMdRule);
            }
        }
    }
}

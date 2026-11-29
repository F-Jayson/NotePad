package com.example.android.notepad;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.test.ActivityInstrumentationTestCase2;
import android.text.Editable;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Menu;
import android.view.MenuItem;
import android.view.Window;
import android.widget.EditText;
import android.widget.PopupMenu;

import java.util.ArrayList;
import java.util.List;

/** 验证正文第一行内联编辑标题的拼接、拆分、样式、保存、撤销、菜单与时间戳边界。 */
public class NoteEditorInlineTitleTest extends ActivityInstrumentationTestCase2<NoteEditor> {
    private Context targetContext;
    private final List<Uri> createdUris = new ArrayList<>();
    private final List<String> createdTitles = new ArrayList<>();

    public NoteEditorInlineTitleTest() {
        super(NoteEditor.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        createdUris.clear();
        createdTitles.clear();
    }

    /** 校验标题与正文在单输入框拼接、拆分中的各类边界能够无损往返。 */
    public void testCombineAndSplitRoundTrip() {
        assertRoundTrip("周会纪要", "一、进度同步\n二、风险清单");
        assertRoundTrip("只有标题一行", "");
        assertRoundTrip("", "第一行留空时的正文");
        assertRoundTrip("标题后留空行", "\n正文第二段");
        assertRoundTrip("", "");
        // 兼容旧版将整段多行内容同时写入 title 与 note 的历史记录，打开时不重复展示。
        assertEquals("第一行\n第二行", NoteEditor.combineTitleAndNote("第一行\n第二行", "第一行\n第二行"));
        assertEquals(4, NoteEditor.findFirstLineEnd("周会纪要\n正文"));
        assertEquals(4, NoteEditor.findFirstLineEnd("周会纪要"));
        assertEquals(0, NoteEditor.findFirstLineEnd("\n仅正文"));
    }

    /** 直接修改正文第一行时，应实时更新标题样式、持久化新标题并推进修改时间，同时保持正文不变。 */
    public void testEditFirstLineUpdatesTitleAndTimestamp() throws Throwable {
        long originalTime = 1730000100000L;
        Uri noteUri = insertSampleNote("旧标题", "第一段正文\n第二段正文", originalTime);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        runTestOnUiThread(() -> {
            Editable text = editor.getText();
            assertEquals("旧标题\n第一段正文\n第二段正文", text.toString());
            // 仅改第一行标题，不碰后面的正文。
            text.replace(0, 3, "新标题名称");
            RelativeSizeSpan[] sizeSpans = text.getSpans(0, text.length(), RelativeSizeSpan.class);
            StyleSpan[] styleSpans = text.getSpans(0, text.length(), StyleSpan.class);
            assertEquals(1, sizeSpans.length);
            assertEquals(0, text.getSpanStart(sizeSpans[0]));
            assertEquals("新标题名称".length(), text.getSpanEnd(sizeSpans[0]));
            assertEquals(1, styleSpans.length);
            assertEquals(0, text.getSpanStart(styleSpans[0]));
            assertEquals("新标题名称".length(), text.getSpanEnd(styleSpans[0]));
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0));
        });
        waitUntilDestroyed(activity);

        String[] projection = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_NOTE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                noteUri, projection, null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("新标题名称", cursor.getString(0));
            assertEquals("第一段正文\n第二段正文", cursor.getString(1));
            assertTrue("改标题后应推进修改时间", cursor.getLong(2) > originalTime);
        }
    }

    /** 仅打开笔记浏览而不改动内容，保存退出后标题、正文和修改时间都应保持原值。 */
    public void testViewWithoutEditPreservesTimestamp() throws Throwable {
        long originalTime = 1730000200000L;
        Uri noteUri = insertSampleNote("仅查看标题", "仅查看正文", originalTime);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));

        NoteEditor activity = getActivity();
        runTestOnUiThread(() -> assertTrue(activity.getWindow().performPanelIdentifierAction(
                Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0)));
        waitUntilDestroyed(activity);

        String[] projection = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_NOTE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                noteUri, projection, null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("仅查看标题", cursor.getString(0));
            assertEquals("仅查看正文", cursor.getString(1));
            assertEquals(originalTime, cursor.getLong(2));
        }
    }

    /** 标题放大后，它和下一行之间的横线间距不应小于后面两行正文的间距。 */
    public void testRuleGapAfterTitleMatchesBody() throws Throwable {
        Uri noteUri = insertSampleNote("Hello", "甲\n乙", 1730000600000L);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));

        NoteEditor activity = getActivity();
        NoteEditor.LinedEditText editor = activity.findViewById(R.id.note);
        getInstrumentation().waitForIdleSync();
        runTestOnUiThread(() -> {
            assertNotNull(editor.getLayout());
            assertTrue(editor.getLayout().getLineCount() >= 3);
            float[] ys = editor.drawnContentRuleYs();
            float afterTitle = ys[1] - ys[0];
            float betweenBody = ys[2] - ys[1];
            assertTrue("标题后横线间距 " + afterTitle + " 不应小于正文行距 " + betweenBody,
                    afterTitle + 1f >= betweenBody);
        });
    }

    /** 修改后撤销应留在编辑页，输入框、顶栏和数据库都回到打开时的内容与时间。 */
    public void testRevertRestoresOriginalTitleAndBody() throws Throwable {
        long originalTime = 1730000300000L;
        Uri noteUri = insertSampleNote("原标题", "原正文", originalTime);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        android.widget.TextView stats = activity.findViewById(R.id.editor_stats);
        android.widget.TextView barTitle = activity.findViewById(R.id.editor_title);
        runTestOnUiThread(() -> {
            assertEquals("原标题", barTitle.getText().toString());
            assertTrue(stats.getText().toString().contains(
                    activity.getString(R.string.editor_status_saved)));
            editor.setText("草稿标题\n草稿正文");
            assertEquals("草稿标题", barTitle.getText().toString());
            assertTrue(stats.getText().toString().contains(
                    activity.getString(R.string.editor_status_unsaved)));
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_revert, 0));
            assertEquals("原标题\n原正文", editor.getText().toString());
            assertEquals("原标题", barTitle.getText().toString());
            assertTrue(stats.getText().toString().contains(
                    activity.getString(R.string.editor_status_saved)));
            assertFalse(activity.isFinishing());
        });
        getInstrumentation().waitForIdleSync();

        String[] projection = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_NOTE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                noteUri, projection, null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("原标题", cursor.getString(0));
            assertEquals("原正文", cursor.getString(1));
            assertEquals(originalTime, cursor.getLong(2));
        }
    }

    /** 新建笔记时以空白开始，第一行自动作为标题、换行后的内容作为正文写入数据库。 */
    public void testCreateNoteUsesFirstLineAsTitle() throws Throwable {
        String uniqueTitle = "InlineCreateTitle-20261123";
        createdTitles.add(uniqueTitle);
        targetContext.getContentResolver().delete(NotePad.Notes.CONTENT_URI,
                NotePad.Notes.COLUMN_NAME_TITLE + " = ?", new String[] { uniqueTitle });
        String body = "第一行正文\n第二行正文";
        setActivityIntent(new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        runTestOnUiThread(() -> {
            assertEquals("", editor.getText().toString());
            editor.setText(uniqueTitle + "\n" + body);
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0));
        });
        waitUntilDestroyed(activity);

        String[] projection = {
                NotePad.Notes._ID,
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_NOTE
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                NotePad.Notes.CONTENT_URI,
                projection,
                NotePad.Notes.COLUMN_NAME_TITLE + " = ?",
                new String[] { uniqueTitle },
                null)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            long id = cursor.getLong(0);
            createdUris.add(Uri.withAppendedPath(NotePad.Notes.CONTENT_ID_URI_BASE, String.valueOf(id)));
            assertEquals(uniqueTitle, cursor.getString(1));
            assertEquals(body, cursor.getString(2));
        }
    }

    /** 新建笔记只输入单行文字时，该行直接成为标题且正文保存为空串。 */
    public void testSingleLineTitleSavesEmptyBody() throws Throwable {
        String uniqueTitle = "InlineSingleLine-20261123";
        createdTitles.add(uniqueTitle);
        targetContext.getContentResolver().delete(NotePad.Notes.CONTENT_URI,
                NotePad.Notes.COLUMN_NAME_TITLE + " = ?", new String[] { uniqueTitle });
        setActivityIntent(new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI));

        NoteEditor activity = getActivity();
        EditText editor = activity.findViewById(R.id.note);
        runTestOnUiThread(() -> {
            editor.setText(uniqueTitle);
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0));
        });
        waitUntilDestroyed(activity);

        String[] projection = {
                NotePad.Notes._ID,
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_NOTE
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                NotePad.Notes.CONTENT_URI,
                projection,
                NotePad.Notes.COLUMN_NAME_TITLE + " = ?",
                new String[] { uniqueTitle },
                null)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            long id = cursor.getLong(0);
            createdUris.add(Uri.withAppendedPath(NotePad.Notes.CONTENT_ID_URI_BASE, String.valueOf(id)));
            assertEquals(uniqueTitle, cursor.getString(1));
            assertEquals("", cursor.getString(2));
        }
    }

    /** 编辑页内已支持首行改标题，菜单中不应再显示多余的独立“修改标题”入口。 */
    public void testMenuHidesTitleEditorInNoteEditor() throws Throwable {
        Uri noteUri = insertSampleNote("菜单检查标题", "菜单检查正文", 1730000400000L);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));

        NoteEditor activity = getActivity();
        runTestOnUiThread(() -> {
            PopupMenu holder = new PopupMenu(activity, activity.findViewById(R.id.note));
            Menu menu = holder.getMenu();
            activity.onCreateOptionsMenu(menu);
            for (int i = 0; i < menu.size(); i++) {
                MenuItem item = menu.getItem(i);
                Intent intent = item.getIntent();
                if (intent != null && intent.getComponent() != null
                        && TitleEditor.class.getName().equals(intent.getComponent().getClassName())) {
                    assertFalse("编辑页菜单不应显示独立的修改标题入口", item.isVisible());
                }
            }
        });
    }

    private void assertRoundTrip(String title, String note) {
        String combined = NoteEditor.combineTitleAndNote(title, note);
        String[] parts = NoteEditor.splitTitleAndNote(combined);
        assertEquals(title, parts[0]);
        assertEquals(note, parts[1]);
    }

    private void waitUntilDestroyed(NoteEditor activity) throws InterruptedException {
        getInstrumentation().waitForIdleSync();
        long deadline = System.currentTimeMillis() + 10000L;
        while (!activity.isDestroyed() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L);
            getInstrumentation().waitForIdleSync();
        }
        assertTrue("Activity 应在超时前完成退出与保存", activity.isDestroyed());
    }

    private Uri insertSampleNote(String title, String note, long modifiedTime) {
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, title);
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, note);
        values.put(NotePad.Notes.COLUMN_NAME_CREATE_DATE, modifiedTime);
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, modifiedTime);
        Uri uri = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        assertNotNull(uri);
        createdUris.add(uri);
        return uri;
    }

    @Override
    protected void tearDown() throws Exception {
        // 旧版测试框架清理前先拷贝引用，确保测试创建的样本笔记全部删除。
        Context context = targetContext;
        List<Uri> urisToDelete = new ArrayList<>(createdUris);
        List<String> titlesToDelete = new ArrayList<>(createdTitles);
        Instrumentation runner = getInstrumentation();
        try {
            super.tearDown();
        } finally {
            if (context != null) {
                runner.waitForIdleSync();
                for (Uri uri : urisToDelete) {
                    context.getContentResolver().delete(uri, null, null);
                }
                for (String title : titlesToDelete) {
                    context.getContentResolver().delete(NotePad.Notes.CONTENT_URI,
                            NotePad.Notes.COLUMN_NAME_TITLE + " = ?", new String[] { title });
                }
            }
        }
    }
}

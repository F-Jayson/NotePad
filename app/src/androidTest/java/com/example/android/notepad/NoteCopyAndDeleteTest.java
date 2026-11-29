package com.example.android.notepad;

import android.app.Instrumentation;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.test.ActivityInstrumentationTestCase2;
import android.view.KeyEvent;
import android.view.Window;

import java.util.ArrayList;
import java.util.List;

/**
 * T15：复制文本拼接可被粘贴逻辑拆回标题和正文；编辑页点删除只弹出确认，取消后笔记仍在。
 */
public class NoteCopyAndDeleteTest extends ActivityInstrumentationTestCase2<NoteEditor> {
    private Context targetContext;
    private final List<Uri> createdUris = new ArrayList<>();

    public NoteCopyAndDeleteTest() {
        super(NoteEditor.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        createdUris.clear();
    }

    /** 有标题时带换行，空白标题只留正文，空笔记得到空字符串。 */
    public void testBuildCopyPlainText() {
        assertEquals("周会纪要\n一、进度\n二、风险",
                NotesList.buildCopyPlainText("周会纪要", "一、进度\n二、风险"));
        assertEquals("只有正文", NotesList.buildCopyPlainText("  \n", "只有正文"));
        assertEquals("只有正文", NotesList.buildCopyPlainText(null, "只有正文"));
        assertEquals("只有标题\n", NotesList.buildCopyPlainText("只有标题", ""));
        assertEquals("", NotesList.buildCopyPlainText(null, null));
        assertEquals("", NotesList.buildCopyPlainText("", ""));
    }

    /** 复制结果能被编辑页的标题拆分还原，供「粘贴为新笔记」使用。 */
    public void testCopiedTextSplitsBackIntoTitleAndBody() {
        String plain = NotesList.buildCopyPlainText("数据库复习", "游标要及时关闭");
        String[] parts = NoteEditor.splitTitleAndNote(plain);
        assertEquals("数据库复习", parts[0]);
        assertEquals("游标要及时关闭", parts[1]);
    }

    /** 空白标题在确认框中显示「无标题」。 */
    public void testBlankTitleUsesUntitledInConfirm() {
        assertEquals(targetContext.getString(R.string.note_untitled),
                NotesList.titleForConfirm(targetContext, "  "));
        assertEquals("周会纪要", NotesList.titleForConfirm(targetContext, " 周会纪要 "));
    }

    /** 编辑页选择删除后不立刻删库，返回关闭确认框后笔记仍在。 */
    public void testEditorDeleteWaitsForConfirm() throws Throwable {
        long modified = 1730000500000L;
        Uri noteUri = insertSampleNote("待确认删除", "还在库里", modified);
        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));

        NoteEditor activity = getActivity();
        runTestOnUiThread(() -> assertTrue(activity.getWindow().performPanelIdentifierAction(
                Window.FEATURE_OPTIONS_PANEL, R.id.menu_delete, 0)));
        getInstrumentation().waitForIdleSync();
        assertFalse(activity.isFinishing());

        String[] projection = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_NOTE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                noteUri, projection, null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("待确认删除", cursor.getString(0));
            assertEquals("还在库里", cursor.getString(1));
            assertEquals(modified, cursor.getLong(2));
        }

        // 返回键关闭确认框，相当于取消。
        getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        getInstrumentation().waitForIdleSync();
        assertFalse(activity.isFinishing());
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
        Context context = targetContext;
        List<Uri> urisToDelete = new ArrayList<>(createdUris);
        Instrumentation runner = getInstrumentation();
        try {
            super.tearDown();
        } finally {
            if (context != null) {
                runner.waitForIdleSync();
                for (Uri uri : urisToDelete) {
                    context.getContentResolver().delete(uri, null, null);
                }
            }
        }
    }
}

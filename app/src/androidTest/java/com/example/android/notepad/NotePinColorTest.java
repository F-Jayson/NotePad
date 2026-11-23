package com.example.android.notepad;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.test.ActivityInstrumentationTestCase2;

import java.util.ArrayList;
import java.util.List;

/** T17：置顶排在前面且不改修改时间，颜色键只接受五种预设。 */
public class NotePinColorTest extends ActivityInstrumentationTestCase2<NotesList> {
    private Context targetContext;
    private final List<Uri> createdUris = new ArrayList<>();

    public NotePinColorTest() {
        super(NotesList.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        createdUris.clear();
    }

    public void testColorKeyFallsBackToMint() {
        assertEquals("mint", NotesList.normalizeColorKey(null));
        assertEquals("mint", NotesList.normalizeColorKey("nope"));
        assertEquals("sky", NotesList.normalizeColorKey("sky"));
        assertEquals(R.color.np_tag_sky, NotesList.colorResForKey("sky"));
        assertEquals(R.color.np_tag_mint, NotesList.colorResForKey(null));
    }

    /** 版本 2 的旧表升级后，原有标题和正文还在，新列使用默认值。 */
    public void testUpgradeFromVersion2KeepsExistingNote() {
        String name = "upgrade_probe.db";
        targetContext.deleteDatabase(name);
        SQLiteDatabase oldDb = targetContext.openOrCreateDatabase(name, 0, null);
        oldDb.execSQL("CREATE TABLE notes ("
                + "_id INTEGER PRIMARY KEY, title TEXT, note TEXT, created INTEGER, modified INTEGER)");
        oldDb.execSQL("INSERT INTO notes (_id, title, note, created, modified) "
                + "VALUES (1, '升级前', '还在', 5, 9)");
        oldDb.setVersion(2);
        oldDb.close();

        NotePadProvider.DatabaseHelper helper =
                new NotePadProvider.DatabaseHelper(targetContext, name);
        SQLiteDatabase upgraded = helper.getReadableDatabase();
        try (Cursor cursor = upgraded.rawQuery(
                "SELECT title, note, pinned, color, modified FROM notes WHERE _id = 1", null)) {
            assertTrue(cursor.moveToFirst());
            assertEquals("升级前", cursor.getString(0));
            assertEquals("还在", cursor.getString(1));
            assertEquals(0, cursor.getInt(2));
            assertTrue(cursor.isNull(3));
            assertEquals(9, cursor.getLong(4));
        } finally {
            helper.close();
            targetContext.deleteDatabase(name);
        }
    }

    public void testPinSortDoesNotChangeModifiedTime() {
        long early = 1730000600000L;
        long late = 1730000700000L;
        Uri older = insert("较早置顶", "正文甲", early);
        insert("较新未置顶", "正文乙", late);

        ContentValues pin = new ContentValues();
        pin.put(NotePad.Notes.COLUMN_NAME_PINNED, 1);
        assertEquals(1, targetContext.getContentResolver().update(older, pin, null, null));

        String[] projection = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE,
                NotePad.Notes.COLUMN_NAME_PINNED,
                NotePad.Notes.COLUMN_NAME_COLOR
        };
        try (Cursor cursor = targetContext.getContentResolver().query(
                NotePad.Notes.CONTENT_URI,
                projection,
                NotePad.Notes.COLUMN_NAME_TITLE + " IN (?, ?)",
                new String[] { "较早置顶", "较新未置顶" },
                null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("较早置顶", cursor.getString(0));
            assertEquals(early, cursor.getLong(1));
            assertEquals(1, cursor.getInt(2));
            assertTrue(cursor.isNull(3));
            assertTrue(cursor.moveToNext());
            assertEquals("较新未置顶", cursor.getString(0));
            assertEquals(late, cursor.getLong(1));
            assertEquals(0, cursor.getInt(2));
        }

        ContentValues color = new ContentValues();
        color.put(NotePad.Notes.COLUMN_NAME_COLOR, "sky");
        targetContext.getContentResolver().update(older, color, null, null);
        try (Cursor cursor = targetContext.getContentResolver().query(
                older, projection, null, null, null)) {
            assertNotNull(cursor);
            assertTrue(cursor.moveToFirst());
            assertEquals("sky", cursor.getString(3));
            assertEquals(early, cursor.getLong(1));
        }
    }

    private Uri insert(String title, String note, long modified) {
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_TITLE, title);
        values.put(NotePad.Notes.COLUMN_NAME_NOTE, note);
        values.put(NotePad.Notes.COLUMN_NAME_CREATE_DATE, modified);
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, modified);
        Uri uri = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, values);
        assertNotNull(uri);
        createdUris.add(uri);
        return uri;
    }

    @Override
    protected void tearDown() throws Exception {
        Context context = targetContext;
        List<Uri> uris = new ArrayList<>(createdUris);
        try {
            super.tearDown();
        } finally {
            if (context != null) {
                for (Uri uri : uris) {
                    context.getContentResolver().delete(uri, null, null);
                }
            }
        }
    }
}

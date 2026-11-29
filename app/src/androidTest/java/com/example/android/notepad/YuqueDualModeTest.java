package com.example.android.notepad;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Color;
import android.net.Uri;
import android.os.SystemClock;
import android.test.ActivityInstrumentationTestCase2;
import android.text.Editable;
import android.text.style.ReplacementSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * T20：验证语雀风「小记 + 文档」双形态数据升级、文档独立标题正文、
 * 自动识别 Markdown 原位实时预览、复选框点击切换与多步撤销重做。
 */
public class YuqueDualModeTest extends ActivityInstrumentationTestCase2<NoteEditor> {
    private Context targetContext;
    private final List<Uri> createdUris = new ArrayList<>();

    public YuqueDualModeTest() {
        super(NoteEditor.class);
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        targetContext = getInstrumentation().getTargetContext();
        createdUris.clear();
    }

    /** 数据库 v4 升 v5 后，原开启 Markdown 的笔记自动归为文档（note_type=1），其余保持小记（0），不改时间戳。 */
    public void testDatabaseV5UpgradeAndTypeColumn() {
        String dbName = "upgrade_v4_probe.db";
        targetContext.deleteDatabase(dbName);
        SQLiteDatabase oldDb = targetContext.openOrCreateDatabase(dbName, 0, null);
        oldDb.execSQL("CREATE TABLE notes ("
                + "_id INTEGER PRIMARY KEY, title TEXT, note TEXT, "
                + "created INTEGER, modified INTEGER, "
                + "pinned INTEGER NOT NULL DEFAULT 0, color TEXT, "
                + "markdown INTEGER NOT NULL DEFAULT 0)");
        oldDb.execSQL("INSERT INTO notes (_id, title, note, created, modified, pinned, color, markdown) "
                + "VALUES (1, '旧小记', '随手记', 100, 200, 0, 'mint', 0)");
        oldDb.execSQL("INSERT INTO notes (_id, title, note, created, modified, pinned, color, markdown) "
                + "VALUES (2, '旧文档', '# 标题', 100, 300, 1, 'sky', 1)");
        oldDb.setVersion(4);
        oldDb.close();

        NotePadProvider.DatabaseHelper helper =
                new NotePadProvider.DatabaseHelper(targetContext, dbName);
        SQLiteDatabase upgraded = helper.getReadableDatabase();
        try (Cursor c = upgraded.rawQuery(
                "SELECT _id, note_type, modified FROM notes ORDER BY _id ASC", null)) {
            assertTrue(c.moveToFirst());
            assertEquals(NotePad.Notes.TYPE_QUICK_NOTE, c.getInt(1));
            assertEquals(200L, c.getLong(2));
            assertTrue(c.moveToNext());
            assertEquals(NotePad.Notes.TYPE_DOCUMENT, c.getInt(1));
            assertEquals(300L, c.getLong(2));
        } finally {
            helper.close();
            targetContext.deleteDatabase(dbName);
        }
    }

    /** 新建文档时标题框与正文框完全分离，保存后准确写入 title / note / note_type=1 / markdown=1。 */
    public void testCreateAndEditDocumentSeparatesTitleAndBody() throws Throwable {
        String title = "YuqueDoc-" + System.currentTimeMillis();
        String body = "# 第一节\n包含 **加粗** 正文与 `- [ ]` 任务";
        Intent intent = new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI);
        intent.putExtra(NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        setActivityIntent(intent);

        NoteEditor activity = getActivity();
        EditText titleInput = activity.getDocumentTitleInput();
        EditText bodyInput = activity.findViewById(R.id.note);
        runTestOnUiThread(() -> {
            assertTrue("通过 EXTRA_NOTE_TYPE=TYPE_DOCUMENT 启动应进入文档模式",
                    activity.isDocumentMode());
            assertNotNull(titleInput);
            titleInput.setText(title);
            bodyInput.setText(body);
            assertTrue(activity.getWindow().performPanelIdentifierAction(
                    Window.FEATURE_OPTIONS_PANEL, R.id.menu_save, 0));
        });
        waitUntilDestroyed(activity);

        try (Cursor cursor = targetContext.getContentResolver().query(
                NotePad.Notes.CONTENT_URI,
                new String[] {
                        NotePad.Notes._ID,
                        NotePad.Notes.COLUMN_NAME_TITLE,
                        NotePad.Notes.COLUMN_NAME_NOTE,
                        NotePad.Notes.COLUMN_NAME_TYPE,
                        NotePad.Notes.COLUMN_NAME_MARKDOWN
                },
                NotePad.Notes.COLUMN_NAME_TITLE + " = ?",
                new String[] { title },
                null)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            createdUris.add(Uri.withAppendedPath(
                    NotePad.Notes.CONTENT_ID_URI_BASE, String.valueOf(cursor.getLong(0))));
            assertEquals(title, cursor.getString(1));
            assertEquals(body, cursor.getString(2));
            assertEquals(NotePad.Notes.TYPE_DOCUMENT, cursor.getInt(3));
            assertEquals(1, cursor.getInt(4));
        }
    }

    /** 文档模式自动识别 Markdown 并对非光标行隐藏符号原位预览，且支持原位切换待办勾选。 */
    public void testLiveMarkdownAutoPreviewAndTaskToggle() throws Throwable {
        ContentValues cv = new ContentValues();
        cv.put(NotePad.Notes.COLUMN_NAME_TITLE, "实时预览文档");
        cv.put(NotePad.Notes.COLUMN_NAME_NOTE, "# 一级标题\n包含 **加粗** 片段\n- [ ] 待办任务\n最后编辑行");
        cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 1);
        Uri noteUri = targetContext.getContentResolver().insert(NotePad.Notes.CONTENT_URI, cv);
        assertNotNull(noteUri);
        createdUris.add(noteUri);

        setActivityIntent(new Intent(Intent.ACTION_EDIT, noteUri));
        NoteEditor activity = getActivity();
        EditText bodyInput = activity.findViewById(R.id.note);
        runTestOnUiThread(() -> {
            assertTrue(activity.isDocumentMode());
            bodyInput.requestFocus();
            Editable ed = bodyInput.getText();
            // 把光标移到最后一行“最后编辑行”，前面三行非光标行应挂载隐藏语法/复选框 ReplacementSpan。
            bodyInput.setSelection(ed.length());
            int lastLineStart = ed.toString().lastIndexOf("最后编辑行");
            ReplacementSpan[] hiddenInTop = ed.getSpans(0, lastLineStart, ReplacementSpan.class);
            ReplacementSpan[] hiddenInActive = ed.getSpans(lastLineStart, ed.length(), ReplacementSpan.class);
            assertTrue("非光标所在行应自动原位预览隐藏符号", hiddenInTop.length >= 3);
            assertEquals("当前光标所在行应保持源码可编辑态", 0, hiddenInActive.length);

            // 点击待办复选框区域逻辑应原位将 - [ ] 改为 - [x]。
            int taskOffset = ed.toString().indexOf("- [ ] 待办任务");
            assertTrue(MarkdownStyler.toggleTaskAtLineOffset(ed, taskOffset));
            assertTrue(ed.toString().contains("- [x] 待办任务"));

            // 提取目录标题应识别出“一级标题”。
            List<MarkdownStyler.HeadingItem> headings = MarkdownStyler.extractHeadings(ed);
            assertEquals(1, headings.size());
            assertEquals("一级标题", headings.get(0).title);
        });
    }

    /** 文档编辑器多步撤销与重做应能准确回退与恢复输入文本。 */
    public void testUndoRedoInDocumentEditor() throws Throwable {
        Intent intent = new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI);
        intent.putExtra(NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        setActivityIntent(intent);

        NoteEditor activity = getActivity();
        EditText bodyInput = activity.findViewById(R.id.note);
        runTestOnUiThread(() -> {
            UndoRedoHelper undo = activity.getUndoRedoHelper();
            assertNotNull(undo);
            bodyInput.requestFocus();
            bodyInput.setText("第一段\n");
            bodyInput.append("第二段内容");
            assertTrue(undo.canUndo());
            assertTrue(undo.undo());
            assertEquals("第一段\n", bodyInput.getText().toString());
            assertTrue(undo.canRedo());
            assertTrue(undo.redo());
            assertEquals("第一段\n第二段内容", bodyInput.getText().toString());
        });
    }

    /** 编辑文档标题时底栏正文排版按钮不可用且文字置灰，切回正文后恢复激活态，键盘按键始终可用。 */
    public void testDocBottomBarDisabledAndGreyWhileEditingTitle() throws Throwable {
        Intent intent = new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI);
        intent.putExtra(NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        setActivityIntent(intent);

        NoteEditor activity = getActivity();
        EditText titleInput = activity.getDocumentTitleInput();
        EditText bodyInput = activity.findViewById(R.id.note);
        View toolInsert = activity.findViewById(R.id.doc_tool_insert);
        TextView toolHeading = activity.findViewById(R.id.doc_tool_heading);
        TextView toolFormat = activity.findViewById(R.id.doc_tool_format);
        View toolList = activity.findViewById(R.id.doc_tool_list);
        View toolTask = activity.findViewById(R.id.doc_tool_task);
        View toolBlock = activity.findViewById(R.id.doc_tool_block);
        View toolKeyboard = activity.findViewById(R.id.doc_tool_keyboard);

        final int[] disabledColors = new int[2];
        final int[] enabledColors = new int[2];
        runTestOnUiThread(() -> {
            assertNotNull(titleInput);
            titleInput.requestFocus();
            assertFalse(toolInsert.isEnabled());
            assertFalse(toolHeading.isEnabled());
            assertFalse(toolFormat.isEnabled());
            assertFalse(toolList.isEnabled());
            assertFalse(toolTask.isEnabled());
            assertFalse(toolBlock.isEnabled());
            assertTrue(toolKeyboard.isEnabled());

            disabledColors[0] = toolHeading.getCurrentTextColor();
            disabledColors[1] = toolFormat.getCurrentTextColor();
            assertTrue("编辑标题时禁用文字应为半透明灰色", Color.alpha(disabledColors[0]) < 160);

            bodyInput.requestFocus();
            assertTrue(toolInsert.isEnabled());
            assertTrue(toolHeading.isEnabled());
            assertTrue(toolFormat.isEnabled());
            assertTrue(toolList.isEnabled());
            assertTrue(toolTask.isEnabled());
            assertTrue(toolBlock.isEnabled());
            assertTrue(toolKeyboard.isEnabled());

            enabledColors[0] = toolHeading.getCurrentTextColor();
            enabledColors[1] = toolFormat.getCurrentTextColor();
            assertEquals(255, Color.alpha(enabledColors[0]));
            assertTrue(enabledColors[0] != disabledColors[0]);
            assertTrue(enabledColors[1] != disabledColors[1]);
        });
    }

    /** 小记弹窗默认以半屏高度弹出，展开后占满全屏可用高度并支持保存入库。 */
    public void testQuickNoteHalfToFullScreenExpand() throws Throwable {
        Intent intent = new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI);
        intent.putExtra(NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        setActivityIntent(intent);

        NoteEditor activity = getActivity();
        String marker = "QuickSheet-" + System.currentTimeMillis();
        QuickNoteSheet.Controller[] holder = new QuickNoteSheet.Controller[1];

        runTestOnUiThread(() -> {
            holder[0] = QuickNoteSheet.show(activity, NotePad.Notes.CONTENT_URI, null, null);
            assertNotNull(holder[0]);
        });
        getInstrumentation().waitForIdleSync();
        Thread.sleep(200);

        runTestOnUiThread(() -> {
            assertFalse("小记默认应为半屏形态", holder[0].isFullScreen());
            View handleZone = holder[0].getSheetRoot().findViewById(R.id.quick_drag_handle_zone);
            assertNotNull(handleZone);
            assertNotNull(holder[0].getSheetRoot().findViewById(R.id.quick_drag_handle));
            assertTrue("半屏高度应小于全屏高度",
                    holder[0].getCurrentContentHeight() < holder[0].getFullContentHeight());
            int[] halfLoc = new int[2];
            holder[0].getSheetRoot().getLocationOnScreen(halfLoc);
            assertTrue("半屏态顶边应在屏幕中下部",
                    halfLoc[1] > activity.getResources().getDisplayMetrics().heightPixels / 4);

            // 模拟手指在顶部拖动手柄处向上滑动，验证基于屏幕坐标的速度估算能稳定展开至全屏而不回弹。
            int[] loc = new int[2];
            handleZone.getLocationOnScreen(loc);
            float x = loc[0] + handleZone.getWidth() * 0.5f;
            float startScreenY = loc[1] + handleZone.getHeight() * 0.5f;
            long downTime = SystemClock.uptimeMillis();
            MotionEvent down = MotionEvent.obtain(
                    downTime, downTime, MotionEvent.ACTION_DOWN, x, startScreenY, 0);
            handleZone.dispatchTouchEvent(down);
            down.recycle();

            int steps = 6;
            for (int i = 1; i <= steps; i++) {
                float curScreenY = startScreenY - (360f * i / steps);
                long evTime = downTime + i * 20L;
                MotionEvent move = MotionEvent.obtain(
                        downTime, evTime, MotionEvent.ACTION_MOVE, x, curScreenY, 0);
                handleZone.dispatchTouchEvent(move);
                move.recycle();
            }

            MotionEvent up = MotionEvent.obtain(downTime, downTime + (steps + 1) * 20L,
                    MotionEvent.ACTION_UP, x, startScreenY - 360f, 0);
            handleZone.dispatchTouchEvent(up);
            up.recycle();
        });
        Thread.sleep(350);
        getInstrumentation().waitForIdleSync();

        runTestOnUiThread(() -> {
            assertTrue("上滑手势松手后应保持全屏态", holder[0].isFullScreen());
            assertEquals("全屏高度应占满可用区域",
                    holder[0].getFullContentHeight(), holder[0].getCurrentContentHeight());
            int[] fullLoc = new int[2];
            holder[0].getSheetRoot().getLocationOnScreen(fullLoc);
            assertTrue("全屏态顶边应贴近屏幕顶部",
                    fullLoc[1] <= Math.round(96f * activity.getResources().getDisplayMetrics().density));

            EditText quickEdit = holder[0].getSheetRoot().findViewById(R.id.quick_edit_text);
            quickEdit.setText(marker + "\n第一行速记内容");
            holder[0].getSheetRoot().findViewById(R.id.quick_btn_submit).performClick();
        });
        getInstrumentation().waitForIdleSync();

        try (Cursor c = targetContext.getContentResolver().query(
                NotePad.Notes.CONTENT_URI,
                new String[] { NotePad.Notes._ID, NotePad.Notes.COLUMN_NAME_TYPE },
                NotePad.Notes.COLUMN_NAME_NOTE + " LIKE ?",
                new String[] { marker + "%" },
                null)) {
            assertNotNull(c);
            assertEquals(1, c.getCount());
            assertTrue(c.moveToFirst());
            createdUris.add(Uri.withAppendedPath(
                    NotePad.Notes.CONTENT_ID_URI_BASE, String.valueOf(c.getLong(0))));
            assertEquals(NotePad.Notes.TYPE_QUICK_NOTE, c.getInt(1));
        }
    }

    /** 点击左上角保存按钮原地写库并留在编辑页，点击底栏复选框即时渲染为图形方框。 */
    public void testTopLeftSaveKeepsEditorOpenAndCheckboxRendersDirectly() throws Throwable {
        String title = "InPlaceSaveDoc-" + System.currentTimeMillis();
        String bodyLine = "待办第一项";
        Intent intent = new Intent(Intent.ACTION_INSERT, NotePad.Notes.CONTENT_URI);
        intent.putExtra(NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        setActivityIntent(intent);

        NoteEditor activity = getActivity();
        EditText titleInput = activity.getDocumentTitleInput();
        EditText bodyInput = activity.findViewById(R.id.note);
        View doneBtn = activity.findViewById(R.id.doc_btn_done);
        View taskBtn = activity.findViewById(R.id.doc_tool_task);
        TextView statsView = activity.findViewById(R.id.editor_stats);

        runTestOnUiThread(() -> {
            assertNotNull(titleInput);
            assertNotNull(doneBtn);
            assertNotNull(taskBtn);
            titleInput.setText(title);
            bodyInput.setText(bodyLine);
            doneBtn.performClick();

            assertFalse("点击左上角保存后不应退出编辑页", activity.isFinishing());
            assertFalse(activity.isDestroyed());
            assertTrue("状态胶囊应显示已保存",
                    statsView.getText().toString().contains(
                            activity.getString(R.string.editor_status_saved)));
        });
        getInstrumentation().waitForIdleSync();

        try (Cursor cursor = targetContext.getContentResolver().query(
                NotePad.Notes.CONTENT_URI,
                new String[] { NotePad.Notes._ID, NotePad.Notes.COLUMN_NAME_TITLE,
                        NotePad.Notes.COLUMN_NAME_NOTE },
                NotePad.Notes.COLUMN_NAME_TITLE + " = ?",
                new String[] { title },
                null)) {
            assertNotNull(cursor);
            assertEquals(1, cursor.getCount());
            assertTrue(cursor.moveToFirst());
            createdUris.add(Uri.withAppendedPath(
                    NotePad.Notes.CONTENT_ID_URI_BASE, String.valueOf(cursor.getLong(0))));
            assertEquals(bodyLine, cursor.getString(2));
        }

        runTestOnUiThread(() -> {
            bodyInput.requestFocus();
            bodyInput.append("\n");
            bodyInput.setSelection(bodyInput.getText().length());
            taskBtn.performClick();

            Editable ed = bodyInput.getText();
            String s = ed.toString();
            int idx = s.lastIndexOf("- [ ] ");
            assertTrue("点击复选框后正文应包含 - [ ] ", idx >= 0);
            ReplacementSpan[] boxes = ed.getSpans(idx, idx + 6, ReplacementSpan.class);
            assertEquals("即使光标就在当前待办行也应直接显示图形复选框", 1, boxes.length);
        });
    }

    private void waitUntilDestroyed(NoteEditor activity) throws InterruptedException {
        getInstrumentation().waitForIdleSync();
        long deadline = System.currentTimeMillis() + 10000L;
        while (!activity.isDestroyed() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50L);
            getInstrumentation().waitForIdleSync();
        }
        assertTrue(activity.isDestroyed());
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

/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.example.android.notepad;

import static com.example.android.notepad.R.*;

import android.app.ActionBar;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.widget.EditText;
import android.widget.ImageView;

/**
 * This Activity handles "editing" a note, where editing is responding to
 * {@link Intent#ACTION_VIEW} (request to view data), edit a note
 * {@link Intent#ACTION_EDIT}, create a note {@link Intent#ACTION_INSERT}, or
 * create a new note from the current contents of the clipboard {@link Intent#ACTION_PASTE}.
 *
 * NOTE: Notice that the provider operations in this Activity are taking place on the UI thread.
 * This is not a good practice. It is only done here to make the code more readable. A real
 * application should use the {@link android.content.AsyncQueryHandler}
 * or {@link android.os.AsyncTask} object to perform operations asynchronously on a separate thread.
 */
public class NoteEditor extends Activity {
    // For logging and debugging purposes
    private static final String TAG = "NoteEditor";

    /*
     * Creates a projection that returns the note ID and the note contents.
     */
    private static final String[] PROJECTION =
        new String[] {
            NotePad.Notes._ID,
            NotePad.Notes.COLUMN_NAME_TITLE,
            NotePad.Notes.COLUMN_NAME_NOTE
    };

    // A label for the saved state of the activity
    private static final String ORIGINAL_CONTENT = "origContent";
    // 保存打开笔记时的原始标题，供撤销修改与界面重建恢复使用。
    private static final String ORIGINAL_TITLE = "origTitle";
    // 正文第一行标题相对正文（18sp）的放大倍率，与原纸面标题字号视觉一致。
    private static final float TITLE_TEXT_SIZE_RATIO = 1.35f;

    // This Activity can be started by more than one action. Each action is represented
    // as a "state" constant
    private static final int STATE_EDIT = 0;
    private static final int STATE_INSERT = 1;

    // Global mutable variables
    private int mState;
    private Uri mUri;
    private Cursor mCursor;
    private LinedEditText mText;
    private String mOriginalTitle;
    private String mOriginalContent;
    // 记录最近一次载入或保存后的完整输入框文本，用于准确判断用户是否做了改动。
    private String mLoadedEditorText;

    // 复用同一组标题样式 span，仅在第一行范围变化时调整边界，不干扰正文编辑与输入法组合态。
    private final RelativeSizeSpan mTitleSizeSpan = new RelativeSizeSpan(TITLE_TEXT_SIZE_RATIO);
    private final StyleSpan mTitleStyleSpan = new StyleSpan(Typeface.BOLD);
    private final TypefaceSpan mTitleTypefaceSpan = new TypefaceSpan("serif");

    // 查找第一行（标题行）的结束位置：存在换行符时为其下标，否则为整段文本末尾。
    static int findFirstLineEnd(CharSequence text) {
        if (text == null || text.length() == 0) {
            return 0;
        }
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                return i;
            }
        }
        return text.length();
    }

    // 将数据库中的标题与正文拼回单输入框文本：正文为空时仅展示标题行；
    // 兼容旧版新建笔记把整段多行文本同时写入 title 与 note 的历史数据，避免打开时正文重复。
    static String combineTitleAndNote(String title, String note) {
        String safeTitle = title == null ? "" : title;
        String safeNote = note == null ? "" : note;
        if (safeNote.isEmpty()) {
            return safeTitle;
        }
        if (safeTitle.indexOf('\n') >= 0 && safeTitle.equals(safeNote)) {
            return safeNote;
        }
        return safeTitle + "\n" + safeNote;
    }

    // 将输入框文本按首个换行符拆分为 [标题, 正文]；仅一行时全部归为标题、正文为空串。
    static String[] splitTitleAndNote(String editorText) {
        if (editorText == null || editorText.isEmpty()) {
            return new String[] { "", "" };
        }
        int newline = editorText.indexOf('\n');
        if (newline < 0) {
            return new String[] { editorText, "" };
        }
        return new String[] {
                editorText.substring(0, newline),
                editorText.substring(newline + 1)
        };
    }

    /**
     * Defines a custom EditText View that draws lines between each line of text that is displayed.
     */
    public static class LinedEditText extends EditText {
        private final Paint rulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float baselineGap;

        // This constructor is used by LayoutInflater
        public LinedEditText(Context context, AttributeSet attrs) {
            super(context, attrs);
            float density = getResources().getDisplayMetrics().density;
            rulePaint.setStrokeWidth(Math.max(1f, density * 0.65f));
            baselineGap = density * 4;
        }

        // 切换纸张时只重画横线，输入框继续持有原有文本、选区和输入法连接。
        void setRuleColor(int color) {
            rulePaint.setColor(color);
            invalidate();
        }

        // 判断指定排版行是否属于第一段标题（含长标题自动折行产生的续行）。
        private boolean isTitleLine(Layout layout, int line, int firstLineEnd) {
            return layout.getLineStart(line) <= firstLineEnd;
        }

        /**
         * This is called to draw the LinedEditText object
         * @param canvas The canvas on which the background is drawn.
         */
        @Override
        protected void onDraw(Canvas canvas) {
            Layout layout = getLayout();
            if (layout != null && layout.getLineCount() > 0) {
                // 绘制坐标包含滚动偏移，只遍历当前视口内的排版行。
                int paddingTop = getExtendedPaddingTop();
                int top = getScrollY() + paddingTop;
                int bottom = getScrollY() + getHeight() - getExtendedPaddingBottom();
                int left = getCompoundPaddingLeft();
                int right = getWidth() - getCompoundPaddingRight();
                int first = layout.getLineForVertical(top - paddingTop);
                int last = layout.getLineForVertical(bottom - paddingTop);
                int firstLineEnd = findFirstLineEnd(getText());
                canvas.save();
                canvas.clipRect(left, top, right, bottom);
                float ruleY = 0f;
                for (int line = first; line <= last; line++) {
                    // 放大的标题行需要避开字母下行部，正文行仍沿用固定基线间距。
                    float gap = isTitleLine(layout, line, firstLineEnd)
                            ? Math.max(baselineGap, layout.getLineDescent(line))
                            : baselineGap;
                    ruleY = paddingTop + layout.getLineBaseline(line) + gap;
                    canvas.drawLine(left, ruleY, right, ruleY, rulePaint);
                }
                if (last == layout.getLineCount() - 1) {
                    // 仅当末两行均为正文时复用实际基线差，避免标题行高撑大下方空白区横线。
                    int step = getLineHeight();
                    if (last > 0 && !isTitleLine(layout, last, firstLineEnd)
                            && !isTitleLine(layout, last - 1, firstLineEnd)) {
                        step = layout.getLineBaseline(last) - layout.getLineBaseline(last - 1);
                    }
                    step = Math.max(1, step);
                    for (float y = ruleY + step; y < bottom; y += step) {
                        canvas.drawLine(left, y, right, y, rulePaint);
                    }
                }
                canvas.restore();
            }

            // Finishes up by calling the parent method
            super.onDraw(canvas);
        }
    }

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        // 跟随列表页的深浅色选择。
        ThemeHelper.applyNightMode(this, newBase);
    }

    /**
     * This method is called by Android when the Activity is first started. From the incoming
     * Intent, it determines what kind of editing is desired, and then does it.
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeHelper.setupSystemBars(this, false);

        /*
         * Creates an Intent to use when the Activity object's result is sent back to the
         * caller.
         */
        final Intent intent = getIntent();

        /*
         *  Sets up for the edit, based on the action specified for the incoming Intent.
         */

        // Gets the action that triggered the intent filter for this Activity
        final String action = intent.getAction();

        // For an edit action:
        if (Intent.ACTION_EDIT.equals(action)) {

            // Sets the Activity state to EDIT, and gets the URI for the data to be edited.
            mState = STATE_EDIT;
            mUri = intent.getData();

            // For an insert or paste action:
        } else if (Intent.ACTION_INSERT.equals(action)
                || Intent.ACTION_PASTE.equals(action)) {

            // Sets the Activity state to INSERT, gets the general note URI, and inserts an
            // empty record in the provider
            mState = STATE_INSERT;
            mUri = getContentResolver().insert(intent.getData(), null);

            /*
             * If the attempt to insert the new note fails, shuts down this Activity. The
             * originating Activity receives back RESULT_CANCELED if it requested a result.
             * Logs that the insert failed.
             */
            if (mUri == null) {

                // Writes the log identifier, a message, and the URI that failed.
                Log.e(TAG, "Failed to insert new note into " + getIntent().getData());

                // Closes the activity.
                finish();
                return;
            }

            // Since the new entry was created, this sets the result to be returned
            // set the result to be returned.
            setResult(RESULT_OK, (new Intent()).setAction(mUri.toString()));

        // If the action was other than EDIT or INSERT:
        } else {

            // Logs an error that the action was not understood, finishes the Activity, and
            // returns RESULT_CANCELED to an originating Activity.
            Log.e(TAG, "Unknown action, exiting");
            finish();
            return;
        }

        /*
         * Using the URI passed in with the triggering Intent, gets the note or notes in
         * the provider.
         * Note: This is being done on the UI thread. It will block the thread until the query
         * completes. In a sample app, going against a simple provider based on a local database,
         * the block will be momentary, but in a real app you should use
         * android.content.AsyncQueryHandler or android.os.AsyncTask.
         */
        mCursor = managedQuery(
            mUri,         // The URI that gets multiple notes from the provider.
            PROJECTION,   // A projection that returns the note ID and note content for each note.
            null,         // No "where" clause selection criteria.
            null,         // No "where" clause selection values.
            null          // Use the default sort order (modification date, descending)
        );

        // For a paste, initializes the data from clipboard.
        // (Must be done after mCursor is initialized.)
        if (Intent.ACTION_PASTE.equals(action)) {
            // Does the paste
            performPaste();
            // Switches the state to EDIT so the title can be modified.
            mState = STATE_EDIT;
        }

        // Sets the layout for this Activity. See res/layout/note_editor.xml
        setContentView(R.layout.note_editor);

        // Gets a handle to the EditText in the the layout.
        mText = findViewById(R.id.note);
        // 实时为正文第一行施加标题排版，换行后的正文保持常规字号。
        mText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                applyFirstLineTitleStyle(s);
            }
        });
        // 顶栏保留返回、品牌和菜单，标题直接在正文第一行编辑。
        ActionBar bar = getActionBar();
        if (bar != null) {
            bar.setDisplayOptions(ActionBar.DISPLAY_HOME_AS_UP | ActionBar.DISPLAY_SHOW_CUSTOM);
            bar.setCustomView(R.layout.editor_action_bar_title);
        }

        /*
         * If this Activity had stopped previously, its state was written the ORIGINAL_CONTENT
         * location in the saved Instance state. This gets the state.
         */
        if (savedInstanceState != null) {
            mOriginalTitle = savedInstanceState.getString(ORIGINAL_TITLE);
            mOriginalContent = savedInstanceState.getString(ORIGINAL_CONTENT);
        }
    }

    /**
     * This method is called when the Activity is about to come to the foreground. This happens
     * when the Activity comes to the top of the task stack, OR when it is first starting.
     *
     * Moves to the first note in the list, sets an appropriate title for the action chosen by
     * the user, puts the note contents into the TextView, and saves the original text as a
     * backup.
     */
    @Override
    protected void onResume() {
        super.onResume();
        if (mText == null) {
            return;
        }
        // 全局纸张选择随每次打开编辑页生效。
        applyPaper(ThemeHelper.usesWarmPaper(this));

        /*
         * mCursor is initialized, since onCreate() always precedes onResume for any running
         * process. This tests that it's not null, since it should always contain data.
         */
        if (mCursor != null) {
            // Requery in case something changed while paused (such as the title)
            mCursor.requery();

            /* Moves to the first record. Always call moveToFirst() before accessing data in
             * a Cursor for the first time. The semantics of using a Cursor are that when it is
             * created, its internal index is pointing to a "place" immediately before the first
             * record.
             */
            if (mCursor.moveToFirst()) {
                String savedTitle = getSavedNoteTitle();
                String savedNote = getSavedNoteText();
                String editorText;

                // Modifies the window title for the Activity according to the current Activity state.
                if (mState == STATE_EDIT) {
                    // 早期笔记或首行留空时沿用“无标题”作为窗口标题。
                    setTitle(TextUtils.isEmpty(savedTitle) ? getText(R.string.note_untitled)
                            : getString(R.string.title_edit, savedTitle));
                    // 将库中标题放到正文第一行，换行后接原有正文，统一在单输入框中编辑。
                    editorText = combineTitleAndNote(savedTitle, savedNote);
                // Sets the title to "create" for inserts
                } else if (mState == STATE_INSERT) {
                    setTitle(getText(R.string.title_create));
                    // 新建草稿保持空白，让用户直接从第一行开始输入标题。
                    editorText = "";
                } else {
                    editorText = "";
                }

                /*
                 * onResume() may have been called after the Activity lost focus (was paused).
                 * The user was either editing or creating a note when the Activity paused.
                 * The Activity should re-display the text that had been retrieved previously, but
                 * it should not move the cursor. This helps the user to continue editing or entering.
                 */
                mLoadedEditorText = editorText;
                mText.setTextKeepState(editorText);
                applyFirstLineTitleStyle(mText.getText());

                // 记录首次进入编辑页时的原始标题与正文，供撤销修改完整恢复。
                if (mOriginalContent == null) {
                    mOriginalTitle = mState == STATE_INSERT ? "" : savedTitle;
                    mOriginalContent = mState == STATE_INSERT ? "" : savedNote;
                }
            } else {
                setTitle(getText(R.string.error_title));
                mText.setText(getText(R.string.error_message));
            }

        /*
         * Something is wrong. The Cursor should always contain data. Report an error in the
         * note.
         */
        } else {
            setTitle(getText(R.string.error_title));
            mText.setText(getText(R.string.error_message));
        }
    }

    /**
     * This method is called when an Activity loses focus during its normal operation, and is then
     * later on killed. The Activity has a chance to save its state so that the system can restore
     * it.
     *
     * Notice that this method isn't a normal part of the Activity lifecycle. It won't be called
     * if the user simply navigates away from the Activity.
     */
    @Override
    protected void onSaveInstanceState(Bundle outState) {
        // Save away the original text, so we still have it if the activity
        // needs to be killed while paused.
        super.onSaveInstanceState(outState);
        outState.putString(ORIGINAL_TITLE, mOriginalTitle);
        outState.putString(ORIGINAL_CONTENT, mOriginalContent);
    }

    /**
     * This method is called when the Activity loses focus.
     *
     * For Activity objects that edit information, onPause() may be the one place where changes are
     * saved. The Android application model is predicated on the idea that "save" and "exit" aren't
     * required actions. When users navigate away from an Activity, they shouldn't have to go back
     * to it to complete their work. The act of going away should save everything and leave the
     * Activity in a state where Android can destroy it if necessary.
     *
     * 保存待提交的改动，退出时清理空草稿或内容被清空的笔记。
     */
    @Override
    protected void onPause() {
        super.onPause();

        /*
         * Tests to see that the query operation didn't fail (see onCreate()). The Cursor object
         * will exist, even if no records were returned, unless the query failed because of some
         * exception or error.
         *
         */
        if (mCursor != null) {

            // Get the current note text.
            String text = mText.getText().toString();
            int length = text.length();

            // 退出时删除空草稿和被清空的笔记，仅查看已有空笔记时保留原记录。
            boolean originallyEmpty = TextUtils.isEmpty(mOriginalTitle)
                    && TextUtils.isEmpty(mOriginalContent);
            if (isFinishing() && length == 0
                    && (mState == STATE_INSERT || !originallyEmpty)) {
                setResult(RESULT_CANCELED);
                deleteNote();

                /*
                 * Writes the edits to the provider. The note has been edited if an existing note was
                 * retrieved into the editor *or* if a new note was inserted. In the latter case,
                 * onCreate() inserted a new empty note into the provider, and it is this new note
                 * that is being edited.
                 */
            } else if (mState == STATE_EDIT) {
                // 未修改文本时跳过写库，避免仅查看或换纸误推进修改时间。
                if (!text.equals(mLoadedEditorText)) {
                    String[] parts = splitTitleAndNote(text);
                    updateNote(parts[1], parts[0]);
                    mLoadedEditorText = text;
                }
            } else if (mState == STATE_INSERT && length > 0) {
                // 新建笔记以第一行作为标题、其余行作为正文保存，并切换为编辑状态。
                String[] parts = splitTitleAndNote(text);
                updateNote(parts[1], parts[0]);
                mLoadedEditorText = text;
                mState = STATE_EDIT;
            }
        }
    }

    /**
     * This method is called when the user clicks the device's Menu button the first time for
     * this Activity. Android passes in a Menu object that is populated with items.
     *
     * Builds the menus for editing and inserting, and adds in alternative actions that
     * registered themselves to handle the MIME types for this application.
     *
     * @param menu A Menu object to which items should be added.
     * @return True to display the menu.
     */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate menu from XML resource
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.editor_options_menu, menu);

        // Only add extra menu items for a saved note 
        if (mState == STATE_EDIT) {
            // Append to the
            // menu items for any other activities that can do stuff with it
            // as well.  This does a query on the system for any activities that
            // implement the ALTERNATIVE_ACTION for our data, adding a menu item
            // for each one that is found.
            Intent intent = new Intent(null, mUri);
            intent.addCategory(Intent.CATEGORY_ALTERNATIVE);
            menu.addIntentOptions(Menu.CATEGORY_ALTERNATIVE, 0, 0,
                    new ComponentName(this, NoteEditor.class), null, intent, 0, null);
            // 标题已直接在正文第一行编辑，编辑页菜单隐藏独立的“修改标题”弹窗入口。
            hideTitleEditorMenuItem(menu);
        }

        return super.onCreateOptionsMenu(menu);
    }

    // 隐藏指向 TitleEditor 的附加菜单项，保留其他应用可能注册的 ALTERNATIVE 动作。
    private void hideTitleEditorMenuItem(Menu menu) {
        String titleEditorClass = TitleEditor.class.getName();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            Intent itemIntent = item.getIntent();
            if (itemIntent != null && itemIntent.getComponent() != null
                    && titleEditorClass.equals(itemIntent.getComponent().getClassName())) {
                item.setVisible(false);
            }
        }
    }

    // 为正文第一行维护大号粗体衬线标题样式，并清理从第一行或外部粘贴到正文中的多余样式。
    private void applyFirstLineTitleStyle(Editable editable) {
        if (editable == null) {
            return;
        }
        removeForeignTitleSpans(editable, RelativeSizeSpan.class, mTitleSizeSpan);
        removeForeignTitleSpans(editable, StyleSpan.class, mTitleStyleSpan);
        removeForeignTitleSpans(editable, TypefaceSpan.class, mTitleTypefaceSpan);

        int titleEnd = findFirstLineEnd(editable);
        if (titleEnd <= 0) {
            editable.removeSpan(mTitleSizeSpan);
            editable.removeSpan(mTitleStyleSpan);
            editable.removeSpan(mTitleTypefaceSpan);
            return;
        }
        applySpanIfNeeded(editable, mTitleSizeSpan, titleEnd);
        applySpanIfNeeded(editable, mTitleStyleSpan, titleEnd);
        applySpanIfNeeded(editable, mTitleTypefaceSpan, titleEnd);
    }

    private void applySpanIfNeeded(Editable editable, Object span, int end) {
        if (editable.getSpanStart(span) != 0 || editable.getSpanEnd(span) != end) {
            editable.setSpan(span, 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private <T> void removeForeignTitleSpans(Editable editable, Class<T> type, T keep) {
        T[] spans = editable.getSpans(0, editable.length(), type);
        for (T span : spans) {
            if (span != keep && (editable.getSpanFlags(span) & Spanned.SPAN_COMPOSING) == 0) {
                editable.removeSpan(span);
            }
        }
    }

    // 更新纸面、墨色与书签，输入框继续保留原来的选区和滚动状态。
    private void applyPaper(boolean warm) {
        Resources res = getResources();
        int ink = res.getColor(warm ? R.color.np_paper_warm_ink : R.color.np_editor_ink);
        int lines = res.getColor(warm ? R.color.np_paper_warm_line : R.color.np_editor_line);
        GradientDrawable page = (GradientDrawable) findViewById(R.id.editor_page).getBackground().mutate();
        page.setColor(res.getColor(warm ? R.color.np_paper_warm : R.color.np_paper_white));
        page.setStroke(Math.round(res.getDisplayMetrics().density), lines);
        ImageView bookmark = findViewById(R.id.editor_bookmark);
        bookmark.setColorFilter(res.getColor(warm ? R.color.np_paper_warm_tab : R.color.np_paper_white_tab));
        mText.setTextColor(ink);
        // 提示语跟随纸面墨色取半透明值，确保白纸、暖纸与深浅模式下均协调清晰。
        mText.setHintTextColor(Color.argb(0x73, Color.red(ink), Color.green(ink), Color.blue(ink)));
        mText.setRuleColor(lines);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        // 单选勾选反映已保存的纸张偏好。
        menu.findItem(ThemeHelper.usesWarmPaper(this) ? R.id.paper_warm : R.id.paper_white)
                .setChecked(true);
        // 比较当前完整文本与载入/初始文本，无论标题行还是正文改动都会显示“撤销修改”。
        String baseline = mLoadedEditorText != null ? mLoadedEditorText : "";
        String originalText = mOriginalContent != null
                ? combineTitleAndNote(mOriginalTitle, mOriginalContent) : baseline;
        String currentText = mText.getText().toString();
        boolean changed = !baseline.equals(currentText) || !originalText.equals(currentText);
        menu.findItem(R.id.menu_revert).setVisible(changed);
        return super.onPrepareOptionsMenu(menu);
    }

    /**
     * This method is called when a menu item is selected. Android passes in the selected item.
     * The switch statement in this method calls the appropriate method to perform the action the
     * user chose.
     *
     * @param item The selected MenuItem
     * @return True to indicate that the item was processed, and no further work is necessary. False
     * to proceed to further processing as indicated in the MenuItem object.
     */
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        // Handle all of the possible menu actions.
        int id = item.getItemId();
        if (id == R.id.paper_white || id == R.id.paper_warm) {
            // 外观选择只更新偏好和控件颜色，保留光标与滚动位置。
            boolean warm = id == R.id.paper_warm;
            ThemeHelper.setWarmPaper(this, warm);
            applyPaper(warm);
            item.setChecked(true);
            return true;
        }
        if (id == R.id.menu_save || id == android.R.id.home) {
            // 顶栏返回和保存均走 onPause 的原有写入流程。
            finish();
            return true;
        } else if (id == R.id.menu_delete) {
            deleteNote();
            finish();
            return true;
        } else if (id == R.id.menu_revert) {
            cancelNote();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

//BEGIN_INCLUDE(paste)
    /**
     * A helper method that replaces the note's data with the contents of the clipboard.
     */
    private final void performPaste() {

        // Gets a handle to the Clipboard Manager
        ClipboardManager clipboard = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);

        // Gets a content resolver instance
        ContentResolver cr = getContentResolver();

        // Gets the clipboard data from the clipboard
        ClipData clip = clipboard.getPrimaryClip();
        if (clip != null) {

            String text=null;
            String title=null;

            // Gets the first item from the clipboard data
            ClipData.Item item = clip.getItemAt(0);

            // Tries to get the item's contents as a URI pointing to a note
            Uri uri = item.getUri();

            // Tests to see that the item actually is an URI, and that the URI
            // is a content URI pointing to a provider whose MIME type is the same
            // as the MIME type supported by the Note pad provider.
            if (uri != null && NotePad.Notes.CONTENT_ITEM_TYPE.equals(cr.getType(uri))) {

                // The clipboard holds a reference to data with a note MIME type. This copies it.
                Cursor orig = cr.query(
                        uri,            // URI for the content provider
                        PROJECTION,     // Get the columns referred to in the projection
                        null,           // No selection variables
                        null,           // No selection variables, so no criteria are needed
                        null            // Use the default sort order
                );

                // If the Cursor is not null, and it contains at least one record
                // (moveToFirst() returns true), then this gets the note data from it.
                if (orig != null) {
                    if (orig.moveToFirst()) {
                        // 从被复制笔记自身的游标读取列下标，避免与当前游标投影耦合。
                        int colNoteIndex = orig.getColumnIndex(NotePad.Notes.COLUMN_NAME_NOTE);
                        int colTitleIndex = orig.getColumnIndex(NotePad.Notes.COLUMN_NAME_TITLE);
                        text = orig.getString(colNoteIndex);
                        title = orig.getString(colTitleIndex);
                    }

                    // Closes the cursor.
                    orig.close();
                }
            }

            // If the contents of the clipboard wasn't a reference to a note, then
            // this converts whatever it is to text.
            if (text == null) {
                String clipText = item.coerceToText(this).toString();
                // 粘贴纯文本时同样以第一行作为标题、其余行作为正文。
                String[] parts = splitTitleAndNote(clipText);
                title = parts[0];
                text = parts[1];
            }

            // Updates the current note with the retrieved title and text.
            updateNote(text, title);
        }
    }
//END_INCLUDE(paste)

    // 统一读取标题，将库中的空值按空字符串参与拼接与比较。
    private String getSavedNoteTitle() {
        int column = mCursor.getColumnIndexOrThrow(NotePad.Notes.COLUMN_NAME_TITLE);
        String title = mCursor.getString(column);
        return title == null ? "" : title;
    }

    // 统一读取正文，让显示、撤销比较和保存比较使用同一套空值规则。
    private String getSavedNoteText() {
        int column = mCursor.getColumnIndexOrThrow(NotePad.Notes.COLUMN_NAME_NOTE);
        String note = mCursor.getString(column);
        return note == null ? "" : note;
    }

    /**
     * Replaces the current note contents with the text and title provided as arguments.
     * @param text The new note contents to use.
     * @param title The new note title to use
     */
    private final void updateNote(String text, String title) {
        // 粘贴会在 onResume 前调用此方法，此时游标需要先定位到笔记行。
        if (!mCursor.moveToFirst()) {
            return;
        }

        String safeNote = text == null ? "" : text;
        // 只提交发生变化的字段，单改标题行或单改正文时互不影响。
        ContentValues values = new ContentValues();
        if (!safeNote.equals(getSavedNoteText())) {
            values.put(NotePad.Notes.COLUMN_NAME_NOTE, safeNote);
        }
        if (title != null && !title.equals(getSavedNoteTitle())) {
            values.put(NotePad.Notes.COLUMN_NAME_TITLE, title);
        }

        // 正文和标题都无变化时直接返回，避免仅查看时推进修改时间。
        if (values.size() == 0) {
            return;
        }
        values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, System.currentTimeMillis());

        /*
         * Updates the provider with the new values in the map. The ListView is updated
         * automatically. The provider sets this up by setting the notification URI for
         * query Cursor objects to the incoming URI. The content resolver is thus
         * automatically notified when the Cursor for the URI changes, and the UI is
         * updated.
         * Note: This is being done on the UI thread. It will block the thread until the
         * update completes. In a sample app, going against a simple provider based on a
         * local database, the block will be momentary, but in a real app you should use
         * android.content.AsyncQueryHandler or android.os.AsyncTask.
         */
        getContentResolver().update(
                mUri,    // The URI for the record to update.
                values,  // The map of column names and new values to apply to them.
                null,    // No selection criteria are used, so no where columns are necessary.
                null     // No where columns are used, so no where arguments are necessary.
            );


    }

    /**
     * This helper method cancels the work done on a note.  It deletes the note if it was
     * newly created, or reverts to the original text of the note i
     */
    private final void cancelNote() {
        if (mCursor != null) {
            if (mState == STATE_EDIT) {
                // 仅当库中已写入中途修改时才回写原始标题与正文，关闭游标以跳过 onPause 写库。
                boolean needsRestore = mCursor.moveToFirst()
                        && (!getSavedNoteTitle().equals(mOriginalTitle == null ? "" : mOriginalTitle)
                        || !getSavedNoteText().equals(mOriginalContent == null ? "" : mOriginalContent));
                mCursor.close();
                mCursor = null;
                if (needsRestore) {
                    ContentValues values = new ContentValues();
                    values.put(NotePad.Notes.COLUMN_NAME_TITLE,
                            mOriginalTitle == null ? "" : mOriginalTitle);
                    values.put(NotePad.Notes.COLUMN_NAME_NOTE,
                            mOriginalContent == null ? "" : mOriginalContent);
                    getContentResolver().update(mUri, values, null, null);
                }
            } else if (mState == STATE_INSERT) {
                // We inserted an empty note, make sure to delete it
                deleteNote();
            }
        }
        setResult(RESULT_CANCELED);
        finish();
    }

    /**
     * Take care of deleting a note.  Simply deletes the entry.
     */
    private final void deleteNote() {
        if (mCursor != null) {
            mCursor.close();
            mCursor = null;
            getContentResolver().delete(mUri, null, null);
            mText.setText("");
        }
    }
}

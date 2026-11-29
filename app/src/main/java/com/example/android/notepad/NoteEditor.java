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
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.AttributeSet;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
            NotePad.Notes.COLUMN_NAME_NOTE,
            NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE,
            NotePad.Notes.COLUMN_NAME_MARKDOWN,
            NotePad.Notes.COLUMN_NAME_PINNED,
            NotePad.Notes.COLUMN_NAME_COLOR,
            NotePad.Notes.COLUMN_NAME_TYPE
    };

    // A label for the saved state of the activity
    private static final String ORIGINAL_CONTENT = "origContent";
    // 保存打开笔记时的原始标题，供撤销修改与界面重建恢复使用。
    private static final String ORIGINAL_TITLE = "origTitle";
    // 打开笔记时的修改时间。撤销写回原文时一并恢复，避免撤销把笔记顶到列表最前。
    private static final String ORIGINAL_MODIFIED = "origModified";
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
    private TextView mStatsView;
    // T14 Markdown 阅读预览区（使用带随动纸纹与横线的 LinedPreviewTextView）与底部悬浮工具坞。
    private View mPreviewScroll;
    private LinedPreviewTextView mPreviewText;
    private View mMarkdownToolbarScroll;
    private View mInsertToolbarScroll;
    private View mMarkdownToolbarDivider;
    private View mInsertToolbarDivider;
    private TextView mMarkdownActiveToggleChip;
    // 当前笔记是否启用 Markdown、是否置顶、笔记形态（小记/文档）及色标键。
    private boolean mNoteMarkdown;
    private boolean mNotePinned;
    private int mNoteType = NotePad.Notes.TYPE_QUICK_NOTE;
    private boolean mIsDocumentMode;
    private String mNoteColor;
    private boolean mPreviewMode;
    private boolean mHandlingAutoContinue;
    private boolean mApplyingLiveMarkdown;
    private boolean mUndoAttachedAndLoaded;
    private int mLastDocCursorLine = -2;
    private int mPendingNewlineIndex = -1;
    private static final Pattern MD_ORDERED_PREFIX = Pattern.compile("^(\\d+)\\.\\s(.*)$");
    private String mOriginalTitle;
    private String mOriginalContent;
    // 打开时的修改时间；-1 表示库中没有这一列或值为空。
    private long mOriginalModified = -1;
    private TextView mActionTitle;
    private View mHeaderMeta;
    private View mHeaderPreviewBadge;
    private TextView mHeaderState;
    // T20 语雀风文档模式控件与撤销重做管理器。
    private View mDocTopBar;
    private TextView mDocTopTitle;
    private ImageButton mDocBtnUndo;
    private ImageButton mDocBtnRedo;
    private View mDocTitleContainer;
    private EditText mDocTitleInput;
    private View mDocSubToolbarScroll;
    private LinearLayout mDocSubToolbar;
    private View mDocBottomDivider;
    private View mDocBottomBar;
    private ImageButton mDocToolInsert;
    private TextView mDocToolHeading;
    private TextView mDocToolFormat;
    private ImageButton mDocToolList;
    private ImageButton mDocToolTask;
    private ImageButton mDocToolBlock;
    private ImageButton mDocToolKeyboard;
    private int mActiveDocSubGroup = -1;
    private UndoRedoHelper mUndoRedoHelper;
    // 记录最近一次载入或保存后的标题与输入框文本，用于准确判断用户是否做了改动。
    private String mLoadedTitle = "";
    private String mLoadedEditorText;
    // 记录已应用的字体、字号、行距和外框氛围色，仅在真实变化时更新，避免切纸张抖动滚动位置。
    private String mAppliedFont;
    private int mAppliedSizeSp = -1;
    private String mAppliedSpacing;
    private int mAppliedOuterColor = 0;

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
        private final Paint secondaryRulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint marginPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path rulePath = new Path();
        private final float density;
        private final float baselineGap;
        private final DashPathEffect dashedEffect;
        private final DashPathEffect dottedEffect;
        private String ruleStyle = EditorStylePrefs.RULE_SOLID;
        private boolean kraftTextureEnabled;
        private Bitmap grainBitmap;
        private Runnable scrollCallback;
        private Runnable selectionCallback;
        private boolean quickModeTaskToggle;
        private float touchDownX;
        private float touchDownY;

        void setScrollCallback(Runnable callback) {
            scrollCallback = callback;
        }

        void setSelectionCallback(Runnable callback) {
            selectionCallback = callback;
        }

        /** 开启后点按行首复选框区域可直接原地切换待办勾选状态（- [ ] ↔ - [x]）。 */
        void setQuickModeTaskToggle(boolean enabled) {
            quickModeTaskToggle = enabled;
        }

        @Override
        protected void onScrollChanged(int horiz, int vert, int oldHoriz, int oldVert) {
            super.onScrollChanged(horiz, vert, oldHoriz, oldVert);
            if (scrollCallback != null) {
                scrollCallback.run();
            }
        }

        @Override
        protected void onSelectionChanged(int selStart, int selEnd) {
            super.onSelectionChanged(selStart, selEnd);
            Editable text = getText();
            if (quickModeTaskToggle && selStart == selEnd && selStart > 0 && text != null) {
                int lineStart = selStart;
                while (lineStart > 0 && text.charAt(lineStart - 1) != '\n') {
                    lineStart--;
                }
                // 光标不得落入图形复选框替换区间内部，自动吸附到方框右侧。
                if (lineStart + 6 <= text.length() && selStart > lineStart && selStart < lineStart + 6) {
                    String prefix = text.subSequence(lineStart, lineStart + 6).toString();
                    if ("- [ ] ".equals(prefix) || "- [x] ".equals(prefix) || "- [X] ".equals(prefix)) {
                        setSelection(lineStart + 6);
                        return;
                    }
                }
            }
            if (selectionCallback != null) {
                selectionCallback.run();
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (quickModeTaskToggle && getLayout() != null) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    touchDownX = event.getX();
                    touchDownY = event.getY();
                } else if (action == MotionEvent.ACTION_UP) {
                    float slop = 12f * density;
                    float tapX = event.getX();
                    if (Math.abs(tapX - touchDownX) < slop
                            && Math.abs(event.getY() - touchDownY) < slop
                            && tapX <= getCompoundPaddingLeft() + 34f * density) {
                        Layout layout = getLayout();
                        int y = (int) (event.getY() - getTotalPaddingTop() + getScrollY());
                        int line = layout.getLineForVertical(Math.max(0, y));
                        int lineStart = layout.getLineStart(line);
                        if (MarkdownStyler.toggleTaskAtLineOffset(getText(), lineStart)) {
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            return true;
                        }
                    }
                }
            }
            return super.onTouchEvent(event);
        }

        // This constructor is used by LayoutInflater
        public LinedEditText(Context context, AttributeSet attrs) {
            super(context, attrs);
            density = getResources().getDisplayMetrics().density;
            float stroke = Math.max(1f, density * 0.7f);
            rulePaint.setStyle(Paint.Style.STROKE);
            rulePaint.setStrokeWidth(stroke);
            secondaryRulePaint.setStyle(Paint.Style.STROKE);
            secondaryRulePaint.setStrokeWidth(Math.max(1f, density * 0.55f));
            marginPaint.setStyle(Paint.Style.STROKE);
            marginPaint.setStrokeWidth(Math.max(1f, density * 1.1f));
            dotPaint.setStyle(Paint.Style.FILL);
            baselineGap = density * 4;
            dashedEffect = new DashPathEffect(new float[] { density * 6f, density * 4f }, 0f);
            dottedEffect = new DashPathEffect(new float[] { density * 1.5f, density * 4.5f }, 0f);
        }

        // 切换纸张时只重画横线，输入框继续持有原有文本、选区和输入法连接。
        void setRuleColor(int color) {
            rulePaint.setColor(color);
            secondaryRulePaint.setColor(Color.argb(
                    Math.max(30, Math.round(Color.alpha(color) * 0.65f)),
                    Color.red(color), Color.green(color), Color.blue(color)));
            dotPaint.setColor(color);
            invalidate();
        }

        // 设置文字底部横线与纸面格纹样式，切换时实时重绘不丢光标与选区。
        void setRuleStyle(String style) {
            ruleStyle = style == null ? EditorStylePrefs.RULE_SOLID : style;
            if (EditorStylePrefs.RULE_DASHED.equals(ruleStyle)) {
                rulePaint.setPathEffect(dashedEffect);
                rulePaint.setStrokeCap(Paint.Cap.BUTT);
            } else if (EditorStylePrefs.RULE_DOTTED.equals(ruleStyle)) {
                rulePaint.setPathEffect(dottedEffect);
                rulePaint.setStrokeCap(Paint.Cap.ROUND);
            } else {
                rulePaint.setPathEffect(null);
                rulePaint.setStrokeCap(Paint.Cap.BUTT);
            }
            invalidate();
        }

        // 读取当前生效的线格样式，便于状态联动与测试断言。
        String getRuleStyle() {
            return ruleStyle;
        }

        // 设置页边竖栏线的强调色。
        void setMarginAccentColor(int color) {
            marginPaint.setColor(color);
            invalidate();
        }

        // 为复古牛皮纸叠加轻量程序化纸纤维纹理，不引入额外大图资源。
        void setKraftTextureEnabled(boolean enabled, boolean nightMode) {
            kraftTextureEnabled = enabled;
            if (enabled) {
                ensureGrainShader(nightMode);
            }
            invalidate();
        }

        private void ensureGrainShader(boolean nightMode) {
            int size = Math.max(48, Math.round(64 * density));
            if (grainBitmap != null) {
                grainBitmap.recycle();
                grainBitmap = null;
            }
            grainBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(grainBitmap);
            Paint speck = new Paint();
            int baseColor = nightMode ? Color.WHITE : 0xFF5A3D1E;
            int seed = 1337;
            for (int i = 0; i < 140; i++) {
                seed = seed * 1103515245 + 12345;
                int x = Math.abs(seed >>> 16) % size;
                seed = seed * 1103515245 + 12345;
                int y = Math.abs(seed >>> 16) % size;
                int alpha = (i % 3 == 0) ? 14 : 8;
                speck.setColor(Color.argb(alpha, Color.red(baseColor),
                        Color.green(baseColor), Color.blue(baseColor)));
                c.drawRect(x, y, x + Math.max(1f, density * 0.9f),
                        y + Math.max(1f, density * 0.6f), speck);
            }
            grainPaint.setShader(new BitmapShader(
                    grainBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            grainPaint.setShader(null);
            if (grainBitmap != null) {
                grainBitmap.recycle();
                grainBitmap = null;
            }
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
            if (kraftTextureEnabled && grainPaint.getShader() != null) {
                canvas.drawRect(getScrollX(), getScrollY(),
                        getScrollX() + getWidth(), getScrollY() + getHeight(), grainPaint);
            }

            Layout layout = getLayout();
            if (!EditorStylePrefs.RULE_NONE.equals(ruleStyle)
                    && layout != null && layout.getLineCount() > 0) {
                // 绘制坐标包含滚动偏移，只遍历当前视口内的排版行。
                int paddingTop = getExtendedPaddingTop();
                int top = getScrollY() + paddingTop;
                int bottom = getScrollY() + getHeight() - getExtendedPaddingBottom();
                int left = getCompoundPaddingLeft();
                int right = getWidth() - getCompoundPaddingRight();
                int first = layout.getLineForVertical(top - paddingTop);
                int last = layout.getLineForVertical(bottom - paddingTop);
                int firstLineEnd = findFirstLineEnd(getText());
                int step = bodyRuleStep(layout, firstLineEnd);
                float[] ruleYs = contentRuleYs(layout, firstLineEnd, step);

                canvas.save();
                canvas.clipRect(left, top, right, bottom);

                // 方格纸在绘制横线前先铺纵向等距网格线。
                if (EditorStylePrefs.RULE_GRID.equals(ruleStyle)) {
                    for (float x = left; x <= right; x += step) {
                        canvas.drawLine(x, top, x, bottom, secondaryRulePaint);
                    }
                }

                float ruleY = 0f;
                for (int line = first; line <= last && line < ruleYs.length; line++) {
                    ruleY = ruleYs[line];
                    drawSingleRuleRow(canvas, left, right, ruleY, step);
                }
                if (last == layout.getLineCount() - 1) {
                    for (float y = ruleY + step; y < bottom; y += step) {
                        drawSingleRuleRow(canvas, left, right, y, step);
                    }
                }

                // 页边竖栏线绘制在左侧页边距内，紧贴文字左侧而不穿过正文字符。
                canvas.restore();
                if (EditorStylePrefs.RULE_MARGIN.equals(ruleStyle)) {
                    canvas.save();
                    canvas.clipRect(0, top, getWidth(), bottom);
                    float marginX = Math.max(density * 8f, left - density * 7f);
                    canvas.drawLine(marginX, top, marginX, bottom, marginPaint);
                    canvas.restore();
                }
            }

            // Finishes up by calling the parent method
            super.onDraw(canvas);
        }

        /**
         * 正文行距。不用标题行的基线差，否则放大后的标题会把下面的格子撑开。
         */
        private int bodyRuleStep(Layout layout, int firstLineEnd) {
            int last = layout.getLineCount() - 1;
            int step = getLineHeight();
            if (last > 0 && !isTitleLine(layout, last, firstLineEnd)
                    && !isTitleLine(layout, last - 1, firstLineEnd)) {
                step = layout.getLineBaseline(last) - layout.getLineBaseline(last - 1);
            }
            return Math.max(1, step);
        }

        /**
         * 每行横线的纵坐标。标题字号更大，若只把标题线向下挪、正文线仍贴着较小的固定间隙，
         * 标题和下一行之间的间距就会被压短。这里按各行自己的下伸部取位置，并保证相邻横线
         * 至少隔一个正文行距。
         */
        /** 当前排版下各行横线的纵坐标，测试用来核对标题后的行距没有被压短。 */
        float[] drawnContentRuleYs() {
            Layout layout = getLayout();
            if (layout == null) {
                return new float[0];
            }
            int firstLineEnd = findFirstLineEnd(getText());
            return contentRuleYs(layout, firstLineEnd, bodyRuleStep(layout, firstLineEnd));
        }

        float[] contentRuleYs(Layout layout, int firstLineEnd, int step) {
            int count = layout.getLineCount();
            float[] ys = new float[count];
            float previous = -100000f;
            int paddingTop = getExtendedPaddingTop();
            for (int line = 0; line < count; line++) {
                float gap = Math.max(baselineGap, layout.getLineDescent(line));
                float y = paddingTop + layout.getLineBaseline(line) + gap;
                if (y < previous + step) {
                    y = previous + step;
                }
                ys[line] = y;
                previous = y;
            }
            return ys;
        }

        private void drawSingleRuleRow(Canvas canvas, int left, int right, float y, int step) {
            if (EditorStylePrefs.RULE_DOT_GRID.equals(ruleStyle)) {
                float radius = Math.max(1f, density * 1.1f);
                for (float x = left + radius; x <= right; x += step) {
                    canvas.drawCircle(x, y, radius, dotPaint);
                }
                return;
            }
            if (EditorStylePrefs.RULE_DASHED.equals(ruleStyle)
                    || EditorStylePrefs.RULE_DOTTED.equals(ruleStyle)) {
                // 使用 drawPath 确保硬件加速画布在各版本系统上都正确呈现 DashPathEffect。
                rulePath.reset();
                rulePath.moveTo(left, y);
                rulePath.lineTo(right, y);
                canvas.drawPath(rulePath, rulePaint);
                return;
            }
            canvas.drawLine(left, y, right, y, rulePaint);
            if (EditorStylePrefs.RULE_DOUBLE.equals(ruleStyle)) {
                canvas.drawLine(left, y + density * 2.2f, right, y + density * 2.2f, secondaryRulePaint);
            }
        }
    }

    /**
     * 阅读预览态专用的随动信纸 TextView：在渲染富文本下方绘制与内容同步滚动的横线、格纹、页边栏或牛皮纸颗粒，
     * 并自动跳过第 0 行大标题以及代码块、引用块、水平分割线所在行，实现兼顾纸感与可读性的阅读体验。
     */
    public static class LinedPreviewTextView extends TextView {
        private final Paint rulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint secondaryRulePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint marginPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint grainPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path rulePath = new Path();
        private final float density;
        private final float baselineGap;
        private final DashPathEffect dashedEffect;
        private final DashPathEffect dottedEffect;
        private String ruleStyle = EditorStylePrefs.RULE_SOLID;
        private boolean kraftTextureEnabled;
        private Bitmap grainBitmap;

        public LinedPreviewTextView(Context context, AttributeSet attrs) {
            super(context, attrs);
            density = getResources().getDisplayMetrics().density;
            rulePaint.setStyle(Paint.Style.STROKE);
            rulePaint.setStrokeWidth(Math.max(1f, density * 0.65f));
            secondaryRulePaint.setStyle(Paint.Style.STROKE);
            secondaryRulePaint.setStrokeWidth(Math.max(1f, density * 0.5f));
            marginPaint.setStyle(Paint.Style.STROKE);
            marginPaint.setStrokeWidth(Math.max(1f, density * 1.1f));
            dotPaint.setStyle(Paint.Style.FILL);
            baselineGap = density * 4f;
            dashedEffect = new DashPathEffect(new float[] { density * 6f, density * 4f }, 0f);
            dottedEffect = new DashPathEffect(new float[] { density * 1.5f, density * 4.5f }, 0f);
        }

        void updateStyle(String style, int lineColor, int marginColor,
                boolean kraft, boolean nightMode) {
            ruleStyle = style == null ? EditorStylePrefs.RULE_SOLID : style;
            int softLine = Color.argb(Math.max(24, Math.round(Color.alpha(lineColor) * 0.65f)),
                    Color.red(lineColor), Color.green(lineColor), Color.blue(lineColor));
            rulePaint.setColor(softLine);
            secondaryRulePaint.setColor(Color.argb(
                    Math.max(20, Math.round(Color.alpha(softLine) * 0.65f)),
                    Color.red(softLine), Color.green(softLine), Color.blue(softLine)));
            dotPaint.setColor(softLine);
            marginPaint.setColor(marginColor);
            if (EditorStylePrefs.RULE_DASHED.equals(ruleStyle)) {
                rulePaint.setPathEffect(dashedEffect);
                rulePaint.setStrokeCap(Paint.Cap.BUTT);
            } else if (EditorStylePrefs.RULE_DOTTED.equals(ruleStyle)) {
                rulePaint.setPathEffect(dottedEffect);
                rulePaint.setStrokeCap(Paint.Cap.ROUND);
            } else {
                rulePaint.setPathEffect(null);
                rulePaint.setStrokeCap(Paint.Cap.BUTT);
            }
            kraftTextureEnabled = kraft;
            if (kraft) {
                buildGrain(nightMode);
            }
            invalidate();
        }

        private void buildGrain(boolean nightMode) {
            int size = Math.max(48, Math.round(64 * density));
            if (grainBitmap != null) {
                grainBitmap.recycle();
            }
            grainBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(grainBitmap);
            Paint speck = new Paint();
            int baseColor = nightMode ? Color.WHITE : 0xFF5A3D1E;
            int seed = 1337;
            for (int i = 0; i < 140; i++) {
                seed = seed * 1103515245 + 12345;
                int x = Math.abs(seed >>> 16) % size;
                seed = seed * 1103515245 + 12345;
                int y = Math.abs(seed >>> 16) % size;
                int alpha = (i % 3 == 0) ? 14 : 8;
                speck.setColor(Color.argb(alpha, Color.red(baseColor),
                        Color.green(baseColor), Color.blue(baseColor)));
                c.drawRect(x, y, x + Math.max(1f, density * 0.9f),
                        y + Math.max(1f, density * 0.6f), speck);
            }
            grainPaint.setShader(new BitmapShader(
                    grainBitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            grainPaint.setShader(null);
            if (grainBitmap != null) {
                grainBitmap.recycle();
                grainBitmap = null;
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (kraftTextureEnabled && grainPaint.getShader() != null) {
                canvas.drawRect(0, 0, w, h, grainPaint);
            }
            Layout layout = getLayout();
            if (!EditorStylePrefs.RULE_NONE.equals(ruleStyle)
                    && layout != null && layout.getLineCount() > 0) {
                int paddingTop = getExtendedPaddingTop();
                int top = paddingTop;
                int bottom = Math.max(h - getExtendedPaddingBottom(), paddingTop + layout.getHeight());
                int left = getCompoundPaddingLeft();
                int right = w - getCompoundPaddingRight();
                CharSequence cs = getText();
                Spanned spanned = cs instanceof Spanned ? (Spanned) cs : null;
                int firstLineEnd = findFirstLineEnd(cs);
                int count = layout.getLineCount();
                int step = Math.max(1, getLineHeight());
                if (count > 1) {
                    int bDiff = layout.getLineBaseline(count - 1) - layout.getLineBaseline(count - 2);
                    if (bDiff > 0) {
                        step = bDiff;
                    }
                }

                canvas.save();
                canvas.clipRect(left, top, right, bottom);
                if (EditorStylePrefs.RULE_GRID.equals(ruleStyle)) {
                    for (float x = left; x <= right; x += step) {
                        canvas.drawLine(x, top, x, bottom, secondaryRulePaint);
                    }
                }
                for (int line = 0; line < count; line++) {
                    int ls = layout.getLineStart(line);
                    int le = layout.getLineEnd(line);
                    // 第 0 行大标题以及代码块/引用块/水平分割线所在行跳过横线，防止穿透块级框线。
                    if (ls <= firstLineEnd) {
                        continue;
                    }
                    if (spanned != null && spanned.getSpans(
                            ls, le, MarkdownRenderer.BlockDecorSpan.class).length > 0) {
                        continue;
                    }
                    float gap = Math.max(baselineGap, layout.getLineDescent(line));
                    float y = paddingTop + layout.getLineBaseline(line) + gap;
                    drawPreviewRuleRow(canvas, left, right, y, step);
                }
                canvas.restore();

                if (EditorStylePrefs.RULE_MARGIN.equals(ruleStyle)) {
                    canvas.save();
                    canvas.clipRect(0, top, w, bottom);
                    float marginX = Math.max(density * 8f, left - density * 7f);
                    canvas.drawLine(marginX, top, marginX, bottom, marginPaint);
                    canvas.restore();
                }
            }
            super.onDraw(canvas);
        }

        private void drawPreviewRuleRow(Canvas canvas, int left, int right, float y, int step) {
            if (EditorStylePrefs.RULE_DOT_GRID.equals(ruleStyle)) {
                float radius = Math.max(1f, density * 1.05f);
                for (float x = left + radius; x <= right; x += step) {
                    canvas.drawCircle(x, y, radius, dotPaint);
                }
                return;
            }
            if (EditorStylePrefs.RULE_DASHED.equals(ruleStyle)
                    || EditorStylePrefs.RULE_DOTTED.equals(ruleStyle)) {
                rulePath.reset();
                rulePath.moveTo(left, y);
                rulePath.lineTo(right, y);
                canvas.drawPath(rulePath, rulePaint);
                return;
            }
            canvas.drawLine(left, y, right, y, rulePaint);
            if (EditorStylePrefs.RULE_DOUBLE.equals(ruleStyle)) {
                canvas.drawLine(left, y + density * 2.2f, right, y + density * 2.2f, secondaryRulePaint);
            }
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
        ThemeHelper.applyAccentOverlay(this);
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

            // 新建记录：区分从分流面板传入的「文档」形态与默认（兼容旧测试的小记/内联标题）形态。
            mState = STATE_INSERT;
            int requestedType = intent.getIntExtra(
                    NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_QUICK_NOTE);
            ContentValues initValues = null;
            if (requestedType == NotePad.Notes.TYPE_DOCUMENT) {
                mNoteType = NotePad.Notes.TYPE_DOCUMENT;
                mIsDocumentMode = true;
                mNoteMarkdown = true;
                initValues = new ContentValues();
                initValues.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_DOCUMENT);
                initValues.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 1);
                initValues.put(NotePad.Notes.COLUMN_NAME_TITLE, "");
                initValues.put(NotePad.Notes.COLUMN_NAME_NOTE, "");
            }
            mUri = getContentResolver().insert(intent.getData(), initValues);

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
        setupEditorWindowInsets();

        // Gets a handle to the EditText in the the layout.
        mText = findViewById(R.id.note);
        mStatsView = findViewById(R.id.editor_stats);
        mPreviewScroll = findViewById(R.id.markdown_preview_scroll);
        mPreviewText = findViewById(R.id.markdown_preview);
        mMarkdownToolbarScroll = findViewById(R.id.markdown_toolbar_scroll);
        mInsertToolbarScroll = findViewById(R.id.insert_toolbar_scroll);
        mDocTopBar = findViewById(R.id.doc_top_bar);
        mDocTopTitle = findViewById(R.id.doc_top_title);
        mDocBtnUndo = findViewById(R.id.doc_btn_undo);
        mDocBtnRedo = findViewById(R.id.doc_btn_redo);
        mDocTitleContainer = findViewById(R.id.doc_title_container);
        mDocTitleInput = findViewById(R.id.doc_title_input);
        mDocSubToolbarScroll = findViewById(R.id.doc_sub_toolbar_scroll);
        mDocSubToolbar = findViewById(R.id.doc_sub_toolbar);
        mDocBottomDivider = findViewById(R.id.doc_bottom_divider);
        mDocBottomBar = findViewById(R.id.doc_bottom_bar);
        if (mPreviewText != null) {
            // 使阅读态中的待办复选框与链接可点击。
            mPreviewText.setMovementMethod(LinkMovementMethod.getInstance());
        }
        if (mText != null) {
            mText.setScrollCallback(this::updateHeaderScrollTransition);
            mText.setSelectionCallback(() -> {
                if (mIsDocumentMode) {
                    refreshDocumentLiveHighlightIfLineChanged();
                }
            });
            mText.setOnFocusChangeListener((v, hasFocus) -> {
                if (mIsDocumentMode) {
                    syncDocBottomBarState();
                    applyMarkdownHighlightIfEnabled(mText.getText());
                }
            });
        }
        setupDocumentChrome();
        if (mPreviewScroll != null) {
            mPreviewScroll.getViewTreeObserver().addOnScrollChangedListener(
                    this::updateHeaderScrollTransition);
        }
        View bookmark = findViewById(R.id.editor_bookmark);
        if (bookmark != null) {
            bookmark.setOnClickListener(v -> toggleNotePinFromEditor(v));
        }
        setupMarkdownToolbar();
        setupInsertToolbar();
        // 实时为正文第一行施加标题排版；开启 Markdown 时附带轻高亮、复选框退格整删与回车续行。
        mText.addTextChangedListener(new TextWatcher() {
            private int mPendingTaskDeleteStart = -1;
            private boolean mHandlingTaskDelete;

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if ((mIsDocumentMode || mNoteMarkdown) && !mHandlingAutoContinue && !mHandlingTaskDelete) {
                    mPendingTaskDeleteStart = MarkdownStyler.findTaskPrefixDeleteStart(
                            s, start, count, after);
                }
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!mHandlingAutoContinue && !mHandlingTaskDelete
                        && count == 1 && start >= 0 && start < s.length()
                        && s.charAt(start) == '\n'
                        && mNoteMarkdown) {
                    mPendingNewlineIndex = start;
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (mPendingTaskDeleteStart >= 0) {
                    int delStart = mPendingTaskDeleteStart;
                    mPendingTaskDeleteStart = -1;
                    if (delStart + 5 <= s.length()) {
                        String rest = s.subSequence(delStart, delStart + 5).toString();
                        if ("- [ ]".equals(rest) || "- [x]".equals(rest) || "- [X]".equals(rest)) {
                            mHandlingTaskDelete = true;
                            try {
                                s.delete(delStart, delStart + 5);
                            } finally {
                                mHandlingTaskDelete = false;
                            }
                        }
                    }
                }
                if (mPendingNewlineIndex >= 0) {
                    int newlineIdx = mPendingNewlineIndex;
                    mPendingNewlineIndex = -1;
                    tryAutoContinueMarkdownList(s, newlineIdx);
                }
                if (!mIsDocumentMode) {
                    applyFirstLineTitleStyle(s);
                    syncActionBarTitle(s);
                }
                applyMarkdownHighlightIfEnabled(s);
                updateStatsBar(s);
            }
        });
        // 顶栏配置自定义视图：纸面顶部展示实时保存胶囊，上滚越过首行时平滑淡入笔记标题。
        ActionBar bar = getActionBar();
        if (bar != null) {
            bar.setDisplayOptions(ActionBar.DISPLAY_HOME_AS_UP | ActionBar.DISPLAY_SHOW_CUSTOM);
            View custom = getLayoutInflater().inflate(R.layout.editor_action_bar_title, null);
            bar.setCustomView(custom, new ActionBar.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            mActionTitle = custom.findViewById(R.id.editor_title);
            mHeaderMeta = custom.findViewById(R.id.editor_header_meta);
            mHeaderPreviewBadge = custom.findViewById(R.id.editor_header_preview_badge);
            if (mHeaderPreviewBadge != null) {
                mHeaderPreviewBadge.setBackground(ThemeHelper.makeSoftBadgeDrawable(this, 999f));
                if (mHeaderPreviewBadge instanceof TextView) {
                    ((TextView) mHeaderPreviewBadge).setTextColor(ThemeHelper.accentMarkColor(this));
                }
            }
            mHeaderState = custom.findViewById(R.id.editor_header_state);
        }

        /*
         * If this Activity had stopped previously, its state was written the ORIGINAL_CONTENT
         * location in the saved Instance state. This gets the state.
         */
        if (savedInstanceState != null) {
            mOriginalTitle = savedInstanceState.getString(ORIGINAL_TITLE);
            mOriginalContent = savedInstanceState.getString(ORIGINAL_CONTENT);
            mOriginalModified = savedInstanceState.getLong(ORIGINAL_MODIFIED, -1);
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
        // 全局信纸与横线样式随每次打开编辑页生效。
        applyEditorStyle();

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
                mNoteType = getSavedNoteType();
                mIsDocumentMode = mNoteType == NotePad.Notes.TYPE_DOCUMENT;
                mNoteMarkdown = mIsDocumentMode || getSavedMarkdown() == 1;
                mNotePinned = getSavedPinned() == 1;
                mNoteColor = getSavedColorKey();
                syncBookmarkAppearance(EditorStylePrefs.getPaperStyle(this));
                syncDocumentModeChrome();
                String savedTitle = getSavedNoteTitle();
                String savedNote = getSavedNoteText();
                String editorText;

                if (mUndoRedoHelper != null) {
                    mUndoRedoHelper.setEnabled(false);
                }
                if (mIsDocumentMode) {
                    // 文档模式将标题与正文彻底拆到两个独立输入框，互不挤压或错位。
                    String docTitle = mState == STATE_INSERT ? "" : savedTitle;
                    String docBody = mState == STATE_INSERT ? "" : savedNote;
                    if (mState == STATE_INSERT) {
                        setTitle(getText(R.string.create_doc_title));
                    } else {
                        setTitle(TextUtils.isEmpty(savedTitle)
                                ? getText(R.string.note_untitled) : savedTitle);
                    }
                    mLoadedTitle = docTitle;
                    mLoadedEditorText = docBody;
                    if (mDocTitleInput != null && !docTitle.equals(mDocTitleInput.getText().toString())) {
                        mDocTitleInput.setTextKeepState(docTitle);
                    }
                    if (!docBody.equals(mText.getText().toString())) {
                        mText.setTextKeepState(docBody);
                    }
                    editorText = docBody;
                    if (!mUndoAttachedAndLoaded && mUndoRedoHelper != null) {
                        mUndoRedoHelper.attach(mDocTitleInput);
                        mUndoRedoHelper.attach(mText);
                        mUndoAttachedAndLoaded = true;
                    }
                    if (mUndoRedoHelper != null) {
                        mUndoRedoHelper.setEnabled(true);
                    }
                    if (mState == STATE_INSERT && mDocTitleInput != null) {
                        mDocTitleInput.requestFocus();
                    }
                    applyEditorStyle();
                } else {
                    // 兼容小记/旧版单输入框逻辑：将标题与正文拼在同一个文本内。
                    if (mState == STATE_EDIT) {
                        setTitle(TextUtils.isEmpty(savedTitle) ? getText(R.string.note_untitled)
                                : getString(R.string.title_edit, savedTitle));
                        editorText = combineTitleAndNote(savedTitle, savedNote);
                    } else if (mState == STATE_INSERT) {
                        setTitle(getText(R.string.title_create));
                        editorText = "";
                    } else {
                        editorText = "";
                    }
                    mLoadedTitle = savedTitle;
                    mLoadedEditorText = editorText;
                    mText.setTextKeepState(editorText);
                    applyFirstLineTitleStyle(mText.getText());
                    // 根据游标刚读取出的 mNoteMarkdown 同步纸面线格（开启 Markdown 时默认无横线）与视图状态。
                    applyEditorStyle();
                }

                // 记录首次进入编辑页时的原始标题与正文，供撤销修改完整恢复。
                if (mOriginalContent == null) {
                    mOriginalTitle = mState == STATE_INSERT ? "" : savedTitle;
                    mOriginalContent = mState == STATE_INSERT ? "" : savedNote;
                    mOriginalModified = mState == STATE_INSERT ? -1 : getSavedModified();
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
        outState.putLong(ORIGINAL_MODIFIED, mOriginalModified);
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
            boolean originallyEmpty = TextUtils.isEmpty(mOriginalTitle)
                    && TextUtils.isEmpty(mOriginalContent);
            if (mIsDocumentMode) {
                String docTitle = mDocTitleInput != null ? mDocTitleInput.getText().toString() : "";
                String docBody = mText.getText().toString();
                boolean bothEmpty = docTitle.trim().isEmpty() && docBody.isEmpty();
                if (isFinishing() && bothEmpty && (mState == STATE_INSERT || !originallyEmpty)) {
                    setResult(RESULT_CANCELED);
                    deleteNote();
                } else if (mState == STATE_EDIT) {
                    if (!docTitle.equals(mLoadedTitle) || !docBody.equals(mLoadedEditorText)) {
                        updateNote(docBody, docTitle);
                        mLoadedTitle = docTitle;
                        mLoadedEditorText = docBody;
                    }
                } else if (mState == STATE_INSERT && !bothEmpty) {
                    updateNote(docBody, docTitle);
                    mLoadedTitle = docTitle;
                    mLoadedEditorText = docBody;
                    mState = STATE_EDIT;
                }
                return;
            }

            // Get the current note text.
            String text = mText.getText().toString();
            int length = text.length();

            // 退出时删除空草稿和被清空的笔记，仅查看已有空笔记时保留原记录。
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

    // 顶栏显示第一行标题；第一行去掉空白后为空时显示「无标题」。
    private void syncActionBarTitle(CharSequence text) {
        if (mActionTitle == null) {
            return;
        }
        String raw = text == null ? "" : splitTitleAndNote(text.toString())[0];
        mActionTitle.setText(NotesList.titleForConfirm(this, raw));
    }

    // 为正文第一行维护大号粗体衬线标题样式（仅旧模式/小记全屏模式使用；文档模式已有独立标题框）。
    private void applyFirstLineTitleStyle(Editable editable) {
        if (editable == null || mIsDocumentMode) {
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
        // 仅在默认无衬线或衬线字体下保留衬线标题，选择等宽/细体时让首行标题跟随统一字体族。
        String font = EditorStylePrefs.getFontFamily(this);
        if (EditorStylePrefs.FONT_SANS.equals(font) || EditorStylePrefs.FONT_SERIF.equals(font)) {
            applySpanIfNeeded(editable, mTitleTypefaceSpan, titleEnd);
        } else {
            editable.removeSpan(mTitleTypefaceSpan);
        }
    }

    // 刷新纸面底部轻量字数与行数统计胶囊，并同步顶栏安静时间抬头或文档顶栏标题。
    private void updateStatsBar(CharSequence text) {
        String source = text == null ? "" : text.toString();
        String loaded = mLoadedEditorText == null ? "" : mLoadedEditorText;
        String docTitle = mDocTitleInput != null ? mDocTitleInput.getText().toString() : "";
        boolean saved = mIsDocumentMode
                ? (source.equals(loaded) && docTitle.equals(mLoadedTitle == null ? "" : mLoadedTitle))
                : source.equals(loaded);
        if (mDocTopTitle != null && mIsDocumentMode) {
            mDocTopTitle.setText(NotesList.titleForConfirm(this, docTitle));
        }
        // 只比较纯文本。换纸、字体和字号不改变这段文字，因此仍显示已保存。
        String status = saved
                ? getString(R.string.editor_status_saved)
                : getString(R.string.editor_status_unsaved);
        int dotColor = saved
                ? ThemeHelper.accentColor(this)
                : getResources().getColor(R.color.np_warning);

        if (mHeaderPreviewBadge != null) {
            mHeaderPreviewBadge.setVisibility(mPreviewMode ? View.VISIBLE : View.GONE);
        }
        if (mHeaderState != null) {
            long savedMod = (mCursor != null && !mCursor.isClosed() && mCursor.moveToFirst())
                    ? getSavedModified() : -1;
            if (mState == STATE_INSERT && savedMod <= 0) {
                mHeaderState.setText(R.string.title_create);
            } else if (savedMod > 0) {
                mHeaderState.setText(LocaleDateFormatter.formatModified(this, savedMod));
            } else {
                mHeaderState.setText(R.string.note_modified_unknown);
            }
        }

        if (mStatsView == null) {
            return;
        }
        int chars = 0;
        int lines = source.isEmpty() ? 0 : 1;
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '\n') {
                lines++;
            } else {
                chars++;
            }
        }
        String formatted = "● " + getString(R.string.editor_stats_format, chars, lines, status);
        SpannableString span = new SpannableString(formatted);
        span.setSpan(new ForegroundColorSpan(dotColor), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        mStatsView.setText(span);
    }

    /** 根据当前滚动高度在顶栏「实时状态胶囊」与「笔记标题」之间平滑交叉渐变。 */
    private void updateHeaderScrollTransition() {
        int scrollY = (mPreviewMode && mPreviewScroll != null)
                ? mPreviewScroll.getScrollY()
                : (mText != null ? mText.getScrollY() : 0);
        float density = getResources().getDisplayMetrics().density;
        float range = Math.max(1f, 32f * density);
        float progress = Math.max(0f, Math.min(1f, scrollY / range));
        if (mIsDocumentMode && mDocTopTitle != null) {
            mDocTopTitle.setAlpha(progress);
            return;
        }
        if (mActionTitle == null || mHeaderMeta == null) {
            return;
        }
        mActionTitle.setAlpha(progress);
        mActionTitle.setTranslationY((1f - progress) * 4f * density);
        mHeaderMeta.setAlpha(1f - progress);
        mHeaderMeta.setTranslationY(-progress * 4f * density);
    }

    /** 在编辑页点按右上角书签直接切换当前笔记的置顶状态，不推进修改时间。 */
    private void toggleNotePinFromEditor(View bookmarkView) {
        if (mUri == null) {
            return;
        }
        bookmarkView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        mNotePinned = !mNotePinned;
        ContentValues values = new ContentValues();
        values.put(NotePad.Notes.COLUMN_NAME_PINNED, mNotePinned ? 1 : 0);
        getContentResolver().update(mUri, values, null, null);
        if (mCursor != null && !mCursor.isClosed()) {
            mCursor.requery();
        }
        syncBookmarkAppearance(EditorStylePrefs.getPaperStyle(this));
        bookmarkView.setScaleX(0.8f);
        bookmarkView.setScaleY(0.75f);
        bookmarkView.animate().scaleX(1f).scaleY(1f).setDuration(280)
                .setInterpolator(new OvershootInterpolator(2.4f)).start();
        Toast.makeText(this, mNotePinned
                ? R.string.note_pin_toggled_on : R.string.note_pin_toggled_off,
                Toast.LENGTH_SHORT).show();
    }

    /** 刷新右上角书签图标：已置顶为同步笔记自身色标的实心书签，未置顶为上沿开口丝带线框书签。 */
    private void syncBookmarkAppearance(String paper) {
        ImageView bookmark = findViewById(R.id.editor_bookmark);
        if (bookmark == null) {
            return;
        }
        bookmark.setImageResource(mNotePinned
                ? R.drawable.ic_np_bookmark : R.drawable.ic_np_bookmark_outline);
        int tint = getResources().getColor(mNotePinned
                ? NotesList.colorResForKey(mNoteColor)
                : EditorStylePrefs.paperTabRes(paper));
        bookmark.setColorFilter(tint);
        bookmark.setAlpha(mNotePinned ? 1f : 0.55f);
        bookmark.setContentDescription(getString(mNotePinned
                ? R.string.note_action_unpin : R.string.note_action_pin));
    }

    private void applySpanIfNeeded(Editable editable, Object span, int end) {
        if (editable.getSpanStart(span) != 0 || editable.getSpanEnd(span) != end) {
            editable.setSpan(span, 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private <T> void removeForeignTitleSpans(Editable editable, Class<T> type, T keep) {
        T[] spans = editable.getSpans(0, editable.length(), type);
        for (T span : spans) {
            // 保留首行标题 span、Markdown 高亮 span 及输入法组合态 span。
            if (span != keep
                    && !(span instanceof MarkdownStyler.MdSpan)
                    && (editable.getSpanFlags(span) & Spanned.SPAN_COMPOSING) == 0) {
                editable.removeSpan(span);
            }
        }
    }

    // 开启 Markdown 时对正文施加轻量实时高亮（文档模式执行行级自动原位预览），关闭时彻底清理。
    private void applyMarkdownHighlightIfEnabled(Editable editable) {
        if (editable == null || mApplyingLiveMarkdown) {
            return;
        }
        mApplyingLiveMarkdown = true;
        try {
            if (mIsDocumentMode) {
                int ink = mText.getCurrentTextColor();
                int accent = ThemeHelper.accentColor(this);
                boolean previewAll = !mText.hasFocus();
                float density = getResources().getDisplayMetrics().density;
                MarkdownStyler.applyLiveDocument(editable, mText.getSelectionStart(),
                        mText.getSelectionEnd(), previewAll, ink, accent, density);
            } else if (mNoteMarkdown) {
                int ink = mText.getCurrentTextColor();
                int accent = ThemeHelper.accentColor(this);
                MarkdownStyler.apply(editable, ink, accent);
            } else {
                MarkdownStyler.clear(editable);
            }
        } finally {
            mApplyingLiveMarkdown = false;
        }
    }

    // Markdown 开启时，在无序/有序/待办列表行按回车自动续写前缀，空列表项再回车自动结束列表。
    private void tryAutoContinueMarkdownList(Editable s, int newlineIdx) {
        if (newlineIdx <= 0 || newlineIdx >= s.length() || s.charAt(newlineIdx) != '\n') {
            return;
        }
        int prevStart = newlineIdx - 1;
        while (prevStart > 0 && s.charAt(prevStart - 1) != '\n') {
            prevStart--;
        }
        // 非文档模式下第一行是标题行，不做列表自动续行；文档模式第 0 行即正文。
        if (!mIsDocumentMode && prevStart == 0) {
            return;
        }
        String prevLine = s.subSequence(prevStart, newlineIdx).toString();
        String insertPrefix = null;
        boolean emptyMarker = false;
        if (prevLine.equals("- [ ] ") || prevLine.equals("- [x] ") || prevLine.equals("- [X] ")
                || prevLine.equals("- ") || prevLine.equals("* ")) {
            emptyMarker = true;
        } else if (prevLine.startsWith("- [ ] ") || prevLine.startsWith("- [x] ")
                || prevLine.startsWith("- [X] ")) {
            insertPrefix = "- [ ] ";
        } else if (prevLine.startsWith("- ")) {
            insertPrefix = "- ";
        } else if (prevLine.startsWith("* ")) {
            insertPrefix = "* ";
        } else {
            Matcher ord = MD_ORDERED_PREFIX.matcher(prevLine);
            if (ord.matches()) {
                if (ord.group(2).trim().isEmpty()) {
                    emptyMarker = true;
                } else {
                    try {
                        int nextNum = Integer.parseInt(ord.group(1)) + 1;
                        insertPrefix = nextNum + ". ";
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        if (!emptyMarker && insertPrefix == null) {
            return;
        }
        mHandlingAutoContinue = true;
        try {
            if (emptyMarker) {
                s.delete(prevStart, newlineIdx + 1);
            } else {
                s.insert(newlineIdx + 1, insertPrefix);
            }
        } finally {
            mHandlingAutoContinue = false;
        }
    }

    // 构建底部可横滑的 Markdown 快捷格式条按钮（最左侧为可一键关闭的 MD 激活态胶囊，末尾附带时间与复制）。
    private void setupMarkdownToolbar() {
        LinearLayout bar = findViewById(R.id.markdown_toolbar);
        if (bar == null) {
            return;
        }
        bar.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        int textColor = getResources().getColor(R.color.np_text_primary);

        mMarkdownActiveToggleChip = addMarkdownToggleChip(bar, true, 6);
        mMarkdownToolbarDivider = createToolbarDivider(bar);

        final String[][] actions = {
                { "H", "prefix", "## " },
                { "B", "wrap", "**" },
                { "I", "wrap", "*" },
                { "S", "wrap", "~~" },
                { "</>", "wrap", "`" },
                { ">", "prefix", "> " },
                { "•", "prefix", "- " },
                { "☐", "prefix", "- [ ] " },
                { "—", "divider", "\n---\n" }
        };
        for (final String[] action : actions) {
            TextView btn = new TextView(this);
            btn.setText(action[0]);
            btn.setTextSize(13f);
            btn.setTypeface("I".equals(action[0])
                    ? Typeface.create(Typeface.SERIF, Typeface.ITALIC) : Typeface.DEFAULT_BOLD);
            btn.setGravity(Gravity.CENTER);
            btn.setTextColor(textColor);
            btn.setMinWidth(Math.round(38 * density));
            btn.setPadding(Math.round(11 * density), Math.round(7 * density),
                    Math.round(11 * density), Math.round(7 * density));
            btn.setBackgroundResource(R.drawable.bg_chip_interactive);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(Math.round(6 * density));
            btn.setLayoutParams(lp);
            btn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                applyMarkdownToolbarAction(action[1], action[2]);
            });
            bar.addView(btn);
        }
        // 末尾保留时间与整篇复制胶囊，保持两侧工具坞常用动作一致。
        addInsertChip(bar, R.drawable.ic_np_clock, getString(R.string.insert_time),
                false, 6, this::insertTimestamp);
        addInsertChip(bar, R.drawable.ic_np_copy, getString(R.string.menu_copy),
                false, 0, this::copyCurrentNoteText);
    }

    /** 未打开 Markdown 时的实用工具坞：四枚等比弹性胶囊铺满主区域，右侧分割线外为 MD 快捷开关。 */
    private void setupInsertToolbar() {
        LinearLayout bar = findViewById(R.id.insert_toolbar);
        if (bar == null) {
            return;
        }
        bar.removeAllViews();
        addInsertChip(bar, R.drawable.ic_np_clock, getString(R.string.insert_time),
                true, 6, this::insertTimestamp);
        addInsertChip(bar, R.drawable.ic_np_task, getString(R.string.insert_task),
                true, 6, this::insertTaskLine);
        addInsertChip(bar, R.drawable.ic_np_list, getString(R.string.insert_bullet),
                true, 6, this::insertBulletLine);
        addInsertChip(bar, R.drawable.ic_np_copy, getString(R.string.menu_copy),
                true, 6, this::copyCurrentNoteText);
        mInsertToolbarDivider = createToolbarDivider(bar);
        addMarkdownToggleChip(bar, false, 0);
    }

    // 创建带图标与单行文案的悬浮胶囊；flexFill=true 时配合 fillViewport 在窄距余量内等比撑满。
    private void addInsertChip(LinearLayout bar, int iconRes, String label,
            boolean flexFill, int marginEndDp, Runnable action) {
        float density = getResources().getDisplayMetrics().density;
        LinearLayout chip = new LinearLayout(this);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER);
        chip.setBackgroundResource(R.drawable.bg_chip_interactive);
        chip.setPadding(Math.round(10 * density), Math.round(7 * density),
                Math.round(10 * density), Math.round(7 * density));

        ImageView icon = new ImageView(this);
        int iconSize = Math.round(14 * density);
        icon.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
        icon.setImageResource(iconRes);
        icon.setColorFilter(ThemeHelper.accentColor(this));
        chip.addView(icon);

        TextView btn = new TextView(this);
        btn.setText(label);
        btn.setTextSize(13f);
        btn.setSingleLine(true);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(getResources().getColor(R.color.np_text_primary));
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.setMarginStart(Math.round(5 * density));
        btn.setLayoutParams(textLp);
        chip.addView(btn);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                flexFill ? 1f : 0f);
        if (marginEndDp > 0) {
            lp.setMarginEnd(Math.round(marginEndDp * density));
        }
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        bar.addView(chip);
    }

    // 在功能胶囊组与 MD 模式切换按钮之间插入竖向细分割线，随信纸线色联动。
    private View createToolbarDivider(LinearLayout bar) {
        float density = getResources().getDisplayMetrics().density;
        View divider = new View(this);
        divider.setBackgroundColor(getResources().getColor(R.color.np_hairline));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                Math.max(1, Math.round(density)), Math.round(18 * density));
        lp.setMarginStart(Math.round(2 * density));
        lp.setMarginEnd(Math.round(8 * density));
        divider.setLayoutParams(lp);
        bar.addView(divider);
        return divider;
    }

    // 创建一键切换 Markdown 模式的紧凑 MD 胶囊；开启态与未开启态分别落在左右两端构成镜像切换。
    private TextView addMarkdownToggleChip(LinearLayout bar, boolean active, int marginEndDp) {
        float density = getResources().getDisplayMetrics().density;
        TextView mdChip = new TextView(this);
        mdChip.setText("MD");
        mdChip.setTextSize(12f);
        mdChip.setSingleLine(true);
        mdChip.setTypeface(Typeface.DEFAULT_BOLD);
        mdChip.setGravity(Gravity.CENTER);
        mdChip.setContentDescription(getString(R.string.menu_markdown));
        mdChip.setPadding(Math.round(10 * density), Math.round(7 * density),
                Math.round(10 * density), Math.round(7 * density));
        mdChip.setTextColor(ThemeHelper.accentColor(this));
        if (active) {
            styleActiveMarkdownToggle(mdChip);
        } else {
            mdChip.setBackgroundResource(R.drawable.bg_chip_interactive);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 0f);
        if (marginEndDp > 0) {
            lp.setMarginEnd(Math.round(marginEndDp * density));
        }
        mdChip.setLayoutParams(lp);
        mdChip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            setMarkdownEnabled(!active);
        });
        bar.addView(mdChip);
        return mdChip;
    }

    private void styleActiveMarkdownToggle(TextView mdChip) {
        if (mdChip == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(14 * density);
        bg.setColor(ThemeHelper.accentSoftColor(this));
        bg.setStroke(Math.max(1, Math.round(density)), accent);
        mdChip.setBackground(bg);
        mdChip.setTextColor(accent);
    }

    private void applyMarkdownToolbarAction(String kind, String token) {
        if (mPreviewMode || mText == null) {
            return;
        }
        Editable editable = mText.getText();
        int start = Math.max(0, mText.getSelectionStart());
        int end = Math.max(0, mText.getSelectionEnd());
        if (start > end) {
            int tmp = start;
            start = end;
            end = tmp;
        }
        if ("wrap".equals(kind)) {
            if (end > start) {
                editable.insert(end, token);
                editable.insert(start, token);
                mText.setSelection(start + token.length(), end + token.length());
            } else {
                editable.insert(start, token + token);
                mText.setSelection(start + token.length());
            }
        } else if ("prefix".equals(kind)) {
            int lineStart = start;
            while (lineStart > 0 && editable.charAt(lineStart - 1) != '\n') {
                lineStart--;
            }
            // 旧模式第 0 行为标题，自动换行后再插前缀；文档模式第 0 行即正文。
            if (!mIsDocumentMode && lineStart == 0 && NoteEditor.findFirstLineEnd(editable) >= start) {
                int insertAt = NoteEditor.findFirstLineEnd(editable);
                editable.insert(insertAt, "\n" + token);
                mText.setSelection(insertAt + 1 + token.length());
            } else {
                editable.insert(lineStart, token);
                mText.setSelection(start + token.length());
            }
        } else if ("divider".equals(kind)) {
            editable.insert(end, token);
            mText.setSelection(end + token.length());
        }
    }

    /** 把 Markdown 开关写到当前笔记，不改标题、正文和修改时间。 */
    void setMarkdownEnabled(boolean enabled) {
        mNoteMarkdown = enabled;
        if (mCursor != null && !mCursor.isClosed() && mUri != null && mCursor.moveToFirst()
                && getSavedMarkdown() != (enabled ? 1 : 0)) {
            ContentValues values = new ContentValues();
            values.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, enabled ? 1 : 0);
            getContentResolver().update(mUri, values, null, null);
            mCursor.requery();
        }
        if (!enabled && mPreviewMode) {
            mPreviewMode = false;
        }
        applyEditorStyle();
        syncMarkdownModeViews();
        invalidateOptionsMenu();
    }

    /** 在光标处插入当前时间。光标在第一行时先换到正文。 */
    void insertTimestamp() {
        insertPrefixedToken(LocaleDateFormatter.formatInsertedTimestamp(this));
    }

    /** 插入一行未完成待办。字符总是写进正文，高亮只在该笔记打开 Markdown 时出现。 */
    void insertTaskLine() {
        insertPrefixedToken("- [ ] ");
    }

    /** 插入一行纯文本圆点清单前缀；光标位于第一行标题时自动换行到正文。 */
    void insertBulletLine() {
        insertPrefixedToken("• ");
    }

    /** 将当前笔记的标题与正文拼装为纯文本写入剪贴板，供直接分享或粘贴到其他应用。 */
    void copyCurrentNoteText() {
        if (mText == null) {
            return;
        }
        String plain;
        if (mIsDocumentMode) {
            String title = mDocTitleInput != null ? mDocTitleInput.getText().toString() : "";
            plain = NotesList.buildCopyPlainText(title, mText.getText().toString());
        } else {
            String[] parts = splitTitleAndNote(mText.getText().toString());
            plain = NotesList.buildCopyPlainText(parts[0], parts[1]);
        }
        if (plain.trim().isEmpty()) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Note", plain));
            Toast.makeText(this, R.string.note_copied, Toast.LENGTH_SHORT).show();
        }
    }

    private void insertPrefixedToken(String token) {
        applyMarkdownToolbarAction("prefix", token);
    }

    /** 在 Markdown 编辑态与阅读预览态之间切换。 */
    void setPreviewMode(boolean preview) {
        if (preview && !mNoteMarkdown) {
            preview = false;
        }
        mPreviewMode = preview;
        if (mPreviewMode) {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && mText != null) {
                imm.hideSoftInputFromWindow(mText.getWindowToken(), 0);
            }
            renderMarkdownPreview();
        }
        syncMarkdownModeViews();
        invalidateOptionsMenu();
    }

    boolean isPreviewMode() {
        return mPreviewMode;
    }

    private void syncMarkdownModeViews() {
        boolean mdEnabled = mNoteMarkdown;
        boolean showPreview = !mIsDocumentMode && mdEnabled && mPreviewMode;
        if (mText != null) {
            mText.setVisibility(showPreview ? View.GONE : View.VISIBLE);
        }
        if (mPreviewScroll != null) {
            mPreviewScroll.setVisibility(showPreview ? View.VISIBLE : View.GONE);
        }
        if (mMarkdownToolbarScroll != null) {
            mMarkdownToolbarScroll.setVisibility(
                    !mIsDocumentMode && mdEnabled && !showPreview ? View.VISIBLE : View.GONE);
        }
        // 没开 Markdown 时只留实用短工具坞；文档模式下底部改由 7 图标工具坞接管。
        if (mInsertToolbarScroll != null) {
            mInsertToolbarScroll.setVisibility(
                    !mIsDocumentMode && !mdEnabled && !showPreview ? View.VISIBLE : View.GONE);
        }
        if (mText != null) {
            updateStatsBar(mText.getText());
        }
        updateHeaderScrollTransition();
    }

    private void renderMarkdownPreview() {
        if (mPreviewText == null || mText == null) {
            return;
        }
        int ink = mText.getCurrentTextColor();
        int accent = ThemeHelper.accentColor(this);
        String font = EditorStylePrefs.getFontFamily(this);
        boolean serifTitle = EditorStylePrefs.FONT_SANS.equals(font)
                || EditorStylePrefs.FONT_SERIF.equals(font);
        mPreviewText.setTextColor(ink);
        mPreviewText.setTypeface(mText.getTypeface());
        mPreviewText.setTextSize(TypedValue.COMPLEX_UNIT_PX, mText.getTextSize());
        mPreviewText.setLineSpacing(mText.getLineSpacingExtra(), mText.getLineSpacingMultiplier());
        CharSequence rendered = MarkdownRenderer.render(
                mText.getText().toString(), ink, accent, serifTitle,
                this::toggleTaskLineFromPreview);
        mPreviewText.setText(rendered);
    }

    /** 阅读态点击待办复选框时直接回写源文本并刷新渲染，随后由 onPause 保存。 */
    void toggleTaskLineFromPreview(int sourceLineIndex) {
        if (mText == null) {
            return;
        }
        mText.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        String current = mText.getText().toString();
        String updated = MarkdownRenderer.toggleTaskAtLine(current, sourceLineIndex);
        if (!updated.equals(current)) {
            mText.setText(updated);
            if (mPreviewMode) {
                renderMarkdownPreview();
            }
        }
    }

    // 更新纸面材质、外框呼应底色、横线/格纹、字体、字号、墨色与行距，保留原有草稿、选区和滚动状态。
    void applyEditorStyle() {
        Resources res = getResources();
        String paper = EditorStylePrefs.getPaperStyle(this);
        // Markdown 笔记与纯文本笔记分别读取各自偏好的线格样式（Markdown 默认无横线）。
        String rule = EditorStylePrefs.getRuleStyleForMode(this, mNoteMarkdown);
        String font = EditorStylePrefs.getFontFamily(this);
        int sizeSp = EditorStylePrefs.getFontSizeSp(this);
        String inkKey = EditorStylePrefs.getInkColor(this);
        String spacing = EditorStylePrefs.getLineSpacing(this);
        boolean night = ThemeHelper.isNight(this);

        int paperColor = res.getColor(EditorStylePrefs.paperColorRes(paper));
        // 语雀风文档模式采用纯净通透的一体式纸面，外框与底栏均柔和贴合信纸颜色。
        int outerColor = mIsDocumentMode ? paperColor : res.getColor(EditorStylePrefs.paperOuterColorRes(paper));
        int ink = res.getColor(EditorStylePrefs.resolvedInkColorRes(inkKey, paper));
        int lines = res.getColor(EditorStylePrefs.paperLineRes(paper));
        int marginAccent = res.getColor(R.color.np_rule_margin_accent);

        // 仅在信纸氛围色真实变化时同步外框、顶栏与系统栏颜色，绝不触发输入框重新测量或丢滚动位置。
        if (outerColor != mAppliedOuterColor) {
            mAppliedOuterColor = outerColor;
            View root = findViewById(R.id.editor_root);
            if (root != null) {
                root.setBackgroundColor(outerColor);
            }
            if (mDocTopBar != null) {
                mDocTopBar.setBackgroundColor(outerColor);
            }
            if (mDocBottomBar != null) {
                mDocBottomBar.setBackgroundColor(paperColor);
            }
            if (mDocSubToolbarScroll != null) {
                mDocSubToolbarScroll.setBackgroundColor(paperColor);
            }
            ActionBar bar = getActionBar();
            if (bar != null) {
                bar.setBackgroundDrawable(new ColorDrawable(outerColor));
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                Window window = getWindow();
                if (!night && Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
                    window.setStatusBarColor(res.getColor(R.color.np_bar_scrim));
                } else {
                    window.setStatusBarColor(outerColor);
                }
                if (!night && Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                    window.setNavigationBarColor(res.getColor(R.color.np_bar_scrim));
                } else {
                    window.setNavigationBarColor(outerColor);
                }
                if (!night && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    View decor = window.getDecorView();
                    int vis = decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    }
                    decor.setSystemUiVisibility(vis);
                }
            }
        }
        if (mDocBottomDivider != null) {
            mDocBottomDivider.setBackgroundColor(lines);
        }

        // 悬浮工具坞背景同步贴合当前信纸色系与边框，消除底部色差断层。
        int dockBgColor = Color.argb(0xF5, Color.red(paperColor),
                Color.green(paperColor), Color.blue(paperColor));
        int dockStrokePx = Math.max(1, Math.round(res.getDisplayMetrics().density));
        if (mMarkdownToolbarScroll != null && mMarkdownToolbarScroll.getBackground() instanceof GradientDrawable) {
            GradientDrawable dock = (GradientDrawable) mMarkdownToolbarScroll.getBackground().mutate();
            dock.setColor(dockBgColor);
            dock.setStroke(dockStrokePx, lines);
        }
        if (mInsertToolbarScroll != null && mInsertToolbarScroll.getBackground() instanceof GradientDrawable) {
            GradientDrawable dock = (GradientDrawable) mInsertToolbarScroll.getBackground().mutate();
            dock.setColor(dockBgColor);
            dock.setStroke(dockStrokePx, lines);
        }
        // 工具坞竖向细分割线与选中态 MD 胶囊随当前信纸线色及深浅主题同步刷新。
        if (mInsertToolbarDivider != null) {
            mInsertToolbarDivider.setBackgroundColor(lines);
        }
        if (mMarkdownToolbarDivider != null) {
            mMarkdownToolbarDivider.setBackgroundColor(lines);
        }
        styleActiveMarkdownToggle(mMarkdownActiveToggleChip);

        GradientDrawable page = (GradientDrawable) findViewById(R.id.editor_page).getBackground().mutate();
        page.setColor(paperColor);
        page.setStroke(mIsDocumentMode ? 0 : Math.round(res.getDisplayMetrics().density), lines);
        syncBookmarkAppearance(paper);

        mText.setTextColor(ink);
        int mutedInk = Color.argb(0x78, Color.red(ink), Color.green(ink), Color.blue(ink));
        mText.setHintTextColor(mutedInk);
        if (mDocTitleInput != null) {
            mDocTitleInput.setTextColor(ink);
            mDocTitleInput.setHintTextColor(Color.argb(0x5A, Color.red(ink), Color.green(ink), Color.blue(ink)));
        }
        if (mStatsView != null) {
            mStatsView.setTextColor(mutedInk);
            GradientDrawable statsBg = (GradientDrawable) mStatsView.getBackground().mutate();
            statsBg.setColor(Color.argb(0xDF, Color.red(paperColor),
                    Color.green(paperColor), Color.blue(paperColor)));
            statsBg.setStroke(Math.max(1, Math.round(res.getDisplayMetrics().density * 0.8f)), lines);
        }
        boolean isKraft = EditorStylePrefs.PAPER_KRAFT.equals(paper);
        mText.setRuleColor(lines);
        mText.setMarginAccentColor(marginAccent);
        mText.setRuleStyle(rule);
        mText.setKraftTextureEnabled(isKraft, night);
        if (mPreviewText != null) {
            mPreviewText.updateStyle(rule, lines, marginAccent, isKraft, night);
        }

        if (!font.equals(mAppliedFont)) {
            mAppliedFont = font;
            mText.setTypeface(EditorStylePrefs.resolveTypeface(font));
            applyFirstLineTitleStyle(mText.getText());
        }
        if (sizeSp != mAppliedSizeSp) {
            mAppliedSizeSp = sizeSp;
            mText.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        }
        if (!spacing.equals(mAppliedSpacing)) {
            mAppliedSpacing = spacing;
            float extraPx = TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP,
                    EditorStylePrefs.lineSpacingExtraSp(spacing),
                    res.getDisplayMetrics());
            mText.setLineSpacing(extraPx, 1.0f);
        }
        applyMarkdownHighlightIfEnabled(mText.getText());
        syncMarkdownModeViews();
        if (mPreviewMode && mNoteMarkdown) {
            renderMarkdownPreview();
        }
        updateStatsBar(mText.getText());
        syncDocBottomBarState();
        syncUndoRedoButtons();
    }

    // 弹出双栏分段式底部样式面板，支持滑入动效、全面屏底边自适应、一键恢复默认、色块对勾及线格微缩示意。
    private void showStyleSheet() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.dialog_editor_style, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        ThemeHelper.setupBottomSheetWindow(this, dialog, content);

        final View groupPaper = content.findViewById(R.id.style_group_paper);
        final View groupTypo = content.findViewById(R.id.style_group_typo);
        final TextView tabPaperBtn = content.findViewById(R.id.style_tab_paper_btn);
        final TextView tabTypoBtn = content.findViewById(R.id.style_tab_typo_btn);
        final View resetBtn = content.findViewById(R.id.style_reset_button);

        final LinearLayout paperRow = content.findViewById(R.id.style_paper_row);
        final LinearLayout ruleRow1 = content.findViewById(R.id.style_rule_row_1);
        final LinearLayout ruleRow2 = content.findViewById(R.id.style_rule_row_2);
        final Switch markdownSwitch = content.findViewById(R.id.style_markdown_switch);
        final LinearLayout fontRow = content.findViewById(R.id.style_font_row);
        final TextView sizeValue = content.findViewById(R.id.style_size_value);
        final SeekBar sizeSeek = content.findViewById(R.id.style_size_seek);
        final TextView sizeMinus = content.findViewById(R.id.style_size_minus);
        final TextView sizePlus = content.findViewById(R.id.style_size_plus);
        final LinearLayout inkRow = content.findViewById(R.id.style_ink_row);
        final LinearLayout spacingRow = content.findViewById(R.id.style_spacing_row);

        // 同步强调色到样式抽屉的恢复默认按钮、字号读数、Markdown 开关与滑块。
        if (resetBtn instanceof TextView) {
            ((TextView) resetBtn).setTextColor(ThemeHelper.accentColor(this));
        }
        if (sizeValue != null) {
            sizeValue.setTextColor(ThemeHelper.accentColor(this));
        }
        ThemeHelper.tintSwitchAndSeekBar(this, markdownSwitch, sizeSeek);

        final float density = getResources().getDisplayMetrics().density;
        final Runnable[] selectTab = new Runnable[2];
        selectTab[0] = () -> {
            if (groupPaper != null && groupTypo != null) {
                groupPaper.setVisibility(View.VISIBLE);
                groupTypo.setVisibility(View.GONE);
            }
            styleSegmentTab(tabPaperBtn, true, density);
            styleSegmentTab(tabTypoBtn, false, density);
        };
        selectTab[1] = () -> {
            if (groupPaper != null && groupTypo != null) {
                groupPaper.setVisibility(View.GONE);
                groupTypo.setVisibility(View.VISIBLE);
            }
            styleSegmentTab(tabPaperBtn, false, density);
            styleSegmentTab(tabTypoBtn, true, density);
        };
        selectTab[0].run();
        if (tabPaperBtn != null) {
            tabPaperBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                selectTab[0].run();
            });
        }
        if (tabTypoBtn != null) {
            tabTypoBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                selectTab[1].run();
            });
        }

        final Runnable refreshSheet = new Runnable() {
            @Override
            public void run() {
                populatePaperRow(paperRow, this);
                populateRuleRows(ruleRow1, ruleRow2, this);
                populateFontRow(fontRow, this);
                int currentSize = EditorStylePrefs.getFontSizeSp(NoteEditor.this);
                sizeValue.setText(currentSize + " sp");
                int progress = currentSize - EditorStylePrefs.MIN_FONT_SIZE_SP;
                if (sizeSeek.getProgress() != progress) {
                    sizeSeek.setProgress(progress);
                }
                populateInkRow(inkRow, this);
                populateSpacingRow(spacingRow, this);
            }
        };

        if (markdownSwitch != null) {
            markdownSwitch.setChecked(mNoteMarkdown);
            markdownSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
                buttonView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                setMarkdownEnabled(isChecked);
                // 切换 Markdown 状态后实时刷新线格高亮，反映“开启默认无横线 / 关闭保留细实线”。
                refreshSheet.run();
            });
        }

        if (resetBtn != null) {
            resetBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                EditorStylePrefs.resetToDefaults(this);
                applyEditorStyle();
                refreshSheet.run();
                Toast.makeText(this, R.string.style_reset_done, Toast.LENGTH_SHORT).show();
            });
        }

        sizeSeek.setMax(EditorStylePrefs.MAX_FONT_SIZE_SP - EditorStylePrefs.MIN_FONT_SIZE_SP);
        sizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int newSize = EditorStylePrefs.MIN_FONT_SIZE_SP + progress;
                EditorStylePrefs.setFontSizeSp(NoteEditor.this, newSize);
                sizeValue.setText(newSize + " sp");
                applyEditorStyle();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        sizeMinus.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            EditorStylePrefs.setFontSizeSp(this, EditorStylePrefs.getFontSizeSp(this) - 1);
            applyEditorStyle();
            refreshSheet.run();
        });
        sizePlus.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            EditorStylePrefs.setFontSizeSp(this, EditorStylePrefs.getFontSizeSp(this) + 1);
            applyEditorStyle();
            refreshSheet.run();
        });

        refreshSheet.run();
        dialog.show();
    }

    private void styleSegmentTab(TextView tab, boolean active, float density) {
        if (tab == null) {
            return;
        }
        if (active) {
            GradientDrawable activeBg = new GradientDrawable();
            activeBg.setCornerRadius(11 * density);
            activeBg.setColor(getResources().getColor(R.color.np_surface));
            activeBg.setStroke(Math.max(1, Math.round(0.8f * density)),
                    getResources().getColor(R.color.np_glass_stroke));
            tab.setBackground(activeBg);
            tab.setTextColor(ThemeHelper.accentColor(this));
        } else {
            tab.setBackgroundColor(Color.TRANSPARENT);
            tab.setTextColor(getResources().getColor(R.color.np_text_secondary));
        }
    }

    /** 按底色明度返回高对比对勾颜色，确保浅色白纸与深色墨黑圆心对勾均清晰醒目。 */
    private static int contrastCheckColor(int fillColor, int accentFallback) {
        double luma = 0.299 * Color.red(fillColor)
                + 0.587 * Color.green(fillColor)
                + 0.114 * Color.blue(fillColor);
        return luma > 165 ? accentFallback : Color.WHITE;
    }

    private void populateFontRow(LinearLayout container, Runnable refresh) {
        container.removeAllViews();
        String current = EditorStylePrefs.getFontFamily(this);
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        int accentSoft = ThemeHelper.accentSoftColor(this);
        int chipBg = getResources().getColor(R.color.np_chip);
        int textPrimary = getResources().getColor(R.color.np_text_primary);
        int textSecondary = getResources().getColor(R.color.np_text_secondary);

        for (int i = 0; i < EditorStylePrefs.ALL_FONTS.length; i++) {
            final String font = EditorStylePrefs.ALL_FONTS[i];
            boolean selected = font.equals(current);
            TextView chip = new TextView(this);
            chip.setText(EditorStylePrefs.fontLabelRes(font));
            chip.setTypeface(EditorStylePrefs.resolveTypeface(font));
            chip.setTextSize(13f);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(Math.round(6 * density), Math.round(9 * density),
                    Math.round(6 * density), Math.round(9 * density));
            chip.setTextColor(selected ? textPrimary : textSecondary);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(12 * density);
            bg.setColor(selected ? accentSoft : chipBg);
            bg.setStroke(Math.round((selected ? 1.5f : 0.8f) * density),
                    selected ? accent : Color.TRANSPARENT);
            chip.setBackground(bg);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < EditorStylePrefs.ALL_FONTS.length - 1) {
                lp.setMarginEnd(Math.round(8 * density));
            }
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                EditorStylePrefs.setFontFamily(this, font);
                applyEditorStyle();
                refresh.run();
            });
            container.addView(chip);
        }
    }

    private void populateInkRow(LinearLayout container, Runnable refresh) {
        container.removeAllViews();
        String currentInk = EditorStylePrefs.getInkColor(this);
        String paper = EditorStylePrefs.getPaperStyle(this);
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        int textPrimary = getResources().getColor(R.color.np_text_primary);
        int textSecondary = getResources().getColor(R.color.np_text_secondary);
        int size = Math.round(34 * density);
        int checkSize = Math.round(16 * density);

        for (final String ink : EditorStylePrefs.ALL_INKS) {
            boolean selected = ink.equals(currentInk);
            int fillColor = getResources().getColor(
                    EditorStylePrefs.resolvedInkColorRes(ink, paper));
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setMinimumWidth(Math.round(46 * density));
            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            item.setLayoutParams(itemLp);

            FrameLayout swatchBox = new FrameLayout(this);
            swatchBox.setLayoutParams(new LinearLayout.LayoutParams(size, size));

            View swatch = new View(this);
            swatch.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(fillColor);
            circle.setStroke(Math.round((selected ? 2.4f : 1f) * density),
                    selected ? accent : getResources().getColor(R.color.np_glass_stroke));
            swatch.setBackground(circle);
            swatchBox.addView(swatch);

            if (selected) {
                ImageView check = new ImageView(this);
                check.setLayoutParams(new FrameLayout.LayoutParams(
                        checkSize, checkSize, Gravity.CENTER));
                check.setImageResource(R.drawable.ic_np_check_white);
                check.setColorFilter(contrastCheckColor(fillColor, 0xFF0E1416));
                swatchBox.addView(check);
            }

            TextView label = new TextView(this);
            label.setText(EditorStylePrefs.inkLabelRes(ink));
            label.setTextSize(11f);
            label.setGravity(Gravity.CENTER);
            label.setTextColor(selected ? textPrimary : textSecondary);
            if (selected) {
                label.setTypeface(Typeface.DEFAULT_BOLD);
            }
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = Math.round(5 * density);
            label.setLayoutParams(labelLp);

            item.addView(swatchBox);
            item.addView(label);
            item.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                EditorStylePrefs.setInkColor(this, ink);
                applyEditorStyle();
                refresh.run();
            });
            container.addView(item);
        }
    }

    private void populateSpacingRow(LinearLayout container, Runnable refresh) {
        container.removeAllViews();
        String current = EditorStylePrefs.getLineSpacing(this);
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        int accentSoft = ThemeHelper.accentSoftColor(this);
        int chipBg = getResources().getColor(R.color.np_chip);
        int textPrimary = getResources().getColor(R.color.np_text_primary);
        int textSecondary = getResources().getColor(R.color.np_text_secondary);

        for (int i = 0; i < EditorStylePrefs.ALL_SPACINGS.length; i++) {
            final String spacing = EditorStylePrefs.ALL_SPACINGS[i];
            boolean selected = spacing.equals(current);
            TextView chip = new TextView(this);
            chip.setText(EditorStylePrefs.spacingLabelRes(spacing));
            chip.setTextSize(13f);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(Math.round(8 * density), Math.round(9 * density),
                    Math.round(8 * density), Math.round(9 * density));
            chip.setTextColor(selected ? textPrimary : textSecondary);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(12 * density);
            bg.setColor(selected ? accentSoft : chipBg);
            bg.setStroke(Math.round((selected ? 1.5f : 0.8f) * density),
                    selected ? accent : Color.TRANSPARENT);
            chip.setBackground(bg);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < EditorStylePrefs.ALL_SPACINGS.length - 1) {
                lp.setMarginEnd(Math.round(8 * density));
            }
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                EditorStylePrefs.setLineSpacing(this, spacing);
                applyEditorStyle();
                refresh.run();
            });
            container.addView(chip);
        }
    }

    private void populatePaperRow(LinearLayout container, Runnable refresh) {
        container.removeAllViews();
        String current = EditorStylePrefs.getPaperStyle(this);
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        int textPrimary = getResources().getColor(R.color.np_text_primary);
        int textSecondary = getResources().getColor(R.color.np_text_secondary);
        int size = Math.round(38 * density);
        int checkSize = Math.round(17 * density);

        for (final String paper : EditorStylePrefs.ALL_PAPERS) {
            boolean selected = paper.equals(current);
            int fillColor = getResources().getColor(EditorStylePrefs.paperColorRes(paper));
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER_HORIZONTAL);
            item.setMinimumWidth(Math.round(50 * density));
            LinearLayout.LayoutParams itemLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            item.setLayoutParams(itemLp);

            FrameLayout swatchBox = new FrameLayout(this);
            swatchBox.setLayoutParams(new LinearLayout.LayoutParams(size, size));

            View swatch = new View(this);
            swatch.setLayoutParams(new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(fillColor);
            circle.setStroke(Math.round((selected ? 2.5f : 1.2f) * density),
                    selected ? accent : getResources().getColor(EditorStylePrefs.paperLineRes(paper)));
            swatch.setBackground(circle);
            swatchBox.addView(swatch);

            if (selected) {
                ImageView check = new ImageView(this);
                check.setLayoutParams(new FrameLayout.LayoutParams(
                        checkSize, checkSize, Gravity.CENTER));
                check.setImageResource(R.drawable.ic_np_check_white);
                check.setColorFilter(contrastCheckColor(fillColor, accent));
                swatchBox.addView(check);
            }

            TextView label = new TextView(this);
            label.setText(EditorStylePrefs.paperLabelRes(paper));
            label.setTextSize(12f);
            label.setGravity(Gravity.CENTER);
            label.setTextColor(selected ? textPrimary : textSecondary);
            if (selected) {
                label.setTypeface(Typeface.DEFAULT_BOLD);
            }
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = Math.round(5 * density);
            label.setLayoutParams(labelLp);

            item.addView(swatchBox);
            item.addView(label);
            item.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                EditorStylePrefs.setPaperStyle(this, paper);
                applyEditorStyle();
                refresh.run();
            });
            container.addView(item);
        }
    }

    /** 样式面板中线格按钮上方的微缩视觉示意控件，直观展示虚线、点线、双线、页边栏、方格与点阵。 */
    private static final class RuleSampleView extends View {
        private final String mRule;
        private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mPath = new Path();
        private final android.graphics.RectF mRect = new android.graphics.RectF();
        private final float mDensity;

        RuleSampleView(Context context, String rule, int color) {
            super(context);
            mRule = rule;
            mDensity = context.getResources().getDisplayMetrics().density;
            mPaint.setColor(color);
            mPaint.setStrokeWidth(Math.max(1f, mDensity * 1.15f));
            mPaint.setStyle(Paint.Style.STROKE);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float y1 = h * 0.34f;
            float y2 = h * 0.74f;
            if (EditorStylePrefs.RULE_NONE.equals(mRule)) {
                mPaint.setStyle(Paint.Style.STROKE);
                mPaint.setAlpha(95);
                mRect.set(mDensity, mDensity, w - mDensity, h - mDensity);
                canvas.drawRoundRect(mRect, 3f * mDensity, 3f * mDensity, mPaint);
                return;
            }
            if (EditorStylePrefs.RULE_DOT_GRID.equals(mRule)) {
                mPaint.setStyle(Paint.Style.FILL);
                float r = Math.max(1f, mDensity * 1.15f);
                for (int col = 0; col < 4; col++) {
                    float cx = w * (0.16f + col * 0.22f);
                    canvas.drawCircle(cx, y1, r, mPaint);
                    canvas.drawCircle(cx, y2, r, mPaint);
                }
                return;
            }
            if (EditorStylePrefs.RULE_GRID.equals(mRule)) {
                canvas.drawLine(0, y1, w, y1, mPaint);
                canvas.drawLine(0, y2, w, y2, mPaint);
                for (int col = 1; col <= 3; col++) {
                    float vx = w * (col * 0.25f);
                    canvas.drawLine(vx, mDensity, vx, h - mDensity, mPaint);
                }
                return;
            }
            if (EditorStylePrefs.RULE_MARGIN.equals(mRule)) {
                canvas.drawLine(0, y1, w, y1, mPaint);
                canvas.drawLine(0, y2, w, y2, mPaint);
                int prev = mPaint.getColor();
                mPaint.setColor(0xCCD97272);
                canvas.drawLine(w * 0.24f, 0, w * 0.24f, h, mPaint);
                mPaint.setColor(prev);
                return;
            }
            if (EditorStylePrefs.RULE_DOUBLE.equals(mRule)) {
                float off = mDensity * 2.1f;
                canvas.drawLine(0, y1 - off * 0.4f, w, y1 - off * 0.4f, mPaint);
                canvas.drawLine(0, y1 + off * 0.6f, w, y1 + off * 0.6f, mPaint);
                canvas.drawLine(0, y2 - off * 0.4f, w, y2 - off * 0.4f, mPaint);
                canvas.drawLine(0, y2 + off * 0.6f, w, y2 + off * 0.6f, mPaint);
                return;
            }
            if (EditorStylePrefs.RULE_DASHED.equals(mRule)) {
                mPaint.setPathEffect(new DashPathEffect(
                        new float[] { 4f * mDensity, 2.8f * mDensity }, 0f));
            } else if (EditorStylePrefs.RULE_DOTTED.equals(mRule)) {
                mPaint.setStrokeCap(Paint.Cap.ROUND);
                mPaint.setPathEffect(new DashPathEffect(
                        new float[] { 1.2f * mDensity, 3.4f * mDensity }, 0f));
            }
            mPath.reset();
            mPath.moveTo(0, y1);
            mPath.lineTo(w, y1);
            mPath.moveTo(0, y2);
            mPath.lineTo(w, y2);
            canvas.drawPath(mPath, mPaint);
        }
    }

    private void populateRuleRows(LinearLayout row1, LinearLayout row2, Runnable refresh) {
        row1.removeAllViews();
        row2.removeAllViews();
        String current = EditorStylePrefs.getRuleStyleForMode(this, mNoteMarkdown);
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        int accentSoft = ThemeHelper.accentSoftColor(this);
        int chipBg = getResources().getColor(R.color.np_chip);
        int textPrimary = getResources().getColor(R.color.np_text_primary);
        int textSecondary = getResources().getColor(R.color.np_text_secondary);

        for (int i = 0; i < EditorStylePrefs.ALL_RULES.length; i++) {
            final String rule = EditorStylePrefs.ALL_RULES[i];
            boolean selected = rule.equals(current);

            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.VERTICAL);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(Math.round(6 * density), Math.round(8 * density),
                    Math.round(6 * density), Math.round(7 * density));

            RuleSampleView sample = new RuleSampleView(this, rule,
                    selected ? accent : textSecondary);
            sample.setLayoutParams(new LinearLayout.LayoutParams(
                    Math.round(28 * density), Math.round(13 * density)));
            chip.addView(sample);

            TextView label = new TextView(this);
            label.setText(EditorStylePrefs.ruleLabelRes(rule));
            label.setTextSize(11.5f);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setTextColor(selected ? textPrimary : textSecondary);
            if (selected) {
                label.setTypeface(Typeface.DEFAULT_BOLD);
            }
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = Math.round(4 * density);
            label.setLayoutParams(labelLp);
            chip.addView(label);

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(12 * density);
            bg.setColor(selected ? accentSoft : chipBg);
            bg.setStroke(Math.round((selected ? 1.5f : 0.8f) * density),
                    selected ? accent : Color.TRANSPARENT);
            chip.setBackground(bg);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % 4 != 3) {
                lp.setMarginEnd(Math.round(8 * density));
            }
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                EditorStylePrefs.setRuleStyleForMode(this, mNoteMarkdown, rule);
                applyEditorStyle();
                refresh.run();
            });
            (i < 4 ? row1 : row2).addView(chip);
        }
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        // 仅当用户手动开启 Markdown 时显示“预览／编辑”图标按钮，并同步图标与勾选状态。
        boolean mdEnabled = mNoteMarkdown;
        MenuItem previewItem = menu.findItem(R.id.menu_preview);
        if (previewItem != null) {
            previewItem.setVisible(mdEnabled);
            previewItem.setTitle(mPreviewMode ? R.string.menu_edit_mode : R.string.menu_preview);
            previewItem.setIcon(mPreviewMode ? R.drawable.ic_np_edit : R.drawable.ic_np_preview);
        }
        MenuItem markdownItem = menu.findItem(R.id.menu_markdown);
        if (markdownItem != null) {
            markdownItem.setChecked(mdEnabled);
        }
        // 兼容旧版白纸/暖纸单选子菜单勾选状态。
        String paper = EditorStylePrefs.getPaperStyle(this);
        MenuItem warmItem = menu.findItem(R.id.paper_warm);
        MenuItem whiteItem = menu.findItem(R.id.paper_white);
        if (warmItem != null && whiteItem != null) {
            if (EditorStylePrefs.PAPER_WARM.equals(paper)) {
                warmItem.setChecked(true);
            } else if (EditorStylePrefs.PAPER_WHITE.equals(paper)) {
                whiteItem.setChecked(true);
            }
        }
        // 比较当前完整文本与载入/初始文本，无论标题行还是正文改动都会显示“撤销修改”。
        String baseline = mLoadedEditorText != null ? mLoadedEditorText : "";
        String originalText = mOriginalContent != null
                ? combineTitleAndNote(mOriginalTitle, mOriginalContent) : baseline;
        String currentText = mText.getText().toString();
        boolean changed = !baseline.equals(currentText) || !originalText.equals(currentText);
        menu.findItem(R.id.menu_revert).setVisible(changed);
        // 将溢出菜单中的「删除」文字染为珊瑚红警示色，避免与常规功能项混淆。
        MenuItem deleteItem = menu.findItem(R.id.menu_delete);
        if (deleteItem != null) {
            SpannableString dangerTitle = new SpannableString(getString(R.string.menu_delete));
            dangerTitle.setSpan(new ForegroundColorSpan(getResources().getColor(R.color.np_danger)),
                    0, dangerTitle.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            deleteItem.setTitle(dangerTitle);
        }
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
        if (id == R.id.menu_preview) {
            // 在 Markdown 编辑态与阅读渲染态之间切换。
            setPreviewMode(!mPreviewMode);
            return true;
        }
        if (id == R.id.menu_markdown) {
            // 手动切换是否启用 Markdown 语法支持。
            setMarkdownEnabled(!mNoteMarkdown);
            return true;
        }
        if (id == R.id.menu_style) {
            // 打开底部样式面板，实时切换多种信纸与横线/格纹。
            showStyleSheet();
            return true;
        }
        if (id == R.id.paper_white || id == R.id.paper_warm) {
            // 兼容既有白纸/暖纸快捷项与测试：只更新偏好和控件颜色，保留光标与滚动位置。
            String paper = id == R.id.paper_warm
                    ? EditorStylePrefs.PAPER_WARM : EditorStylePrefs.PAPER_WHITE;
            EditorStylePrefs.setPaperStyle(this, paper);
            applyEditorStyle();
            item.setChecked(true);
            return true;
        }
        if (id == R.id.menu_save || id == android.R.id.home) {
            // 顶栏返回和保存均走 onPause 的原有写入流程。
            finish();
            return true;
        } else if (id == R.id.menu_delete) {
            // 确认后才删除并离开；取消时留在编辑页，笔记保持原样。
            confirmDeleteNote();
            return true;
        } else if (id == R.id.menu_revert) {
            // 恢复到这次打开时的文字，人留在编辑页。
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

    // 当前笔记的 Markdown 列。非 1 都视为关闭。
    private int getSavedMarkdown() {
        int column = mCursor.getColumnIndex(NotePad.Notes.COLUMN_NAME_MARKDOWN);
        if (column < 0 || mCursor.isNull(column)) {
            return 0;
        }
        return mCursor.getInt(column) == 1 ? 1 : 0;
    }

    // 当前笔记形态：0 小记，1 文档。缺失列或空值时按小记处理以兼容历史数据。
    private int getSavedNoteType() {
        int column = mCursor.getColumnIndex(NotePad.Notes.COLUMN_NAME_TYPE);
        if (column < 0 || mCursor.isNull(column)) {
            return NotePad.Notes.TYPE_QUICK_NOTE;
        }
        return mCursor.getInt(column) == NotePad.Notes.TYPE_DOCUMENT
                ? NotePad.Notes.TYPE_DOCUMENT : NotePad.Notes.TYPE_QUICK_NOTE;
    }

    // 当前笔记的置顶列。非 1 都视为未置顶。
    private int getSavedPinned() {
        int column = mCursor.getColumnIndex(NotePad.Notes.COLUMN_NAME_PINNED);
        if (column < 0 || mCursor.isNull(column)) {
            return 0;
        }
        return mCursor.getInt(column) == 1 ? 1 : 0;
    }

    // 当前笔记的卡片色标键。缺失或为空时回退至薄荷青。
    private String getSavedColorKey() {
        int column = mCursor.getColumnIndex(NotePad.Notes.COLUMN_NAME_COLOR);
        if (column < 0 || mCursor.isNull(column)) {
            return NotesList.NOTE_COLOR_KEYS[0];
        }
        return NotesList.normalizeColorKey(mCursor.getString(column));
    }

    // 读取打开时要记住的修改时间。列缺失或为空时返回 -1，撤销时不覆盖时间。
    private long getSavedModified() {
        int column = mCursor.getColumnIndex(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE);
        if (column < 0 || mCursor.isNull(column)) {
            return -1;
        }
        return mCursor.getLong(column);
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
     * 撤销这次打开之后的修改，并留在编辑页。
     * 若中途已经写过库，把标题、正文和打开时的修改时间一并写回。
     */
    private final void cancelNote() {
        String title = mOriginalTitle == null ? "" : mOriginalTitle;
        String note = mOriginalContent == null ? "" : mOriginalContent;
        if (mCursor != null && !mCursor.isClosed() && mState == STATE_EDIT
                && mCursor.moveToFirst()) {
            boolean needsRestore = !getSavedNoteTitle().equals(title)
                    || !getSavedNoteText().equals(note);
            if (needsRestore) {
                ContentValues values = new ContentValues();
                values.put(NotePad.Notes.COLUMN_NAME_TITLE, title);
                values.put(NotePad.Notes.COLUMN_NAME_NOTE, note);
                if (mOriginalModified >= 0) {
                    values.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, mOriginalModified);
                }
                getContentResolver().update(mUri, values, null, null);
                mCursor.requery();
            }
        }
        // 先记下已保存基线，再改输入框，字数条会立刻显示「已保存」。
        mLoadedEditorText = combineTitleAndNote(title, note);
        if (mText != null) {
            mText.setText(mLoadedEditorText);
        }
        invalidateOptionsMenu();
    }

    /** 编辑页删除前确认，复用与列表页一致的圆角删除确认弹窗。 */
    private void confirmDeleteNote() {
        String rawTitle = "";
        if (mIsDocumentMode && mDocTitleInput != null) {
            rawTitle = mDocTitleInput.getText().toString();
        } else if (mText != null) {
            rawTitle = splitTitleAndNote(mText.getText().toString())[0];
        }
        NotesList.showConfirmDeleteDialog(this, rawTitle, () -> {
            deleteNote();
            finish();
        });
    }

    /** 供自动化测试检查当前编辑器是否处于语雀风文档双区模式。 */
    boolean isDocumentMode() {
        return mIsDocumentMode;
    }

    EditText getDocumentTitleInput() {
        return mDocTitleInput;
    }

    UndoRedoHelper getUndoRedoHelper() {
        return mUndoRedoHelper;
    }

    // 适配 Android 15+ 全面屏与软键盘高度变化，确保文档底部工具栏与字数胶囊始终不被输入法遮挡。
    private void setupEditorWindowInsets() {
        View root = findViewById(R.id.editor_root);
        if (root == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.KITKAT_WATCH) {
            return;
        }
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Api30Insets.applyPadding(v, insets);
                return android.view.WindowInsets.CONSUMED;
            }
            v.setPadding(
                    insets.getSystemWindowInsetLeft(),
                    insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),
                    insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
    }

    private static final class Api30Insets {
        static void applyPadding(View v, android.view.WindowInsets insets) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets barsAndIme = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.ime());
                v.setPadding(barsAndIme.left, barsAndIme.top,
                        barsAndIme.right, barsAndIme.bottom);
            }
        }
    }

    // 初始化语雀风文档模式的顶栏、双输入框联动、七图标底栏与段落操作入口。
    private void setupDocumentChrome() {
        mUndoRedoHelper = new UndoRedoHelper(this::syncUndoRedoButtons);
        syncUndoRedoButtons();

        View doneBtn = findViewById(R.id.doc_btn_done);
        if (doneBtn != null) {
            if (doneBtn instanceof ImageView) {
                ((ImageView) doneBtn).setColorFilter(ThemeHelper.accentColor(this));
            }
            doneBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                saveDocumentInPlace();
            });
        }
        if (mDocBtnUndo != null) {
            mDocBtnUndo.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if (mUndoRedoHelper != null) mUndoRedoHelper.undo();
            });
        }
        if (mDocBtnRedo != null) {
            mDocBtnRedo.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if (mUndoRedoHelper != null) mUndoRedoHelper.redo();
            });
        }
        View docMenuBtn = findViewById(R.id.doc_btn_menu);
        if (docMenuBtn != null) {
            docMenuBtn.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                showDocOutlineSheet();
            });
        }

        if (mDocTitleInput != null) {
            mDocTitleInput.setOnEditorActionListener((v, actionId, event) -> {
                if (mText != null) {
                    mText.requestFocus();
                    mText.setSelection(0);
                    return true;
                }
                return false;
            });
            mDocTitleInput.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == KeyEvent.ACTION_DOWN
                        && keyCode == KeyEvent.KEYCODE_ENTER && mText != null) {
                    mText.requestFocus();
                    mText.setSelection(0);
                    return true;
                }
                return false;
            });
            mDocTitleInput.setOnFocusChangeListener((v, hasFocus) -> {
                if (mIsDocumentMode) {
                    syncDocBottomBarState();
                }
            });
            mDocTitleInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(Editable s) {
                    if (mIsDocumentMode && mText != null) {
                        updateStatsBar(mText.getText());
                    }
                }
            });
        }

        if (mText != null) {
            mText.setOnKeyListener((v, keyCode, event) -> {
                if (mIsDocumentMode && event.getAction() == KeyEvent.ACTION_DOWN
                        && keyCode == KeyEvent.KEYCODE_DEL
                        && mText.getSelectionStart() == 0 && mText.getSelectionEnd() == 0
                        && mDocTitleInput != null) {
                    mDocTitleInput.requestFocus();
                    mDocTitleInput.setSelection(mDocTitleInput.getText().length());
                    return true;
                }
                return false;
            });
        }

        mDocToolInsert = findViewById(R.id.doc_tool_insert);
        mDocToolHeading = findViewById(R.id.doc_tool_heading);
        mDocToolFormat = findViewById(R.id.doc_tool_format);
        mDocToolList = findViewById(R.id.doc_tool_list);
        mDocToolTask = findViewById(R.id.doc_tool_task);
        mDocToolBlock = findViewById(R.id.doc_tool_block);
        mDocToolKeyboard = findViewById(R.id.doc_tool_keyboard);

        if (mDocToolInsert != null) {
            mDocToolInsert.setOnClickListener(v -> {
                if (isTitleFocused()) return;
                toggleDocSubToolbar(0);
            });
        }
        if (mDocToolHeading != null) {
            mDocToolHeading.setOnClickListener(v -> {
                if (isTitleFocused()) return;
                toggleDocSubToolbar(1);
            });
        }
        if (mDocToolFormat != null) {
            mDocToolFormat.setOnClickListener(v -> {
                if (isTitleFocused()) return;
                toggleDocSubToolbar(2);
            });
        }
        if (mDocToolList != null) {
            mDocToolList.setOnClickListener(v -> {
                if (isTitleFocused()) return;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                toggleDocListPrefix();
            });
        }
        if (mDocToolTask != null) {
            mDocToolTask.setOnClickListener(v -> {
                if (isTitleFocused()) return;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                toggleDocTaskPrefix();
            });
        }
        if (mDocToolBlock != null) {
            mDocToolBlock.setOnClickListener(v -> {
                if (isTitleFocused()) return;
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                showDocBlockActionsSheet();
            });
        }
        if (mDocToolKeyboard != null) {
            mDocToolKeyboard.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                InputMethodManager imm = (InputMethodManager)
                        getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm == null || mText == null) return;
                if (mText.hasFocus() || (mDocTitleInput != null && mDocTitleInput.hasFocus())) {
                    imm.hideSoftInputFromWindow(mText.getWindowToken(), 0);
                    mText.clearFocus();
                    if (mDocTitleInput != null) mDocTitleInput.clearFocus();
                } else {
                    mText.requestFocus();
                    imm.showSoftInput(mText, InputMethodManager.SHOW_IMPLICIT);
                }
            });
        }
    }

    // 根据当前笔记是否为「文档」切换顶栏、标题输入框与底部七图标工具坞可见性。
    private void syncDocumentModeChrome() {
        ActionBar bar = getActionBar();
        if (bar != null) {
            if (mIsDocumentMode) {
                bar.hide();
            } else {
                bar.show();
            }
        }
        if (mDocTopBar != null) {
            mDocTopBar.setVisibility(mIsDocumentMode ? View.VISIBLE : View.GONE);
        }
        if (mDocTitleContainer != null) {
            mDocTitleContainer.setVisibility(mIsDocumentMode ? View.VISIBLE : View.GONE);
        }
        if (mDocBottomDivider != null) {
            mDocBottomDivider.setVisibility(mIsDocumentMode ? View.VISIBLE : View.GONE);
        }
        if (mDocBottomBar != null) {
            mDocBottomBar.setVisibility(mIsDocumentMode ? View.VISIBLE : View.GONE);
        }
        if (!mIsDocumentMode && mDocSubToolbarScroll != null) {
            mDocSubToolbarScroll.setVisibility(View.GONE);
            mActiveDocSubGroup = -1;
        }
        View bookmark = findViewById(R.id.editor_bookmark);
        if (bookmark != null) {
            bookmark.setVisibility(mIsDocumentMode ? View.GONE : View.VISIBLE);
        }
        View editorPage = findViewById(R.id.editor_page);
        if (editorPage != null && editorPage.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            float density = getResources().getDisplayMetrics().density;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) editorPage.getLayoutParams();
            int hMargin = mIsDocumentMode ? 0 : Math.round(12 * density);
            lp.setMarginStart(hMargin);
            lp.setMarginEnd(hMargin);
            lp.topMargin = mIsDocumentMode ? 0 : Math.round(4 * density);
            lp.bottomMargin = mIsDocumentMode ? 0 : Math.round(8 * density);
            editorPage.setLayoutParams(lp);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                editorPage.setElevation(mIsDocumentMode ? 0f : 2 * density);
            }
        }
        if (mText != null) {
            float density = getResources().getDisplayMetrics().density;
            mText.setHint(mIsDocumentMode ? R.string.doc_body_hint : R.string.editor_inline_title_hint);
            mText.setPadding(mText.getPaddingLeft(),
                    mIsDocumentMode ? Math.round(6 * density) : Math.round(28 * density),
                    mText.getPaddingRight(), mText.getPaddingBottom());
            mText.setQuickModeTaskToggle(mIsDocumentMode);
        }
        syncDocBottomBarState();
    }

    private boolean isTitleFocused() {
        return mIsDocumentMode && mDocTitleInput != null && mDocTitleInput.hasFocus();
    }

    /** 计算当前信纸墨色与对应的灰色禁用态前景色。 */
    private int currentInkColor() {
        String paper = EditorStylePrefs.getPaperStyle(this);
        String inkKey = EditorStylePrefs.getInkColor(this);
        return getResources().getColor(EditorStylePrefs.resolvedInkColorRes(inkKey, paper));
    }

    /** 同步底部工具栏可用态：正在编辑标题时禁用前 6 个正文排版工具并置灰字体/图标。 */
    private void syncDocBottomBarState() {
        if (mDocBottomBar == null) {
            return;
        }
        int ink = currentInkColor();
        int accent = ThemeHelper.accentColor(this);
        int disabledGrey = Color.argb(0x4D, Color.red(ink), Color.green(ink), Color.blue(ink));
        boolean bodyToolsEnabled = mIsDocumentMode && !isTitleFocused();

        if (!bodyToolsEnabled && mDocSubToolbarScroll != null
                && mDocSubToolbarScroll.getVisibility() == View.VISIBLE) {
            mDocSubToolbarScroll.setVisibility(View.GONE);
            mActiveDocSubGroup = -1;
        }
        if (mDocToolInsert != null) {
            mDocToolInsert.setEnabled(bodyToolsEnabled);
            mDocToolInsert.setColorFilter(bodyToolsEnabled ? accent : disabledGrey);
        }
        if (mDocToolHeading != null) {
            mDocToolHeading.setEnabled(bodyToolsEnabled);
            mDocToolHeading.setTextColor(bodyToolsEnabled ? ink : disabledGrey);
        }
        if (mDocToolFormat != null) {
            mDocToolFormat.setEnabled(bodyToolsEnabled);
            mDocToolFormat.setTextColor(bodyToolsEnabled ? ink : disabledGrey);
        }
        if (mDocToolList != null) {
            mDocToolList.setEnabled(bodyToolsEnabled);
            mDocToolList.setColorFilter(bodyToolsEnabled ? ink : disabledGrey);
        }
        if (mDocToolTask != null) {
            mDocToolTask.setEnabled(bodyToolsEnabled);
            mDocToolTask.setColorFilter(bodyToolsEnabled ? ink : disabledGrey);
        }
        if (mDocToolBlock != null) {
            mDocToolBlock.setEnabled(bodyToolsEnabled);
            mDocToolBlock.setColorFilter(bodyToolsEnabled ? ink : disabledGrey);
        }
        if (mDocToolKeyboard != null) {
            mDocToolKeyboard.setEnabled(true);
            mDocToolKeyboard.setColorFilter(ink);
        }
    }

    private void syncUndoRedoButtons() {
        boolean canU = mUndoRedoHelper != null && mUndoRedoHelper.canUndo();
        boolean canR = mUndoRedoHelper != null && mUndoRedoHelper.canRedo();
        int ink = currentInkColor();
        int disabledGrey = Color.argb(0x4D, Color.red(ink), Color.green(ink), Color.blue(ink));
        if (mDocBtnUndo != null) {
            mDocBtnUndo.setEnabled(canU);
            mDocBtnUndo.setAlpha(1f);
            mDocBtnUndo.setColorFilter(canU ? ink : disabledGrey);
        }
        if (mDocBtnRedo != null) {
            mDocBtnRedo.setEnabled(canR);
            mDocBtnRedo.setAlpha(1f);
            mDocBtnRedo.setColorFilter(canR ? ink : disabledGrey);
        }
    }

    private void refreshDocumentLiveHighlightIfLineChanged() {
        if (mText == null || mApplyingLiveMarkdown) {
            return;
        }
        Editable editable = mText.getText();
        int sel = Math.max(0, mText.getSelectionStart());
        int lineStart = sel;
        while (lineStart > 0 && editable.charAt(lineStart - 1) != '\n') {
            lineStart--;
        }
        if (lineStart != mLastDocCursorLine) {
            mLastDocCursorLine = lineStart;
            applyMarkdownHighlightIfEnabled(editable);
        }
    }

    private void toggleDocSubToolbar(int group) {
        if (mDocSubToolbarScroll == null || mDocSubToolbar == null) {
            return;
        }
        if (mActiveDocSubGroup == group && mDocSubToolbarScroll.getVisibility() == View.VISIBLE) {
            mDocSubToolbarScroll.setVisibility(View.GONE);
            mActiveDocSubGroup = -1;
            return;
        }
        mActiveDocSubGroup = group;
        mDocSubToolbar.removeAllViews();
        if (group == 0) {
            buildDocSubChip(getString(R.string.block_code), () -> insertDocSnippet("\n```\n\n```\n", 5));
            buildDocSubChip(getString(R.string.block_quote), () -> setCurrentLineBlockPrefix("> "));
            buildDocSubChip(getString(R.string.block_divider), () -> insertDocSnippet("\n---\n", 5));
            buildDocSubChip(getString(R.string.insert_time), this::insertTimestamp);
        } else if (group == 1) {
            buildDocSubChip("H1", () -> setCurrentLineBlockPrefix("# "));
            buildDocSubChip("H2", () -> setCurrentLineBlockPrefix("## "));
            buildDocSubChip("H3", () -> setCurrentLineBlockPrefix("### "));
            buildDocSubChip(getString(R.string.block_plain), () -> setCurrentLineBlockPrefix(""));
            buildDocSubChip(getString(R.string.menu_style), this::showStyleSheet);
        } else {
            buildDocSubChip("B", () -> applyMarkdownToolbarAction("wrap", "**"));
            buildDocSubChip("I", () -> applyMarkdownToolbarAction("wrap", "*"));
            buildDocSubChip("S", () -> applyMarkdownToolbarAction("wrap", "~~"));
            buildDocSubChip("</>", () -> applyMarkdownToolbarAction("wrap", "`"));
        }
        mDocSubToolbarScroll.setVisibility(View.VISIBLE);
    }

    private void buildDocSubChip(String label, Runnable action) {
        float density = getResources().getDisplayMetrics().density;
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextSize(13f);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setSingleLine(true);
        chip.setGravity(Gravity.CENTER);
        chip.setTextColor(getResources().getColor(R.color.np_text_primary));
        chip.setBackgroundResource(R.drawable.bg_chip_interactive);
        chip.setPadding(Math.round(13 * density), Math.round(7 * density),
                Math.round(13 * density), Math.round(7 * density));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(Math.round(8 * density));
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            action.run();
        });
        mDocSubToolbar.addView(chip);
    }

    private void insertDocSnippet(String snippet, int cursorOffset) {
        if (mText == null) return;
        mText.requestFocus();
        Editable ed = mText.getText();
        int pos = Math.max(0, mText.getSelectionEnd());
        ed.insert(pos, snippet);
        mText.setSelection(Math.min(ed.length(), pos + cursorOffset));
    }

    private int[] currentLineBounds() {
        Editable ed = mText.getText();
        int pos = Math.max(0, Math.min(ed.length(), mText.getSelectionStart()));
        int start = pos;
        while (start > 0 && ed.charAt(start - 1) != '\n') {
            start--;
        }
        int end = pos;
        while (end < ed.length() && ed.charAt(end) != '\n') {
            end++;
        }
        return new int[] { start, end };
    }

    private String stripKnownBlockPrefix(String line) {
        if (line.startsWith("### ")) return line.substring(4);
        if (line.startsWith("## ")) return line.substring(3);
        if (line.startsWith("# ")) return line.substring(2);
        if (line.startsWith("- [ ] ") || line.startsWith("- [x] ")
                || line.startsWith("- [X] ")) return line.substring(6);
        if (line.startsWith("> ") || line.startsWith("- ")
                || line.startsWith("* ")) return line.substring(2);
        Matcher ord = MD_ORDERED_PREFIX.matcher(line);
        if (ord.matches()) return ord.group(2);
        return line;
    }

    private void setCurrentLineBlockPrefix(String newPrefix) {
        if (mText == null) return;
        mText.requestFocus();
        Editable ed = mText.getText();
        int[] bounds = currentLineBounds();
        String line = ed.subSequence(bounds[0], bounds[1]).toString();
        String core = stripKnownBlockPrefix(line);
        ed.replace(bounds[0], bounds[1], newPrefix + core);
        mText.setSelection(bounds[0] + newPrefix.length() + core.length());
    }

    private void toggleDocListPrefix() {
        if (mText == null) return;
        mText.requestFocus();
        Editable ed = mText.getText();
        int[] bounds = currentLineBounds();
        String line = ed.subSequence(bounds[0], bounds[1]).toString();
        if (line.startsWith("- ") && !line.startsWith("- [")) {
            setCurrentLineBlockPrefix("1. ");
        } else if (MD_ORDERED_PREFIX.matcher(line).matches()) {
            setCurrentLineBlockPrefix("");
        } else {
            setCurrentLineBlockPrefix("- ");
        }
    }

    private void toggleDocTaskPrefix() {
        if (mText == null) return;
        mText.requestFocus();
        Editable ed = mText.getText();
        int[] bounds = currentLineBounds();
        String line = ed.subSequence(bounds[0], bounds[1]).toString();
        if (line.startsWith("- [ ] ") || line.startsWith("- [x] ") || line.startsWith("- [X] ")) {
            setCurrentLineBlockPrefix("");
        } else {
            setCurrentLineBlockPrefix("- [ ] ");
        }
    }

    /** 文档模式点击左上角 ✓ 时原地落盘保存并刷新「已保存」状态，停留在当前编辑页不退出。 */
    private void saveDocumentInPlace() {
        if (mCursor == null || mText == null) {
            return;
        }
        String docTitle = mDocTitleInput != null ? mDocTitleInput.getText().toString() : "";
        String docBody = mText.getText().toString();
        if (docTitle.trim().isEmpty() && docBody.isEmpty()) {
            Toast.makeText(this, R.string.nothing_to_save, Toast.LENGTH_SHORT).show();
            return;
        }
        if (mState == STATE_INSERT
                || !docTitle.equals(mLoadedTitle == null ? "" : mLoadedTitle)
                || !docBody.equals(mLoadedEditorText == null ? "" : mLoadedEditorText)) {
            updateNote(docBody, docTitle);
            mCursor.requery();
            mLoadedTitle = docTitle;
            mLoadedEditorText = docBody;
            mState = STATE_EDIT;
            updateStatsBar(mText.getText());
        }
        Toast.makeText(this, R.string.editor_status_saved, Toast.LENGTH_SHORT).show();
    }

    // 弹出语雀图 3 段落块操作条，并给当前段施加圆角底衬高亮。
    private void showDocBlockActionsSheet() {
        if (mText == null) return;
        Editable ed = mText.getText();
        int[] bounds = currentLineBounds();
        final MarkdownStyler.ActiveBlockHighlightSpan highlightSpan =
                new MarkdownStyler.ActiveBlockHighlightSpan(
                        ThemeHelper.accentSoftColor(this));
        if (bounds[1] >= bounds[0] && bounds[0] < ed.length()) {
            ed.setSpan(highlightSpan, bounds[0], Math.max(bounds[0], bounds[1]),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.dialog_doc_block_actions, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        ThemeHelper.setupBottomSheetWindow(this, dialog, content);
        dialog.setOnDismissListener(d -> ed.removeSpan(highlightSpan));

        content.findViewById(R.id.block_action_convert).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            PopupMenu pop = new PopupMenu(this, v);
            pop.getMenu().add(0, 1, 0, R.string.block_h1);
            pop.getMenu().add(0, 2, 1, R.string.block_h2);
            pop.getMenu().add(0, 3, 2, R.string.block_h3);
            pop.getMenu().add(0, 4, 3, R.string.block_quote);
            pop.getMenu().add(0, 5, 4, R.string.block_plain);
            pop.setOnMenuItemClickListener(item -> {
                int id = item.getItemId();
                if (id == 1) setCurrentLineBlockPrefix("# ");
                else if (id == 2) setCurrentLineBlockPrefix("## ");
                else if (id == 3) setCurrentLineBlockPrefix("### ");
                else if (id == 4) setCurrentLineBlockPrefix("> ");
                else setCurrentLineBlockPrefix("");
                dialog.dismiss();
                return true;
            });
            pop.show();
        });

        content.findViewById(R.id.block_action_copy).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            String seg = ed.subSequence(bounds[0], bounds[1]).toString();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Paragraph", seg));
                Toast.makeText(this, R.string.note_copied, Toast.LENGTH_SHORT).show();
            }
            dialog.dismiss();
        });

        content.findViewById(R.id.block_action_cut).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            String seg = ed.subSequence(bounds[0], bounds[1]).toString();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Paragraph", seg));
            }
            int delEnd = bounds[1] < ed.length() && ed.charAt(bounds[1]) == '\n'
                    ? bounds[1] + 1 : bounds[1];
            ed.delete(bounds[0], delEnd);
            dialog.dismiss();
        });

        content.findViewById(R.id.block_action_add_below).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            ed.insert(bounds[1], "\n");
            mText.requestFocus();
            mText.setSelection(Math.min(ed.length(), bounds[1] + 1));
            dialog.dismiss();
        });

        content.findViewById(R.id.block_action_indent).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            String line = ed.subSequence(bounds[0], bounds[1]).toString();
            if (line.startsWith("    ")) {
                ed.delete(bounds[0], bounds[0] + 4);
            } else {
                ed.insert(bounds[0], "    ");
            }
            dialog.dismiss();
        });

        content.findViewById(R.id.block_action_delete).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            int delEnd = bounds[1] < ed.length() && ed.charAt(bounds[1]) == '\n'
                    ? bounds[1] + 1 : bounds[1];
            ed.delete(bounds[0], delEnd);
            dialog.dismiss();
        });
        dialog.show();
    }

    // 弹出文档右上角 ☰ 大纲与快捷工具抽屉。
    private void showDocOutlineSheet() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.dialog_doc_outline, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        ThemeHelper.setupBottomSheetWindow(this, dialog, content);

        LinearLayout container = content.findViewById(R.id.outline_list_container);
        View emptyHint = content.findViewById(R.id.outline_empty_hint);
        List<MarkdownStyler.HeadingItem> headings = mText != null
                ? MarkdownStyler.extractHeadings(mText.getText())
                : java.util.Collections.emptyList();
        if (headings.isEmpty()) {
            emptyHint.setVisibility(View.VISIBLE);
        } else {
            emptyHint.setVisibility(View.GONE);
            float density = getResources().getDisplayMetrics().density;
            for (final MarkdownStyler.HeadingItem item : headings) {
                TextView row = new TextView(this);
                row.setText(item.title);
                row.setTextSize(item.level == 1 ? 15f : (item.level == 2 ? 14f : 13f));
                row.setTypeface(item.level <= 2 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                row.setTextColor(getResources().getColor(R.color.np_text_primary));
                row.setBackgroundResource(R.drawable.bg_chip_interactive);
                int indent = Math.round((12 + (item.level - 1) * 16) * density);
                row.setPadding(indent, Math.round(10 * density),
                        Math.round(12 * density), Math.round(10 * density));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = Math.round(6 * density);
                row.setLayoutParams(lp);
                row.setOnClickListener(v -> {
                    dialog.dismiss();
                    if (mText != null) {
                        mText.requestFocus();
                        int target = Math.min(mText.getText().length(), item.offset);
                        mText.setSelection(target);
                        mText.bringPointIntoView(target);
                    }
                });
                container.addView(row);
            }
        }

        TextView pinLabel = content.findViewById(R.id.outline_pin_label);
        ImageView pinIcon = content.findViewById(R.id.outline_pin_icon);
        int outlineAccent = ThemeHelper.accentColor(this);
        int outlinePrimary = getResources().getColor(R.color.np_text_primary);
        if (pinLabel != null) {
            pinLabel.setText(mNotePinned ? R.string.note_action_unpin : R.string.note_action_pin);
            pinLabel.setTextColor(mNotePinned ? outlineAccent : outlinePrimary);
        }
        if (pinIcon != null) {
            pinIcon.setImageResource(mNotePinned ? R.drawable.ic_np_bookmark : R.drawable.ic_np_pin);
            pinIcon.setColorFilter(mNotePinned ? outlineAccent : outlinePrimary);
        }

        content.findViewById(R.id.outline_action_style).setOnClickListener(v -> {
            dialog.dismiss();
            showStyleSheet();
        });
        content.findViewById(R.id.outline_action_pin).setOnClickListener(v -> {
            dialog.dismiss();
            toggleNotePinFromEditor(v);
        });
        content.findViewById(R.id.outline_action_copy).setOnClickListener(v -> {
            dialog.dismiss();
            copyCurrentNoteText();
        });
        content.findViewById(R.id.outline_action_convert).setOnClickListener(v -> {
            dialog.dismiss();
            if (mUri == null || mText == null) return;
            String title = mDocTitleInput != null ? mDocTitleInput.getText().toString() : "";
            String body = mText.getText().toString();
            String combined = TextUtils.isEmpty(title) ? body : combineTitleAndNote(title, body);
            ContentValues cv = new ContentValues();
            cv.put(NotePad.Notes.COLUMN_NAME_TITLE, "");
            cv.put(NotePad.Notes.COLUMN_NAME_NOTE, combined);
            cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_QUICK_NOTE);
            cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 0);
            getContentResolver().update(mUri, cv, null, null);
            Toast.makeText(this, R.string.converted_to_quick, Toast.LENGTH_SHORT).show();
            mState = STATE_EDIT;
            mNoteType = NotePad.Notes.TYPE_QUICK_NOTE;
            mIsDocumentMode = false;
            mNoteMarkdown = false;
            mLoadedEditorText = mText.getText().toString();
            finish();
        });
        content.findViewById(R.id.outline_action_delete).setOnClickListener(v -> {
            dialog.dismiss();
            confirmDeleteNote();
        });
        dialog.show();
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

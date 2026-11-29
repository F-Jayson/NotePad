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

import com.example.android.notepad.NotePad;

import java.io.IOException;
import java.util.Calendar;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import android.app.AlertDialog;
import android.app.Dialog;
import android.app.ListActivity;
import android.content.ActivityNotFoundException;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.ContextMenu;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.ContextMenu.ContextMenuInfo;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.SimpleCursorAdapter;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;


/**
 * Displays a list of notes. Will display notes from the {@link Uri}
 * provided in the incoming Intent if there is one, otherwise it defaults to displaying the
 * contents of the {@link NotePadProvider}.
 *
 * NOTE: Notice that the provider operations in this Activity are taking place on the UI thread.
 * This is not a good practice. It is only done here to make the code more readable. A real
 * application should use the {@link android.content.AsyncQueryHandler} or
 * {@link android.os.AsyncTask} object to perform operations asynchronously on a separate thread.
 */
public class NotesList extends ListActivity {

    // For logging and debugging
    private static final String TAG = "NotesList";

    /**
     * The columns needed by the cursor adapter
     */
    private static final String[] PROJECTION = new String[] {
            NotePad.Notes._ID, // 0
            NotePad.Notes.COLUMN_NAME_TITLE, // 1
            NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, // 追加时间列，保留标题列的索引。
            NotePad.Notes.COLUMN_NAME_NOTE, // T04 追加正文列，用于卡片中的正文摘要。
            NotePad.Notes.COLUMN_NAME_PINNED,
            NotePad.Notes.COLUMN_NAME_COLOR,
            NotePad.Notes.COLUMN_NAME_MARKDOWN,
            NotePad.Notes.COLUMN_NAME_TYPE,
    };

    /** 行 ID 所在列，用于给卡片分配点缀色。 */
    private static final int COLUMN_INDEX_ID = 0;

    /** The index of the title column */
    private static final int COLUMN_INDEX_TITLE = 1;

    /** 修改时间列，与 {@link #PROJECTION} 顺序一致。 */
    private static final int COLUMN_INDEX_MODIFIED = 2;

    /** 正文列，与 {@link #PROJECTION} 的顺序一致，供复制纯文本使用。 */
    private static final int COLUMN_INDEX_NOTE = 3;

    private static final int COLUMN_INDEX_PINNED = 4;
    private static final int COLUMN_INDEX_COLOR = 5;
    private static final int COLUMN_INDEX_MARKDOWN = 6;
    private static final int COLUMN_INDEX_TYPE = 7;

    /** 用户可选的卡片色点，顺序与颜色资源一一对应。 */
    static final String[] NOTE_COLOR_KEYS = {
            "mint", "sky", "lavender", "peach", "lemon"
    };

    // 使用参数绑定传递搜索词，两个 LIKE 条件共同作用于当前 URI 的结果。
    private static final String SEARCH_SELECTION =
            "(" + NotePad.Notes.COLUMN_NAME_TITLE + " LIKE ? ESCAPE '\\' OR "
                    + NotePad.Notes.COLUMN_NAME_NOTE + " LIKE ? ESCAPE '\\')";
    // 将全角空格等 Unicode 分隔符也视为纯空白输入。
    private static final Pattern BLANK_QUERY = Pattern.compile("[\\s\\p{Z}]*");
    private static final String STATE_SEARCH_QUERY = "searchQuery";
    private static final String STATE_FILTER_TYPE = "filterType";
    private static final int FILTER_ALL = -1;
    // 导出单条笔记的系统文件创建器请求码与状态恢复键。
    private static final int REQUEST_CODE_EXPORT_NOTE = 1001;
    private static final String STATE_PENDING_EXPORT_URI = "pendingExportUri";
    // 使用独立的单线程执行器在后台复制纯文本流，避免阻塞界面线程或与 Provider 管道线程争用队列。
    private static final ExecutorService EXPORT_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    // 折叠正文中的换行和连续空白，让摘要以一段文字显示。
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    // 摘要只处理正文开头的这些字符，避免超长笔记拖慢列表滚动。
    private static final int PREVIEW_SOURCE_LIMIT = 2000;

    // 适配器持有当前查询游标，关键词在打开编辑器和重建列表时保留。
    private SimpleCursorAdapter adapter;
    private String searchQuery = "";
    private int filterType = FILTER_ALL;
    private String activeAccentKey;
    // 仅供自动化测试读取最近一次打开的设置抽屉弹窗引用。
    private Dialog lastMoreDialog;
    // 暂存等待系统文件选择器返回的待导出笔记 URI，避免同名笔记混淆。
    private Uri pendingExportUri;

    // T04/T20 新增的界面控件：顶部栏、筛选胶囊、滚动遮罩背景、搜索框、空状态与新建按钮。
    private View header;
    private TextView filterAllBtn;
    private TextView filterQuickBtn;
    private TextView filterDocBtn;
    private android.graphics.drawable.Drawable headerScrimBg;
    private ImageView searchIcon;
    private TextView countView;
    private EditText searchInput;
    private ImageButton searchClear;
    private ImageButton themeToggle;
    private ImageButton moreButton;
    private ImageButton fab;
    private View emptyView;
    private ImageView emptyArt;
    private TextView emptyTitle;
    private TextView emptyDetail;

    // 卡片点缀色与搜索高亮颜色，随深浅模式从资源读取。
    private int highlightColor;
    private int markColor;

    // 顶部栏与新建按钮的基础留白，系统栏占用的高度在窗口插入回调中叠加。
    private int headerBaseTop;
    private int listBaseBottom;
    private int fabBaseMargin;
    private int systemBottomInset;

    // 记录上一次滚动位置，判断上滑隐藏、下滑显示新建按钮及顶部栏遮罩。
    private int lastFirstVisible;
    private int lastTopOffset;
    private boolean fabHidden;
    private boolean headerScrolled;

    // API 33 以上用于“返回键先清除搜索”的回调，旧系统改由 onBackPressed 处理。
    private Object backCallback;

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(newBase);
        // 按用户选择覆盖深浅色，之后加载的资源会自动选用对应模式。
        ThemeHelper.applyNightMode(this, newBase);
    }

    /**
     * onCreate is called when Android starts this Activity from scratch.
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 叠加当前选择的文化主题强调色（日间 / 夜间），必须在 setContentView 之前调用。
        ThemeHelper.applyAccentOverlay(this);
        activeAccentKey = ThemeHelper.getAccentKey(this);

        // The user does not need to hold down the key to use menu shortcuts.
        setDefaultKeyMode(DEFAULT_KEYS_SHORTCUT);

        /* If no data is given in the Intent that started this Activity, then this Activity
         * was started when the intent filter matched a MAIN action. We should use the default
         * provider URI.
         */
        // Gets the intent that started this Activity.
        Intent intent = getIntent();

        // If there is no data associated with the Intent, sets the data to the default URI, which
        // accesses a list of notes.
        if (intent.getData() == null) {
            intent.setData(NotePad.Notes.CONTENT_URI);
        }

        // 使用 ListActivity 的标准列表与空状态 ID，复用原有行点击入口。
        setContentView(R.layout.notes_list);
        if (savedInstanceState != null) {
            searchQuery = savedInstanceState.getString(STATE_SEARCH_QUERY, "");
            filterType = savedInstanceState.getInt(STATE_FILTER_TYPE, FILTER_ALL);
            // 若在等待文件选择器返回期间发生配置变更或重建，恢复待导出的笔记 URI。
            String savedExportUri = savedInstanceState.getString(STATE_PENDING_EXPORT_URI);
            if (savedExportUri != null) {
                pendingExportUri = Uri.parse(savedExportUri);
            }
        }

        /*
         * Sets the callback for context menu activation for the ListView. The listener is set
         * to be this Activity. The effect is that context menus are enabled for items in the
         * ListView, and the context menu is handled by a method in NotesList.
         */
        // 长按触发微触觉反馈并打开底部操作条，不再使用系统上下文菜单。
        getListView().setOnItemLongClickListener((parent, view, position, id) -> {
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            showNoteActions(position, id);
            return true;
        });

        /*
         * The following two arrays create a "map" between columns in the cursor and view IDs
         * for items in the ListView. Each element in the dataColumns array represents
         * a column name; each element in the viewID array represents the ID of a View.
         * The SimpleCursorAdapter maps them in ascending order to determine where each column
         * value will appear in the ListView.
         */

        // 按标题、修改时间、正文的顺序绑定到卡片中的三个文本控件。
        String[] dataColumns = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE,
                NotePad.Notes.COLUMN_NAME_NOTE
        };

        // 保留原有标题控件 ID，在标题下方绑定修改时间和正文摘要。
        int[] viewIDs = { android.R.id.text1, R.id.note_modified, R.id.note_preview };

        // 搜索高亮色与数字强调色随所选文化主题动态联动。
        highlightColor = ThemeHelper.accentHighlightColor(this);
        markColor = ThemeHelper.accentMarkColor(this);

        // 沿用适配器的变更监听，初始游标由 onResume 查询后交给适配器。
        adapter
            = new SimpleCursorAdapter(
                      this,                             // The Context for the ListView
                      R.layout.noteslist_item,          // Points to the XML for a list item
                      null,                             // 先完成列表绑定，再载入查询结果。
                      dataColumns,
                      viewIDs
              ) {
            @Override
            public void bindView(View view, Context context, Cursor cursor) {
                super.bindView(view, context, cursor);
                int color = getResources().getColor(colorResForKey(
                        cursor.getString(COLUMN_INDEX_COLOR)));
                boolean pinned = cursor.getInt(COLUMN_INDEX_PINNED) == 1;
                boolean markdown = cursor.getInt(COLUMN_INDEX_MARKDOWN) == 1;
                int noteType = cursor.getInt(COLUMN_INDEX_TYPE);
                boolean isDocument = noteType == NotePad.Notes.TYPE_DOCUMENT;

                // 置顶卡片按当前主题强调色绘制微调描边与浅衬底，普通卡片保持清爽表面。
                View card = view.findViewById(R.id.note_card);
                if (card != null) {
                    if (pinned) {
                        card.setBackground(ThemeHelper.makePinnedCardDrawable(NotesList.this));
                    } else {
                        card.setBackgroundResource(R.drawable.bg_card);
                    }
                }
                // 同步着色时间胶囊前的圆点，保留轻量的色彩分类辨识度。
                View dot = view.findViewById(R.id.note_accent);
                ((GradientDrawable) dot.getBackground().mutate()).setColor(color);

                ImageView pin = view.findViewById(R.id.note_pin);
                pin.setVisibility(pinned ? View.VISIBLE : View.GONE);
                if (pinned) {
                    pin.setColorFilter(color);
                }
                // 置顶时为右上角书签预留右边距（有标题留给标题，无标题小记留给正文）。
                TextView titleView = view.findViewById(android.R.id.text1);
                TextView previewView = view.findViewById(R.id.note_preview);
                int pinReserve = pinned ? dp(24) : 0;
                if (titleView != null && titleView.getVisibility() == View.VISIBLE) {
                    titleView.setPadding(0, 0, pinReserve, 0);
                    if (previewView != null) previewView.setPadding(0, 0, 0, 0);
                } else if (previewView != null) {
                    previewView.setPadding(0, 0, pinReserve, 0);
                }

                // 区分「文档」微标签与旧版小记 Markdown 标签，帮助用户一眼辨识类型。
                TextView docBadge = view.findViewById(R.id.note_doc_badge);
                if (docBadge != null) {
                    docBadge.setVisibility(isDocument ? View.VISIBLE : View.GONE);
                    if (isDocument) {
                        docBadge.setBackground(ThemeHelper.makeSoftBadgeDrawable(NotesList.this, 999f));
                        docBadge.setTextColor(ThemeHelper.accentColor(NotesList.this));
                    }
                }

                // 统计正文中待办事项进度（- [ ] / - [x]），仅在存在待办时展示胶囊。
                bindTaskAndMarkdownBadges(view, cursor.getString(COLUMN_INDEX_NOTE),
                        markdown && !isDocument);
            }
        };
        // 标题与摘要在搜索时高亮关键词；无标题小记隐藏空标题栏并直接以多行正文卡片呈现。
        adapter.setViewBinder((view, row, columnIndex) -> {
            int viewId = view.getId();
            int noteType = row.getInt(COLUMN_INDEX_TYPE);
            boolean isQuickNote = noteType == NotePad.Notes.TYPE_QUICK_NOTE;
            if (viewId == android.R.id.text1) {
                String title = row.getString(columnIndex);
                String body = row.getString(COLUMN_INDEX_NOTE);
                TextView titleView = (TextView) view;
                boolean blankTitle = title == null || title.trim().isEmpty();
                if (blankTitle && isQuickNote && body != null && !body.trim().isEmpty()) {
                    // 纯小记卡片不生硬显示“无标题”，直接让正文摘要撑起主体。
                    titleView.setVisibility(View.GONE);
                    return true;
                }
                titleView.setVisibility(View.VISIBLE);
                if (blankTitle) {
                    titleView.setTextColor(getResources().getColor(R.color.np_text_tertiary));
                    titleView.setText(R.string.note_untitled);
                } else {
                    titleView.setTextColor(getResources().getColor(R.color.np_text_primary));
                    titleView.setText(highlight(title));
                }
                return true;
            } else if (viewId == R.id.note_preview) {
                String title = row.getString(COLUMN_INDEX_TITLE);
                boolean blankTitle = title == null || title.trim().isEmpty();
                TextView previewView = (TextView) view;
                String preview;
                if (isQuickNote && blankTitle && !isSearching()) {
                    preview = buildQuickNotePreview(row.getString(columnIndex));
                    previewView.setMaxLines(4);
                    previewView.setTextSize(15.5f);
                    previewView.setTextColor(getResources().getColor(R.color.np_text_primary));
                } else {
                    preview = buildPreview(title, row.getString(columnIndex),
                            row.getInt(COLUMN_INDEX_MARKDOWN) == 1);
                    previewView.setMaxLines(2);
                    previewView.setTextSize(14f);
                    previewView.setTextColor(getResources().getColor(R.color.np_text_secondary));
                }
                // 正文为空或与标题完全重复时隐藏摘要行，卡片随之变矮。
                previewView.setVisibility(preview.isEmpty() ? View.GONE : View.VISIBLE);
                previewView.setText(highlight(preview));
                return true;
            } else if (viewId != R.id.note_modified) {
                return false;
            }

            TextView modifiedView = (TextView) view;
            // 先判断历史记录中的空值，避免将缺失时间错误显示为 1970 年。
            if (row.isNull(columnIndex)) {
                modifiedView.setText(R.string.note_modified_unknown);
            } else {
                modifiedView.setText(formatModified(row.getLong(columnIndex)));
            }
            return true;
        });

        // Sets the ListView's adapter to be the cursor adapter that was just created.
        setListAdapter(adapter);

        // 搭建顶部栏、搜索框、新建按钮和滚动效果。
        boolean revealPending = ThemeHelper.hasPendingReveal();
        setupChrome();
        if (revealPending) {
            // 切换外观后由揭示动画承担过渡，不再重复播放入场动画。
            getListView().setLayoutAnimation(null);
            ThemeHelper.playPendingReveal(this);
            themeToggle.setRotation(-120f);
            themeToggle.animate().rotation(0f).setDuration(600)
                    .setInterpolator(new OvershootInterpolator()).start();
        } else if (savedInstanceState == null) {
            playEntrance();
        } else {
            getListView().setLayoutAnimation(null);
        }
    }

    /**
     * 初始化 T04 新增的界面部分：系统栏、窗口插入、顶部栏、搜索框、按钮与滚动监听。
     */
    private void setupChrome() {
        ThemeHelper.setupSystemBars(this, true);

        View root = findViewById(R.id.list_root);
        final ListView listView = getListView();
        header = findViewById(R.id.header);
        if (header.getBackground() != null) {
            headerScrimBg = header.getBackground().mutate();
            headerScrimBg.setAlpha(0);
        }
        searchIcon = findViewById(R.id.search_icon);
        countView = findViewById(R.id.header_count);
        searchInput = findViewById(R.id.search_input);
        searchClear = findViewById(R.id.search_clear);
        themeToggle = findViewById(R.id.theme_toggle);
        moreButton = findViewById(R.id.more_button);
        fab = findViewById(R.id.fab_add);
        countView.setBackground(ThemeHelper.makeSoftBadgeDrawable(this, 999f));
        countView.setTextColor(markColor);
        View searchBox = findViewById(R.id.search_box);
        if (searchBox != null) {
            searchBox.setBackground(ThemeHelper.makeSearchBoxDrawable(this));
        }
        fab.setBackground(ThemeHelper.makeFabDrawable(this));
        fab.setColorFilter(ThemeHelper.onAccentColor(this));
        filterAllBtn = findViewById(R.id.filter_all);
        filterQuickBtn = findViewById(R.id.filter_quick);
        filterDocBtn = findViewById(R.id.filter_doc);
        emptyView = findViewById(android.R.id.empty);
        emptyArt = findViewById(R.id.empty_art);
        emptyTitle = findViewById(R.id.empty_title);
        emptyDetail = findViewById(R.id.empty_detail);

        headerBaseTop = header.getPaddingTop();
        listBaseBottom = listView.getPaddingBottom();
        fabBaseMargin = ((ViewGroup.MarginLayoutParams) fab.getLayoutParams()).bottomMargin;

        // 顶部封面日期按当前应用语言动态格式化，切换语言后同步更新。
        ((TextView) findViewById(R.id.header_date)).setText(
                LocaleDateFormatter.formatHeaderDate(
                        Calendar.getInstance(), ThemeHelper.resolveLocale(this)));

        // 内容延伸到系统栏下方后，按状态栏、导航栏和输入法的实际高度补足留白。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                header.setPadding(header.getPaddingLeft(),
                        headerBaseTop + insets.getSystemWindowInsetTop(),
                        header.getPaddingRight(), header.getPaddingBottom());
                systemBottomInset = insets.getSystemWindowInsetBottom();
                applyBottomInsets();
                return insets;
            });
        }

        // 外观切换按钮：浅色时显示月亮，深色时显示太阳。
        boolean night = ThemeHelper.isNight(this);
        themeToggle.setImageResource(night ? R.drawable.ic_np_sun : R.drawable.ic_np_moon);
        themeToggle.setContentDescription(getString(
                night ? R.string.action_theme_light : R.string.action_theme_dark));
        themeToggle.setOnClickListener(v -> {
            ThemeHelper.setMode(this, ThemeHelper.isNight(this)
                    ? ThemeHelper.MODE_LIGHT : ThemeHelper.MODE_DARK);
            switchThemeFrom(v);
        });

        moreButton.setOnClickListener(this::showMoreMenu);
        fab.setOnClickListener(v -> createNote());

        View.OnClickListener filterClick = v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            int target = FILTER_ALL;
            if (v.getId() == R.id.filter_quick) {
                target = NotePad.Notes.TYPE_QUICK_NOTE;
            } else if (v.getId() == R.id.filter_doc) {
                target = NotePad.Notes.TYPE_DOCUMENT;
            }
            if (filterType != target) {
                filterType = target;
                syncFilterPills();
                refreshNotes();
            }
        };
        if (filterAllBtn != null) filterAllBtn.setOnClickListener(filterClick);
        if (filterQuickBtn != null) filterQuickBtn.setOnClickListener(filterClick);
        if (filterDocBtn != null) filterDocBtn.setOnClickListener(filterClick);
        syncFilterPills();

        // 搜索框：先恢复关键词再监听，避免恢复时重复查询。
        searchInput.setText(searchQuery);
        searchClear.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                // 与 T03 相同：输入即筛选，清空或只含空白时恢复全量列表。
                String newText = s.toString();
                searchClear.setVisibility(newText.isEmpty() ? View.GONE : View.VISIBLE);
                if (!searchQuery.equals(newText)) {
                    searchQuery = newText;
                    refreshNotes();
                }
                updateBackCallback();
            }
        });
        searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                // 输入时已筛选，提交时收起键盘以便点选结果。
                hideKeyboard();
                return true;
            }
            return false;
        });
        searchInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (searchIcon != null) {
                searchIcon.setColorFilter(hasFocus
                        ? ThemeHelper.accentColor(this)
                        : getResources().getColor(R.color.np_text_tertiary));
            }
            updateBackCallback();
        });
        searchClear.setOnClickListener(v -> searchInput.setText(""));

        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                // 开始拖动列表时收起键盘，让出更多可视区域。
                if (scrollState == SCROLL_STATE_TOUCH_SCROLL && searchInput.hasFocus()) {
                    hideKeyboard();
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount,
                    int totalItemCount) {
                onListScrolled(view, firstVisibleItem);
            }
        });
    }

    /** 底部留白 = 基础留白 + 导航栏或输入法高度。 */
    private void applyBottomInsets() {
        ListView listView = getListView();
        listView.setPadding(listView.getPaddingLeft(), listView.getPaddingTop(),
                listView.getPaddingRight(), listBaseBottom + systemBottomInset);
        ViewGroup.MarginLayoutParams params =
                (ViewGroup.MarginLayoutParams) fab.getLayoutParams();
        params.bottomMargin = fabBaseMargin + systemBottomInset;
        fab.setLayoutParams(params);
    }

    /**
     * 滚动时：控制顶栏半透明遮罩显隐，向下浏览收起新建按钮，回滚时再弹出。
     */
    private void onListScrolled(AbsListView view, int firstVisible) {
        View first = view.getChildAt(0);
        int top = first == null ? 0 : first.getTop();

        // 离开列表最顶沿后平滑浮现顶栏遮罩与 1dp 底边线，回顶后淡出。
        boolean scrolled = view.getChildCount() > 0
                && (firstVisible > 0 || top < view.getPaddingTop() - dp(3));
        if (scrolled != headerScrolled) {
            headerScrolled = scrolled;
            if (headerScrimBg != null) {
                android.animation.ObjectAnimator.ofInt(
                        headerScrimBg, "alpha", scrolled ? 255 : 0)
                        .setDuration(180)
                        .start();
            }
        }

        // 同一首行内累计超过阈值才切换，避免轻微抖动导致按钮反复出没。
        int slop = dp(8);
        if (firstVisible == lastFirstVisible) {
            int delta = lastTopOffset - top;
            if (Math.abs(delta) < slop) {
                return;
            }
            setFabHidden(delta > 0);
        } else {
            setFabHidden(firstVisible > lastFirstVisible);
        }
        lastFirstVisible = firstVisible;
        lastTopOffset = top;
    }

    private void setFabHidden(boolean hidden) {
        if (fabHidden == hidden) {
            return;
        }
        fabHidden = hidden;
        float distance = fab.getHeight() + fabBaseMargin + systemBottomInset;
        fab.animate().translationY(hidden ? distance : 0f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    /** 首次打开时顶部栏下落淡入，新建按钮弹性放大；卡片由布局动画依次浮现。 */
    private void playEntrance() {
        header.setAlpha(0f);
        header.setTranslationY(-dp(16));
        header.animate().alpha(1f).translationY(0f).setDuration(420)
                .setInterpolator(new DecelerateInterpolator(2f)).start();
        fab.setScaleX(0f);
        fab.setScaleY(0f);
        fab.animate().scaleX(1f).scaleY(1f).setStartDelay(260).setDuration(420)
                .setInterpolator(new OvershootInterpolator(2.2f)).start();
    }

    /**
     * 以 anchor 中心为圆心切换外观：先截下旧界面，再重建 Activity，
     * 新界面通过 ThemeHelper 的圆形揭示动画逐渐显露。搜索词随实例状态保留。
     */
    private void switchThemeFrom(View anchor) {
        int[] location = new int[2];
        anchor.getLocationInWindow(location);
        ThemeHelper.captureForReveal(this, location[0] + anchor.getWidth() / 2f,
                location[1] + anchor.getHeight() / 2f);
        recreate();
    }

    /** 展示统一圆角卡片风格的语言单选对话框，选中不同语言时保存偏好并重建当前 Activity。 */
    private void showLanguageDialog() {
        final String[] codes = {
                ThemeHelper.LANG_SYSTEM,
                ThemeHelper.LANG_ZH,
                ThemeHelper.LANG_EN,
                ThemeHelper.LANG_JA
        };
        final CharSequence[] labels = {
                getString(R.string.language_follow_system),
                getString(R.string.language_zh),
                getString(R.string.language_en),
                getString(R.string.language_ja)
        };
        final String current = ThemeHelper.getLanguage(this);
        final Dialog dialog = new Dialog(this, R.style.Theme_NotePad_Dialog);
        View content = getLayoutInflater().inflate(R.layout.dialog_language, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        LinearLayout container = content.findViewById(R.id.language_options_container);
        float density = getResources().getDisplayMetrics().density;
        int accent = ThemeHelper.accentColor(this);
        int accentSoft = ThemeHelper.accentSoftColor(this);
        int textPrimary = getResources().getColor(R.color.np_text_primary);

        for (int i = 0; i < codes.length; i++) {
            final String code = codes[i];
            boolean selected = code.equals(current);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(14 * density), Math.round(12 * density),
                    Math.round(14 * density), Math.round(12 * density));
            if (selected) {
                GradientDrawable selBg = new GradientDrawable();
                selBg.setCornerRadius(14 * density);
                selBg.setColor(accentSoft);
                selBg.setStroke(Math.round(1.2f * density), accent);
                row.setBackground(selBg);
            } else {
                row.setBackgroundResource(R.drawable.bg_chip_interactive);
            }
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                rowLp.topMargin = Math.round(8 * density);
            }
            row.setLayoutParams(rowLp);

            TextView labelView = new TextView(this);
            labelView.setText(labels[i]);
            labelView.setTextSize(15f);
            labelView.setTextColor(textPrimary);
            if (selected) {
                labelView.setTypeface(Typeface.DEFAULT_BOLD);
            }
            labelView.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(labelView);

            if (selected) {
                ImageView check = new ImageView(this);
                int iconSize = Math.round(18 * density);
                check.setLayoutParams(new LinearLayout.LayoutParams(iconSize, iconSize));
                check.setImageResource(R.drawable.ic_np_check_white);
                check.setColorFilter(accent);
                row.addView(check);
            }

            row.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                if (!code.equals(ThemeHelper.getLanguage(this))) {
                    ThemeHelper.setLanguage(this, code);
                    recreate();
                }
            });
            container.addView(row);
        }

        content.findViewById(R.id.language_cancel).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
        ThemeHelper.constrainDialogWidth(this, dialog);
    }

    /** 顶部“更多”按钮：展示与整体手账一致的「设置与工具」底部抽屉。 */
    private void showMoreMenu(View anchor) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.dialog_list_more, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        ThemeHelper.setupBottomSheetWindow(this, dialog, content);

        View addCard = content.findViewById(R.id.more_action_add);
        View addDocCard = content.findViewById(R.id.more_action_add_doc);
        View pasteCard = content.findViewById(R.id.more_action_paste);
        int accentColor = ThemeHelper.accentColor(this);
        int accentMark = ThemeHelper.accentMarkColor(this);
        if (addCard instanceof ViewGroup && ((ViewGroup) addCard).getChildAt(0) instanceof ImageView) {
            ((ImageView) ((ViewGroup) addCard).getChildAt(0)).setColorFilter(accentColor);
        }
        if (addDocCard instanceof ViewGroup && ((ViewGroup) addDocCard).getChildAt(0) instanceof ImageView) {
            ((ImageView) ((ViewGroup) addDocCard).getChildAt(0)).setColorFilter(accentColor);
        }
        ClipboardManager clipboard = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
        boolean canPaste = clipboard != null && clipboard.hasPrimaryClip();
        pasteCard.setEnabled(canPaste);
        pasteCard.setAlpha(canPaste ? 1f : 0.42f);

        addCard.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            dialog.dismiss();
            QuickNoteSheet.show(this, getIntent().getData(), null, this::refreshNotes);
        });
        if (addDocCard != null) {
            addDocCard.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                startNewDocument();
            });
        }
        pasteCard.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            dialog.dismiss();
            startActivity(new Intent(Intent.ACTION_PASTE, getIntent().getData()));
        });

        // 外观模式三段式分段控制：跟随系统 / 浅色 / 深色
        int currentMode = ThemeHelper.getMode(this);
        float density = getResources().getDisplayMetrics().density;
        TextView sysTab = content.findViewById(R.id.more_theme_system);
        TextView lightTab = content.findViewById(R.id.more_theme_light);
        TextView darkTab = content.findViewById(R.id.more_theme_dark);
        styleMoreThemeTab(sysTab, currentMode == ThemeHelper.MODE_SYSTEM, density);
        styleMoreThemeTab(lightTab, currentMode == ThemeHelper.MODE_LIGHT, density);
        styleMoreThemeTab(darkTab, currentMode == ThemeHelper.MODE_DARK, density);

        View.OnClickListener modeClick = v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            int targetMode = ThemeHelper.MODE_SYSTEM;
            if (v.getId() == R.id.more_theme_light) {
                targetMode = ThemeHelper.MODE_LIGHT;
            } else if (v.getId() == R.id.more_theme_dark) {
                targetMode = ThemeHelper.MODE_DARK;
            }
            dialog.dismiss();
            if (targetMode != ThemeHelper.getMode(this)) {
                boolean nightBefore = ThemeHelper.isNight(this);
                ThemeHelper.setMode(this, targetMode);
                boolean nightAfter = targetMode == ThemeHelper.MODE_SYSTEM
                        ? ThemeHelper.isSystemNight(this)
                        : targetMode == ThemeHelper.MODE_DARK;
                if (nightAfter != nightBefore) {
                    switchThemeFrom(moreButton);
                }
            }
        };
        sysTab.setOnClickListener(modeClick);
        lightTab.setOnClickListener(modeClick);
        darkTab.setOnClickListener(modeClick);

        // 六套文化主题色选取色板
        TextView accentValue = content.findViewById(R.id.more_accent_value);
        LinearLayout accentRow = content.findViewById(R.id.more_accent_row);
        if (accentValue != null) {
            accentValue.setText(ThemeHelper.accentLabelRes(ThemeHelper.getAccentKey(this)));
            accentValue.setTextColor(accentMark);
        }
        if (accentRow != null) {
            bindAccentThemeChoices(accentRow, dialog);
        }

        // 界面语言胶囊展示当前语言，点击后弹出统一圆角语言选择弹窗
        TextView langValue = content.findViewById(R.id.more_language_value);
        langValue.setText(currentLanguageLabel());
        langValue.setBackground(ThemeHelper.makeSoftBadgeDrawable(this, 999f));
        langValue.setTextColor(accentMark);
        content.findViewById(R.id.more_action_language).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            dialog.dismiss();
            showLanguageDialog();
        });

        // WebDAV 云备份与恢复入口行
        View cloudBackupRow = content.findViewById(R.id.more_action_cloud_backup);
        if (cloudBackupRow != null) {
            if (cloudBackupRow instanceof ViewGroup && ((ViewGroup) cloudBackupRow).getChildCount() > 1
                    && ((ViewGroup) cloudBackupRow).getChildAt(1) instanceof TextView) {
                TextView cloudBadge = (TextView) ((ViewGroup) cloudBackupRow).getChildAt(1);
                cloudBadge.setBackground(ThemeHelper.makeSoftBadgeDrawable(this, 999f));
                cloudBadge.setTextColor(accentMark);
            }
            cloudBackupRow.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                startActivity(new Intent(this, CloudBackupActivity.class));
            });
        }

        // 兼容第三方通过 CATEGORY_ALTERNATIVE 注册的扩展菜单项
        bindMoreAlternatives(content.findViewById(R.id.more_alternatives_container), dialog);
        lastMoreDialog = dialog;
        dialog.show();
    }

    Dialog getLastMoreDialogForTest() {
        return lastMoreDialog;
    }

    /** 渲染六套主题色（师大绛红、星雨青绿、钟楼赭红、旗山苍黛、乐厅荷粉、蓝花楹紫）圆形色板并支持切换。 */
    private void bindAccentThemeChoices(LinearLayout row, Dialog dialog) {
        row.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        int touchHeight = Math.round(44 * density);
        int dotSize = Math.round(28 * density);
        int ringSize = Math.round(36 * density);
        int checkSize = Math.round(14 * density);
        String currentKey = ThemeHelper.getAccentKey(this);

        for (String key : ThemeHelper.ACCENT_KEYS) {
            boolean selected = key.equals(currentKey);
            int swatchColor = ThemeHelper.accentSwatchColor(key);

            FrameLayout slot = new FrameLayout(this);
            LinearLayout.LayoutParams slotLp = new LinearLayout.LayoutParams(0, touchHeight, 1f);
            slot.setLayoutParams(slotLp);
            slot.setContentDescription(getString(ThemeHelper.accentLabelRes(key)));

            if (selected) {
                View ring = new View(this);
                ring.setLayoutParams(new FrameLayout.LayoutParams(ringSize, ringSize, Gravity.CENTER));
                GradientDrawable ringShape = new GradientDrawable();
                ringShape.setShape(GradientDrawable.OVAL);
                ringShape.setColor(Color.TRANSPARENT);
                ringShape.setStroke(Math.round(2f * density), swatchColor);
                ring.setBackground(ringShape);
                slot.addView(ring);
            }

            View dot = new View(this);
            dot.setLayoutParams(new FrameLayout.LayoutParams(dotSize, dotSize, Gravity.CENTER));
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(swatchColor);
            shape.setStroke(Math.round(density), 0x24000000);
            dot.setBackground(shape);
            slot.addView(dot);

            if (selected) {
                ImageView check = new ImageView(this);
                check.setLayoutParams(new FrameLayout.LayoutParams(checkSize, checkSize, Gravity.CENTER));
                check.setImageResource(R.drawable.ic_np_check_white);
                slot.addView(check);
            }

            slot.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                if (!key.equals(ThemeHelper.getAccentKey(this))) {
                    ThemeHelper.setAccentKey(this, key);
                    switchThemeFrom(moreButton);
                }
            });
            row.addView(slot);
        }
    }

    private void styleMoreThemeTab(TextView tab, boolean active, float density) {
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

    private String currentLanguageLabel() {
        String code = ThemeHelper.getLanguage(this);
        if (ThemeHelper.LANG_ZH.equals(code)) return getString(R.string.language_zh);
        if (ThemeHelper.LANG_EN.equals(code)) return getString(R.string.language_en);
        if (ThemeHelper.LANG_JA.equals(code)) return getString(R.string.language_ja);
        return getString(R.string.language_follow_system);
    }

    private void bindMoreAlternatives(LinearLayout container, Dialog dialog) {
        if (container == null) {
            return;
        }
        container.removeAllViews();
        PopupMenu probe = new PopupMenu(this, moreButton);
        Menu probeMenu = probe.getMenu();
        addListAlternatives(probeMenu);
        if (probeMenu.size() == 0) {
            container.setVisibility(View.GONE);
            return;
        }
        container.setVisibility(View.VISIBLE);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < probeMenu.size(); i++) {
            final MenuItem item = probeMenu.getItem(i);
            TextView row = new TextView(this);
            row.setText(item.getTitle());
            row.setTextSize(14f);
            row.setTypeface(Typeface.DEFAULT_BOLD);
            row.setTextColor(getResources().getColor(R.color.np_text_primary));
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundResource(R.drawable.bg_chip_interactive);
            row.setPadding(Math.round(14 * density), Math.round(12 * density),
                    Math.round(14 * density), Math.round(12 * density));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = Math.round(8 * density);
            row.setLayoutParams(lp);
            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (item.getIntent() != null) {
                    startActivity(item.getIntent());
                } else {
                    onOptionsItemSelected(item);
                }
            });
            container.addView(row);
        }
    }

    /** 刷新「全部 / 小记 / 文档」顶部筛选胶囊高亮态。 */
    private void syncFilterPills() {
        styleFilterPill(filterAllBtn, filterType == FILTER_ALL);
        styleFilterPill(filterQuickBtn, filterType == NotePad.Notes.TYPE_QUICK_NOTE);
        styleFilterPill(filterDocBtn, filterType == NotePad.Notes.TYPE_DOCUMENT);
    }

    private void styleFilterPill(TextView pill, boolean active) {
        if (pill == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(15 * density);
        if (active) {
            int accent = ThemeHelper.accentColor(this);
            bg.setColor(ThemeHelper.accentSoftColor(this));
            bg.setStroke(Math.max(1, Math.round(1.2f * density)), accent);
            pill.setTextColor(accent);
        } else {
            bg.setColor(getResources().getColor(R.color.np_chip));
            bg.setStroke(0, Color.TRANSPARENT);
            pill.setTextColor(getResources().getColor(R.color.np_text_secondary));
        }
        pill.setBackground(bg);
    }

    /** 新建入口：按语雀双形态规范弹出「新建小记 / 新建文档」分流面板。 */
    private void createNote() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.dialog_create_choice, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        ThemeHelper.setupBottomSheetWindow(this, dialog, content);

        View quickChoice = content.findViewById(R.id.create_choice_quick);
        View docChoice = content.findViewById(R.id.create_choice_doc);
        tintChoiceCardIcon(quickChoice);
        tintChoiceCardIcon(docChoice);

        quickChoice.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            dialog.dismiss();
            QuickNoteSheet.show(this, getIntent().getData(), null, this::refreshNotes);
        });
        docChoice.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            dialog.dismiss();
            startNewDocument();
        });
        dialog.show();
    }

    private void tintChoiceCardIcon(View choiceRow) {
        if (choiceRow instanceof ViewGroup && ((ViewGroup) choiceRow).getChildAt(0) instanceof ViewGroup) {
            ViewGroup iconBox = (ViewGroup) ((ViewGroup) choiceRow).getChildAt(0);
            iconBox.setBackground(ThemeHelper.makeSoftBadgeDrawable(this, 999f));
            if (iconBox.getChildAt(0) instanceof ImageView) {
                ((ImageView) iconBox.getChildAt(0)).setColorFilter(ThemeHelper.accentColor(this));
            }
        }
    }

    private void startNewDocument() {
        Intent intent = new Intent(Intent.ACTION_INSERT, getIntent().getData());
        intent.putExtra(NotePad.Notes.EXTRA_NOTE_TYPE, NotePad.Notes.TYPE_DOCUMENT);
        startActivity(intent);
    }

    private void hideKeyboard() {
        InputMethodManager imm =
                (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        searchInput.clearFocus();
    }

    /** 搜索框有内容或处于输入状态时，返回键先清除搜索，与 T03 收起搜索框的行为一致。 */
    private boolean clearSearchIfActive() {
        if (!searchInput.getText().toString().isEmpty() || searchInput.hasFocus()) {
            searchInput.setText("");
            hideKeyboard();
            return true;
        }
        return false;
    }

    @Override
    public void onBackPressed() {
        if (clearSearchIfActive()) {
            return;
        }
        super.onBackPressed();
    }

    /** API 33 以上系统不再调用 onBackPressed，需要按搜索状态注册或注销返回回调。 */
    private void updateBackCallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            boolean needed = !searchInput.getText().toString().isEmpty() || searchInput.hasFocus();
            backCallback = BackApi33.update(this, backCallback, needed);
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!ThemeHelper.getAccentKey(this).equals(activeAccentKey)) {
            recreate();
            return;
        }
        // 编辑、新建或改标题后，按当前搜索词重新确定哪些笔记仍然匹配。
        refreshNotes();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        // 旋转等界面重建后恢复搜索词、类型筛选态与尚未完成回调的待导出笔记 URI。
        outState.putString(STATE_SEARCH_QUERY, searchQuery);
        outState.putInt(STATE_FILTER_TYPE, filterType);
        if (pendingExportUri != null) {
            outState.putString(STATE_PENDING_EXPORT_URI, pendingExportUri.toString());
        }
    }

    @Override
    protected void onDestroy() {
        // changeCursor 会关闭被替换的游标，销毁列表时以 null 释放最后一个。
        adapter.changeCursor(null);
        super.onDestroy();
    }

    private void refreshNotes() {
        StringBuilder where = new StringBuilder();
        java.util.ArrayList<String> args = new java.util.ArrayList<>();
        if (filterType == NotePad.Notes.TYPE_QUICK_NOTE
                || filterType == NotePad.Notes.TYPE_DOCUMENT) {
            where.append(NotePad.Notes.COLUMN_NAME_TYPE).append(" = ?");
            args.add(String.valueOf(filterType));
        }
        boolean searching = !BLANK_QUERY.matcher(searchQuery).matches();
        if (searching) {
            // 先转义反斜杠，再转义 LIKE 的两个通配符；单引号由参数绑定处理。
            String keyword = searchQuery.replace("\\", "\\\\")
                    .replace("%", "\\%").replace("_", "\\_");
            String pattern = "%" + keyword + "%";
            if (where.length() > 0) {
                where.append(" AND ");
            }
            where.append(SEARCH_SELECTION);
            args.add(pattern);
            args.add(pattern);
        }
        String selection = where.length() > 0 ? where.toString() : null;
        String[] selectionArgs = args.isEmpty() ? null : args.toArray(new String[0]);

        // 切换查询时复用原 URI、投影与排序，由适配器关闭旧游标。
        adapter.changeCursor(getContentResolver().query(getIntent().getData(), PROJECTION,
                selection, selectionArgs, NotePad.Notes.DEFAULT_SORT_ORDER));

        // 区分“空笔记本”与“搜索无结果”，分别显示不同的插画和说明。
        if (searching) {
            emptyArt.setImageResource(R.drawable.ill_empty_search);
            emptyTitle.setText(R.string.search_no_results);
            emptyDetail.setText(getString(R.string.search_no_results_detail, searchQuery.trim()));
        } else {
            emptyArt.setImageResource(R.drawable.ill_empty_notes);
            emptyTitle.setText(R.string.notes_empty);
            emptyDetail.setText(R.string.notes_empty_detail);
        }
        int count = adapter.getCount();
        countView.setText(getString(searching ? R.string.header_count_search
                : R.string.header_count, count));
        startEmptyFloat(count == 0);
    }

    /** 空状态插画上下轻缓浮动；有笔记时停止动画。 */
    private void startEmptyFloat(boolean empty) {
        emptyArt.animate().cancel();
        if (!empty) {
            emptyArt.setTranslationY(0f);
            return;
        }
        floatEmptyArt(-dp(8));
    }

    private void floatEmptyArt(final float target) {
        emptyArt.animate().translationY(target).setDuration(1600)
                .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
                .withEndAction(() -> {
                    // 列表仍为空且界面可见时继续往返浮动。
                    if (emptyView.isShown()) {
                        floatEmptyArt(target == 0f ? -dp(8) : 0f);
                    }
                }).start();
    }

    /** 无标题小记保留最多 4 行分段结构并替换待办标记为 ☐ / ☑。 */
    private String buildQuickNotePreview(String note) {
        if (note == null || note.isEmpty()) {
            return "";
        }
        String text = note.length() > PREVIEW_SOURCE_LIMIT
                ? note.substring(0, PREVIEW_SOURCE_LIMIT) : note;
        StringBuilder sb = new StringBuilder();
        String[] lines = text.split("\n", 5);
        int limit = Math.min(lines.length, 4);
        for (int i = 0; i < limit; i++) {
            String line = lines[i].replace("- [ ] ", "☐ ")
                    .replace("- [x] ", "☑ ")
                    .replace("- [X] ", "☑ ")
                    .trim();
            if (line.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb.toString();
    }

    /**
     * 生成卡片中的正文摘要：折叠空白，去掉与标题重复的开头；
     * 搜索时若命中位置靠后，从命中处之前几个字开始截取，保证关键词出现在摘要中。
     */
    private String buildPreview(String title, String note, boolean markdown) {
        if (note == null) {
            return "";
        }
        String text = note.length() > PREVIEW_SOURCE_LIMIT
                ? note.substring(0, PREVIEW_SOURCE_LIMIT) : note;
        // 只有这条笔记自己打开了 Markdown，摘要才去掉语法标记。
        text = previewSource(text, markdown);
        text = WHITESPACE.matcher(text).replaceAll(" ").trim();
        String plainTitle = title == null ? "" : WHITESPACE.matcher(title).replaceAll(" ").trim();
        if (!plainTitle.isEmpty() && text.startsWith(plainTitle)) {
            text = text.substring(plainTitle.length()).trim();
        }
        // 非搜索态且未开 Markdown 时，将待办源码方括号优雅展示为 ☐ / ☑，搜索态保留原字以免下标偏移。
        if (!markdown && !isSearching() && !text.isEmpty()) {
            text = text.replace("- [ ] ", "☐ ")
                    .replace("- [x] ", "☑ ")
                    .replace("- [X] ", "☑ ");
        }
        if (isSearching() && !text.isEmpty()) {
            int index = text.toLowerCase(Locale.ROOT)
                    .indexOf(searchQuery.toLowerCase(Locale.ROOT));
            if (index > 18) {
                text = "…" + text.substring(index - 10);
            }
        }
        return text;
    }

    /** 列表摘要用的正文。markdown 为真时去掉常见标记，否则原样保留。 */
    static String previewSource(String text, boolean markdown) {
        if (text == null) {
            return "";
        }
        if (!markdown) {
            return text;
        }
        return MarkdownRenderer.stripSyntaxForPreview(text);
    }

    /** 在文本中高亮所有与搜索词相同（不区分大小写）的片段。 */
    private CharSequence highlight(String text) {
        if (!isSearching() || text.isEmpty()) {
            return text;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        String query = searchQuery.toLowerCase(Locale.ROOT);
        // 个别字符转小写后长度会变化，此时放弃高亮以免下标错位。
        if (lower.length() != text.length() || query.isEmpty()) {
            return text;
        }
        SpannableString spannable = new SpannableString(text);
        int from = 0;
        int index;
        while ((index = lower.indexOf(query, from)) >= 0) {
            int end = index + query.length();
            spannable.setSpan(new BackgroundColorSpan(highlightColor), index, end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            spannable.setSpan(new ForegroundColorSpan(markColor), index, end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            spannable.setSpan(new StyleSpan(Typeface.BOLD), index, end,
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            from = end;
        }
        return spannable;
    }

    private boolean isSearching() {
        return !BLANK_QUERY.matcher(searchQuery).matches();
    }

    /**
     * 修改时间：按当前生效语言动态输出“今天／昨天／当年／跨年”日期与时间格式。
     */
    private String formatModified(long millis) {
        return LocaleDateFormatter.formatModified(this, millis);
    }

    /**
     * Called when the user clicks the device's Menu button the first time for
     * this Activity. Android passes in a Menu object that is populated with items.
     *
     * Sets up a menu that provides the Insert option plus a list of alternative actions for
     * this Activity. Other applications that want to handle notes can "register" themselves in
     * Android by providing an intent filter that includes the category ALTERNATIVE and the
     * mimeTYpe NotePad.Notes.CONTENT_TYPE. If they do this, the code in onCreateOptionsMenu()
     * will add the Activity that contains the intent filter to its list of options. In effect,
     * the menu will offer the user other applications that can handle notes.
     * @param menu A Menu object, to which menu items should be added.
     * @return True, always. The menu should be displayed.
     */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate menu from XML resource
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.list_options_menu, menu);
        // T04 起搜索改由顶部常驻搜索框承担，此处只保留新建、粘贴等原有菜单项。
        addListAlternatives(menu);

        return super.onCreateOptionsMenu(menu);
    }

    /**
     * 把其他应用为笔记集合注册的附加操作加入菜单，供实体菜单键和“更多”弹出菜单共用。
     */
    private void addListAlternatives(Menu menu) {
        // Generate any additional actions that can be performed on the
        // overall list.  In a normal install, there are no additional
        // actions found here, but this allows other applications to extend
        // our menu with their own actions.
        Intent intent = new Intent(null, getIntent().getData());
        intent.addCategory(Intent.CATEGORY_ALTERNATIVE);
        menu.addIntentOptions(Menu.CATEGORY_ALTERNATIVE, 0, 0,
                new ComponentName(this, NotesList.class), null, intent, 0, null);
    }

    /** 按剪贴板状态启用“粘贴为新笔记”，并勾选当前的外观跟随设置。 */
    private void prepareListMenu(Menu menu) {
        // The paste menu item is enabled if there is data on the clipboard.
        ClipboardManager clipboard = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);
        menu.findItem(R.id.menu_paste).setEnabled(clipboard.hasPrimaryClip());
        menu.findItem(R.id.menu_follow_system).setChecked(
                ThemeHelper.getMode(this) == ThemeHelper.MODE_SYSTEM);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        super.onPrepareOptionsMenu(menu);

        // The paste menu item is enabled if there is data on the clipboard.
        ClipboardManager clipboard = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);


        MenuItem mPasteItem = menu.findItem(R.id.menu_paste);

        // If the clipboard contains an item, enables the Paste option on the menu.
        if (clipboard.hasPrimaryClip()) {
            mPasteItem.setEnabled(true);
        } else {
            // If the clipboard is empty, disables the menu's Paste option.
            mPasteItem.setEnabled(false);
        }
        menu.findItem(R.id.menu_follow_system).setChecked(
                ThemeHelper.getMode(this) == ThemeHelper.MODE_SYSTEM);

        // Gets the number of notes currently being displayed.
        final boolean haveItems = getListAdapter().getCount() > 0;

        // If there are any notes in the list (which implies that one of
        // them is selected), then we need to generate the actions that
        // can be performed on the current selection.  This will be a combination
        // of our own specific actions along with any extensions that can be
        // found.
        if (haveItems) {

            // This is the selected item.
            Uri uri = ContentUris.withAppendedId(getIntent().getData(), getSelectedItemId());

            // Creates an array of Intents with one element. This will be used to send an Intent
            // based on the selected menu item.
            Intent[] specifics = new Intent[1];

            // Sets the Intent in the array to be an EDIT action on the URI of the selected note.
            specifics[0] = new Intent(Intent.ACTION_EDIT, uri);

            // Creates an array of menu items with one element. This will contain the EDIT option.
            MenuItem[] items = new MenuItem[1];

            // Creates an Intent with no specific action, using the URI of the selected note.
            Intent intent = new Intent(null, uri);

            /* Adds the category ALTERNATIVE to the Intent, with the note ID URI as its
             * data. This prepares the Intent as a place to group alternative options in the
             * menu.
             */
            intent.addCategory(Intent.CATEGORY_ALTERNATIVE);

            /*
             * Add alternatives to the menu
             */
            menu.addIntentOptions(
                Menu.CATEGORY_ALTERNATIVE,  // Add the Intents as options in the alternatives group.
                Menu.NONE,                  // A unique item ID is not required.
                Menu.NONE,                  // The alternatives don't need to be in order.
                null,                       // The caller's name is not excluded from the group.
                specifics,                  // These specific options must appear first.
                intent,                     // These Intent objects map to the options in specifics.
                Menu.NONE,                  // No flags are required.
                items                       // The menu items generated from the specifics-to-
                                            // Intents mapping
            );
                // If the Edit menu item exists, adds shortcuts for it.
                if (items[0] != null) {

                    // Sets the Edit menu item shortcut to numeric "1", letter "e"
                    items[0].setShortcut('1', 'e');
                }
            } else {
                // If the list is empty, removes any existing alternative actions from the menu
                menu.removeGroup(Menu.CATEGORY_ALTERNATIVE);
            }

        // Displays the menu
        return true;
    }

    /**
     * This method is called when the user selects an option from the menu, but no item
     * in the list is selected. If the option was INSERT, then a new Intent is sent out with action
     * ACTION_INSERT. The data from the incoming Intent is put into the new Intent. In effect,
     * this triggers the NoteEditor activity in the NotePad application.
     *
     * If the item was not INSERT, then most likely it was an alternative option from another
     * application. The parent method is called to process the item.
     * @param item The menu item that was selected by the user
     * @return True, if the INSERT menu item was selected; otherwise, the result of calling
     * the parent method.
     */
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.menu_add) {
            // 与右下角新建按钮共用同一入口。
            createNote();
            return true;
        } else if (item.getItemId() == R.id.menu_follow_system) {
            // 勾选：交还系统决定；取消：把当前看到的外观固定下来。
            boolean follow = !item.isChecked();
            boolean nightNow = ThemeHelper.isNight(this);
            ThemeHelper.setMode(this, follow ? ThemeHelper.MODE_SYSTEM
                    : (nightNow ? ThemeHelper.MODE_DARK : ThemeHelper.MODE_LIGHT));
            // 只有实际外观会变化时才重建界面。
            if (follow && ThemeHelper.isSystemNight(this) != nightNow) {
                switchThemeFrom(moreButton);
            }
            return true;
        } else if (item.getItemId() == R.id.menu_language) {
            // 弹出应用内语言选择对话框，切换后立即重建列表以刷新文案与日期时间格式。
            showLanguageDialog();
            return true;
        } else if (item.getItemId() == R.id.menu_cloud_backup) {
            // 打开整本笔记的 WebDAV 云备份与恢复界面；备份查询独立于当前列表搜索条件。
            startActivity(new Intent(this, CloudBackupActivity.class));
            return true;
        } else if (item.getItemId() == R.id.menu_paste) {
            /*
             * Launches a new Activity using an Intent. The intent filter for the Activity
             * has to have action ACTION_PASTE. No category is set, so DEFAULT is assumed.
             * In effect, this starts the NoteEditor Activity in NotePad.
             */
            startActivity(new Intent(Intent.ACTION_PASTE, getIntent().getData()));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * This method is called when the user context-clicks a note in the list. NotesList registers
     * itself as the handler for context menus in its ListView (this is done in onCreate()).
     *
     * The only available options are COPY and DELETE.
     *
     * Context-click is equivalent to long-press.
     *
     * @param menu A ContexMenu object to which items should be added.
     * @param view The View for which the context menu is being constructed.
     * @param menuInfo Data associated with view.
     * @throws ClassCastException
     */
    @Override
    public void onCreateContextMenu(ContextMenu menu, View view, ContextMenuInfo menuInfo) {

        // The data from the menu item.
        AdapterView.AdapterContextMenuInfo info;

        // Tries to get the position of the item in the ListView that was long-pressed.
        try {
            // Casts the incoming data object into the type for AdapterView objects.
            info = (AdapterView.AdapterContextMenuInfo) menuInfo;
        } catch (ClassCastException e) {
            // If the menu object can't be cast, logs an error.
            Log.e(TAG, "bad menuInfo", e);
            return;
        }

        /*
         * Gets the data associated with the item at the selected position. getItem() returns
         * whatever the backing adapter of the ListView has associated with the item. In NotesList,
         * the adapter associated all of the data for a note with its list item. As a result,
         * getItem() returns that data as a Cursor.
         */
        Cursor cursor = (Cursor) getListAdapter().getItem(info.position);

        // If the cursor is empty, then for some reason the adapter can't get the data from the
        // provider, so returns null to the caller.
        if (cursor == null) {
            // For some reason the requested item isn't available, do nothing
            return;
        }

        // Inflate menu from XML resource
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.list_context_menu, menu);

        // 标题留空时使用“无标题”作为上下文菜单头，避免弹窗标题空白。
        String headerTitle = cursor.getString(COLUMN_INDEX_TITLE);
        menu.setHeaderTitle(headerTitle == null || headerTitle.trim().isEmpty()
                ? getString(R.string.note_untitled) : headerTitle);

        // Append to the
        // menu items for any other activities that can do stuff with it
        // as well.  This does a query on the system for any activities that
        // implement the ALTERNATIVE_ACTION for our data, adding a menu item
        // for each one that is found.
        // 改标题等附加操作也使用筛选结果行的完整 ID。
        Intent intent = new Intent(null, ContentUris.withAppendedId(getIntent().getData(), info.id));
        intent.addCategory(Intent.CATEGORY_ALTERNATIVE);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        menu.addIntentOptions(Menu.CATEGORY_ALTERNATIVE, 0, 0,
                new ComponentName(this, NotesList.class), null, intent, 0, null);
    }

    /**
     * This method is called when the user selects an item from the context menu
     * (see onCreateContextMenu()). The only menu items that are actually handled are DELETE and
     * COPY. Anything else is an alternative option, for which default handling should be done.
     *
     * @param item The selected menu item
     * @return True if the menu item was DELETE, and no default processing is need, otherwise false,
     * which triggers the default handling of the item.
     * @throws ClassCastException
     */
    @Override
    public boolean onContextItemSelected(MenuItem item) {
        // The data from the menu item.
        AdapterView.AdapterContextMenuInfo info;

        /*
         * Gets the extra info from the menu item. When an note in the Notes list is long-pressed, a
         * context menu appears. The menu items for the menu automatically get the data
         * associated with the note that was long-pressed. The data comes from the provider that
         * backs the list.
         *
         * The note's data is passed to the context menu creation routine in a ContextMenuInfo
         * object.
         *
         * When one of the context menu items is clicked, the same data is passed, along with the
         * note ID, to onContextItemSelected() via the item parameter.
         */
        try {
            // Casts the data object in the item into the type for AdapterView objects.
            info = (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        } catch (ClassCastException e) {

            // If the object can't be cast, logs an error
            Log.e(TAG, "bad menuInfo", e);

            // Triggers default processing of the menu item.
            return false;
        }
        // Appends the selected note's ID to the URI sent with the incoming Intent.
        Uri noteUri = ContentUris.withAppendedId(getIntent().getData(), info.id);

        /*
         * Gets the menu item's ID and compares it to known actions.
         */
        int id = item.getItemId();
        if (id == R.id.context_open) {
            // Launch activity to view/edit the currently selected item
            startActivity(new Intent(Intent.ACTION_EDIT, noteUri));
            return true;
        } else if (id == R.id.context_copy) { //BEGIN_INCLUDE(copy)
            // 复制标题和正文的纯文本，方便贴到其他应用；应用内粘贴仍兼容旧的笔记 URI。
            Cursor cursor = (Cursor) getListAdapter().getItem(info.position);
            String title = cursor == null ? "" : cursor.getString(COLUMN_INDEX_TITLE);
            String note = cursor == null ? "" : cursor.getString(COLUMN_INDEX_NOTE);
            ClipboardManager clipboard = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("Note", buildCopyPlainText(title, note)));
            Toast.makeText(this, R.string.note_copied, Toast.LENGTH_SHORT).show();
            return true;
            //END_INCLUDE(copy)
        } else if (id == R.id.context_export) {
            // 绑定长按行真实 ID 构造的笔记 URI，并交由系统文档创建器选择保存位置。
            startExportNote(noteUri, info.position);
            return true;
        } else if (id == R.id.context_delete) {
            // 先确认再按该行真实 ID 删除，取消时不改数据库。
            Cursor cursor = (Cursor) getListAdapter().getItem(info.position);
            String title = cursor == null ? "" : cursor.getString(COLUMN_INDEX_TITLE);
            confirmDelete(noteUri, title);
            return true;
        }
        return super.onContextItemSelected(item);
    }

    /**
     * 拼出可粘贴的纯文本。标题去掉首尾空白后仍有内容时，结果是标题、换行、正文；
     * 否则只返回正文。空笔记得到空字符串。
     */
    static String buildCopyPlainText(String title, String note) {
        String safeTitle = title == null ? "" : title.trim();
        String safeNote = note == null ? "" : note;
        if (safeTitle.isEmpty()) {
            return safeNote;
        }
        return safeTitle + "\n" + safeNote;
    }

    /** 确认框里展示的标题。空白标题用「无标题」，避免对话框里出现空引号。 */
    static String titleForConfirm(Context context, String title) {
        if (title == null || title.trim().isEmpty()) {
            return context.getString(R.string.note_untitled);
        }
        return title.trim();
    }

    /** 无法识别的颜色键按第一种薄荷绿处理。 */
    static String normalizeColorKey(String key) {
        if (key != null) {
            for (String item : NOTE_COLOR_KEYS) {
                if (item.equals(key)) {
                    return item;
                }
            }
        }
        return NOTE_COLOR_KEYS[0];
    }

    static int colorResForKey(String key) {
        String normalized = normalizeColorKey(key);
        if ("sky".equals(normalized)) {
            return R.color.np_tag_sky;
        }
        if ("lavender".equals(normalized)) {
            return R.color.np_tag_lavender;
        }
        if ("peach".equals(normalized)) {
            return R.color.np_tag_peach;
        }
        if ("lemon".equals(normalized)) {
            return R.color.np_tag_lemon;
        }
        return R.color.np_tag_mint;
    }

    /** 返回五种卡片色点对应的多语言名称资源，供无障碍朗读使用。 */
    static int colorLabelResForKey(String key) {
        String normalized = normalizeColorKey(key);
        if ("sky".equals(normalized)) return R.string.color_sky;
        if ("lavender".equals(normalized)) return R.string.color_lavender;
        if ("peach".equals(normalized)) return R.string.color_peach;
        if ("lemon".equals(normalized)) return R.string.color_lemon;
        return R.string.color_mint;
    }

    /**
     * 解析正文前段的待办事项（- [ ] / - [x]）完成进度及 Markdown 开启状态，更新卡片底部微徽标。
     */
    private void bindTaskAndMarkdownBadges(View cardRoot, String note, boolean markdown) {
        View taskChip = cardRoot.findViewById(R.id.note_task_chip);
        TextView mdBadge = cardRoot.findViewById(R.id.note_md_badge);
        if (mdBadge != null) {
            mdBadge.setVisibility(markdown ? View.VISIBLE : View.GONE);
            if (markdown) {
                mdBadge.setBackground(ThemeHelper.makeSoftBadgeDrawable(this, 999f));
                mdBadge.setTextColor(ThemeHelper.accentMarkColor(this));
            }
        }
        if (taskChip == null) {
            return;
        }
        int total = 0;
        int done = 0;
        if (note != null && !note.isEmpty()) {
            int limit = Math.min(note.length(), PREVIEW_SOURCE_LIMIT);
            int lineStart = 0;
            while (lineStart < limit) {
                int lineEnd = note.indexOf('\n', lineStart);
                if (lineEnd < 0 || lineEnd > limit) {
                    lineEnd = limit;
                }
                if (lineEnd - lineStart >= 6) {
                    if (note.startsWith("- [ ] ", lineStart)) {
                        total++;
                    } else if (note.startsWith("- [x] ", lineStart)
                            || note.startsWith("- [X] ", lineStart)) {
                        total++;
                        done++;
                    }
                }
                lineStart = lineEnd + 1;
            }
        }
        if (total <= 0) {
            taskChip.setVisibility(View.GONE);
            return;
        }
        taskChip.setVisibility(View.VISIBLE);
        boolean allDone = done == total;
        int tint = allDone
                ? ThemeHelper.accentMarkColor(this)
                : getResources().getColor(R.color.np_text_tertiary);
        ImageView icon = cardRoot.findViewById(R.id.note_task_icon);
        TextView text = cardRoot.findViewById(R.id.note_task_text);
        if (icon != null) {
            icon.setColorFilter(tint);
        }
        if (text != null) {
            text.setTextColor(tint);
            text.setText(getString(R.string.note_tasks_progress, done, total));
        }
    }

    /** 展示统一的圆角卡片删除确认框，供列表长按删除与编辑页菜单删除共用。 */
    static void showConfirmDeleteDialog(Context context, String rawTitle, Runnable onConfirm) {
        final Dialog dialog = new Dialog(context, R.style.Theme_NotePad_Dialog);
        View content = android.view.LayoutInflater.from(context)
                .inflate(R.layout.dialog_confirm_delete, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);

        TextView msg = content.findViewById(R.id.confirm_delete_message);
        msg.setText(context.getString(R.string.delete_confirm_message,
                titleForConfirm(context, rawTitle)));
        content.findViewById(R.id.confirm_delete_cancel)
                .setOnClickListener(v -> dialog.dismiss());
        content.findViewById(R.id.confirm_delete_ok).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            dialog.dismiss();
            if (onConfirm != null) {
                onConfirm.run();
            }
        });
        dialog.show();
        ThemeHelper.constrainDialogWidth(context, dialog);
    }

    /** 删除前确认。确认后按传入的笔记 URI 删除，取消则保持原记录。 */
    private void confirmDelete(Uri noteUri, String title) {
        showConfirmDeleteDialog(this, title, () ->
                getContentResolver().delete(noteUri, null, null));
    }

    /** 只写一列，不改修改时间。写完后按当前搜索词刷新列表。 */
    private void writeNoteColumn(Uri noteUri, String column, int value) {
        ContentValues values = new ContentValues();
        values.put(column, value);
        getContentResolver().update(noteUri, values, null, null);
        refreshNotes();
    }

    private void writeNoteColumn(Uri noteUri, String column, String value) {
        ContentValues values = new ContentValues();
        values.put(column, value);
        getContentResolver().update(noteUri, values, null, null);
        refreshNotes();
    }

    /**
     * 长按笔记后的底部操作条：打开、复制正文、置顶、选色、删除。
     * 采用三列快捷卡片 + 带对勾色点 + 珊瑚红安全删除行，并附带底部抽屉滑入动效。
     */
    private void showNoteActions(int position, long id) {
        Cursor cursor = (Cursor) getListAdapter().getItem(position);
        if (cursor == null || getIntent().getData() == null) {
            return;
        }
        final Uri noteUri = ContentUris.withAppendedId(getIntent().getData(), id);
        final String title = cursor.getString(COLUMN_INDEX_TITLE);
        final String note = cursor.getString(COLUMN_INDEX_NOTE);
        final int noteType = cursor.getInt(COLUMN_INDEX_TYPE);
        final boolean isDocument = noteType == NotePad.Notes.TYPE_DOCUMENT;
        final String modifiedLabel = cursor.isNull(COLUMN_INDEX_MODIFIED)
                ? getString(R.string.note_modified_unknown)
                : formatModified(cursor.getLong(COLUMN_INDEX_MODIFIED));
        final int[] pinned = { cursor.getInt(COLUMN_INDEX_PINNED) == 1 ? 1 : 0 };
        final String[] colorKey = { normalizeColorKey(cursor.getString(COLUMN_INDEX_COLOR)) };

        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View content = getLayoutInflater().inflate(R.layout.dialog_note_actions, null);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        ThemeHelper.setupBottomSheetWindow(this, dialog, content);

        TextView heading = content.findViewById(R.id.note_action_title);
        String sheetHeading = title;
        if ((sheetHeading == null || sheetHeading.trim().isEmpty()) && note != null && !note.trim().isEmpty()) {
            sheetHeading = NoteEditor.splitTitleAndNote(note.trim())[0];
        }
        heading.setText(titleForConfirm(this, sheetHeading));
        TextView subtitle = content.findViewById(R.id.note_action_subtitle);
        if (subtitle != null) {
            String typeLabel = getString(isDocument ? R.string.type_document : R.string.type_quick_note);
            subtitle.setText(typeLabel + " · " + modifiedLabel);
        }

        View pinCard = content.findViewById(R.id.note_action_pin);
        TextView pinLabel = content.findViewById(R.id.note_action_pin_label);
        ImageView pinIcon = content.findViewById(R.id.note_action_pin_icon);
        Runnable syncPinUi = () -> {
            boolean isPinned = pinned[0] == 1;
            int activeAccent = ThemeHelper.accentColor(this);
            int primaryText = getResources().getColor(R.color.np_text_primary);
            if (pinLabel != null) {
                pinLabel.setText(isPinned
                        ? R.string.note_action_unpin : R.string.note_action_pin);
                pinLabel.setTextColor(isPinned ? activeAccent : primaryText);
            }
            if (pinIcon != null) {
                pinIcon.setImageResource(isPinned
                        ? R.drawable.ic_np_bookmark : R.drawable.ic_np_pin);
                pinIcon.setColorFilter(isPinned ? activeAccent : primaryText);
            }
        };
        syncPinUi.run();

        LinearLayout colorRow = content.findViewById(R.id.note_action_colors);
        bindColorChoices(colorRow, colorKey, noteUri);

        content.findViewById(R.id.note_action_open).setOnClickListener(v -> {
            dialog.dismiss();
            if (isDocument) {
                startActivity(new Intent(Intent.ACTION_EDIT, noteUri));
            } else {
                QuickNoteSheet.show(this, getIntent().getData(), noteUri, this::refreshNotes);
            }
        });
        View convertRow = content.findViewById(R.id.note_action_convert);
        if (convertRow != null) {
            TextView convertLabel = content.findViewById(R.id.note_action_convert_label);
            ImageView convertIcon = content.findViewById(R.id.note_action_convert_icon);
            if (convertLabel != null) {
                convertLabel.setText(isDocument
                        ? R.string.action_convert_to_quick : R.string.action_convert_to_doc);
            }
            if (convertIcon != null) {
                convertIcon.setImageResource(isDocument
                        ? R.drawable.ic_np_quick_note : R.drawable.ic_np_doc_type);
                convertIcon.setColorFilter(ThemeHelper.accentColor(this));
            }
            convertRow.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                ContentValues cv = new ContentValues();
                if (isDocument) {
                    String combined = (title == null || title.isEmpty())
                            ? note : NoteEditor.combineTitleAndNote(title, note);
                    cv.put(NotePad.Notes.COLUMN_NAME_TITLE, "");
                    cv.put(NotePad.Notes.COLUMN_NAME_NOTE, combined);
                    cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_QUICK_NOTE);
                    cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 0);
                } else {
                    String[] parts = QuickNoteSheet.splitQuickTextForDocument(
                            (title == null || title.isEmpty())
                                    ? note : NoteEditor.combineTitleAndNote(title, note), title);
                    cv.put(NotePad.Notes.COLUMN_NAME_TITLE, parts[0]);
                    cv.put(NotePad.Notes.COLUMN_NAME_NOTE, parts[1]);
                    cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_DOCUMENT);
                    cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 1);
                }
                getContentResolver().update(noteUri, cv, null, null);
                Toast.makeText(this, isDocument
                        ? R.string.converted_to_quick : R.string.converted_to_doc,
                        Toast.LENGTH_SHORT).show();
                refreshNotes();
            });
        }
        content.findViewById(R.id.note_action_copy).setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            ClipboardManager clipboard = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);
            clipboard.setPrimaryClip(ClipData.newPlainText("Note",
                    buildCopyPlainText(title, note)));
            Toast.makeText(this, R.string.note_copied, Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });
        pinCard.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            pinned[0] = pinned[0] == 1 ? 0 : 1;
            writeNoteColumn(noteUri, NotePad.Notes.COLUMN_NAME_PINNED, pinned[0]);
            syncPinUi.run();
        });
        content.findViewById(R.id.note_action_delete).setOnClickListener(v -> {
            dialog.dismiss();
            confirmDelete(noteUri, title);
        });
        View exportRow = content.findViewById(R.id.note_action_export);
        if (exportRow != null) {
            exportRow.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                dialog.dismiss();
                startExportNote(noteUri, position);
            });
        }
        dialog.show();
    }

    /** 启动系统文档创建器（ACTION_CREATE_DOCUMENT），将指定笔记导出为纯文本文件。 */
    private void startExportNote(Uri noteUri, int position) {
        String noteTitle = resolveNoteTitle(noteUri, position);
        String suggestedFileName = NoteExporter.buildSuggestedFileName(
                noteTitle, getString(R.string.export_default_filename));

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(NoteExporter.MIME_TYPE_TEXT_PLAIN);
        intent.putExtra(Intent.EXTRA_TITLE, suggestedFileName);

        pendingExportUri = noteUri;
        try {
            startActivityForResult(intent, REQUEST_CODE_EXPORT_NOTE);
        } catch (ActivityNotFoundException e) {
            pendingExportUri = null;
            Log.e(TAG, "No activity found to handle ACTION_CREATE_DOCUMENT", e);
            Toast.makeText(this, R.string.export_no_picker, Toast.LENGTH_SHORT).show();
        }
    }

    /** 解析待导出笔记的建议标题：优先取标题列，无标题小记尝试取正文首行，均为空则交由调用方回退默认名。 */
    private String resolveNoteTitle(Uri noteUri, int position) {
        Object item = getListAdapter().getItem(position);
        if (item instanceof Cursor) {
            Cursor cursor = (Cursor) item;
            if (!cursor.isClosed()) {
                String title = cursor.getString(COLUMN_INDEX_TITLE);
                if (title != null && !title.trim().isEmpty()) {
                    return title;
                }
                String body = cursor.getString(COLUMN_INDEX_NOTE);
                if (body != null && !body.trim().isEmpty()) {
                    return NoteEditor.splitTitleAndNote(body.trim())[0];
                }
                return title;
            }
        }
        try (Cursor cursor = getContentResolver().query(
                noteUri,
                new String[] { NotePad.Notes.COLUMN_NAME_TITLE, NotePad.Notes.COLUMN_NAME_NOTE },
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String title = cursor.getString(0);
                if (title != null && !title.trim().isEmpty()) {
                    return title;
                }
                String body = cursor.getString(1);
                if (body != null && !body.trim().isEmpty()) {
                    return NoteEditor.splitTitleAndNote(body.trim())[0];
                }
                return title;
            }
        }
        return null;
    }

    /** 接收系统文件选择器回调并在后台线程写出 UTF-8 纯文本。 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_CODE_EXPORT_NOTE) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }

        final Uri sourceUri = pendingExportUri;
        pendingExportUri = null;

        if (resultCode == RESULT_CANCELED) {
            Toast.makeText(this, R.string.export_cancelled, Toast.LENGTH_SHORT).show();
            return;
        }

        final Uri targetUri = data != null ? data.getData() : null;
        if (resultCode != RESULT_OK || sourceUri == null || targetUri == null) {
            Toast.makeText(this, R.string.export_failed, Toast.LENGTH_SHORT).show();
            return;
        }

        final Context appContext = getApplicationContext();
        EXPORT_EXECUTOR.execute(() -> {
            int messageResId;
            try {
                NoteExporter.exportNoteToUri(appContext.getContentResolver(), sourceUri, targetUri);
                messageResId = R.string.export_success;
            } catch (IOException e) {
                Log.e(TAG, "Failed to export note " + sourceUri + " to " + targetUri, e);
                messageResId = R.string.export_failed;
            }
            final int finalMessageResId = messageResId;
            MAIN_HANDLER.post(() -> Toast.makeText(
                    appContext, finalMessageResId, Toast.LENGTH_SHORT).show());
        });
    }

    /** 五种色点：44dp 无障碍触控热区 + 中心白色对勾与双层外环，解决同色系描边看不清的问题。 */
    private void bindColorChoices(LinearLayout row, String[] colorKey, Uri noteUri) {
        row.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        int touchSize = Math.round(44 * density);
        int dotSize = Math.round(32 * density);
        int ringSize = Math.round(40 * density);
        int checkSize = Math.round(16 * density);

        for (int i = 0; i < NOTE_COLOR_KEYS.length; i++) {
            final String key = NOTE_COLOR_KEYS[i];
            boolean selected = key.equals(colorKey[0]);
            int tagColor = getResources().getColor(colorResForKey(key));

            FrameLayout slot = new FrameLayout(this);
            LinearLayout.LayoutParams slotLp = new LinearLayout.LayoutParams(
                    touchSize, touchSize);
            if (i < NOTE_COLOR_KEYS.length - 1) {
                slotLp.setMarginEnd(Math.round(8 * density));
            }
            slot.setLayoutParams(slotLp);
            slot.setContentDescription(getString(colorLabelResForKey(key)));

            if (selected) {
                View ring = new View(this);
                FrameLayout.LayoutParams ringLp = new FrameLayout.LayoutParams(
                        ringSize, ringSize, Gravity.CENTER);
                ring.setLayoutParams(ringLp);
                GradientDrawable ringShape = new GradientDrawable();
                ringShape.setShape(GradientDrawable.OVAL);
                ringShape.setColor(Color.TRANSPARENT);
                ringShape.setStroke(Math.round(2f * density), tagColor);
                ring.setBackground(ringShape);
                slot.addView(ring);
            }

            View dot = new View(this);
            FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                    dotSize, dotSize, Gravity.CENTER);
            dot.setLayoutParams(dotLp);
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(tagColor);
            shape.setStroke(Math.round(1f * density), 0x22000000);
            dot.setBackground(shape);
            slot.addView(dot);

            if (selected) {
                ImageView check = new ImageView(this);
                FrameLayout.LayoutParams checkLp = new FrameLayout.LayoutParams(
                        checkSize, checkSize, Gravity.CENTER);
                check.setLayoutParams(checkLp);
                check.setImageResource(R.drawable.ic_np_check_white);
                slot.addView(check);
            }

            slot.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                colorKey[0] = key;
                writeNoteColumn(noteUri, NotePad.Notes.COLUMN_NAME_COLOR, key);
                bindColorChoices(row, colorKey, noteUri);
            });
            row.addView(slot);
        }
    }

    /**
     * This method is called when the user clicks a note in the displayed list.
     *
     * This method handles incoming actions of either PICK (get data from the provider) or
     * GET_CONTENT (get or create data). If the incoming action is EDIT, this method sends a
     * new Intent to start NoteEditor.
     * @param l The ListView that contains the clicked item
     * @param v The View of the individual item
     * @param position The position of v in the displayed list
     * @param id The row ID of the clicked item
     */
    @Override
    protected void onListItemClick(ListView l, View v, int position, long id) {

        // Constructs a new URI from the incoming URI and the row ID
        Uri uri = ContentUris.withAppendedId(getIntent().getData(), id);

        // Gets the action from the incoming Intent
        String action = getIntent().getAction();

        // Handles requests for note data
        if (Intent.ACTION_PICK.equals(action) || Intent.ACTION_GET_CONTENT.equals(action)) {

            // Sets the result to return to the component that called this Activity. The
            // result contains the new URI
            setResult(RESULT_OK, new Intent().setData(uri));
        } else {
            // 小记弹出大圆角速记卡片；文档直接打开全屏结构化文档编辑器。
            Cursor cursor = (Cursor) getListAdapter().getItem(position);
            if (cursor != null
                    && cursor.getInt(COLUMN_INDEX_TYPE) == NotePad.Notes.TYPE_QUICK_NOTE) {
                QuickNoteSheet.show(this, getIntent().getData(), uri, this::refreshNotes);
            } else {
                startActivity(new Intent(Intent.ACTION_EDIT, uri));
            }
        }
    }

    /**
     * 隔离 API 33 才有的 OnBackInvokedDispatcher，避免在旧系统上加载该类。
     */
    private static final class BackApi33 {
        static Object update(final NotesList activity, Object current, boolean needed) {
            OnBackInvokedDispatcher dispatcher = activity.getOnBackInvokedDispatcher();
            if (needed && current == null) {
                OnBackInvokedCallback callback = activity::clearSearchIfActive;
                dispatcher.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
                return callback;
            } else if (!needed && current != null) {
                dispatcher.unregisterOnBackInvokedCallback((OnBackInvokedCallback) current);
                return null;
            }
            return current;
        }
    }
}

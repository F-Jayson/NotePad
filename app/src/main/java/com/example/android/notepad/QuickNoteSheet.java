package com.example.android.notepad;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 语雀风「小记」默认半屏速记面板（兼容 API 19+）：
 * 默认以大圆角半屏贴底弹出；按住顶部拖拽把手或顶栏留白区向上滑动可平滑展开至全屏，
 * 展开态向下滑动可收起回半屏，半屏继续下拉或点击遮罩保存收起。
 */
final class QuickNoteSheet {

    private static final String[] PROJECTION = {
            NotePad.Notes._ID,
            NotePad.Notes.COLUMN_NAME_TITLE,
            NotePad.Notes.COLUMN_NAME_NOTE,
            NotePad.Notes.COLUMN_NAME_PINNED,
            NotePad.Notes.COLUMN_NAME_COLOR
    };

    private QuickNoteSheet() {
    }

    /** 提供给调用方与自动化测试的面板高度、展开态及关闭控制器。 */
    static final class Controller {
        private final Dialog dialog;
        private final View sheetRoot;
        private final boolean[] fullScreenFlag;
        private final int[] halfHeightRef;
        private final int[] fullHeightRef;
        private final ExpandCallback expandCallback;

        interface ExpandCallback {
            void setFullScreen(boolean fullScreen, boolean animate);
        }

        private Controller(Dialog dialog, View sheetRoot, boolean[] fullScreenFlag,
                int[] halfHeightRef, int[] fullHeightRef,
                ExpandCallback expandCallback) {
            this.dialog = dialog;
            this.sheetRoot = sheetRoot;
            this.fullScreenFlag = fullScreenFlag;
            this.halfHeightRef = halfHeightRef;
            this.fullHeightRef = fullHeightRef;
            this.expandCallback = expandCallback;
        }

        boolean isFullScreen() {
            return fullScreenFlag[0];
        }

        int getCurrentContentHeight() {
            return Math.max(0, sheetRoot.getHeight()
                    - sheetRoot.getPaddingTop() - sheetRoot.getPaddingBottom());
        }

        int getHalfContentHeight() {
            return halfHeightRef[0];
        }

        int getFullContentHeight() {
            return fullHeightRef[0];
        }

        void setFullScreen(boolean fullScreen, boolean animate) {
            expandCallback.setFullScreen(fullScreen, animate);
        }

        View getSheetRoot() {
            return sheetRoot;
        }

        Dialog getDialog() {
            return dialog;
        }
    }

    /** 打开新建或编辑小记浮层（默认半屏，支持手动上滑变全屏）；保存或删除后回调 onChanged 刷新列表。 */
    static Controller show(final Activity host, final Uri baseNotesUri,
            final Uri existingNoteUri, final Runnable onChanged) {
        final Dialog dialog = new Dialog(host, R.style.Theme_NotePad_BottomSheet);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final View content = host.getLayoutInflater().inflate(R.layout.dialog_quick_note, null);
        dialog.setContentView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        dialog.setCanceledOnTouchOutside(true);

        final View scrimContainer = content.findViewById(R.id.quick_scrim_container);
        final LinearLayout sheetRoot = content.findViewById(R.id.quick_sheet_root);
        final View dragHandleZone = content.findViewById(R.id.quick_drag_handle_zone);
        final View dragHandleView = content.findViewById(R.id.quick_drag_handle);
        final View topBar = content.findViewById(R.id.quick_top_bar);
        final NoteEditor.LinedEditText editText = content.findViewById(R.id.quick_edit_text);
        final ImageButton closeBtn = content.findViewById(R.id.quick_btn_close);
        final ImageButton undoBtn = content.findViewById(R.id.quick_btn_undo);
        final ImageButton redoBtn = content.findViewById(R.id.quick_btn_redo);
        final ImageButton moreBtn = content.findViewById(R.id.quick_btn_more);
        final View bottomDivider = content.findViewById(R.id.quick_bottom_divider);
        final ImageButton timeBtn = content.findViewById(R.id.quick_tool_time);
        final TextView styleBtn = content.findViewById(R.id.quick_tool_style);
        final ImageButton colorBtn = content.findViewById(R.id.quick_tool_color);
        final ImageButton bulletBtn = content.findViewById(R.id.quick_tool_bullet);
        final ImageButton taskBtn = content.findViewById(R.id.quick_tool_task);
        final ImageButton keyboardBtn = content.findViewById(R.id.quick_tool_keyboard);
        final TextView submitBtn = content.findViewById(R.id.quick_btn_submit);
        final View colorStrip = content.findViewById(R.id.quick_color_strip);
        final LinearLayout colorRow = content.findViewById(R.id.quick_color_row);

        setupFullscreenSheetWindow(host, dialog);

        final String[] initialTitle = { "" };
        final String[] initialCombined = { "" };
        final int[] pinned = { 0 };
        final String[] colorKey = { NotesList.NOTE_COLOR_KEYS[0] };
        final Uri[] activeUri = { existingNoteUri };
        final boolean[] ruled = {
                !EditorStylePrefs.RULE_NONE.equals(EditorStylePrefs.getRuleStyle(host))
        };
        final boolean[] deleted = { false };

        if (existingNoteUri != null) {
            try (Cursor c = host.getContentResolver().query(
                    existingNoteUri, PROJECTION, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    initialTitle[0] = c.getString(1) == null ? "" : c.getString(1);
                    String body = c.getString(2) == null ? "" : c.getString(2);
                    initialCombined[0] = initialTitle[0].isEmpty()
                            ? body : NoteEditor.combineTitleAndNote(initialTitle[0], body);
                    pinned[0] = c.getInt(3) == 1 ? 1 : 0;
                    colorKey[0] = NotesList.normalizeColorKey(c.getString(4));
                }
            }
        }

        final Resources res = host.getResources();
        final float density = res.getDisplayMetrics().density;
        final String paper = EditorStylePrefs.getPaperStyle(host);
        final int surfaceColor = res.getColor(R.color.np_surface);
        final int strokeColor = res.getColor(R.color.np_glass_stroke);
        final int primaryInk = res.getColor(R.color.np_text_primary);
        final int secondaryInk = res.getColor(R.color.np_text_secondary);
        final int disabledGrey = Color.argb(0x4D,
                Color.red(primaryInk), Color.green(primaryInk), Color.blue(primaryInk));

        editText.setRuleColor(res.getColor(EditorStylePrefs.paperLineRes(paper)));
        editText.setRuleStyle(ruled[0] ? EditorStylePrefs.RULE_SOLID : EditorStylePrefs.RULE_NONE);
        editText.setQuickModeTaskToggle(true);
        bottomDivider.setBackgroundColor(res.getColor(R.color.np_hairline));

        // 面板底板背景：半屏时 24dp 顶部大圆角，随手势滑向全屏时平滑收为 0dp 平整顶边。
        final GradientDrawable sheetBg = new GradientDrawable();
        sheetBg.setColor(surfaceColor);
        sheetBg.setStroke(Math.max(1, Math.round(density)), strokeColor);
        final float maxCornerPx = 24f * density;
        sheetRoot.setBackground(sheetBg);

        final int[] topInsetRef = { 0 };
        final int[] bottomInsetRef = { 0 };
        final int[] effectiveTopRef = { 0 };
        final int[] effectiveBottomRef = { 0 };
        final int[] halfHeightRef = { Math.round(360f * density) };
        final int[] fullHeightRef = { Math.round(640f * density) };
        final int[] currentContentHeightRef = { halfHeightRef[0] };
        final boolean[] isFullScreen = { false };
        final boolean[] userDraggingRef = { false };
        final ValueAnimator[] heightAnimRef = { null };
        final int strokeWidthPx = Math.max(1, Math.round(density));

        final Runnable updateSheetCorners = () -> {
            int span = Math.max(1, fullHeightRef[0] - halfHeightRef[0]);
            float progress = Math.max(0f, Math.min(1f,
                    (currentContentHeightRef[0] - halfHeightRef[0]) / (float) span));
            float corner = maxCornerPx * (1f - progress);
            sheetBg.setCornerRadii(new float[] {
                    corner, corner, corner, corner, 0f, 0f, 0f, 0f
            });
            sheetBg.setStroke(progress >= 0.99f ? 0 : strokeWidthPx, strokeColor);
            if (dragHandleView != null) {
                dragHandleView.setAlpha(isFullScreen[0] ? 0.55f : 1f);
            }
        };

        final Runnable applySheetLayoutHeight = () -> {
            int span = Math.max(1, fullHeightRef[0] - halfHeightRef[0]);
            float progress = Math.max(0f, Math.min(1f,
                    (currentContentHeightRef[0] - halfHeightRef[0]) / (float) span));
            // 展开至全屏时把状态栏内边距平滑补入顶部 padding，使纯色底板无缝延伸至屏幕顶边且顶栏不与状态栏重叠。
            int topPad = Math.round(effectiveTopRef[0] * progress);
            ViewGroup.LayoutParams rawLp = sheetRoot.getLayoutParams();
            if (rawLp != null) {
                int targetTotal = currentContentHeightRef[0] + topPad + effectiveBottomRef[0];
                if (rawLp.height != targetTotal) {
                    rawLp.height = targetTotal;
                    sheetRoot.setLayoutParams(rawLp);
                }
            }
            if (sheetRoot.getPaddingTop() != topPad
                    || sheetRoot.getPaddingBottom() != effectiveBottomRef[0]) {
                sheetRoot.setPadding(sheetRoot.getPaddingLeft(), topPad,
                        sheetRoot.getPaddingRight(), effectiveBottomRef[0]);
            }
            updateSheetCorners.run();
        };

        final Runnable recomputeHeightBounds = () -> {
            int[] loc = new int[2];
            scrimContainer.getLocationOnScreen(loc);
            View rootView = scrimContainer.getRootView();
            int screenH = (rootView != null && rootView.getHeight() > 0)
                    ? rootView.getHeight() : res.getDisplayMetrics().heightPixels;
            int containerH = scrimContainer.getHeight();
            if (containerH <= 0) {
                containerH = screenH;
            }
            // 仅扣减尚未被弹窗自身尺寸排除的顶部状态栏与底部导航栏/输入法内边距，避免重复压缩可用高度。
            effectiveTopRef[0] = Math.max(0, topInsetRef[0] - loc[1]);
            int alreadyExcludedBottom = scrimContainer.getHeight() > 0
                    ? Math.max(0, screenH - (loc[1] + scrimContainer.getHeight())) : 0;
            effectiveBottomRef[0] = Math.max(0, bottomInsetRef[0] - alreadyExcludedBottom);
            int available = Math.max(Math.round(240f * density),
                    containerH - effectiveTopRef[0] - effectiveBottomRef[0]);
            fullHeightRef[0] = available;
            int minHalf = Math.min(available, Math.round(300f * density));
            int desiredHalf = Math.round(available * 0.58f);
            int maxHalf = Math.max(minHalf, available - Math.round(64f * density));
            halfHeightRef[0] = Math.min(maxHalf, Math.max(minHalf, desiredHalf));
            if (!userDraggingRef[0] && (heightAnimRef[0] == null || !heightAnimRef[0].isRunning())) {
                currentContentHeightRef[0] = isFullScreen[0] ? fullHeightRef[0] : halfHeightRef[0];
                applySheetLayoutHeight.run();
            }
        };

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            scrimContainer.setOnApplyWindowInsetsListener((v, insets) -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    topInsetRef[0] = Api30Insets.getTopInset(insets);
                    bottomInsetRef[0] = Api30Insets.getBottomInset(insets);
                } else {
                    topInsetRef[0] = insets.getSystemWindowInsetTop();
                    bottomInsetRef[0] = insets.getSystemWindowInsetBottom();
                }
                recomputeHeightBounds.run();
                return insets;
            });
        }
        scrimContainer.addOnLayoutChangeListener((v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            if ((bottom - top) != (oldBottom - oldTop)) {
                recomputeHeightBounds.run();
            }
        });
        recomputeHeightBounds.run();

        final Controller.ExpandCallback setFullScreenState = (targetFull, animate) -> {
            if (heightAnimRef[0] != null) {
                heightAnimRef[0].cancel();
                heightAnimRef[0] = null;
            }
            isFullScreen[0] = targetFull;
            int targetH = targetFull ? fullHeightRef[0] : halfHeightRef[0];
            if (!animate) {
                sheetRoot.setTranslationY(0f);
                currentContentHeightRef[0] = targetH;
                applySheetLayoutHeight.run();
                return;
            }
            int startH = currentContentHeightRef[0];
            float startTrans = sheetRoot.getTranslationY();
            ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(220);
            anim.setInterpolator(new DecelerateInterpolator(1.5f));
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                // 动画每帧动态读取最新目标高度，避免展开期间系统栏或输入法插槽变化导致末帧回写过期值。
                int liveTargetH = targetFull ? fullHeightRef[0] : halfHeightRef[0];
                currentContentHeightRef[0] = Math.round(startH + (liveTargetH - startH) * f);
                sheetRoot.setTranslationY(startTrans * (1f - f));
                applySheetLayoutHeight.run();
            });
            anim.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override
                public void onAnimationCancel(android.animation.Animator animation) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    if (heightAnimRef[0] == animation) {
                        heightAnimRef[0] = null;
                    }
                    if (!cancelled) {
                        currentContentHeightRef[0] = isFullScreen[0]
                                ? fullHeightRef[0] : halfHeightRef[0];
                        sheetRoot.setTranslationY(0f);
                        applySheetLayoutHeight.run();
                    }
                }
            });
            heightAnimRef[0] = anim;
            anim.start();
        };

        final UndoRedoHelper[] undoHolder = new UndoRedoHelper[1];
        final Runnable syncUndoAppearance = () -> {
            boolean canU = undoHolder[0] != null && undoHolder[0].canUndo();
            boolean canR = undoHolder[0] != null && undoHolder[0].canRedo();
            undoBtn.setEnabled(canU);
            undoBtn.setColorFilter(canU ? primaryInk : disabledGrey);
            redoBtn.setEnabled(canR);
            redoBtn.setColorFilter(canR ? primaryInk : disabledGrey);
        };
        undoHolder[0] = new UndoRedoHelper(syncUndoAppearance);
        syncUndoAppearance.run();

        undoHolder[0].setEnabled(false);
        final int accentColor = ThemeHelper.accentColor(host);
        final int onAccentColor = ThemeHelper.onAccentColor(host);
        timeBtn.setColorFilter(accentColor);

        editText.setText(initialCombined[0]);
        MarkdownStyler.applyQuickNoteTasks(editText.getText(), primaryInk,
                accentColor, density);
        editText.setSelection(editText.getText().length());
        undoHolder[0].attach(editText);
        undoHolder[0].setEnabled(true);

        final Runnable syncSubmitAppearance = () -> {
            boolean hasContent = !editText.getText().toString().trim().isEmpty();
            submitBtn.setEnabled(hasContent);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(10 * density);
            if (hasContent) {
                bg.setColor(accentColor);
                submitBtn.setTextColor(onAccentColor);
            } else {
                bg.setColor(res.getColor(R.color.np_chip));
                submitBtn.setTextColor(disabledGrey);
            }
            submitBtn.setBackground(bg);
        };
        syncSubmitAppearance.run();

        editText.addTextChangedListener(new TextWatcher() {
            private int pendingNewline = -1;
            private int pendingTaskDeleteStart = -1;
            private boolean autoHandling;
            private boolean applyingTaskSpans;

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (!autoHandling) {
                    pendingTaskDeleteStart = MarkdownStyler.findTaskPrefixDeleteStart(
                            s, start, count, after);
                }
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (!autoHandling && count == 1 && start >= 0 && start < s.length()
                        && s.charAt(start) == '\n') {
                    pendingNewline = start;
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (applyingTaskSpans) {
                    return;
                }
                if (pendingTaskDeleteStart >= 0) {
                    int delStart = pendingTaskDeleteStart;
                    pendingTaskDeleteStart = -1;
                    if (delStart + 5 <= s.length()) {
                        String rest = s.subSequence(delStart, delStart + 5).toString();
                        if ("- [ ]".equals(rest) || "- [x]".equals(rest) || "- [X]".equals(rest)) {
                            autoHandling = true;
                            try {
                                s.delete(delStart, delStart + 5);
                            } finally {
                                autoHandling = false;
                            }
                        }
                    }
                }
                if (pendingNewline >= 0) {
                    int idx = pendingNewline;
                    pendingNewline = -1;
                    autoHandling = true;
                    try {
                        autoContinueQuickList(s, idx);
                    } finally {
                        autoHandling = false;
                    }
                }
                applyingTaskSpans = true;
                try {
                    MarkdownStyler.applyQuickNoteTasks(s, primaryInk, accentColor, density);
                } finally {
                    applyingTaskSpans = false;
                }
                syncSubmitAppearance.run();
            }
        });

        undoBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            undoHolder[0].undo();
        });
        redoBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            undoHolder[0].redo();
        });

        timeBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            insertPrefix(editText, LocaleDateFormatter.formatInsertedTimestamp(host));
        });
        bulletBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            insertPrefix(editText, "• ");
        });
        taskBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            insertPrefix(editText, "- [ ] ");
        });
        styleBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            ruled[0] = !ruled[0];
            editText.setRuleStyle(ruled[0]
                    ? EditorStylePrefs.RULE_SOLID : EditorStylePrefs.RULE_NONE);
            styleBtn.setTextColor(ruled[0] ? accentColor : primaryInk);
        });
        styleBtn.setTextColor(ruled[0] ? accentColor : primaryInk);

        // 构建五色色标圆点条，点击即时绑定本条小记色标
        final Runnable rebuildColorRow = new Runnable() {
            @Override
            public void run() {
                buildColorDots(host, colorRow, colorKey[0], selected -> {
                    colorKey[0] = selected;
                    colorBtn.setColorFilter(res.getColor(NotesList.colorResForKey(selected)));
                    if (activeUri[0] != null) {
                        ContentValues cv = new ContentValues();
                        cv.put(NotePad.Notes.COLUMN_NAME_COLOR, selected);
                        host.getContentResolver().update(activeUri[0], cv, null, null);
                    }
                    run();
                });
            }
        };
        rebuildColorRow.run();
        if (existingNoteUri != null) {
            colorBtn.setColorFilter(res.getColor(NotesList.colorResForKey(colorKey[0])));
        } else {
            colorBtn.setColorFilter(primaryInk);
        }
        colorBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            colorStrip.setVisibility(
                    colorStrip.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        });

        final boolean[] keyboardShown = { true };
        keyboardBtn.setColorFilter(primaryInk);
        keyboardBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            InputMethodManager imm = (InputMethodManager)
                    host.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) {
                return;
            }
            if (keyboardShown[0]) {
                imm.hideSoftInputFromWindow(editText.getWindowToken(), 0);
                keyboardShown[0] = false;
            } else {
                editText.requestFocus();
                imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT);
                keyboardShown[0] = true;
            }
        });

        final Runnable persistChanges = () -> {
            if (deleted[0]) {
                return;
            }
            String current = editText.getText().toString();
            boolean changed = !current.equals(initialCombined[0]);
            if (activeUri[0] == null) {
                if (current.trim().isEmpty()) {
                    return;
                }
                ContentValues cv = new ContentValues();
                cv.put(NotePad.Notes.COLUMN_NAME_TITLE, "");
                cv.put(NotePad.Notes.COLUMN_NAME_NOTE, current);
                cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_QUICK_NOTE);
                cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 0);
                cv.put(NotePad.Notes.COLUMN_NAME_PINNED, pinned[0]);
                cv.put(NotePad.Notes.COLUMN_NAME_COLOR, colorKey[0]);
                activeUri[0] = host.getContentResolver().insert(baseNotesUri, cv);
                initialCombined[0] = current;
                if (onChanged != null) {
                    onChanged.run();
                }
            } else if (changed) {
                ContentValues cv = new ContentValues();
                if (!initialTitle[0].isEmpty()) {
                    String[] parts = NoteEditor.splitTitleAndNote(current);
                    cv.put(NotePad.Notes.COLUMN_NAME_TITLE, parts[0]);
                    cv.put(NotePad.Notes.COLUMN_NAME_NOTE, parts[1]);
                } else {
                    cv.put(NotePad.Notes.COLUMN_NAME_TITLE, "");
                    cv.put(NotePad.Notes.COLUMN_NAME_NOTE, current);
                }
                cv.put(NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, System.currentTimeMillis());
                host.getContentResolver().update(activeUri[0], cv, null, null);
                initialCombined[0] = current;
                if (onChanged != null) {
                    onChanged.run();
                }
            }
        };

        // 顶部拖拽把手与顶栏手势：支持手动上滑变全屏、下滑回半屏，半屏继续下拉则保存并关闭。
        final int touchSlop = ViewConfiguration.get(host).getScaledTouchSlop();
        final View.OnTouchListener sheetDragListener = new View.OnTouchListener() {
            private float downRawY;
            private int startContentHeight;
            private boolean dragging;
            private VelocityTracker velocityTracker;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    if (heightAnimRef[0] != null) {
                        heightAnimRef[0].cancel();
                        heightAnimRef[0] = null;
                    }
                    downRawY = event.getRawY();
                    startContentHeight = currentContentHeightRef[0];
                    dragging = false;
                    userDraggingRef[0] = false;
                    if (velocityTracker != null) {
                        velocityTracker.recycle();
                    }
                    velocityTracker = VelocityTracker.obtain();
                    addRawMovement(velocityTracker, event);
                    return true;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    if (velocityTracker != null) {
                        addRawMovement(velocityTracker, event);
                    }
                    float dyUp = downRawY - event.getRawY();
                    if (!dragging && Math.abs(dyUp) > touchSlop) {
                        dragging = true;
                        userDraggingRef[0] = true;
                        if (v.getParent() != null) {
                            v.getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    if (!dragging) {
                        return true;
                    }
                    float rawTarget = startContentHeight + dyUp;
                    if (rawTarget >= halfHeightRef[0]) {
                        sheetRoot.setTranslationY(0f);
                        currentContentHeightRef[0] = Math.round(
                                Math.min(fullHeightRef[0], rawTarget));
                        applySheetLayoutHeight.run();
                    } else {
                        currentContentHeightRef[0] = halfHeightRef[0];
                        applySheetLayoutHeight.run();
                        sheetRoot.setTranslationY(Math.max(0f, halfHeightRef[0] - rawTarget));
                    }
                    return true;
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    userDraggingRef[0] = false;
                    float yVelocity = 0f;
                    if (velocityTracker != null) {
                        addRawMovement(velocityTracker, event);
                        velocityTracker.computeCurrentVelocity(1000);
                        yVelocity = velocityTracker.getYVelocity();
                        velocityTracker.recycle();
                        velocityTracker = null;
                    }
                    if (!dragging) {
                        if (v == dragHandleZone) {
                            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            setFullScreenState.setFullScreen(!isFullScreen[0], true);
                        }
                        return true;
                    }
                    float dismissTrans = sheetRoot.getTranslationY();
                    int midHeight = (halfHeightRef[0] + fullHeightRef[0]) / 2;
                    if (dismissTrans > 90f * density
                            || (dismissTrans > 24f * density && yVelocity > 1200f)) {
                        persistChanges.run();
                        dialog.dismiss();
                    } else if (dismissTrans > 0f) {
                        setFullScreenState.setFullScreen(false, true);
                    } else if (yVelocity < -600f
                            || (yVelocity <= 600f && currentContentHeightRef[0] >= midHeight)) {
                        setFullScreenState.setFullScreen(true, true);
                    } else {
                        setFullScreenState.setFullScreen(false, true);
                    }
                    return true;
                }
                return false;
            }
        };
        dragHandleZone.setOnTouchListener(sheetDragListener);
        topBar.setOnTouchListener(sheetDragListener);

        closeBtn.setColorFilter(secondaryInk);
        moreBtn.setColorFilter(primaryInk);

        scrimContainer.setOnClickListener(v -> {
            persistChanges.run();
            dialog.dismiss();
        });

        submitBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            persistChanges.run();
            dialog.dismiss();
        });

        closeBtn.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            // 左上角关闭：若已有改动则安全保存后收起，空草稿直接放弃。
            persistChanges.run();
            dialog.dismiss();
        });

        moreBtn.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(host, v);
            menu.getMenu().add(0, 1, 0, pinned[0] == 1
                    ? R.string.note_action_unpin : R.string.note_action_pin);
            menu.getMenu().add(0, 2, 1, R.string.action_convert_to_doc);
            menu.getMenu().add(0, 3, 2, isFullScreen[0]
                    ? R.string.action_exit_fullscreen_sheet : R.string.action_fullscreen_edit);
            if (activeUri[0] != null) {
                menu.getMenu().add(0, 4, 3, R.string.menu_delete);
            }
            menu.setOnMenuItemClickListener(item -> {
                int id = item.getItemId();
                if (id == 1) {
                    pinned[0] = pinned[0] == 1 ? 0 : 1;
                    if (activeUri[0] != null) {
                        ContentValues cv = new ContentValues();
                        cv.put(NotePad.Notes.COLUMN_NAME_PINNED, pinned[0]);
                        host.getContentResolver().update(activeUri[0], cv, null, null);
                        if (onChanged != null) onChanged.run();
                    }
                    Toast.makeText(host, pinned[0] == 1
                            ? R.string.note_pin_toggled_on : R.string.note_pin_toggled_off,
                            Toast.LENGTH_SHORT).show();
                    return true;
                } else if (id == 2) {
                    // 转为结构化文档并打开全屏文档编辑器。
                    persistChanges.run();
                    if (activeUri[0] == null) {
                        ContentValues cv = new ContentValues();
                        cv.put(NotePad.Notes.COLUMN_NAME_TITLE, "");
                        cv.put(NotePad.Notes.COLUMN_NAME_NOTE, "");
                        cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_DOCUMENT);
                        cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 1);
                        cv.put(NotePad.Notes.COLUMN_NAME_PINNED, pinned[0]);
                        cv.put(NotePad.Notes.COLUMN_NAME_COLOR, colorKey[0]);
                        activeUri[0] = host.getContentResolver().insert(baseNotesUri, cv);
                    } else {
                        String raw = editText.getText().toString();
                        String[] docParts = splitQuickTextForDocument(raw, initialTitle[0]);
                        ContentValues cv = new ContentValues();
                        cv.put(NotePad.Notes.COLUMN_NAME_TITLE, docParts[0]);
                        cv.put(NotePad.Notes.COLUMN_NAME_NOTE, docParts[1]);
                        cv.put(NotePad.Notes.COLUMN_NAME_TYPE, NotePad.Notes.TYPE_DOCUMENT);
                        cv.put(NotePad.Notes.COLUMN_NAME_MARKDOWN, 1);
                        host.getContentResolver().update(activeUri[0], cv, null, null);
                    }
                    deleted[0] = true; // 防止重复写回
                    dialog.dismiss();
                    if (onChanged != null) onChanged.run();
                    Toast.makeText(host, R.string.converted_to_doc, Toast.LENGTH_SHORT).show();
                    host.startActivity(new Intent(Intent.ACTION_EDIT, activeUri[0]));
                    return true;
                } else if (id == 3) {
                    setFullScreenState.setFullScreen(!isFullScreen[0], true);
                    return true;
                } else if (id == 4 && activeUri[0] != null) {
                    String previewTitle = NotesList.buildCopyPlainText(
                            initialTitle[0], editText.getText().toString());
                    int nl = previewTitle.indexOf('\n');
                    if (nl > 0) {
                        previewTitle = previewTitle.substring(0, nl);
                    }
                    NotesList.showConfirmDeleteDialog(host, previewTitle, () -> {
                        deleted[0] = true;
                        host.getContentResolver().delete(activeUri[0], null, null);
                        dialog.dismiss();
                        if (onChanged != null) onChanged.run();
                    });
                    return true;
                }
                return false;
            });
            menu.show();
        });

        dialog.setOnCancelListener(d -> persistChanges.run());
        dialog.show();
        editText.requestFocus();
        return new Controller(dialog, sheetRoot, isFullScreen,
                halfHeightRef, fullHeightRef, setFullScreenState);
    }

    /** 配置占满屏幕高度但背景透明的小记浮层窗口，以便在半屏/全屏之间丝滑伸缩。 */
    private static void setupFullscreenSheetWindow(Activity host, Dialog dialog) {
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setWindowAnimations(R.style.NotePad_BottomSheetAnimation);
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        lp.gravity = Gravity.BOTTOM;
        lp.dimAmount = 0.32f;
        window.setAttributes(lp);
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(host.getResources().getColor(R.color.np_surface));
            if (!ThemeHelper.isNight(host)) {
                View decor = window.getDecorView();
                int vis = decor.getSystemUiVisibility();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    vis |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vis |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(vis);
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Api30Insets.setDecorFitsSystemWindows(window, false);
        }
    }

    /** 隔离 API 30 才有的 WindowInsets 与 edge-to-edge API，兼容 API 19 运行。 */
    private static final class Api30Insets {
        static void setDecorFitsSystemWindows(Window window, boolean decorFits) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(decorFits);
            }
        }

        static int getTopInset(WindowInsets insets) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                return bars.top;
            }
            return 0;
        }

        static int getBottomInset(WindowInsets insets) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets barsAndIme = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
                return barsAndIme.bottom;
            }
            return 0;
        }
    }

    /** 将无标题小记转为文档时，将首行抽取为文档标题、其余行作为文档正文。 */
    static String[] splitQuickTextForDocument(String combinedText, String existingTitle) {
        if (!TextUtils.isEmpty(existingTitle)) {
            return NoteEditor.splitTitleAndNote(combinedText);
        }
        if (combinedText == null || combinedText.trim().isEmpty()) {
            return new String[] { "", "" };
        }
        return NoteEditor.splitTitleAndNote(combinedText);
    }

    private static void insertPrefix(NoteEditor.LinedEditText editText, String token) {
        Editable editable = editText.getText();
        int start = Math.max(0, editText.getSelectionStart());
        int lineStart = start;
        while (lineStart > 0 && editable.charAt(lineStart - 1) != '\n') {
            lineStart--;
        }
        editable.insert(lineStart, token);
        editText.setSelection(Math.min(editable.length(), lineStart + token.length()));
    }

    private static void autoContinueQuickList(Editable s, int newlineIdx) {
        if (newlineIdx <= 0 || newlineIdx >= s.length() || s.charAt(newlineIdx) != '\n') {
            return;
        }
        int prevStart = newlineIdx - 1;
        while (prevStart > 0 && s.charAt(prevStart - 1) != '\n') {
            prevStart--;
        }
        String prevLine = s.subSequence(prevStart, newlineIdx).toString();
        String insertPrefix = null;
        boolean emptyMarker = false;
        if (prevLine.equals("- [ ] ") || prevLine.equals("- [x] ")
                || prevLine.equals("- [X] ") || prevLine.equals("• ")) {
            emptyMarker = true;
        } else if (prevLine.startsWith("- [ ] ") || prevLine.startsWith("- [x] ")
                || prevLine.startsWith("- [X] ")) {
            insertPrefix = "- [ ] ";
        } else if (prevLine.startsWith("• ")) {
            insertPrefix = "• ";
        }
        if (emptyMarker) {
            s.delete(prevStart, newlineIdx + 1);
        } else if (insertPrefix != null) {
            s.insert(newlineIdx + 1, insertPrefix);
        }
    }

    private interface ColorPickListener {
        void onPick(String key);
    }

    private static void buildColorDots(Context context, LinearLayout row, String selectedKey,
            ColorPickListener listener) {
        row.removeAllViews();
        float density = context.getResources().getDisplayMetrics().density;
        int dotSize = Math.round(28 * density);
        int checkSize = Math.round(14 * density);
        for (int i = 0; i < NotesList.NOTE_COLOR_KEYS.length; i++) {
            final String key = NotesList.NOTE_COLOR_KEYS[i];
            boolean selected = key.equals(selectedKey);
            int color = context.getResources().getColor(NotesList.colorResForKey(key));
            FrameLayout slot = new FrameLayout(context);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dotSize, dotSize);
            if (i < NotesList.NOTE_COLOR_KEYS.length - 1) {
                lp.setMarginEnd(Math.round(12 * density));
            }
            slot.setLayoutParams(lp);
            slot.setContentDescription(context.getString(NotesList.colorLabelResForKey(key)));

            View dot = new View(context);
            dot.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            GradientDrawable shape = new GradientDrawable();
            shape.setShape(GradientDrawable.OVAL);
            shape.setColor(color);
            shape.setStroke(Math.round((selected ? 2f : 1f) * density),
                    selected ? context.getResources().getColor(R.color.np_text_primary) : 0x22000000);
            dot.setBackground(shape);
            slot.addView(dot);

            if (selected) {
                ImageView check = new ImageView(context);
                check.setLayoutParams(new FrameLayout.LayoutParams(
                        checkSize, checkSize, Gravity.CENTER));
                check.setImageResource(R.drawable.ic_np_check_white);
                slot.addView(check);
            }
            slot.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                listener.onPick(key);
            });
            row.addView(slot);
        }
    }

    /** 以屏幕绝对坐标向 VelocityTracker 采样，避免顶部把手随容器增高发生局部位移而误判下滑速度。 */
    private static void addRawMovement(VelocityTracker tracker, MotionEvent event) {
        if (tracker == null || event == null) {
            return;
        }
        MotionEvent raw = MotionEvent.obtain(event);
        raw.setLocation(event.getRawX(), event.getRawY());
        tracker.addMovement(raw);
        raw.recycle();
    }
}

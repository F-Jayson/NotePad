package com.example.android.notepad;

import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * 轻量多步撤销/重做管理器（兼容 API 19+，可同时挂接文档标题与正文输入框）。
 * 通过快照与短时间窗合并机制，保证在跨控件切换或程序化写入 Span 时不污染历史栈。
 */
final class UndoRedoHelper {

    private static final int MAX_HISTORY = 40;
    private static final long MERGE_WINDOW_MS = 550L;

    private static final class Entry {
        final EditText target;
        final String before;
        String after;
        final int beforeSel;
        int afterSel;
        long timestamp;

        Entry(EditText target, String before, String after,
                int beforeSel, int afterSel, long timestamp) {
            this.target = target;
            this.before = before;
            this.after = after;
            this.beforeSel = beforeSel;
            this.afterSel = afterSel;
            this.timestamp = timestamp;
        }
    }

    private final Deque<Entry> mUndoStack = new ArrayDeque<>();
    private final Deque<Entry> mRedoStack = new ArrayDeque<>();
    private final Runnable mStateListener;
    private boolean mEnabled = true;
    private boolean mApplying;

    UndoRedoHelper(Runnable stateListener) {
        mStateListener = stateListener;
    }

    /** 将指定输入框接入撤销/重做监听，应在初始文本填充前调用（或先暂停录制再启用）。 */
    void attach(final EditText editText) {
        if (editText == null) {
            return;
        }
        editText.addTextChangedListener(new TextWatcher() {
            private String mBeforeText = "";
            private int mBeforeSel;
            private boolean mShouldRecord;

            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (!mEnabled || mApplying) {
                    mShouldRecord = false;
                    return;
                }
                mBeforeText = s == null ? "" : s.toString();
                mBeforeSel = Math.max(0, editText.getSelectionStart());
                mShouldRecord = true;
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!mShouldRecord || !mEnabled || mApplying) {
                    return;
                }
                mShouldRecord = false;
                String afterText = s == null ? "" : s.toString();
                if (afterText.equals(mBeforeText)) {
                    return;
                }
                int afterSel = Math.max(0, Math.min(afterText.length(), editText.getSelectionEnd()));
                long now = System.currentTimeMillis();
                Entry top = mUndoStack.peekFirst();
                boolean canMerge = top != null
                        && top.target == editText
                        && now - top.timestamp <= MERGE_WINDOW_MS
                        && Math.abs(afterText.length() - top.after.length()) <= 2
                        && !containsNewlineDiff(top.after, afterText);
                if (canMerge) {
                    top.after = afterText;
                    top.afterSel = afterSel;
                    top.timestamp = now;
                } else {
                    mUndoStack.addFirst(new Entry(
                            editText, mBeforeText, afterText, mBeforeSel, afterSel, now));
                    while (mUndoStack.size() > MAX_HISTORY) {
                        mUndoStack.removeLast();
                    }
                }
                mRedoStack.clear();
                notifyStateChanged();
            }
        });
    }

    private static boolean containsNewlineDiff(String prev, String next) {
        int prevLines = countChar(prev, '\n');
        int nextLines = countChar(next, '\n');
        return prevLines != nextLines;
    }

    private static int countChar(String text, char ch) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == ch) {
                count++;
            }
        }
        return count;
    }

    void setEnabled(boolean enabled) {
        mEnabled = enabled;
    }

    void clear() {
        mUndoStack.clear();
        mRedoStack.clear();
        notifyStateChanged();
    }

    boolean canUndo() {
        return !mUndoStack.isEmpty();
    }

    boolean canRedo() {
        return !mRedoStack.isEmpty();
    }

    boolean undo() {
        Entry entry = mUndoStack.pollFirst();
        if (entry == null) {
            return false;
        }
        mApplying = true;
        try {
            entry.target.requestFocus();
            entry.target.setText(entry.before);
            int sel = Math.max(0, Math.min(entry.before.length(), entry.beforeSel));
            entry.target.setSelection(sel);
        } finally {
            mApplying = false;
        }
        mRedoStack.addFirst(entry);
        notifyStateChanged();
        return true;
    }

    boolean redo() {
        Entry entry = mRedoStack.pollFirst();
        if (entry == null) {
            return false;
        }
        mApplying = true;
        try {
            entry.target.requestFocus();
            entry.target.setText(entry.after);
            int sel = Math.max(0, Math.min(entry.after.length(), entry.afterSel));
            entry.target.setSelection(sel);
        } finally {
            mApplying = false;
        }
        mUndoStack.addFirst(entry);
        notifyStateChanged();
        return true;
    }

    private void notifyStateChanged() {
        if (mStateListener != null) {
            mStateListener.run();
        }
    }
}

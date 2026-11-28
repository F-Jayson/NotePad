package com.example.android.notepad;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 轻量 Markdown 编辑态实时高亮器（兼容 API 19+）。
 * 所有样式 span 均实现 MdSpan 标记接口，便于安全清理，绝不干扰首行标题样式与输入法组合态。
 */
final class MarkdownStyler {

    /** 标记接口：用于只增删本类创建的 Markdown 高亮 span。 */
    interface MdSpan {
    }

    private static final class MdStyleSpan extends StyleSpan implements MdSpan {
        MdStyleSpan(int style) {
            super(style);
        }
    }

    private static final class MdSizeSpan extends RelativeSizeSpan implements MdSpan {
        MdSizeSpan(float proportion) {
            super(proportion);
        }
    }

    private static final class MdColorSpan extends ForegroundColorSpan implements MdSpan {
        MdColorSpan(int color) {
            super(color);
        }
    }

    private static final class MdBgSpan extends BackgroundColorSpan implements MdSpan {
        MdBgSpan(int color) {
            super(color);
        }
    }

    private static final class MdFontSpan extends TypefaceSpan implements MdSpan {
        MdFontSpan(String family) {
            super(family);
        }
    }

    private static final class MdStrikeSpan extends StrikethroughSpan implements MdSpan {
    }

    /** 编辑态代码块整行圆角底衬，消除随字符宽度截断参差不齐的问题。 */
    private static final class MdCodeBlockSpan implements LineBackgroundSpan, MdSpan {
        private final int mBgColor;
        private final RectF mRect = new RectF();

        MdCodeBlockSpan(int bgColor) {
            mBgColor = bgColor;
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            Paint.Style oldStyle = p.getStyle();
            int oldColor = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBgColor);
            mRect.set(left, top + 1f, right, bottom - 1f);
            c.drawRoundRect(mRect, 6f, 6f, p);
            p.setStyle(oldStyle);
            p.setColor(oldColor);
        }
    }

    /** 自定义圆角引用竖条，替代原生仅 2px 宽且贴字的 QuoteSpan，兼容 API 19+。 */
    private static final class MdQuoteSpan implements LeadingMarginSpan, MdSpan {
        private final int mBarColor;
        private final RectF mRect = new RectF();

        MdQuoteSpan(int color) {
            mBarColor = color;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return 28;
        }

        @Override
        public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top,
                int baseline, int bottom, CharSequence text, int start, int end,
                boolean first, Layout layout) {
            Paint.Style prevStyle = p.getStyle();
            int prevColor = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBarColor);
            float barWidth = 7f;
            float left = dir >= 0 ? x : x - barWidth;
            mRect.set(left, top + 4f, left + barWidth, bottom - 4f);
            c.drawRoundRect(mRect, barWidth * 0.5f, barWidth * 0.5f, p);
            p.setStyle(prevStyle);
            p.setColor(prevColor);
        }
    }

    // 常见行内语法正则：粗体、斜体、删除线、行内代码。
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*([^\\n*]+?)\\*\\*");
    private static final Pattern ITALIC_PATTERN = Pattern.compile("(?<!\\*)\\*([^\\n*]+?)\\*(?!\\*)");
    private static final Pattern STRIKE_PATTERN = Pattern.compile("~~([^\\n~]+?)~~");
    private static final Pattern CODE_PATTERN = Pattern.compile("`([^\\n`]+?)`");
    private static final Pattern ORDERED_LIST_PATTERN = Pattern.compile("^(\\d+\\.\\s+)");

    private MarkdownStyler() {
    }

    /** 清理编辑器中所有 Markdown 高亮 span，保留首行标题和输入法组合态。 */
    static void clear(Editable editable) {
        if (editable == null || editable.length() == 0) {
            return;
        }
        MdSpan[] existing = editable.getSpans(0, editable.length(), MdSpan.class);
        for (MdSpan span : existing) {
            editable.removeSpan(span);
        }
    }

    /**
     * 对第二行起的正文实时施加 Markdown 轻量高亮（第一行仍归属笔记标题）。
     */
    static void apply(Editable editable, int inkColor, int accentColor) {
        if (editable == null) {
            return;
        }
        clear(editable);
        int len = editable.length();
        int firstNewline = NoteEditor.findFirstLineEnd(editable);
        if (firstNewline >= len) {
            return;
        }

        int mutedColor = Color.argb(0x88, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int codeBg = Color.argb(0x14, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        String full = editable.toString();

        boolean inCodeFence = false;
        int lineStart = firstNewline + 1;
        while (lineStart <= len) {
            int lineEnd = full.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = len;
            }
            if (lineEnd > lineStart) {
                String line = full.substring(lineStart, lineEnd);
                String trimmed = line.trim();
                if (trimmed.startsWith("```")) {
                    inCodeFence = !inCodeFence;
                    setSpan(editable, new MdColorSpan(mutedColor), lineStart, lineEnd);
                    setSpan(editable, new MdFontSpan("monospace"), lineStart, lineEnd);
                } else if (inCodeFence) {
                    setSpan(editable, new MdFontSpan("monospace"), lineStart, lineEnd);
                    setSpan(editable, new MdCodeBlockSpan(codeBg), lineStart, lineEnd);
                } else {
                    styleLine(editable, line, lineStart, lineEnd, accentColor, mutedColor, codeBg);
                }
            }
            if (lineEnd == len) {
                break;
            }
            lineStart = lineEnd + 1;
        }
    }

    private static void styleLine(Editable editable, String line, int start, int end,
            int accentColor, int mutedColor, int codeBg) {
        // 分割线
        String trimmed = line.trim();
        if ("---".equals(trimmed) || "***".equals(trimmed) || "___".equals(trimmed)) {
            setSpan(editable, new MdColorSpan(mutedColor), start, end);
            return;
        }

        // 多级标题 # / ## / ###
        if (line.startsWith("### ")) {
            setSpan(editable, new MdColorSpan(mutedColor), start, start + 4);
            setSpan(editable, new MdSizeSpan(1.08f), start, end);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start + 4, end);
        } else if (line.startsWith("## ")) {
            setSpan(editable, new MdColorSpan(mutedColor), start, start + 3);
            setSpan(editable, new MdSizeSpan(1.16f), start, end);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start + 3, end);
        } else if (line.startsWith("# ")) {
            setSpan(editable, new MdColorSpan(mutedColor), start, start + 2);
            setSpan(editable, new MdSizeSpan(1.24f), start, end);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start + 2, end);
        } else if (line.startsWith("> ")) {
            // 引用块
            setSpan(editable, new MdQuoteSpan(accentColor), start, end);
            setSpan(editable, new MdColorSpan(mutedColor), start, end);
        } else if (line.startsWith("- [x] ") || line.startsWith("- [X] ")) {
            // 已完成待办项：标记着色并给正文加删除线与淡化
            setSpan(editable, new MdColorSpan(accentColor), start, start + 6);
            setSpan(editable, new MdStrikeSpan(), start + 6, end);
            setSpan(editable, new MdColorSpan(mutedColor), start + 6, end);
        } else if (line.startsWith("- [ ] ")) {
            setSpan(editable, new MdColorSpan(accentColor), start, start + 6);
        } else if (line.startsWith("- ") || line.startsWith("* ")) {
            setSpan(editable, new MdColorSpan(accentColor), start, start + 2);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start, start + 2);
        } else {
            Matcher ord = ORDERED_LIST_PATTERN.matcher(line);
            if (ord.find()) {
                int prefixEnd = start + ord.end(1);
                setSpan(editable, new MdColorSpan(accentColor), start, prefixEnd);
                setSpan(editable, new MdStyleSpan(Typeface.BOLD), start, prefixEnd);
            }
        }

        // 行内粗体、斜体、删除线、行内代码
        applyInlinePattern(editable, BOLD_PATTERN, line, start, 2, mutedColor,
                () -> new MdStyleSpan(Typeface.BOLD), null);
        applyInlinePattern(editable, ITALIC_PATTERN, line, start, 1, mutedColor,
                () -> new MdStyleSpan(Typeface.ITALIC), null);
        applyInlinePattern(editable, STRIKE_PATTERN, line, start, 2, mutedColor,
                MdStrikeSpan::new, null);
        applyInlinePattern(editable, CODE_PATTERN, line, start, 1, mutedColor,
                () -> new MdFontSpan("monospace"), () -> new MdBgSpan(codeBg));
    }

    private interface SpanFactory {
        Object create();
    }

    private static void applyInlinePattern(Editable editable, Pattern pattern, String line,
            int lineOffset, int markerLen, int mutedColor,
            SpanFactory primary, SpanFactory secondary) {
        Matcher m = pattern.matcher(line);
        while (m.find()) {
            int s = lineOffset + m.start();
            int e = lineOffset + m.end();
            int innerStart = s + markerLen;
            int innerEnd = e - markerLen;
            if (innerEnd > innerStart) {
                setSpan(editable, new MdColorSpan(mutedColor), s, innerStart);
                setSpan(editable, new MdColorSpan(mutedColor), innerEnd, e);
                setSpan(editable, primary.create(), innerStart, innerEnd);
                if (secondary != null) {
                    setSpan(editable, secondary.create(), innerStart, innerEnd);
                }
            }
        }
    }

    private static void setSpan(Editable editable, Object span, int start, int end) {
        if (start >= 0 && end > start && end <= editable.length()) {
            editable.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}

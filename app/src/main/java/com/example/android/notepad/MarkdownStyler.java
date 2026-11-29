package com.example.android.notepad;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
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
import android.text.style.ReplacementSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.view.inputmethod.BaseInputConnection;

import java.util.ArrayList;
import java.util.List;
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

    private static final class MdUnderlineSpan extends UnderlineSpan implements MdSpan {
    }

    /** 视觉零宽隐藏语法符号（保留底层原始 Markdown 文本），用于非当前光标行原位自动预览。 */
    private static final class HiddenSyntaxSpan extends ReplacementSpan implements MdSpan {
        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                paint.getFontMetricsInt(fm);
            }
            return 0;
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                float x, int top, int y, int bottom, Paint paint) {
        }
    }

    /** 原位渲染青瓷圆角待办复选框（替代 - [ ] / - [x]），保留可编辑源码。 */
    private static final class LiveTaskBoxSpan extends ReplacementSpan implements MdSpan {
        private final boolean mChecked;
        private final int mAccentColor;
        private final int mBorderColor;
        private final float mDensity;
        private final RectF mRect = new RectF();
        private final Path mCheckPath = new Path();

        LiveTaskBoxSpan(boolean checked, int accentColor, int borderColor, float density) {
            mChecked = checked;
            mAccentColor = accentColor;
            mBorderColor = borderColor;
            mDensity = density;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                paint.getFontMetricsInt(fm);
            }
            return Math.round(24f * mDensity);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                float x, int top, int y, int bottom, Paint paint) {
            Paint.Style prevStyle = paint.getStyle();
            int prevColor = paint.getColor();
            float prevStroke = paint.getStrokeWidth();
            Paint.Cap prevCap = paint.getStrokeCap();
            Paint.Join prevJoin = paint.getStrokeJoin();

            float size = 15f * mDensity;
            float left = x + 1f * mDensity;
            float boxTop = y - paint.getTextSize() * 0.72f;
            if (boxTop < top + 2f) {
                boxTop = (top + bottom - size) * 0.5f;
            }
            mRect.set(left, boxTop, left + size, boxTop + size);
            float radius = 4f * mDensity;

            if (mChecked) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(mAccentColor);
                canvas.drawRoundRect(mRect, radius, radius, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(Color.WHITE);
                paint.setStrokeWidth(Math.max(1.5f, 1.8f * mDensity));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                mCheckPath.reset();
                mCheckPath.moveTo(left + size * 0.25f, boxTop + size * 0.52f);
                mCheckPath.lineTo(left + size * 0.44f, boxTop + size * 0.72f);
                mCheckPath.lineTo(left + size * 0.76f, boxTop + size * 0.30f);
                canvas.drawPath(mCheckPath, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(mBorderColor);
                paint.setStrokeWidth(Math.max(1.2f, 1.4f * mDensity));
                canvas.drawRoundRect(mRect, radius, radius, paint);
            }

            paint.setStyle(prevStyle);
            paint.setColor(prevColor);
            paint.setStrokeWidth(prevStroke);
            paint.setStrokeCap(prevCap);
            paint.setStrokeJoin(prevJoin);
        }
    }

    /** 原位渲染无序列表实心青瓷圆点（替代 - 或 * 前缀）。 */
    private static final class LiveBulletSpan extends ReplacementSpan implements MdSpan {
        private final int mDotColor;
        private final float mDensity;

        LiveBulletSpan(int dotColor, float density) {
            mDotColor = dotColor;
            mDensity = density;
        }

        @Override
        public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) {
                paint.getFontMetricsInt(fm);
            }
            return Math.round(16f * mDensity);
        }

        @Override
        public void draw(Canvas canvas, CharSequence text, int start, int end,
                float x, int top, int y, int bottom, Paint paint) {
            Paint.Style prevStyle = paint.getStyle();
            int prevColor = paint.getColor();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(mDotColor);
            float cy = y - paint.getTextSize() * 0.30f;
            canvas.drawCircle(x + 6f * mDensity, cy, 2.6f * mDensity, paint);
            paint.setStyle(prevStyle);
            paint.setColor(prevColor);
        }
    }

    /** 分割线整行水平线渲染，与 HiddenSyntaxSpan 配合隐藏原始 --- 字符。 */
    private static final class LiveDividerBgSpan implements LineBackgroundSpan, MdSpan {
        private final int mLineColor;
        private final float mDensity;

        LiveDividerBgSpan(int lineColor, float density) {
            mLineColor = lineColor;
            mDensity = density;
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            int prevColor = p.getColor();
            float prevStroke = p.getStrokeWidth();
            Paint.Style prevStyle = p.getStyle();
            p.setColor(mLineColor);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, 1.1f * mDensity));
            float cy = (top + bottom) * 0.5f;
            c.drawLine(left, cy, right, cy, p);
            p.setColor(prevColor);
            p.setStrokeWidth(prevStroke);
            p.setStyle(prevStyle);
        }
    }

    /** 引用块柔和底衬。 */
    private static final class MdQuoteBgSpan implements LineBackgroundSpan, MdSpan {
        private final int mBgColor;
        private final RectF mRect = new RectF();

        MdQuoteBgSpan(int accentColor) {
            mBgColor = Color.argb(0x10, Color.red(accentColor),
                    Color.green(accentColor), Color.blue(accentColor));
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            Paint.Style oldStyle = p.getStyle();
            int oldColor = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBgColor);
            mRect.set(left, top + 1f, right, bottom - 1f);
            c.drawRoundRect(mRect, 8f, 8f, p);
            p.setStyle(oldStyle);
            p.setColor(oldColor);
        }
    }

    /** 语雀图 3 段落块操作条激活时的高亮整行底衬。 */
    static final class ActiveBlockHighlightSpan implements LineBackgroundSpan, MdSpan {
        private final int mBgColor;
        private final RectF mRect = new RectF();

        ActiveBlockHighlightSpan(int bgColor) {
            mBgColor = bgColor;
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            Paint.Style oldStyle = p.getStyle();
            int oldColor = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBgColor);
            mRect.set(left - 6f, top + 1f, right + 6f, bottom - 1f);
            c.drawRoundRect(mRect, 12f, 12f, p);
            p.setStyle(oldStyle);
            p.setColor(oldColor);
        }
    }

    /** 提取出的文档标题条目，用于右上角目录大纲跳转。 */
    static final class HeadingItem {
        final int level;
        final String title;
        final int offset;

        HeadingItem(int level, String title, int offset) {
            this.level = level;
            this.title = title;
            this.offset = offset;
        }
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

    // 常见行内语法正则：粗体、斜体、删除线、行内代码、链接。
    private static final Pattern BOLD_PATTERN = Pattern.compile("\\*\\*([^\\n*]+?)\\*\\*");
    private static final Pattern ITALIC_PATTERN = Pattern.compile("(?<!\\*)\\*([^\\n*]+?)\\*(?!\\*)");
    private static final Pattern STRIKE_PATTERN = Pattern.compile("~~([^\\n~]+?)~~");
    private static final Pattern CODE_PATTERN = Pattern.compile("`([^\\n`]+?)`");
    private static final Pattern LINK_PATTERN = Pattern.compile("\\[([^\\]\\n]+?)\\]\\(([^)\\n]+?)\\)");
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

    /**
     * 文档模式实时原位 Markdown 预览：标题已拆分到独立输入框，因此从正文第 0 行起全部扫描。
     * 所有非当前光标所在行自动隐藏 Markdown 语法符号并渲染复选框、圆点列表、引用块与分割线；
     * 当前光标所在行（或存在输入法组合拼音的行）显露弱化源码以便顺滑编辑。
     */
    static void applyLiveDocument(Editable editable, int cursorStart, int cursorEnd,
            boolean previewAllLines, int inkColor, int accentColor, float density) {
        if (editable == null) {
            return;
        }
        clear(editable);
        int len = editable.length();
        if (len == 0) {
            return;
        }
        int mutedColor = Color.argb(0x88, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int dividerColor = Color.argb(0x36, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int codeBg = Color.argb(0x14, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int compStart = BaseInputConnection.getComposingSpanStart(editable);
        int compEnd = BaseInputConnection.getComposingSpanEnd(editable);
        int selMin = (previewAllLines || cursorStart < 0) ? -1 : Math.min(cursorStart, Math.max(0, cursorEnd));
        int selMax = (previewAllLines || cursorStart < 0) ? -1 : Math.max(cursorStart, Math.max(0, cursorEnd));

        String full = editable.toString();
        boolean inCodeFence = false;
        int lineStart = 0;
        while (lineStart <= len) {
            int lineEnd = full.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = len;
            }
            if (lineEnd > lineStart) {
                boolean hasCursor = selMin >= 0 && lineStart <= selMax && lineEnd >= selMin;
                boolean hasComposing = compStart >= 0 && compEnd > compStart
                        && lineStart < compEnd && lineEnd >= compStart;
                boolean hideSyntax = !hasCursor && !hasComposing;

                String line = full.substring(lineStart, lineEnd);
                String trimmed = line.trim();
                if (trimmed.startsWith("```")) {
                    inCodeFence = !inCodeFence;
                    if (hideSyntax) {
                        setSpan(editable, new HiddenSyntaxSpan(), lineStart, lineEnd);
                    } else {
                        setSpan(editable, new MdColorSpan(mutedColor), lineStart, lineEnd);
                        setSpan(editable, new MdFontSpan("monospace"), lineStart, lineEnd);
                    }
                } else if (inCodeFence) {
                    setSpan(editable, new MdFontSpan("monospace"), lineStart, lineEnd);
                    setSpan(editable, new MdCodeBlockSpan(codeBg), lineStart, lineEnd);
                } else {
                    styleDocumentLine(editable, line, lineStart, lineEnd,
                            hideSyntax, inkColor, accentColor, mutedColor, dividerColor, codeBg, density);
                }
            }
            if (lineEnd == len) {
                break;
            }
            lineStart = lineEnd + 1;
        }
    }

    private static void styleDocumentLine(Editable editable, String line, int start, int end,
            boolean hideSyntax, int inkColor, int accentColor, int mutedColor,
            int dividerColor, int codeBg, float density) {
        String trimmed = line.trim();
        if ("---".equals(trimmed) || "***".equals(trimmed) || "___".equals(trimmed)) {
            if (hideSyntax) {
                setSpan(editable, new HiddenSyntaxSpan(), start, end);
                setSpan(editable, new LiveDividerBgSpan(dividerColor, density), start, end);
            } else {
                setSpan(editable, new MdColorSpan(mutedColor), start, end);
            }
            return;
        }

        if (line.startsWith("### ")) {
            if (hideSyntax) {
                setSpan(editable, new HiddenSyntaxSpan(), start, start + 4);
            } else {
                setSpan(editable, new MdColorSpan(mutedColor), start, start + 4);
            }
            setSpan(editable, new MdSizeSpan(1.08f), start, end);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start + 4, end);
        } else if (line.startsWith("## ")) {
            if (hideSyntax) {
                setSpan(editable, new HiddenSyntaxSpan(), start, start + 3);
            } else {
                setSpan(editable, new MdColorSpan(mutedColor), start, start + 3);
            }
            setSpan(editable, new MdSizeSpan(1.18f), start, end);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start + 3, end);
        } else if (line.startsWith("# ")) {
            if (hideSyntax) {
                setSpan(editable, new HiddenSyntaxSpan(), start, start + 2);
            } else {
                setSpan(editable, new MdColorSpan(mutedColor), start, start + 2);
            }
            setSpan(editable, new MdSizeSpan(1.30f), start, end);
            setSpan(editable, new MdStyleSpan(Typeface.BOLD), start + 2, end);
        } else if (line.startsWith("> ")) {
            setSpan(editable, new MdQuoteSpan(accentColor), start, end);
            setSpan(editable, new MdQuoteBgSpan(accentColor), start, end);
            if (hideSyntax) {
                setSpan(editable, new HiddenSyntaxSpan(), start, start + 2);
                setSpan(editable, new MdColorSpan(mutedColor), start + 2, end);
            } else {
                setSpan(editable, new MdColorSpan(mutedColor), start, end);
            }
        } else if (line.startsWith("- [x] ") || line.startsWith("- [X] ")) {
            // 待办复选框始终直接渲染为图形复选框，不在光标行退回 - [x] 源码。
            setSpan(editable, new LiveTaskBoxSpan(true, accentColor, mutedColor, density),
                    start, start + 6);
            setSpan(editable, new MdStrikeSpan(), start + 6, end);
            setSpan(editable, new MdColorSpan(mutedColor), start + 6, end);
        } else if (line.startsWith("- [ ] ")) {
            setSpan(editable, new LiveTaskBoxSpan(false, accentColor, mutedColor, density),
                    start, start + 6);
        } else if (line.startsWith("- ") || line.startsWith("* ")) {
            if (hideSyntax) {
                setSpan(editable, new LiveBulletSpan(accentColor, density), start, start + 2);
            } else {
                setSpan(editable, new MdColorSpan(accentColor), start, start + 2);
                setSpan(editable, new MdStyleSpan(Typeface.BOLD), start, start + 2);
            }
        } else {
            Matcher ord = ORDERED_LIST_PATTERN.matcher(line);
            if (ord.find()) {
                int prefixEnd = start + ord.end(1);
                setSpan(editable, new MdColorSpan(accentColor), start, prefixEnd);
                setSpan(editable, new MdStyleSpan(Typeface.BOLD), start, prefixEnd);
            }
        }

        // 行内粗体、斜体、删除线、行内代码与链接（非当前行自动隐藏符号标记）。
        applyInlineLivePattern(editable, BOLD_PATTERN, line, start, 2, mutedColor, hideSyntax,
                () -> new MdStyleSpan(Typeface.BOLD), null);
        applyInlineLivePattern(editable, ITALIC_PATTERN, line, start, 1, mutedColor, hideSyntax,
                () -> new MdStyleSpan(Typeface.ITALIC), null);
        applyInlineLivePattern(editable, STRIKE_PATTERN, line, start, 2, mutedColor, hideSyntax,
                MdStrikeSpan::new, null);
        applyInlineLivePattern(editable, CODE_PATTERN, line, start, 1, mutedColor, hideSyntax,
                () -> new MdFontSpan("monospace"), () -> new MdBgSpan(codeBg));
        applyLinkPattern(editable, line, start, accentColor, mutedColor, hideSyntax);
    }

    private static void applyInlineLivePattern(Editable editable, Pattern pattern, String line,
            int lineOffset, int markerLen, int mutedColor, boolean hideSyntax,
            SpanFactory primary, SpanFactory secondary) {
        Matcher m = pattern.matcher(line);
        while (m.find()) {
            int s = lineOffset + m.start();
            int e = lineOffset + m.end();
            int innerStart = s + markerLen;
            int innerEnd = e - markerLen;
            if (innerEnd > innerStart) {
                if (hideSyntax) {
                    setSpan(editable, new HiddenSyntaxSpan(), s, innerStart);
                    setSpan(editable, new HiddenSyntaxSpan(), innerEnd, e);
                } else {
                    setSpan(editable, new MdColorSpan(mutedColor), s, innerStart);
                    setSpan(editable, new MdColorSpan(mutedColor), innerEnd, e);
                }
                setSpan(editable, primary.create(), innerStart, innerEnd);
                if (secondary != null) {
                    setSpan(editable, secondary.create(), innerStart, innerEnd);
                }
            }
        }
    }

    private static void applyLinkPattern(Editable editable, String line, int lineOffset,
            int accentColor, int mutedColor, boolean hideSyntax) {
        Matcher m = LINK_PATTERN.matcher(line);
        while (m.find()) {
            int labelStart = lineOffset + m.start(1);
            int labelEnd = lineOffset + m.end(1);
            int allStart = lineOffset + m.start();
            int allEnd = lineOffset + m.end();
            if (hideSyntax) {
                setSpan(editable, new HiddenSyntaxSpan(), allStart, labelStart);
                setSpan(editable, new HiddenSyntaxSpan(), labelEnd, allEnd);
            } else {
                setSpan(editable, new MdColorSpan(mutedColor), allStart, labelStart);
                setSpan(editable, new MdColorSpan(mutedColor), labelEnd, allEnd);
            }
            setSpan(editable, new MdColorSpan(accentColor), labelStart, labelEnd);
            setSpan(editable, new MdUnderlineSpan(), labelStart, labelEnd);
        }
    }

    /** 小记模式专用：将全部 - [ ] / - [x] 前缀直接渲染为图形复选框。 */
    static void applyQuickNoteTasks(Editable editable, int inkColor, int accentColor, float density) {
        if (editable == null) {
            return;
        }
        clear(editable);
        int len = editable.length();
        if (len == 0) {
            return;
        }
        int mutedColor = Color.argb(0x88, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        String full = editable.toString();
        int lineStart = 0;
        while (lineStart <= len) {
            int lineEnd = full.indexOf('\n', lineStart);
            if (lineEnd < 0) {
                lineEnd = len;
            }
            if (lineEnd >= lineStart + 6) {
                String line = full.substring(lineStart, lineEnd);
                if (line.startsWith("- [x] ") || line.startsWith("- [X] ")) {
                    setSpan(editable, new LiveTaskBoxSpan(true, accentColor, mutedColor, density),
                            lineStart, lineStart + 6);
                    setSpan(editable, new MdStrikeSpan(), lineStart + 6, lineEnd);
                    setSpan(editable, new MdColorSpan(mutedColor), lineStart + 6, lineEnd);
                } else if (line.startsWith("- [ ] ")) {
                    setSpan(editable, new LiveTaskBoxSpan(false, accentColor, mutedColor, density),
                            lineStart, lineStart + 6);
                }
            }
            if (lineEnd == len) {
                break;
            }
            lineStart = lineEnd + 1;
        }
    }

    /**
     * 判断本次单字符退格是否刚好删掉了行首待办复选框末尾的空格；
     * 若命中则整枚移除残余 "- [ ]" / "- [x]"，避免画面退回残缺符号。
     */
    static int findTaskPrefixDeleteStart(CharSequence s, int start, int count, int after) {
        if (s == null || count != 1 || after != 0 || start < 5 || start + 1 > s.length()) {
            return -1;
        }
        int lineStart = start - 5;
        if (lineStart > 0 && s.charAt(lineStart - 1) != '\n') {
            return -1;
        }
        String prefix = s.subSequence(lineStart, start + 1).toString();
        if ("- [ ] ".equals(prefix) || "- [x] ".equals(prefix) || "- [X] ".equals(prefix)) {
            return lineStart;
        }
        return -1;
    }

    /** 原位切换字符偏移所在行的待办勾选状态（- [ ] ↔ - [x]），用于编辑器直接点按复选框。 */
    static boolean toggleTaskAtLineOffset(Editable editable, int charOffset) {
        if (editable == null || charOffset < 0 || charOffset > editable.length()) {
            return false;
        }
        int lineStart = charOffset;
        while (lineStart > 0 && editable.charAt(lineStart - 1) != '\n') {
            lineStart--;
        }
        if (lineStart + 6 > editable.length()) {
            return false;
        }
        String prefix = editable.subSequence(lineStart, lineStart + 6).toString();
        if ("- [ ] ".equals(prefix)) {
            editable.replace(lineStart + 3, lineStart + 4, "x");
            return true;
        }
        if ("- [x] ".equals(prefix) || "- [X] ".equals(prefix)) {
            editable.replace(lineStart + 3, lineStart + 4, " ");
            return true;
        }
        return false;
    }

    /** 从文档正文解析全部多级标题（跳过代码块），供右上角大纲目录跳转使用。 */
    static List<HeadingItem> extractHeadings(CharSequence text) {
        List<HeadingItem> list = new ArrayList<>();
        if (text == null || text.length() == 0) {
            return list;
        }
        String full = text.toString();
        int len = full.length();
        boolean inFence = false;
        int pos = 0;
        while (pos <= len) {
            int end = full.indexOf('\n', pos);
            if (end < 0) {
                end = len;
            }
            String line = full.substring(pos, end);
            if (line.trim().startsWith("```")) {
                inFence = !inFence;
            } else if (!inFence) {
                if (line.startsWith("### ")) {
                    String title = line.substring(4).trim();
                    if (!title.isEmpty()) list.add(new HeadingItem(3, title, pos));
                } else if (line.startsWith("## ")) {
                    String title = line.substring(3).trim();
                    if (!title.isEmpty()) list.add(new HeadingItem(2, title, pos));
                } else if (line.startsWith("# ")) {
                    String title = line.substring(2).trim();
                    if (!title.isEmpty()) list.add(new HeadingItem(1, title, pos));
                }
            }
            if (end == len) {
                break;
            }
            pos = end + 1;
        }
        return list;
    }

    private static void setSpan(Editable editable, Object span, int start, int end) {
        if (start >= 0 && end > start && end <= editable.length()) {
            editable.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}

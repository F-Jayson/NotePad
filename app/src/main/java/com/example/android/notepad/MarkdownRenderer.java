package com.example.android.notepad;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.LineBackgroundSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.text.style.URLSpan;
import android.view.View;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java Markdown 阅读态渲染器与列表摘要去标记工具（兼容 API 19+）。
 * 支持渲染标题（与编辑态一致的首行衬线规则）、粗体、斜体、删除线、行内代码、链接、
 * 圆角引用块、列表、整行宽代码块、整行分割线，以及可点击切换完成状态的待办复选框。
 */
final class MarkdownRenderer {

    /** 阅读态点击待办复选框时的回调，传入对应源文本中的行号（从 0 开始）。 */
    interface TaskToggleListener {
        void onToggleTaskLine(int sourceLineIndex);
    }

    /** 包级标记接口：用于识别预览态的整行块级装饰（引用块、代码块、分割线），绘制纸张横线时自动避让。 */
    interface BlockDecorSpan {
    }

    /** 阅读态引用块：绘制圆角强调色竖条、舒适缩进与极淡底纹，兼容 API 19+。 */
    private static final class PrettyQuoteSpan implements LeadingMarginSpan, LineBackgroundSpan, BlockDecorSpan {
        private final int mBarColor;
        private final int mBgColor;
        private final RectF mRect = new RectF();

        PrettyQuoteSpan(int accentColor) {
            mBarColor = accentColor;
            mBgColor = Color.argb(0x12, Color.red(accentColor),
                    Color.green(accentColor), Color.blue(accentColor));
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return 34;
        }

        @Override
        public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top,
                int baseline, int bottom, CharSequence text, int start, int end,
                boolean first, Layout layout) {
            Paint.Style oldStyle = p.getStyle();
            int oldColor = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBarColor);
            float width = 8f;
            float left = dir >= 0 ? x + 4f : x - 4f - width;
            mRect.set(left, top + 3f, left + width, bottom - 3f);
            c.drawRoundRect(mRect, 4f, 4f, p);
            p.setStyle(oldStyle);
            p.setColor(oldColor);
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            int oldColor = p.getColor();
            Paint.Style oldStyle = p.getStyle();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBgColor);
            mRect.set(left, top + 1f, right, bottom - 1f);
            c.drawRoundRect(mRect, 10f, 10f, p);
            p.setColor(oldColor);
            p.setStyle(oldStyle);
        }
    }

    /** 阅读态整行宽代码块底衬，消除 BackgroundColorSpan 右侧随字数参差截断的问题。 */
    private static final class FullWidthCodeBlockSpan implements LineBackgroundSpan, LeadingMarginSpan, BlockDecorSpan {
        private final int mBgColor;
        private final RectF mRect = new RectF();

        FullWidthCodeBlockSpan(int bgColor) {
            mBgColor = bgColor;
        }

        @Override
        public int getLeadingMargin(boolean first) {
            return 24;
        }

        @Override
        public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top,
                int baseline, int bottom, CharSequence text, int start, int end,
                boolean first, Layout layout) {
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            int oldColor = p.getColor();
            Paint.Style oldStyle = p.getStyle();
            p.setStyle(Paint.Style.FILL);
            p.setColor(mBgColor);
            mRect.set(left, top, right, bottom);
            c.drawRoundRect(mRect, 8f, 8f, p);
            p.setColor(oldColor);
            p.setStyle(oldStyle);
        }
    }

    /** 阅读态水平分割线：横跨整张纸面绘制 1dp 细线，替代固定个数破折号字符。 */
    private static final class HorizontalDividerSpan implements LineBackgroundSpan, BlockDecorSpan {
        private final int mLineColor;

        HorizontalDividerSpan(int lineColor) {
            mLineColor = lineColor;
        }

        @Override
        public void drawBackground(Canvas c, Paint p, int left, int right, int top,
                int baseline, int bottom, CharSequence text, int start, int end, int lnum) {
            int oldColor = p.getColor();
            float oldStroke = p.getStrokeWidth();
            Paint.Style oldStyle = p.getStyle();
            p.setColor(mLineColor);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2.2f);
            float cy = (top + bottom) * 0.5f;
            c.drawLine(left, cy, right, cy, p);
            p.setColor(oldColor);
            p.setStrokeWidth(oldStroke);
            p.setStyle(oldStyle);
        }
    }

    // 匹配行内语法：链接 [text](url)、粗体 **x**、删除线 ~~x~~、行内代码 `x`、斜体 *x*。
    private static final Pattern INLINE_TOKEN = Pattern.compile(
            "\\[([^\\]\\n]+)]\\((https?://[^)\\s]+)\\)"
                    + "|\\*\\*([^\\n*]+?)\\*\\*"
                    + "|~~([^\\n~]+?)~~"
                    + "|`([^\\n`]+?)`"
                    + "|(?<!\\*)\\*([^\\n*]+?)\\*(?!\\*)");

    private static final Pattern ORDERED_ITEM = Pattern.compile("^(\\d+)\\.\\s+(.*)$");
    private static final Pattern PREVIEW_LINE_PREFIX = Pattern.compile(
            "(?m)^\\s*(?:#{1,3}\\s+|>[ ]?|-\\s+\\[[ xX]]\\s+|[-*]\\s+|\\d+\\.\\s+)");
    private static final Pattern PREVIEW_CODE_FENCE = Pattern.compile("(?m)^\\s*```[^\\n]*$");
    private static final Pattern PREVIEW_HR_LINE = Pattern.compile("(?m)^\\s*(?:---|\\*\\*\\*|___)\\s*$");

    private MarkdownRenderer() {
    }

    static CharSequence render(String fullText, int inkColor, int accentColor,
            final TaskToggleListener taskListener) {
        return render(fullText, inkColor, accentColor, true, taskListener);
    }

    /**
     * 将“首行标题 + 正文 Markdown”渲染为可阅读的富文本 CharSequence。
     * @param serifTitle 是否为首行标题叠加衬线字体，与编辑态字体策略保持严格一致。
     */
    static CharSequence render(String fullText, int inkColor, int accentColor,
            boolean serifTitle, final TaskToggleListener taskListener) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (fullText == null || fullText.isEmpty()) {
            return out;
        }
        int mutedColor = Color.argb(0x9E, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int dividerColor = Color.argb(0x38, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int codeBg = Color.argb(0x16, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));

        String[] lines = fullText.split("\n", -1);
        boolean inCodeFence = false;

        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            String line = lines[i];

            // 第 0 行保留为笔记大标题，同步编辑态字号与衬线体规则，消除切预览时的字体跳变。
            if (i == 0) {
                int s = out.length();
                out.append(line);
                if (out.length() > s) {
                    out.setSpan(new RelativeSizeSpan(1.35f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (serifTitle) {
                        out.setSpan(new TypefaceSpan("serif"), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                continue;
            }

            String trimmed = line.trim();
            if (trimmed.startsWith("```")) {
                inCodeFence = !inCodeFence;
                continue;
            }
            if (inCodeFence) {
                int s = out.length();
                out.append(line.isEmpty() ? "\u00A0" : line);
                out.setSpan(new TypefaceSpan("monospace"), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(0.92f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new FullWidthCodeBlockSpan(codeBg), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }

            if ("---".equals(trimmed) || "***".equals(trimmed) || "___".equals(trimmed)) {
                int s = out.length();
                out.append("\u00A0");
                out.setSpan(new RelativeSizeSpan(0.75f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new HorizontalDividerSpan(dividerColor), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }

            if (line.startsWith("### ")) {
                int s = out.length();
                appendInline(out, line.substring(4), accentColor, codeBg);
                applySpan(out, new RelativeSizeSpan(1.08f), s, out.length());
                applySpan(out, new StyleSpan(Typeface.BOLD), s, out.length());
            } else if (line.startsWith("## ")) {
                int s = out.length();
                appendInline(out, line.substring(3), accentColor, codeBg);
                applySpan(out, new RelativeSizeSpan(1.18f), s, out.length());
                applySpan(out, new StyleSpan(Typeface.BOLD), s, out.length());
            } else if (line.startsWith("# ")) {
                int s = out.length();
                appendInline(out, line.substring(2), accentColor, codeBg);
                applySpan(out, new RelativeSizeSpan(1.26f), s, out.length());
                applySpan(out, new StyleSpan(Typeface.BOLD), s, out.length());
            } else if (line.startsWith("> ")) {
                int s = out.length();
                String quoteText = line.substring(2);
                appendInline(out, quoteText.isEmpty() ? "\u00A0" : quoteText, accentColor, codeBg);
                applySpan(out, new PrettyQuoteSpan(accentColor), s, out.length());
                applySpan(out, new ForegroundColorSpan(mutedColor), s, out.length());
            } else if (line.startsWith("- [ ] ") || line.startsWith("- [x] ") || line.startsWith("- [X] ")) {
                final boolean checked = line.charAt(3) != ' ';
                final int lineIndex = i;
                int boxStart = out.length();
                out.append(checked ? "☑  " : "☐  ");
                int boxEnd = out.length();
                out.setSpan(new ForegroundColorSpan(accentColor), boxStart, boxEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (taskListener != null) {
                    out.setSpan(new ClickableSpan() {
                        @Override
                        public void onClick(View widget) {
                            taskListener.onToggleTaskLine(lineIndex);
                        }

                        @Override
                        public void updateDrawState(TextPaint ds) {
                            ds.setColor(accentColor);
                            ds.setUnderlineText(false);
                        }
                    }, boxStart, boxEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                int textStart = out.length();
                appendInline(out, line.substring(6), accentColor, codeBg);
                if (checked && out.length() > textStart) {
                    applySpan(out, new StrikethroughSpan(), textStart, out.length());
                    applySpan(out, new ForegroundColorSpan(mutedColor), textStart, out.length());
                }
            } else if (line.startsWith("- ") || line.startsWith("* ")) {
                int bStart = out.length();
                out.append("•  ");
                out.setSpan(new ForegroundColorSpan(accentColor), bStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                appendInline(out, line.substring(2), accentColor, codeBg);
            } else {
                Matcher ord = ORDERED_ITEM.matcher(line);
                if (ord.matches()) {
                    int nStart = out.length();
                    out.append(ord.group(1)).append(". ");
                    out.setSpan(new ForegroundColorSpan(accentColor), nStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new StyleSpan(Typeface.BOLD), nStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    appendInline(out, ord.group(2), accentColor, codeBg);
                } else {
                    appendInline(out, line, accentColor, codeBg);
                }
            }
        }
        return out;
    }

    /** 切换指定源文本行的待办状态（- [ ] ↔ - [x]），返回更新后的全文。 */
    static String toggleTaskAtLine(String fullText, int lineIndex) {
        if (fullText == null || lineIndex < 0) {
            return fullText;
        }
        String[] lines = fullText.split("\n", -1);
        if (lineIndex >= lines.length) {
            return fullText;
        }
        String line = lines[lineIndex];
        if (line.startsWith("- [ ] ")) {
            lines[lineIndex] = "- [x] " + line.substring(6);
        } else if (line.startsWith("- [x] ") || line.startsWith("- [X] ")) {
            lines[lineIndex] = "- [ ] " + line.substring(6);
        } else {
            return fullText;
        }
        StringBuilder sb = new StringBuilder(fullText.length());
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString();
    }

    /** 供列表摘要剥离常见 Markdown 语法符号（含围栏语言标识与分割线），保留纯文本可读性。 */
    static String stripSyntaxForPreview(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String cleaned = PREVIEW_CODE_FENCE.matcher(text).replaceAll("");
        cleaned = PREVIEW_HR_LINE.matcher(cleaned).replaceAll("");
        cleaned = PREVIEW_LINE_PREFIX.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replace("```", " ");
        Matcher matcher = INLINE_TOKEN.matcher(cleaned);
        StringBuffer sb = new StringBuffer();
        while (matcher.find()) {
            String replacement = "";
            if (matcher.group(1) != null) replacement = matcher.group(1);
            else if (matcher.group(3) != null) replacement = matcher.group(3);
            else if (matcher.group(4) != null) replacement = matcher.group(4);
            else if (matcher.group(5) != null) replacement = matcher.group(5);
            else if (matcher.group(6) != null) replacement = matcher.group(6);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static void appendInline(SpannableStringBuilder out, String text, int accentColor, int codeBg) {
        Matcher m = INLINE_TOKEN.matcher(text);
        int cursor = 0;
        while (m.find()) {
            if (m.start() > cursor) {
                out.append(text, cursor, m.start());
            }
            int s = out.length();
            if (m.group(1) != null && m.group(2) != null) {
                out.append(m.group(1));
                out.setSpan(new URLSpan(m.group(2)), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(accentColor), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(3) != null) {
                out.append(m.group(3));
                out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(4) != null) {
                out.append(m.group(4));
                out.setSpan(new StrikethroughSpan(), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(5) != null) {
                out.append(' ').append(m.group(5)).append(' ');
                out.setSpan(new TypefaceSpan("monospace"), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(0.92f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(codeBg), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else if (m.group(6) != null) {
                out.append(m.group(6));
                out.setSpan(new StyleSpan(Typeface.ITALIC), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            cursor = m.end();
        }
        if (cursor < text.length()) {
            out.append(text, cursor, text.length());
        }
    }

    private static void applySpan(SpannableStringBuilder sb, Object span, int start, int end) {
        if (end > start) {
            sb.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}

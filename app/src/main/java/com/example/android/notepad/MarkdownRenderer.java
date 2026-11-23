package com.example.android.notepad;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BackgroundColorSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.QuoteSpan;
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
 * 支持渲染标题、粗体、斜体、删除线、行内代码、链接、引用、列表、代码块、分割线，
 * 以及可点击切换完成状态的待办复选框（- [ ] ↔ - [x]）。
 */
final class MarkdownRenderer {

    /** 阅读态点击待办复选框时的回调，传入对应源文本中的行号（从 0 开始）。 */
    interface TaskToggleListener {
        void onToggleTaskLine(int sourceLineIndex);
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

    private MarkdownRenderer() {
    }

    /**
     * 将“首行标题 + 正文 Markdown”渲染为可阅读的富文本 CharSequence。
     */
    static CharSequence render(String fullText, int inkColor, int accentColor,
            final TaskToggleListener taskListener) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        if (fullText == null || fullText.isEmpty()) {
            return out;
        }
        int mutedColor = Color.argb(0x99, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));
        int codeBg = Color.argb(0x1E, Color.red(inkColor), Color.green(inkColor), Color.blue(inkColor));

        String[] lines = fullText.split("\n", -1);
        boolean inCodeFence = false;

        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                out.append('\n');
            }
            String line = lines[i];

            // 第 0 行保留为笔记大标题
            if (i == 0) {
                int s = out.length();
                out.append(line);
                if (out.length() > s) {
                    out.setSpan(new RelativeSizeSpan(1.35f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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
                out.append("  ").append(line).append("  ");
                out.setSpan(new TypefaceSpan("monospace"), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new BackgroundColorSpan(codeBg), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }

            if ("---".equals(trimmed) || "***".equals(trimmed) || "___".equals(trimmed)) {
                int s = out.length();
                out.append("────────────────────");
                out.setSpan(new ForegroundColorSpan(mutedColor), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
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
                appendInline(out, line.substring(2), accentColor, codeBg);
                applySpan(out, new QuoteSpan(accentColor), s, out.length());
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

    /** 供列表摘要剥离常见 Markdown 语法符号，保留纯文本可读性。 */
    static String stripSyntaxForPreview(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String cleaned = PREVIEW_LINE_PREFIX.matcher(text).replaceAll("");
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

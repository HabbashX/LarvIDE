package com.larv.ide.ui.view;

import android.content.Context;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import androidx.core.content.ContextCompat;

import com.larv.ide.R;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Lightweight syntax highlighting for agent messages and file previews.
 *
 * <p>A single-pass tokenizer colours comments, strings, numbers, annotations,
 * keywords, types and function names. Generic enough for the C-like languages
 * (Java, JS/TS, Go, Rust, C/C++) plus Python/Ruby/shell where {@code #} starts
 * a comment. Very large snippets are left uncoloured to stay cheap.
 */
public final class CodeHighlighter {

    private static final int MAX_HIGHLIGHT_CHARS = 40_000;

    private static final Set<String> KEYWORDS = new HashSet<>(Arrays.asList(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
        "class", "const", "continue", "default", "do", "double", "else", "enum",
        "extends", "final", "finally", "float", "for", "goto", "if", "implements",
        "import", "instanceof", "int", "interface", "long", "native", "new",
        "package", "private", "protected", "public", "return", "short", "static",
        "strictfp", "super", "switch", "synchronized", "this", "throw", "throws",
        "transient", "try", "void", "volatile", "while", "true", "false", "null",
        "var", "record", "sealed", "permits", "yield",
        "function", "async", "await", "let", "typeof", "delete", "export",
        "def", "elif", "lambda", "pass", "raise", "except", "with", "as", "from",
        "in", "is", "not", "and", "or", "None", "True", "False",
        "fn", "pub", "mut", "use", "impl", "struct", "trait", "match", "loop",
        "where", "self", "Self", "go", "defer", "chan", "select", "range",
        "type", "map", "func", "module", "end", "then", "elsif", "unless",
        "require", "val", "override", "open", "when", "object", "companion",
        "suspend", "lateinit", "data", "init"));

    private CodeHighlighter() {
    }

    public static CharSequence highlight(Context context, String code, String language) {
        if (code == null) return "";
        if (code.length() > MAX_HIGHLIGHT_CHARS) return code;

        int keyword = ContextCompat.getColor(context, R.color.accent_keyword);
        int string = ContextCompat.getColor(context, R.color.accent_string);
        int comment = ContextCompat.getColor(context, R.color.accent_comment);
        int number = ContextCompat.getColor(context, R.color.accent_number);
        int type = ContextCompat.getColor(context, R.color.accent_type);
        int function = ContextCompat.getColor(context, R.color.accent_function);
        int annotation = ContextCompat.getColor(context, R.color.accent_annotation);

        boolean hashComments = usesHashComments(language);
        SpannableString out = new SpannableString(code);
        int n = code.length();
        int i = 0;
        while (i < n) {
            char c = code.charAt(i);
            char next = i + 1 < n ? code.charAt(i + 1) : '\0';

            if (c == '/' && next == '/') {
                int end = code.indexOf('\n', i);
                if (end < 0) end = n;
                span(out, i, end, comment);
                i = end;
            } else if (c == '/' && next == '*') {
                int end = code.indexOf("*/", i + 2);
                end = end < 0 ? n : end + 2;
                span(out, i, end, comment);
                i = end;
            } else if (hashComments && c == '#') {
                int end = code.indexOf('\n', i);
                if (end < 0) end = n;
                span(out, i, end, comment);
                i = end;
            } else if (c == '"' || c == '\'' || c == '`') {
                int j = i + 1;
                while (j < n) {
                    char d = code.charAt(j);
                    if (d == '\\') {
                        j += 2;
                        continue;
                    }
                    if (d == c) {
                        j++;
                        break;
                    }
                    if (d == '\n' && c != '`') break;
                    j++;
                }
                j = Math.min(j, n);
                span(out, i, j, string);
                i = j;
            } else if (Character.isDigit(c)) {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(code.charAt(j))
                        || code.charAt(j) == '.' || code.charAt(j) == '_')) {
                    j++;
                }
                span(out, i, j, number);
                i = j;
            } else if (c == '@') {
                int j = i + 1;
                while (j < n && Character.isJavaIdentifierPart(code.charAt(j))) j++;
                span(out, i, j, annotation);
                i = j;
            } else if (Character.isJavaIdentifierStart(c)) {
                int j = i + 1;
                while (j < n && Character.isJavaIdentifierPart(code.charAt(j))) j++;
                String word = code.substring(i, j);
                if (KEYWORDS.contains(word)) {
                    span(out, i, j, keyword);
                } else if (!word.isEmpty() && Character.isUpperCase(word.charAt(0))) {
                    span(out, i, j, type);
                } else {
                    int k = j;
                    while (k < n && code.charAt(k) == ' ') k++;
                    if (k < n && code.charAt(k) == '(') span(out, i, j, function);
                }
                i = j;
            } else {
                i++;
            }
        }
        return out;
    }

    private static boolean usesHashComments(String language) {
        if (language == null) return false;
        String lang = language.toLowerCase(Locale.ROOT);
        return lang.startsWith("py") || lang.startsWith("sh") || lang.equals("bash")
            || lang.equals("zsh") || lang.startsWith("rb") || lang.equals("ruby")
            || lang.equals("yaml") || lang.equals("yml") || lang.equals("r")
            || lang.equals("perl") || lang.equals("pl") || lang.equals("makefile")
            || lang.equals("toml") || lang.equals("ini") || lang.equals("dockerfile");
    }

    private static void span(SpannableString s, int start, int end, int color) {
        if (end <= start) return;
        s.setSpan(new ForegroundColorSpan(color), start, end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
}

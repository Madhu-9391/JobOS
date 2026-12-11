package com.jobos.common.latex;

/**
 * Escapes untrusted text before it is inserted into an application-owned LaTeX document.
 * This is text-mode escaping only; callers must never use it to sanitize a user-supplied
 * LaTeX document or template.
 */
public final class LatexEscaper {
    private LatexEscaper() { }

    public static String escape(String input) {
        if (input == null) return "";
        StringBuilder escaped = new StringBuilder(input.length() + 32);
        for (int i = 0; i < input.length(); i++) {
            switch (input.charAt(i)) {
                case '\\' -> escaped.append("\\textbackslash{}");
                case '&' -> escaped.append("\\&");
                case '%' -> escaped.append("\\%");
                case '$' -> escaped.append("\\$");
                case '#' -> escaped.append("\\#");
                case '_' -> escaped.append("\\_");
                case '{' -> escaped.append("\\{");
                case '}' -> escaped.append("\\}");
                case '~' -> escaped.append("\\textasciitilde{}");
                case '^' -> escaped.append("\\textasciicircum{}");
                default -> escaped.append(input.charAt(i));
            }
        }
        return escaped.toString();
    }
}

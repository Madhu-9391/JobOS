package com.jobos.discovery.normalize;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reduces scraped HTML to plain text. Scraped content is untrusted: every tag, script and style block is
 * removed. Encoded characters ("&lt;b&gt;") are decoded to the literal characters they stand for, so the
 * result must always be treated as TEXT - displayed escaped (as React does) and never interpreted as HTML.
 */
public final class HtmlText {

    private static final Pattern SCRIPT_OR_STYLE = Pattern.compile("(?is)<(script|style)\\b[^>]*>.*?</\\1\\s*>");
    private static final Pattern LIST_ITEM = Pattern.compile("(?i)<\\s*li\\b[^>]*>");
    private static final Pattern LINE_BREAKS = Pattern.compile("(?i)<\\s*(br\\s*/?|/p|/div|/li|/ul|/ol|/h[1-6]|/tr|/section)\\s*>");
    private static final Pattern CELL_END = Pattern.compile("(?i)<\\s*/t[dh]\\s*>");
    private static final Pattern TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern ENTITY = Pattern.compile("&(#x[0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]{2,8});");
    private static final Map<String, String> NAMED = Map.of(
            "amp", "&", "lt", "<", "gt", ">", "quot", "\"", "apos", "'", "nbsp", " ", "ndash", "-", "mdash", "-", "bull", "-");

    private HtmlText() {
    }

    public static String toPlain(String html, int maxChars) {
        if (html == null || html.isBlank()) {
            return "";
        }
        String s = SCRIPT_OR_STYLE.matcher(html).replaceAll(" ");
        s = LIST_ITEM.matcher(s).replaceAll("\n- ");
        s = LINE_BREAKS.matcher(s).replaceAll("\n");
        s = CELL_END.matcher(s).replaceAll(" ");
        // Any other tag is inline (<b>, <a>, <span>...): removing it must not split "Java<b>Script</b>" or leave "things ."
        s = TAGS.matcher(s).replaceAll("");
        s = decodeEntities(s);   // after the tags are gone, so an encoded "&lt;b&gt;" stays literal text
        s = s.replace('\r', '\n').replace('\u00A0', ' ');
        s = s.replaceAll("[\\p{Cntrl}&&[^\n\t]]", "").replaceAll("[ \t]+", " ");
        StringBuilder out = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            out.append(line.trim()).append('\n');
        }
        String result = out.toString().replaceAll("\n{3,}", "\n\n").trim();
        return result.length() > maxChars ? result.substring(0, maxChars) : result;
    }

    private static String decodeEntities(String s) {
        Matcher m = ENTITY.matcher(s);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String body = m.group(1);
            String replacement = null;
            try {
                if (body.startsWith("#x")) replacement = new String(Character.toChars(Integer.parseInt(body.substring(2), 16)));
                else if (body.startsWith("#")) replacement = new String(Character.toChars(Integer.parseInt(body.substring(1))));
                else replacement = NAMED.get(body.toLowerCase());
            } catch (IllegalArgumentException ignored) {
                // an impossible code point: leave the text as it was
            }
            m.appendReplacement(out, Matcher.quoteReplacement(replacement != null ? replacement : m.group()));
        }
        m.appendTail(out);
        return out.toString();
    }
}

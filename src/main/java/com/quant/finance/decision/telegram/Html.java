package com.quant.finance.decision.telegram;

/** Telegram HTML formatting: everything that is not markup must go through {@link #esc}, or Telegram refuses the message. */
public final class Html {

    private Html() {}

    public static String esc(Object value) {
        String text = String.valueOf(value);
        StringBuilder out = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '&' -> out.append("&amp;");
                default -> out.append(ch);
            }
        }
        return out.toString();
    }

    public static String bold(Object value) {
        return "<b>" + esc(value) + "</b>";
    }

    public static String code(Object value) {
        return "<code>" + esc(value) + "</code>";
    }

    /** The text without tags and entities, for when Telegram refuses the HTML. */
    static String plain(String html) {
        return html.replaceAll("<[^>]+>", "")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }
}

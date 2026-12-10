package com.quant.finance.decision.telegram;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Parsing helpers shared by the command sets. */
final class BotArgs {

    static final int MAX_SYMBOLS = 20;
    private static final Pattern SYMBOL = Pattern.compile("[A-Z][A-Z0-9.\\-]{0,9}");

    private BotArgs() {}

    static String symbol(String raw) {
        String symbol = raw.trim().toUpperCase(Locale.ROOT);
        if (!SYMBOL.matcher(symbol).matches()) {
            throw new IllegalArgumentException("Not a symbol: " + raw);
        }
        return symbol;
    }

    /** Symbols from the arguments starting at {@code from}, split on spaces and commas, de-duplicated. */
    static List<String> symbols(List<String> args, int from) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (int i = from; i < args.size(); i++) {
            for (String part : args.get(i).split(",")) {
                if (!part.isBlank()) {
                    out.add(symbol(part));
                }
            }
        }
        if (out.size() > MAX_SYMBOLS) {
            throw new IllegalArgumentException("At most " + MAX_SYMBOLS + " symbols at a time");
        }
        return new ArrayList<>(out);
    }

    static int intArg(String raw, int fallback, int min, int max, String what) {
        if (raw == null) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < min || value > max) {
                throw new IllegalArgumentException(what + " must be between " + min + " and " + max);
            }
            return value;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " must be a whole number");
        }
    }

    static boolean onOff(String raw, String usage) {
        if (raw != null) {
            switch (raw.toLowerCase(Locale.ROOT)) {
                case "on", "enable", "true" -> {
                    return true;
                }
                case "off", "disable", "false" -> {
                    return false;
                }
                default -> {}
            }
        }
        throw new IllegalArgumentException("Usage: " + usage);
    }
}

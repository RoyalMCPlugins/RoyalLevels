package com.mystipixel.royallevels.core;

import java.util.OptionalDouble;
import java.util.regex.Pattern;

/** Strict reading of placeholder output. */
public final class Numbers {

    private static final Pattern PLAIN = Pattern.compile("-?\\d+(\\.\\d+)?");
    private static final Pattern GROUPED = Pattern.compile("-?\\d{1,3}(,\\d{3})+(\\.\\d+)?");
    private static final Pattern ARITHMETIC = Pattern.compile("[0-9.+\\-*/^() \\t]+");

    private static final Pattern COMMA = Pattern.compile("(?<=\\d),(?=\\d{3}(?!\\d))");

    private Numbers() {
    }

    /**
     * A plain number such as {@code 12}, {@code 12.5} or {@code 1,250}. Anything else ("MAX", "1.2k",
     * empty, a placeholder that did not resolve) is empty, so a bad reading can never raise a track.
     */
    public static OptionalDouble parse(String text) {
        if (text == null) {
            return OptionalDouble.empty();
        }
        String trimmed = text.strip();
        if (PLAIN.matcher(trimmed).matches()) {
            return finite(Double.parseDouble(trimmed));
        }
        if (GROUPED.matcher(trimmed).matches()) {
            return finite(Double.parseDouble(trimmed.replace(",", "")));
        }
        return OptionalDouble.empty();
    }

    /** Takes the thousands commas out of numbers inside a longer text, so "1,250 + 3" can be worked out. */
    public static String ungroup(String text) {
        return text == null ? null : COMMA.matcher(text).replaceAll("");
    }

    /** True when the text is only digits and arithmetic, so it can be handed to the expression engine. */
    public static boolean isArithmetic(String text) {
        return text != null && !text.isBlank() && ARITHMETIC.matcher(text).matches() && text.chars().anyMatch(Character::isDigit);
    }

    private static OptionalDouble finite(double value) {
        return Double.isFinite(value) ? OptionalDouble.of(value) : OptionalDouble.empty();
    }
}

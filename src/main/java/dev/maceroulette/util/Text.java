package dev.maceroulette.util;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Legacy '&amp;' colour code support implemented directly on Adventure components.
 *
 * <p>Only the core Adventure API is used (no extra serializer module), which keeps the plugin
 * dependency free while still producing proper components.</p>
 */
public final class Text {

    private Text() {
    }

    public static Component of(String legacyText) {
        if (legacyText == null || legacyText.isEmpty()) {
            return Component.empty();
        }
        List<Component> parts = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        TextColor color = null;
        Set<TextDecoration> decorations = EnumSet.noneOf(TextDecoration.class);
        int i = 0;
        while (i < legacyText.length()) {
            char c = legacyText.charAt(i);
            if ((c == '&' || c == '\u00a7') && i + 1 < legacyText.length()) {
                char code = Character.toLowerCase(legacyText.charAt(i + 1));
                TextColor newColor = colorFor(code);
                TextDecoration decoration = decorationFor(code);
                if (newColor != null || decoration != null || code == 'r') {
                    if (buffer.length() > 0) {
                        parts.add(Component.text(buffer.toString(), style(color, decorations)));
                        buffer.setLength(0);
                    }
                    if (code == 'r') {
                        color = null;
                        decorations = EnumSet.noneOf(TextDecoration.class);
                    } else if (newColor != null) {
                        color = newColor;
                    } else {
                        decorations = EnumSet.copyOf(addDecoration(decorations, decoration));
                    }
                    i += 2;
                    continue;
                }
            }
            buffer.append(c);
            i++;
        }
        if (buffer.length() > 0) {
            parts.add(Component.text(buffer.toString(), style(color, decorations)));
        }
        if (parts.isEmpty()) {
            return Component.empty();
        }
        Component result = parts.get(0);
        for (int p = 1; p < parts.size(); p++) {
            result = result.append(parts.get(p));
        }
        return result;
    }

    private static Set<TextDecoration> addDecoration(Set<TextDecoration> current, TextDecoration decoration) {
        Set<TextDecoration> copy = EnumSet.noneOf(TextDecoration.class);
        copy.addAll(current);
        copy.add(decoration);
        return copy;
    }

    private static Style style(TextColor color, Set<TextDecoration> decorations) {
        Style.Builder builder = Style.style();
        if (color != null) {
            builder.color(color);
        }
        for (TextDecoration decoration : decorations) {
            builder.decoration(decoration, true);
        }
        return builder.build();
    }

    private static TextColor colorFor(char code) {
        return switch (code) {
            case '0' -> NamedTextColor.BLACK;
            case '1' -> NamedTextColor.DARK_BLUE;
            case '2' -> NamedTextColor.DARK_GREEN;
            case '3' -> NamedTextColor.DARK_AQUA;
            case '4' -> NamedTextColor.DARK_RED;
            case '5' -> NamedTextColor.DARK_PURPLE;
            case '6' -> NamedTextColor.GOLD;
            case '7' -> NamedTextColor.GRAY;
            case '8' -> NamedTextColor.DARK_GRAY;
            case '9' -> NamedTextColor.BLUE;
            case 'a' -> NamedTextColor.GREEN;
            case 'b' -> NamedTextColor.AQUA;
            case 'c' -> NamedTextColor.RED;
            case 'd' -> NamedTextColor.LIGHT_PURPLE;
            case 'e' -> NamedTextColor.YELLOW;
            case 'f' -> NamedTextColor.WHITE;
            default -> null;
        };
    }

    private static TextDecoration decorationFor(char code) {
        return switch (code) {
            case 'k' -> TextDecoration.OBFUSCATED;
            case 'l' -> TextDecoration.BOLD;
            case 'm' -> TextDecoration.STRIKETHROUGH;
            case 'n' -> TextDecoration.UNDERLINED;
            case 'o' -> TextDecoration.ITALIC;
            default -> null;
        };
    }

    public static List<Component> of(List<String> lines) {
        List<Component> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            out.add(of(line));
        }
        return out;
    }

    public static String plain(String legacyText) {
        if (legacyText == null) {
            return "";
        }
        return legacyText.replaceAll("(?i)[&\u00a7][0-9a-fk-or]", "");
    }

    public static Component error(String text) {
        return of(text).colorIfAbsent(NamedTextColor.RED);
    }
}

package com.clayarena;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/**
 * PRACTICE ONLY. The streamer's real Market is a different class with the same name and replaces this one: never hand it back, never build on what is inside.
 * It trades nothing and changes nothing a viewer owns. It only shows invented goods and lets a soldier walk to the shop as after a real trade.
 */
final class Market {
    private final Match match;
    private final ArrayDeque<String> news = new ArrayDeque<>();

    Market(Match match) { this.match = match; }

    /** "!sell" or "!buy 12" in the test game: as if a trade had gone through. null = no order for the market. */
    Boolean chat(Viewers.Viewer v, String text) {
        String s = text.strip().toLowerCase(Locale.ROOT);
        if (!s.equals("!sell") && !s.startsWith("!buy ")) return null;
        news(v, true, v.name + (s.equals("!sell") ? " sold something (practice)" : " bought something (practice)"));
        match.shop.errand(v);
        return true;
    }

    /** What the list on the TV would say: name, how many, price in Nuggets. Invented. */
    List<String> goods() { return List.of("Iron Chestplate  40", "Iron Helmet x3  24", "Chain Boots  12", "Diamond Sword  160"); }

    /** A line for everybody. Never how many Nuggets somebody has. */
    void news(Viewers.Viewer v, boolean good, String text) {
        news.addFirst(text);
        while (news.size() > 20) news.removeLast();
        ClayArena.LOGGER.info("Clay Arena practice market: {}", text);
    }
}

package com.wembleyibarra.orderbook;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Snapshot real de profundidad de Binance (endpoint /api/v3/depth).
 *
 * <p>El JSON es {@code {"lastUpdateId":N,"bids":[[precio,cantidad],...],"asks":[[...]]}}
 * con precios y cantidades como strings. No se usa ninguna libreria JSON: el
 * formato de Binance para este endpoint es fijo y el parseo es una extraccion
 * de pares (precio, cantidad) por regex, seccion por seccion. Menos
 * dependencias, menos superficie de fallo, y el parseo es determinista.</p>
 */
public record DepthSnapshot(long lastUpdateId, List<Level> bids, List<Level> asks) {

    /** Un nivel del libro: precio en centavos, cantidad en satoshis. */
    public record Level(long priceCents, long qtySat) {}

    private static final Pattern PAIR = Pattern.compile("\\[\"([0-9.]+)\",\"([0-9.]+)\"\\]");

    public static DepthSnapshot load(Path json) throws IOException {
        String text = Files.readString(json, StandardCharsets.UTF_8);
        long lastUpdateId = parseLastUpdateId(text);
        int asksAt = text.indexOf("\"asks\"");
        if (asksAt < 0) {
            throw new IllegalArgumentException("snapshot sin seccion \"asks\": " + json);
        }
        List<Level> bids = parseLevels(text.substring(0, asksAt));
        List<Level> asks = parseLevels(text.substring(asksAt));
        if (bids.isEmpty() || asks.isEmpty()) {
            throw new IllegalArgumentException("snapshot sin niveles en un lado: " + json);
        }
        return new DepthSnapshot(lastUpdateId, bids, asks);
    }

    private static long parseLastUpdateId(String text) {
        Matcher m = Pattern.compile("\"lastUpdateId\"\\s*:\\s*(\\d+)").matcher(text);
        if (!m.find()) {
            throw new IllegalArgumentException("snapshot sin lastUpdateId");
        }
        return Long.parseLong(m.group(1));
    }

    private static List<Level> parseLevels(String section) {
        List<Level> levels = new ArrayList<>();
        Matcher m = PAIR.matcher(section);
        while (m.find()) {
            levels.add(new Level(Order.priceToCents(m.group(1)), Order.qtyToSat(m.group(2))));
        }
        return levels;
    }

    public long bestBidCents() { return bids.get(0).priceCents(); }
    public long bestAskCents() { return asks.get(0).priceCents(); }
    /** Mid del snapshot en centavos. */
    public long midCents() { return (bestBidCents() + bestAskCents()) / 2; }

    public long totalQtySat(List<Level> levels) {
        return levels.stream().mapToLong(Level::qtySat).sum();
    }
}

package com.wembleyibarra.orderbook;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Lee el CSV de trades de Binance en streaming, linea a linea, sin cargarlo entero en RAM. */
public final class TradeCsvReader {

    private TradeCsvReader() {}

    /** Lee los primeros `limit` trades del archivo (limit <= 0 lee el archivo entero). */
    public static List<BinanceTrade> read(Path csv, int limit) throws IOException {
        List<BinanceTrade> trades = new ArrayList<>();
        try (BufferedReader in = Files.newBufferedReader(csv, StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                trades.add(BinanceTrade.parse(line));
                if (limit > 0 && trades.size() >= limit) {
                    break;
                }
            }
        }
        return trades;
    }
}

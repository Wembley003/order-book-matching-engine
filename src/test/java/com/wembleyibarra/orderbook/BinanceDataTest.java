package com.wembleyibarra.orderbook;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * El replay contra datos reales de Binance, y su determinismo.
 *
 * <p>Los archivos de `data/` son datos reales: el slice de 400.000 trades del
 * 4 de diciembre de 2026 y el snapshot de profundidad del 5 de diciembre.
 * Estas pruebas leen esos archivos y verifican que el motor los digiere y
 * que el mismo input produce los mismos fills, byte a byte en lo que importa:
 * si el replay no fuera determinista, ninguna metrica seria reproducible.</p>
 */
class BinanceDataTest {

    private static final Path SLICE = Path.of("data/BTCUSDT-trades-2026-12-04-slice400k.csv");
    private static final Path DEPTH = Path.of("data/depth-snapshot-2026-12-05T1627Z.json");

    @Test
    void sliceHas400kRealTrades() throws IOException {
        List<BinanceTrade> trades = TradeCsvReader.read(SLICE, 0);
        assertEquals(400_000, trades.size(), "el slice debe tener 400.000 trades reales");
        assertEquals(6_958_886_160L, trades.get(0).id(), "primer trade del 4 dic 2026");
        assertEquals(6_959_286_159L, trades.get(399_999).id(), "ultimo trade del slice");
        // Los ids de Binance son consecutivos: si falta uno, el archivo esta roto.
        for (int i = 1; i < trades.size(); i++) {
            assertEquals(trades.get(i - 1).id() + 1, trades.get(i).id());
        }
    }

    @Test
    void firstTradeParsesExactly() throws IOException {
        BinanceTrade t = TradeCsvReader.read(SLICE, 1).get(0);
        assertEquals(5_285_316L, t.priceCents(), "52853.16 USD en centavos");
        assertEquals(17_441_000L, t.qtySat(), "0.17441 BTC en satoshis");
        assertFalse(t.buyerMaker(), "el primer trade lo inicio un comprador taker");
        assertEquals(Side.BID, t.takerSide());
        assertEquals(1_796_342_400_061_493L, t.timeMicros(), "2026-12-04 00:00:00.061493 UTC");
    }

    @Test
    void depthSnapshotLoadsAndIsSane() throws IOException {
        DepthSnapshot snap = DepthSnapshot.load(DEPTH);
        assertEquals(104_608_728_582L, snap.lastUpdateId());
        assertEquals(1_000, snap.bids().size());
        assertEquals(1_000, snap.asks().size());
        assertTrue(snap.bestBidCents() < snap.bestAskCents(), "el mejor bid esta por debajo del mejor ask");
        assertEquals(4_244_264L, snap.bestBidCents(), "mejor bid $42442.64");
        assertEquals(4_244_265L, snap.bestAskCents(), "mejor ask $42442.65: spread de un centavo");
        assertTrue(snap.totalQtySat(snap.bids()) > 0);
        assertTrue(snap.totalQtySat(snap.asks()) > 0);
    }

    @Test
    void warmupMidIsNearTradePrices() throws IOException {
        List<BinanceTrade> warmup = TradeCsvReader.read(SLICE, 100_000);
        long mid = BookSeeder.warmupMidCents(warmup);
        // El VWAP del warm-up tiene que estar dentro del rango de precios del dia.
        assertTrue(mid > 5_200_000L && mid < 5_400_000L,
                "VWAP del warm-up ~$52-54k, fue $" + Order.centsToPrice(mid));
    }

    @Test
    void replayIsDeterministic_sameInputSameFills() throws IOException {
        // Replay corto sobre los primeros 2.000 trades del slice (500 warm-up + 1.500 replay).
        Path tiny = Files.createTempFile("tiny-trades-", ".csv");
        try {
            List<String> lines = Files.readAllLines(SLICE).subList(0, 2_000);
            Files.write(tiny, lines);
            ReplayRunner.ReplayResult first = ReplayRunner.run(
                    tiny, 500, BookSeeder.SeedMode.WARMUP, null, "tiny", "n/a");
            ReplayRunner.ReplayResult second = ReplayRunner.run(
                    tiny, 500, BookSeeder.SeedMode.WARMUP, null, "tiny", "n/a");
            assertEquals(first.fills(), second.fills(), "los fills deben ser identicos entre corridas");
            assertEquals(first.metrics().fillsCount(), second.metrics().fillsCount());
            assertEquals(first.metrics().filledQtySat(), second.metrics().filledQtySat());
            assertTrue(first.metrics().fillsCount() > 0, "el replay corto debe producir fills");
        } finally {
            Files.deleteIfExists(tiny);
        }
    }

    @Test
    void snapshotSeed_recentersBookToLastWarmupPrice() throws IOException {
        DepthSnapshot snap = DepthSnapshot.load(DEPTH);
        List<BinanceTrade> warmup = TradeCsvReader.read(SLICE, 100_000);
        long warmupVwap = BookSeeder.warmupMidCents(warmup);
        long anchor = warmup.get(warmup.size() - 1).priceCents();
        OrderBook book = new OrderBook();
        BookSeeder.SeedResult seed = BookSeeder.seedFromSnapshot(book, snap, anchor, warmupVwap);
        assertEquals(1_000, seed.bidLevels());
        assertEquals(1_000, seed.askLevels());
        // El libro recentrado tiene su mid en el ultimo precio del warm-up, no en el snapshot.
        Long mid = book.midPriceCents();
        assertNotNull(mid);
        assertTrue(Math.abs(mid - anchor) <= 1,
                "mid del libro sembrado debe coincidir con el ultimo precio del warm-up");
        assertTrue(seed.shiftCents() > 1_000_000L, "el desplazamiento 4 dic -> 5 dic es de miles de dolares");
    }
}

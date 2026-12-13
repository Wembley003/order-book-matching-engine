package com.wembleyibarra.orderbook;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * El replay: toma trades reales de Binance y los pasa por el motor como flujo taker.
 *
 * <p>El protocolo es deliberadamente aburrido, como un experimento bien disenado:
 * primero se siembra el libro (warm-up o snapshot), luego cada trade real se
 * convierte en una orden MARKET del lado del taker — el lado agresor segun
 * `isBuyerMaker` — con su cantidad real. Antes de someterla se anota el mid
 * del libro: ese es el precio de referencia contra el que se mide el slippage
 * de ese trade. Despues se registran los fills, la latencia y cuanta cantidad
 * quedo sin casar. Nada se reordena, nada se inventa: el orden de llegada es
 * el orden del archivo, que es el orden del mercado.</p>
 */
public final class ReplayRunner {

    private ReplayRunner() {}

    /** Todo lo que un replay produce, para escribirlo a disco y reportarlo. */
    public record ReplayResult(
            Metrics metrics,
            List<Fill> fills,
            List<Long> takerTradeIds,
            BookSeeder.SeedResult seed,
            OrderBook finalBook,
            int warmupTrades,
            int replayTrades,
            long firstTradeId,
            long lastTradeId,
            long firstTradeTimeMicros,
            long lastTradeTimeMicros,
            String tradesFile,
            String depthFile) {}

    public static ReplayResult run(Path tradesCsv, int warmupCount, BookSeeder.SeedMode seedMode,
                                  Path depthJson, String tradesFileLabel, String depthFileLabel) throws IOException {
        List<BinanceTrade> all = TradeCsvReader.read(tradesCsv, 0);
        if (all.size() <= warmupCount) {
            throw new IllegalArgumentException("el archivo tiene " + all.size()
                    + " trades, menos que el warm-up pedido (" + warmupCount + ")");
        }
        List<BinanceTrade> warmup = all.subList(0, warmupCount);
        List<BinanceTrade> replay = all.subList(warmupCount, all.size());

        long warmupVwap = BookSeeder.warmupMidCents(warmup);
        // Ancla: el ultimo precio del warm-up, el mercado tal como estaba justo
        // antes del primer trade replayado. No el VWAP: el VWAP promedia minutos
        // en los que el precio ya se movio.
        long anchor = warmup.get(warmup.size() - 1).priceCents();
        MatchingEngine engine = new MatchingEngine();
        BookSeeder.SeedResult seed;
        if (seedMode == BookSeeder.SeedMode.SNAPSHOT) {
            if (depthJson == null) {
                throw new IllegalArgumentException("el modo SNAPSHOT necesita --depth <snapshot.json>");
            }
            DepthSnapshot snapshot = DepthSnapshot.load(depthJson);
            seed = BookSeeder.seedFromSnapshot(engine.book(), snapshot, anchor, warmupVwap);
        } else {
            seed = BookSeeder.seedFromWarmup(engine.book(), warmup, anchor, warmupVwap);
        }

        Metrics metrics = new Metrics();
        List<Fill> fills = new ArrayList<>();
        List<Long> takerTradeIds = new ArrayList<>();
        long orderId = 1;
        for (BinanceTrade trade : replay) {
            Long midBefore = engine.book().midPriceCents();
            Double spreadBefore = engine.book().spreadBps();
            Order taker = new Order(orderId++, trade.takerSide(), OrderType.MARKET,
                    0, trade.qtySat(), engine.book().nextSequence());
            MatchingEngine.MatchOutcome outcome = engine.submit(taker);
            long filledSat = trade.qtySat() - outcome.unfilledSat();
            Double slippageBps = null;
            if (filledSat > 0) {
                double execVwapCents = 0;
                for (Fill f : outcome.fills()) {
                    execVwapCents += (double) f.priceCents() * f.quantitySat();
                    metrics.recordFill(f);
                    fills.add(new Fill(taker.id(), f.makerOrderId(), f.priceCents(), f.quantitySat(), trade.id()));
                }
                execVwapCents /= filledSat;
                if (midBefore != null) {
                    // Positivo = coste para el taker: comprar por encima del mid o vender por debajo.
                    slippageBps = trade.takerSide() == Side.BID
                            ? (execVwapCents - midBefore) * 10_000.0 / midBefore
                            : (midBefore - execVwapCents) * 10_000.0 / midBefore;
                }
            }
            metrics.recordTrade(trade.qtySat(), filledSat, outcome.latencyNanos(),
                    slippageBps, spreadBefore, trade.priceCents(), trade.qtySat());
            takerTradeIds.add(trade.id());
        }

        BinanceTrade first = replay.get(0);
        BinanceTrade last = replay.get(replay.size() - 1);
        return new ReplayResult(metrics, fills, takerTradeIds, seed, engine.book(),
                warmup.size(), replay.size(), first.id(), last.id(),
                first.timeMicros(), last.timeMicros(), tradesFileLabel, depthFileLabel);
    }

    /** Escribe fills.csv: un renglon por fill, con el id del trade real que lo origino. */
    public static void writeFillsCsv(Path out, ReplayResult result) throws IOException {
        try (BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            w.write("binance_trade_id,taker_order_id,maker_order_id,price_usd,qty_btc\n");
            for (Fill f : result.fills()) {
                w.write(f.binanceTradeId() + "," + f.takerOrderId() + "," + f.makerOrderId() + ","
                        + Order.centsToPrice(f.priceCents()) + "," + Order.satToQty(f.quantitySat()) + "\n");
            }
        }
    }

    /** Escribe book-final.csv: el libro en reposo al final del replay. */
    public static void writeBookCsv(Path out, OrderBook book) throws IOException {
        try (BufferedWriter w = Files.newBufferedWriter(out, StandardCharsets.UTF_8)) {
            w.write("side,price_usd,qty_btc\n");
            for (String[] row : book.snapshotRows()) {
                w.write(row[0] + "," + row[1] + "," + row[2] + "\n");
            }
        }
    }

    /** Escribe metrics.txt: el parte legible del replay, con todas las cifras. */
    public static void writeMetricsTxt(Path out, ReplayResult r, OrderBook finalBook) throws IOException {
        Metrics m = r.metrics();
        StringBuilder s = new StringBuilder();
        s.append("ORDER-BOOK MATCHING ENGINE — METRICAS DEL REPLAY\n");
        s.append("================================================\n");
        s.append("trades_file=").append(r.tradesFile()).append("\n");
        s.append("depth_file=").append(r.depthFile()).append("\n");
        s.append("warmup_trades=").append(r.warmupTrades()).append("\n");
        s.append("replay_trades=").append(r.replayTrades()).append("\n");
        s.append("first_trade_id=").append(r.firstTradeId()).append("\n");
        s.append("last_trade_id=").append(r.lastTradeId()).append("\n");
        s.append("first_trade_time_micros=").append(r.firstTradeTimeMicros()).append("\n");
        s.append("last_trade_time_micros=").append(r.lastTradeTimeMicros()).append("\n");
        s.append("seed_bid_levels=").append(r.seed().bidLevels()).append("\n");
        s.append("seed_ask_levels=").append(r.seed().askLevels()).append("\n");
        s.append("seed_bid_qty_btc=").append(Order.satToQty(r.seed().bidQtySat())).append("\n");
        s.append("seed_ask_qty_btc=").append(Order.satToQty(r.seed().askQtySat())).append("\n");
        s.append("seed_shift_cents=").append(r.seed().shiftCents()).append("\n");
        s.append("seed_mid_usd=").append(Order.centsToPrice(r.seed().seedMidCents())).append("\n");
        s.append("warmup_vwap_usd=").append(Order.centsToPrice(r.seed().warmupVwapCents())).append("\n");
        s.append("submitted_qty_btc=").append(Order.satToQty(m.submittedQtySat())).append("\n");
        s.append("filled_qty_btc=").append(Order.satToQty(m.filledQtySat())).append("\n");
        s.append(String.format("fill_rate=%.6f%n", m.fillRate()));
        s.append("trades_fully_filled=").append(m.tradesFullyFilled()).append("\n");
        s.append("trades_partially_filled=").append(m.tradesPartiallyFilled()).append("\n");
        s.append("trades_unfilled=").append(m.tradesUnfilled()).append("\n");
        s.append("fills=").append(m.fillsCount()).append("\n");
        s.append(String.format("latency_p50_ns=%.0f%n", m.latencyP50Nanos()));
        s.append(String.format("latency_p95_ns=%.0f%n", m.latencyP95Nanos()));
        s.append(String.format("latency_p99_ns=%.0f%n", m.latencyP99Nanos()));
        s.append(String.format("avg_slippage_bps=%.4f%n", m.avgSlippageBps()));
        s.append(String.format("avg_spread_bps=%.4f%n", m.avgSpreadBps()));
        s.append(String.format("market_vwap_usd=%.2f%n", m.marketVwapCents() / 100.0));
        s.append(String.format("exec_vwap_usd=%.2f%n", m.execVwapCents() / 100.0));
        s.append("final_bid_levels=").append(finalBook.bidLevels()).append("\n");
        s.append("final_ask_levels=").append(finalBook.askLevels()).append("\n");
        s.append("final_bid_qty_btc=").append(Order.satToQty(finalBook.restingQtySat(Side.BID))).append("\n");
        s.append("final_ask_qty_btc=").append(Order.satToQty(finalBook.restingQtySat(Side.ASK))).append("\n");
        Files.writeString(out, s.toString(), StandardCharsets.UTF_8);
    }
}

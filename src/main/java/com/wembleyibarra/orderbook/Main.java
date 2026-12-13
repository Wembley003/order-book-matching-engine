package com.wembleyibarra.orderbook;

import java.nio.file.Path;

/**
 * CLI del replay.
 *
 * <p>Uso:</p>
 * <pre>
 * java -jar target/order-book-matching-engine-1.0.0.jar \
 *   --trades data/BTCUSDT-trades-2026-12-04-slice400k.csv \
 *   --warmup 100000 --seed snapshot \
 *   --depth data/depth-snapshot-2026-12-05T1627Z.json \
 *   --out outputs/replay-snapshot
 * </pre>
 *
 * <p>Los 100.000 primeros trades siembran el contexto (warm-up) y los
 * siguientes se replayan como flujo taker. `--seed warmup` siembra el libro
 * agregando el warm-up por nivel de precio en vez de usar el snapshot.</p>
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        String trades = null;
        String depth = null;
        String out = "outputs/replay";
        String seed = "snapshot";
        int warmup = 100_000;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--trades" -> trades = args[++i];
                case "--depth" -> depth = args[++i];
                case "--out" -> out = args[++i];
                case "--seed" -> seed = args[++i];
                case "--warmup" -> warmup = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("argumento desconocido: " + args[i]);
            }
        }
        if (trades == null) {
            throw new IllegalArgumentException("falta --trades <archivo.csv>");
        }
        BookSeeder.SeedMode mode = BookSeeder.SeedMode.valueOf(seed.toUpperCase());
        Path outDir = Path.of(out);
        java.nio.file.Files.createDirectories(outDir);

        ReplayRunner.ReplayResult result = ReplayRunner.run(
                Path.of(trades), warmup, mode,
                depth == null ? null : Path.of(depth), trades, depth == null ? "n/a" : depth);
        OrderBook finalBook = result.finalBook();

        ReplayRunner.writeFillsCsv(outDir.resolve("fills.csv"), result);
        ReplayRunner.writeBookCsv(outDir.resolve("book-final.csv"), finalBook);
        ReplayRunner.writeMetricsTxt(outDir.resolve("metrics.txt"), result, finalBook);

        Metrics m = result.metrics();
        System.out.println("Replay terminado: " + result.replayTrades() + " trades replayados, "
                + m.fillsCount() + " fills, fill rate " + String.format("%.4f", m.fillRate()));
        System.out.println("Latencia p50/p95/p99 ns: "
                + String.format("%.0f / %.0f / %.0f", m.latencyP50Nanos(), m.latencyP95Nanos(), m.latencyP99Nanos()));
        System.out.println("Slippage medio: " + String.format("%.4f", m.avgSlippageBps()) + " bps; spread medio: "
                + String.format("%.4f", m.avgSpreadBps()) + " bps");
        System.out.println("VWAP mercado: $" + String.format("%.2f", m.marketVwapCents() / 100.0)
                + " | VWAP ejecutado: $" + String.format("%.2f", m.execVwapCents() / 100.0));
        System.out.println("Salidas en " + outDir.toAbsolutePath());
    }
}

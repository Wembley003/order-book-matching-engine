package com.wembleyibarra.orderbook;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Siembra el libro en reposo antes del replay.
 *
 * <p>Dos modos, y la diferencia importa para la honestidad de los datos:</p>
 *
 * <ul>
 *   <li><b>SNAPSHOT:</b> se carga el snapshot real de profundidad de Binance y
 *   se recentra: todos los niveles se desplazan en bloque para que el mid del
 *   snapshot coincida con el precio del ultimo trade del warm-up, el precio
 *   del mercado justo antes de empezar el replay. La forma del libro
 *   (separacion entre niveles, cantidades por nivel, spread de $0.01) es real
 *   de Binance; lo unico construido es el desplazamiento absoluto de
 *   precios, porque el snapshot es de otro dia (el precio se movio ~24% entre
 *   el 4 y el 5 de diciembre de 2026). Sin recentrar, el libro quedaria a
 *   $42k mientras los trades llegan a $53k y el primer trade se comeria el
 *   libro entero: un artefacto, no una medicion. Anclar al ultimo precio del
 *   warm-up (y no a su VWAP) evita otro artefacto: el VWAP promedia 16
 *   minutos de mercado y el precio ya se habia movido ~$190 cuando empieza
 *   el replay.</li>
 *   <li><b>WARMUP:</b> se agregan los trades reales del warm-up por nivel de
 *   precio: niveles por debajo del ultimo precio del warm-up van a bids, por
 *   encima a asks, con la cantidad real negociada en ese nivel. Es un libro
 *   derivado, no observado: aproxima la profundidad con el flujo que si se
 *   observo.</li>
 * </ul>
 *
 * <p>Las ordenes sembradas llevan ids negativos (-1, -2, ...), un rango que
 * nunca choca con los ids de trade de Binance (positivos, ~6.9e9 en este
 * archivo). Asi un fill deja claro que el maker fue una orden sembrada.</p>
 */
public final class BookSeeder {

    private BookSeeder() {}

    public enum SeedMode { SNAPSHOT, WARMUP }

    /** Resultado de la siembra: cuantos niveles y cuanta cantidad quedaron en reposo, y el desplazamiento aplicado. */
    public record SeedResult(int bidLevels, int askLevels, long bidQtySat, long askQtySat,
                             long shiftCents, long seedMidCents, long warmupVwapCents) {}

    /** Siembra desde el snapshot real de Binance, recentrado al ultimo precio del warm-up. */
    public static SeedResult seedFromSnapshot(OrderBook book, DepthSnapshot snapshot,
                                              long anchorCents, long warmupVwapCents) {
        long shift = anchorCents - snapshot.midCents();
        long seedId = -1;
        for (DepthSnapshot.Level level : snapshot.bids()) {
            long price = level.priceCents() + shift;
            if (price <= 0) {
                continue;
            }
            book.submit(new Order(seedId--, Side.BID, OrderType.LIMIT, price, level.qtySat(), book.nextSequence()));
        }
        for (DepthSnapshot.Level level : snapshot.asks()) {
            long price = level.priceCents() + shift;
            if (price <= 0) {
                continue;
            }
            book.submit(new Order(seedId--, Side.ASK, OrderType.LIMIT, price, level.qtySat(), book.nextSequence()));
        }
        return new SeedResult(book.bidLevels(), book.askLevels(),
                book.restingQtySat(Side.BID), book.restingQtySat(Side.ASK), shift, anchorCents, warmupVwapCents);
    }

    /**
     * Siembra derivada del warm-up: agrega cantidad real negociada por nivel de precio.
     * Niveles <= ultimo precio del warm-up -> bids; niveles > ultimo precio -> asks.
     */
    public static SeedResult seedFromWarmup(OrderBook book, List<BinanceTrade> warmup,
                                            long anchorCents, long warmupVwapCents) {
        Map<Long, Long> bidQty = new HashMap<>();
        Map<Long, Long> askQty = new HashMap<>();
        for (BinanceTrade t : warmup) {
            if (t.priceCents() <= anchorCents) {
                bidQty.merge(t.priceCents(), t.qtySat(), Long::sum);
            } else {
                askQty.merge(t.priceCents(), t.qtySat(), Long::sum);
            }
        }
        long seedId = -1;
        for (Map.Entry<Long, Long> e : bidQty.entrySet()) {
            book.submit(new Order(seedId--, Side.BID, OrderType.LIMIT, e.getKey(), e.getValue(), book.nextSequence()));
        }
        for (Map.Entry<Long, Long> e : askQty.entrySet()) {
            book.submit(new Order(seedId--, Side.ASK, OrderType.LIMIT, e.getKey(), e.getValue(), book.nextSequence()));
        }
        return new SeedResult(book.bidLevels(), book.askLevels(),
                book.restingQtySat(Side.BID), book.restingQtySat(Side.ASK), 0, anchorCents, warmupVwapCents);
    }

    /** Mid del warm-up como VWAP de los trades de calentamiento, en centavos. */
    public static long warmupMidCents(List<BinanceTrade> warmup) {
        long qtyTotal = 0;
        long notionalCents = 0;
        for (BinanceTrade t : warmup) {
            qtyTotal += t.qtySat();
            notionalCents += t.quoteQtyCents();
        }
        if (qtyTotal == 0) {
            throw new IllegalArgumentException("warm-up vacio");
        }
        // VWAP en centavos = notional(centavos) / qty(BTC); qty en satoshis -> /1e8.
        return notionalCents * 100_000_000L / qtyTotal;
    }
}

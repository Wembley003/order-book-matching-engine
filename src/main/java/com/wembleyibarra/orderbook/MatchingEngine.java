package com.wembleyibarra.orderbook;

import java.util.List;

/**
 * El motor: envuelve el libro y cronometra cada match.
 *
 * <p>La latencia se mide con `System.nanoTime()` alrededor del `submit`, sin
 * contar la lectura del CSV ni la escritura de resultados: lo que se mide es
 * el matching puro, el tiempo que tarda el motor en decidir contra que
 * ordenes se casa una orden entrante. Es el analogo a medir el tiempo de vuelo
 * de una particula entre dos detectores, no el tiempo total del experimento.</p>
 */
public final class MatchingEngine {

    private final OrderBook book = new OrderBook();

    public OrderBook book() { return book; }

    /** Resultado de someter una orden: fills, cantidad no casada y latencia del match en nanosegundos. */
    public record MatchOutcome(List<Fill> fills, long unfilledSat, long latencyNanos) {}

    public MatchOutcome submit(Order order) {
        long start = System.nanoTime();
        List<Fill> fills = book.submit(order);
        long latency = System.nanoTime() - start;
        return new MatchOutcome(fills, order.remainingSat(), latency);
    }

    public boolean cancel(long orderId) {
        return book.cancel(orderId);
    }
}

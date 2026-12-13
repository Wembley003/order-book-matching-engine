package com.wembleyibarra.orderbook;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * El libro de ordenes.
 *
 * <p>La prioridad precio-tiempo es un potencial que ordena el flujo: cada orden
 * cae en un nivel de precio, y dentro del nivel la cola es FIFO, primero en
 * llegar, primero en salir. Es el mismo principio que una pila de particulas
 * ordenadas por energia: el mejor precio es el estado de minima energia y el
 * mercado lo vacia antes de tocar el siguiente nivel. Los bids se ordenan de
 * mayor a menor precio, los asks de menor a mayor; el mejor bid y el mejor ask
 * son las dos caras del spread, y su punto medio es el precio de referencia
 * contra el que se mide el slippage.</p>
 *
 * <p>Implementacion: un TreeMap por lado (nivel de precio -> cola FIFO de
 * ordenes). El mejor nivel es siempre `firstKey()`: O(log n) para insertar y
 * O(1) para mirar el mejor precio. Las cancelaciones se resuelven por id con
 * un indice aparte.</p>
 */
public final class OrderBook {

    private final TreeMap<Long, ArrayDeque<Order>> bids =
            new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();
    private final Map<Long, Order> byId = new HashMap<>();

    private long sequence = 0;

    /** Secuencia monotona de llegada. Es el reloj del libro: decide el orden dentro de cada nivel. */
    public long nextSequence() {
        return ++sequence;
    }

    /**
     * Somete una orden. Una LIMIT que cruza el spread se casa primero y solo el
     * resto descansa en el libro; una MARKET se casa o muere: lo que no encuentra
     * contraparte se descarta, nunca descansa.
     *
     * @return los fills producidos, en orden de ejecucion.
     */
    public List<Fill> submit(Order order) {
        List<Fill> fills = new ArrayList<>();
        match(order, fills);
        if (order.type() == OrderType.LIMIT && !order.isFilled()) {
            rest(order);
        }
        return fills;
    }

    /**
     * El nucleo del matching. La orden taker camina por el lado contrario
     * nivel a nivel, del mejor precio al peor, y dentro de cada nivel se come
     * las ordenes maker en orden de llegada. Una LIMIT se detiene en cuanto el
     * siguiente nivel ya no cruza su precio; una MARKET no se detiene hasta
     * quedarse sin cantidad o sin libro.
     */
    private void match(Order taker, List<Fill> fills) {
        TreeMap<Long, ArrayDeque<Order>> opposite =
                taker.side() == Side.BID ? asks : bids;
        while (!taker.isFilled() && !opposite.isEmpty()) {
            long bestPrice = opposite.firstKey();
            if (taker.type() == OrderType.LIMIT && !crosses(taker, bestPrice)) {
                break;
            }
            ArrayDeque<Order> level = opposite.get(bestPrice);
            while (!taker.isFilled() && !level.isEmpty()) {
                Order maker = level.peekFirst();
                long qty = Math.min(taker.remainingSat(), maker.remainingSat());
                taker.consume(qty);
                maker.consume(qty);
                fills.add(new Fill(taker.id(), maker.id(), bestPrice, qty, -1));
                if (maker.isFilled()) {
                    level.pollFirst();
                    byId.remove(maker.id());
                }
            }
            if (level.isEmpty()) {
                opposite.remove(bestPrice);
            }
        }
    }

    /** Una LIMIT BID cruza un ask si su precio >= ask; una LIMIT ASK cruza un bid si su precio <= bid. */
    private static boolean crosses(Order taker, long oppositeBestPrice) {
        return taker.side() == Side.BID
                ? taker.priceCents() >= oppositeBestPrice
                : taker.priceCents() <= oppositeBestPrice;
    }

    /** Deja descansar una orden LIMIT en su nivel de precio, al final de la cola. */
    private void rest(Order order) {
        TreeMap<Long, ArrayDeque<Order>> own = order.side() == Side.BID ? bids : asks;
        own.computeIfAbsent(order.priceCents(), k -> new ArrayDeque<>()).addLast(order);
        byId.put(order.id(), order);
    }

    /** Cancela una orden en reposo por id. Devuelve true si existia y se quito. */
    public boolean cancel(long orderId) {
        Order order = byId.remove(orderId);
        if (order == null) {
            return false;
        }
        TreeMap<Long, ArrayDeque<Order>> own = order.side() == Side.BID ? bids : asks;
        ArrayDeque<Order> level = own.get(order.priceCents());
        if (level != null) {
            level.remove(order);
            if (level.isEmpty()) {
                own.remove(order.priceCents());
            }
        }
        return true;
    }

    public Long bestBid() { return bids.isEmpty() ? null : bids.firstKey(); }
    public Long bestAsk() { return asks.isEmpty() ? null : asks.firstKey(); }

    /** Mid-price en centavos, o null si un lado esta vacio. */
    public Long midPriceCents() {
        Long bid = bestBid();
        Long ask = bestAsk();
        if (bid == null || ask == null) {
            return null;
        }
        return (bid + ask) / 2;
    }

    /** Spread en puntos basicos sobre el mid, o null si un lado esta vacio. */
    public Double spreadBps() {
        Long bid = bestBid();
        Long ask = bestAsk();
        if (bid == null || ask == null) {
            return null;
        }
        long mid = (bid + ask) / 2;
        return (ask - bid) * 10_000.0 / mid;
    }

    /** Cantidad total en reposo en un lado, en satoshis. */
    public long restingQtySat(Side side) {
        TreeMap<Long, ArrayDeque<Order>> book = side == Side.BID ? bids : asks;
        long total = 0;
        for (ArrayDeque<Order> level : book.values()) {
            for (Order o : level) {
                total += o.remainingSat();
            }
        }
        return total;
    }

    public int bidLevels() { return bids.size(); }
    public int askLevels() { return asks.size(); }
    public int restingOrders() { return byId.size(); }

    /** Foto del libro: lista de (lado, precio, cantidad) ordenada de mejor a peor precio por lado. */
    public List<String[]> snapshotRows() {
        List<String[]> rows = new ArrayList<>();
        for (Map.Entry<Long, ArrayDeque<Order>> e : bids.entrySet()) {
            long qty = e.getValue().stream().mapToLong(Order::remainingSat).sum();
            rows.add(new String[]{"BID", Order.centsToPrice(e.getKey()), Order.satToQty(qty)});
        }
        for (Map.Entry<Long, ArrayDeque<Order>> e : asks.entrySet()) {
            long qty = e.getValue().stream().mapToLong(Order::remainingSat).sum();
            rows.add(new String[]{"ASK", Order.centsToPrice(e.getKey()), Order.satToQty(qty)});
        }
        return rows;
    }
}

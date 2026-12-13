package com.wembleyibarra.orderbook;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * El matching, verificado propiedad por propiedad.
 *
 * <p>Estas pruebas no usan datos de mercado: construyen libros a mano con
 * ordenes explicitas. Lo que se verifica aqui es la fisica del motor — que el
 * mejor precio manda, que dentro de un precio manda la llegada, que un fill
 * parcial deja resto y que cancelar quita de verdad — no el mercado.</p>
 */
class OrderBookTest {

    private static Order limit(long id, Side side, long priceCents, long qtySat, OrderBook book) {
        return new Order(id, side, OrderType.LIMIT, priceCents, qtySat, book.nextSequence());
    }

    private static Order market(long id, Side side, long qtySat, OrderBook book) {
        return new Order(id, side, OrderType.MARKET, 0, qtySat, book.nextSequence());
    }

    @Test
    void pricePriority_bestPriceFillsFirst() {
        OrderBook book = new OrderBook();
        // Tres asks a precios distintos: el mercado tiene que comerse el barato antes que el caro.
        book.submit(limit(1, Side.ASK, 100_00, 10, book));
        book.submit(limit(2, Side.ASK, 99_00, 10, book));
        book.submit(limit(3, Side.ASK, 101_00, 10, book));

        List<Fill> fills = book.submit(market(4, Side.BID, 10, book));

        assertEquals(1, fills.size());
        assertEquals(99_00, fills.get(0).priceCents(), "el mejor precio (el mas bajo en asks) manda");
        assertEquals(2, fills.get(0).makerOrderId());
    }

    @Test
    void timePriority_firstInLevelFillsFirst() {
        OrderBook book = new OrderBook();
        // Mismo precio, distinta llegada: la primera en la cola se casa primero, entera.
        book.submit(limit(1, Side.ASK, 100_00, 6, book));
        book.submit(limit(2, Side.ASK, 100_00, 6, book));

        List<Fill> fills = book.submit(market(3, Side.BID, 8, book));

        assertEquals(2, fills.size());
        assertEquals(1, fills.get(0).makerOrderId(), "la primera en llegar se casa primero");
        assertEquals(6, fills.get(0).quantitySat());
        assertEquals(2, fills.get(1).makerOrderId(), "el resto va a la segunda");
        assertEquals(2, fills.get(1).quantitySat());
    }

    @Test
    void partialFills_makerKeepsRemainderAndTakerRests() {
        OrderBook book = new OrderBook();
        // Ask de 10, bid LIMIT de 25 al mismo precio: se casan 10 y el bid descansa con 15.
        book.submit(limit(1, Side.ASK, 100_00, 10, book));
        List<Fill> fills = book.submit(limit(2, Side.BID, 100_00, 25, book));

        assertEquals(1, fills.size());
        assertEquals(10, fills.get(0).quantitySat());
        assertEquals(100_00, book.bestBid(), "el resto del bid LIMIT descansa en el libro");
        assertEquals(15, book.restingQtySat(Side.BID));
        assertNull(book.bestAsk(), "el ask se consumio entero");
    }

    @Test
    void limitDoesNotCross_badPriceRests() {
        OrderBook book = new OrderBook();
        book.submit(limit(1, Side.ASK, 100_00, 10, book));
        // Bid a 99: no cruza el ask de 100, asi que descansa sin fills.
        List<Fill> fills = book.submit(limit(2, Side.BID, 99_00, 5, book));

        assertTrue(fills.isEmpty());
        assertEquals(99_00, book.bestBid());
        assertEquals(100_00, book.bestAsk());
    }

    @Test
    void cancel_removesRestingOrder() {
        OrderBook book = new OrderBook();
        book.submit(limit(1, Side.BID, 100_00, 10, book));
        book.submit(limit(2, Side.BID, 99_00, 10, book));

        assertTrue(book.cancel(1));
        assertFalse(book.cancel(1), "cancelar dos veces no debe mentir que quito algo");
        assertFalse(book.cancel(999), "cancelar un id inexistente devuelve false");
        assertEquals(99_00, book.bestBid(), "el mejor bid pasa a ser el segundo");
        assertEquals(10, book.restingQtySat(Side.BID));
    }

    @Test
    void marketAgainstEmptyBook_fillsNothing() {
        OrderBook book = new OrderBook();
        List<Fill> fills = book.submit(market(1, Side.BID, 10, book));
        assertTrue(fills.isEmpty(), "contra un libro vacio no hay nada que casar");
        assertNull(book.bestBid());
        assertNull(book.bestAsk());
        assertNull(book.midPriceCents());
    }

    @Test
    void marketAgainstThinBook_partialFillOnly() {
        OrderBook book = new OrderBook();
        book.submit(limit(1, Side.ASK, 100_00, 4, book));
        // MARKET de 10 contra 4 en reposo: se casa 4 y el resto muere, no descansa.
        List<Fill> fills = book.submit(market(2, Side.BID, 10, book));
        assertEquals(1, fills.size());
        assertEquals(4, fills.get(0).quantitySat());
        assertNull(book.bestAsk(), "el libro quedo vacio");
        assertEquals(0, book.restingQtySat(Side.BID), "el resto de una MARKET no descansa");
    }

    @Test
    void spreadAndMid_fromBestLevels() {
        OrderBook book = new OrderBook();
        book.submit(limit(1, Side.BID, 100_00, 10, book));
        book.submit(limit(2, Side.ASK, 102_00, 10, book));
        assertEquals(101_00, book.midPriceCents());
        assertEquals(200.0 * 10_000 / 10100, book.spreadBps(), 1e-9, "spread 2 USD sobre mid 101 = ~198.02 bps");
    }

    @Test
    void fillPriceIsMakerPrice() {
        OrderBook book = new OrderBook();
        book.submit(limit(1, Side.ASK, 100_00, 10, book));
        // LIMIT BID a 105 que cruza: el fill se registra a 100, el precio del maker.
        List<Fill> fills = book.submit(limit(2, Side.BID, 105_00, 10, book));
        assertEquals(100_00, fills.get(0).priceCents());
    }
}

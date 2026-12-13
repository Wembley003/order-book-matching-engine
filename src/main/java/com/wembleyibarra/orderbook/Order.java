package com.wembleyibarra.orderbook;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Una orden del libro.
 *
 * <p>Todo se guarda en enteros exactos, sin punto flotante: el precio en centavos de
 * dolar (x100) y la cantidad en satoshis (x1e8). Es la misma idea que medir longitudes
 * en nanometros en vez de en metros con decimales: si el matching depende de comparar
 * precios, la comparacion tiene que ser exacta, no "casi igual". Un double que
 * representa 52853.16 como 52853.159999999997 rompe la igualdad de niveles y el
 * libro se fragmenta en niveles fantasma. Con enteros, dos ordenes al mismo precio
 * caen en el mismo nivel siempre.</p>
 */
public final class Order {

    private final long id;
    private final Side side;
    private final OrderType type;
    /** Precio limite en centavos de USD. Para MARKET es 0: no tiene precio, tiene prisa. */
    private final long priceCents;
    /** Cantidad original en satoshis (1 BTC = 100_000_000 sat). */
    private final long quantitySat;
    /** Cantidad que queda por casar. Solo esto se mueve durante el matching. */
    private long remainingSat;
    /** Contador monotono de llegada: el tiempo manda dentro de cada nivel de precio. */
    private final long sequence;

    public Order(long id, Side side, OrderType type, long priceCents, long quantitySat, long sequence) {
        if (quantitySat <= 0) {
            throw new IllegalArgumentException("cantidad debe ser > 0, fue " + quantitySat);
        }
        if (type == OrderType.LIMIT && priceCents <= 0) {
            throw new IllegalArgumentException("una LIMIT necesita precio > 0");
        }
        this.id = id;
        this.side = side;
        this.type = type;
        this.priceCents = priceCents;
        this.quantitySat = quantitySat;
        this.remainingSat = quantitySat;
        this.sequence = sequence;
    }

    public long id() { return id; }
    public Side side() { return side; }
    public OrderType type() { return type; }
    public long priceCents() { return priceCents; }
    public long quantitySat() { return quantitySat; }
    public long remainingSat() { return remainingSat; }
    public long sequence() { return sequence; }

    public boolean isFilled() { return remainingSat == 0; }

    /** Come `qty` satoshis de esta orden. Devuelve lo efectivamente comido. */
    public long consume(long qty) {
        long taken = Math.min(qty, remainingSat);
        remainingSat -= taken;
        return taken;
    }

    /** "52853.16" -> 5285316 centavos. Exacto: BigDecimal, sin pasar por double. */
    public static long priceToCents(String price) {
        return new BigDecimal(price).multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    /**
     * Como {@link #priceToCents} pero redondeando al centavo mas cercano.
     * Solo para `quoteQty` de Binance: el nocional viene con fracciones de
     * centavo (9218.11963560 USD) y no es un numero entero de centavos.
     * El error es menor de medio centavo por trade.
     */
    public static long priceToCentsRounded(String price) {
        return new BigDecimal(price).multiply(BigDecimal.valueOf(100))
                .setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /** "0.17441000" -> 17441000 satoshis. Exacto por la misma razon. */
    public static long qtyToSat(String qty) {
        return new BigDecimal(qty).multiply(BigDecimal.valueOf(100_000_000L))
                .setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }

    /** Centavos -> dolares con dos decimales, para los CSV de salida. */
    public static String centsToPrice(long cents) {
        return BigDecimal.valueOf(cents).movePointLeft(2).toPlainString();
    }

    /** Satoshis -> BTC con ocho decimales, para los CSV de salida. */
    public static String satToQty(long sat) {
        return BigDecimal.valueOf(sat).movePointLeft(8).toPlainString();
    }

    @Override
    public String toString() {
        return "Order{id=" + id + ", side=" + side + ", type=" + type
                + ", price=" + centsToPrice(priceCents) + ", remaining=" + satToQty(remainingSat) + "}";
    }
}

package com.wembleyibarra.orderbook;

/**
 * Un fill: el registro atomico de que dos ordenes se encontraron.
 *
 * <p>El precio del fill es siempre el del maker, el que estaba descansando en el
 * libro. Es la regla de los mercados reales: el que pone la orden limite fija el
 * precio, el taker lo acepta. Si el fill se registrara al precio del taker, el
 * VWAP ejecutado mentiria.</p>
 */
public record Fill(
        long takerOrderId,
        long makerOrderId,
        /** Precio de ejecucion en centavos de USD (= precio del maker). */
        long priceCents,
        /** Cantidad casada en satoshis. */
        long quantitySat,
        /** Numero de trade de Binance que origino la orden taker, -1 si no viene de replay. */
        long binanceTradeId) {

    /** Valor nocional del fill en centavos de USD: precio x cantidad. */
    public long notionalCents() {
        // priceCents es USD x100 por BTC; quantitySat es BTC x1e8.
        // notional en centavos = priceCents * quantitySat / 1e8.
        return priceCents * quantitySat / 100_000_000L;
    }
}

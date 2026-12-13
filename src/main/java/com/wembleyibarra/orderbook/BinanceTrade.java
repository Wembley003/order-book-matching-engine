package com.wembleyibarra.orderbook;

/**
 * Un trade real de Binance, tal como viene en el CSV de data.binance.vision.
 *
 * <p>Formato del archivo (sin cabecera, 7 columnas):
 * {@code id,price,qty,quoteQty,time,isBuyerMaker,isBestMatch}
 * El tiempo viene en microsegundos desde epoch. `isBuyerMaker` dice quien
 * puso la orden que descansaba: si es false, el comprador fue el taker (la
 * orden que llego y se comio el ask); si es true, el vendedor fue el taker.
 * Esa bandera es lo que convierte un registro historico en flujo taker: cada
 * trade real se traduce en una orden MARKET del lado del taker, con su
 * cantidad real.</p>
 */
public record BinanceTrade(
        long id,
        long priceCents,
        long qtySat,
        /** Valor nocional en centavos de USD (columna quoteQty del CSV). */
        long quoteQtyCents,
        /** Microsegundos desde epoch (UTC). */
        long timeMicros,
        boolean buyerMaker,
        boolean bestMatch) {

    /** El lado taker del trade: el agresor. BuyerMaker=false -> el taker compro (BID). */
    public Side takerSide() {
        return buyerMaker ? Side.ASK : Side.BID;
    }

    public static BinanceTrade parse(String csvLine) {
        String[] f = csvLine.split(",", -1);
        if (f.length != 7) {
            throw new IllegalArgumentException("linea de trade con " + f.length + " campos (se esperaban 7): " + csvLine);
        }
        return new BinanceTrade(
                Long.parseLong(f[0]),
                Order.priceToCents(f[1]),
                Order.qtyToSat(f[2]),
                Order.priceToCentsRounded(f[3]),
                Long.parseLong(f[4]),
                Boolean.parseBoolean(f[5]),
                Boolean.parseBoolean(f[6]));
    }
}

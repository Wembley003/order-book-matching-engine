package com.wembleyibarra.orderbook;

/** Tipo de orden. LIMIT descansa en el libro si no cruza; MARKET se come lo que haya o muere. */
public enum OrderType {
    LIMIT,
    MARKET
}

package com.wembleyibarra.orderbook;

/** Lado de una orden. Sin ambiguedad: BID compra, ASK vende. */
public enum Side {
    BID,
    ASK;

    /** El lado contrario: el que una orden taker tiene que comerse para casarse. */
    public Side opposite() {
        return this == BID ? ASK : BID;
    }
}

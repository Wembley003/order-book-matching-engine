package com.wembleyibarra.orderbook;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Metricas del replay.
 *
 * <p>Cada metrica responde a una pregunta fisica del mercado:</p>
 * <ul>
 *   <li><b>Latencia p50/p95/p99:</b> cuanto tarda el motor en casar una orden.
 *   En un motor real esto decide si llegas al precio o llegas tarde.</li>
 *   <li><b>Tasa de fills:</b> que fraccion del flujo taker encontro contraparte.
 *   Un libro que se vacia es un mercado que deja de existir.</li>
 *   <li><b>Slippage vs mid:</b> cuanto paga el taker por cruzar el spread y
 *   caminar el libro, en puntos basicos sobre el mid previo al trade.</li>
 *   <li><b>Spread:</b> el coste minimo de cruzar el mercado, muestreado en
 *   cada llegada.</li>
 *   <li><b>VWAP ejecutado vs VWAP de mercado:</b> si el motor casa a precios
 *   distintos de los que Binance registro, algo esta mal: el VWAP ejecutado
 *   debe seguir al VWAP de mercado dentro del slippage.</li>
 * </ul>
 */
public final class Metrics {

    private final List<Long> latenciesNanos = new ArrayList<>();
    private long tradesSubmitted = 0;
    private long tradesFullyFilled = 0;
    private long tradesPartiallyFilled = 0;
    private long tradesUnfilled = 0;
    private long submittedQtySat = 0;
    private long filledQtySat = 0;
    private long fillsCount = 0;
    /** Suma de slippage ponderado por cantidad (bps x satoshis), para el promedio ponderado. */
    private double slippageBpsWeightedSum = 0.0;
    private long slippageQtySat = 0;
    private double spreadBpsSum = 0.0;
    private long spreadSamples = 0;
    /** VWAP de mercado: nocional acumulado de los trades reales, en micro-dolares (1 USD = 1e6).
     *  Micro-dolares y no centavos: un fill de 1 satoshi a $53k vale 0.05 centavos y
     *  se perderia con division entera en centavos; en micro-dolares vale 530 y sobrevive.
     *  Y el acumulado cabe en un long: ~8e13 para todo el replay, lejos del limite 9.2e18. */
    private long marketNotionalMicro = 0;
    private long marketQtySat = 0;
    /** VWAP ejecutado: nocional acumulado de los fills, en micro-dolares. */
    private long execNotionalMicro = 0;

    public void recordTrade(long submittedSat, long filledSat, long latencyNanos,
                            Double slippageBps, Double spreadBps,
                            long tradePriceCents, long tradeQtySat) {
        tradesSubmitted++;
        submittedQtySat += submittedSat;
        filledQtySat += filledSat;
        latenciesNanos.add(latencyNanos);
        if (filledSat == 0) {
            tradesUnfilled++;
        } else if (filledSat < submittedSat) {
            tradesPartiallyFilled++;
        } else {
            tradesFullyFilled++;
        }
        if (slippageBps != null && filledSat > 0) {
            slippageBpsWeightedSum += slippageBps * filledSat;
            slippageQtySat += filledSat;
        }
        if (spreadBps != null) {
            spreadBpsSum += spreadBps;
            spreadSamples++;
        }
        // Nocional en micro-dolares: precio(centavos) x cantidad(sat) / 1e4.
        marketNotionalMicro += tradePriceCents * tradeQtySat / 10_000L;
        marketQtySat += tradeQtySat;
    }

    public void recordFill(Fill fill) {
        fillsCount++;
        execNotionalMicro += fill.priceCents() * fill.quantitySat() / 10_000L;
    }

    private static double percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return Double.NaN;
        }
        int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        idx = Math.max(0, Math.min(idx, sorted.size() - 1));
        return sorted.get(idx);
    }

    public double latencyP50Nanos() {
        List<Long> s = new ArrayList<>(latenciesNanos);
        Collections.sort(s);
        return percentile(s, 50);
    }

    public double latencyP95Nanos() {
        List<Long> s = new ArrayList<>(latenciesNanos);
        Collections.sort(s);
        return percentile(s, 95);
    }

    public double latencyP99Nanos() {
        List<Long> s = new ArrayList<>(latenciesNanos);
        Collections.sort(s);
        return percentile(s, 99);
    }

    /** Fraccion de la cantidad taker que encontro contraparte (0..1). */
    public double fillRate() {
        return submittedQtySat == 0 ? Double.NaN : (double) filledQtySat / submittedQtySat;
    }

    /** Slippage medio ponderado por cantidad, en puntos basicos. Positivo = coste para el taker. */
    public double avgSlippageBps() {
        return slippageQtySat == 0 ? Double.NaN : slippageBpsWeightedSum / slippageQtySat;
    }

    public double avgSpreadBps() {
        return spreadSamples == 0 ? Double.NaN : spreadBpsSum / spreadSamples;
    }

    /** VWAP de los trades reales replayados, en centavos. */
    public double marketVwapCents() {
        return marketQtySat == 0 ? Double.NaN : (double) marketNotionalMicro * 10_000.0 / marketQtySat;
    }

    /** VWAP de los fills del motor, en centavos. */
    public double execVwapCents() {
        return filledQtySat == 0 ? Double.NaN : (double) execNotionalMicro * 10_000.0 / filledQtySat;
    }

    public long tradesSubmitted() { return tradesSubmitted; }
    public long tradesFullyFilled() { return tradesFullyFilled; }
    public long tradesPartiallyFilled() { return tradesPartiallyFilled; }
    public long tradesUnfilled() { return tradesUnfilled; }
    public long submittedQtySat() { return submittedQtySat; }
    public long filledQtySat() { return filledQtySat; }
    public long fillsCount() { return fillsCount; }
    public long marketQtySat() { return marketQtySat; }
}

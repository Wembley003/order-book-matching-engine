# Informe de validación — order-book-matching-engine

Fecha: 5 dic 2026. Proyecto P6 del portafolio (Wembley003). Solo construcción local; nada publicado en GitHub.

## 1. Fuentes de datos reales

| Dato | Fuente | Verificación |
|---|---|---|
| Trades BTC/USDT, día completo 4 dic 2026 | `https://data.binance.vision/data/spot/daily/trades/BTCUSDT/BTCUSDT-trades-2026-12-04.zip` | ZIP 108,876,319 bytes; CSV interno `BTCUSDT-trades-2026-12-04.csv`, 1,074,403,050 bytes; **14,141,335 líneas** contadas. Primer trade id 6,958,886,160 a $52,853.16 (00:00:00.061493 UTC); último id 6,973,027,494 a $45,500.00 (23:59:59.959723 UTC). Rango del día: $42,000.00–$53,637.54. Día de caída fuerte: -13.9% de apertura a cierre. |
| Slice replayado (400,000 trades) | Primeras 400,000 líneas del CSV anterior | `wc -l` = 400,000. Ids consecutivos 6,958,886,160–6,959,286,159 (verificado en prueba `sliceHas400kRealTrades`, que comprueba la consecutividad de los 400,000 ids). Ventana 00:00:00–00:43:24 UTC. Warm-up: trades 1–100,000 (00:00:00–00:15:52, 974.43 BTC, $51.49 M). Replay: trades 100,001–400,000 (00:15:52–00:43:24, 1,535.97 BTC, $81.46 M). El slice es el 2.83% del día: recorte documentado por tamaño (el día completo son 1,074 MB). |
| Snapshot de profundidad | `https://data-api.binance.vision/api/v3/depth?symbol=BTCUSDT&limit=1000`, descargado 5 dic 2026 ~16:27 UTC | `lastUpdateId` 104,608,728,582; 1,000 niveles bid + 1,000 ask; best bid $42,442.64 / best ask $42,442.65 (spread $0.01); profundidad total 213.74 BTC bid / 194.69 BTC ask; rango $41,958.21–$42,929.51. Verificado en prueba `depthSnapshotLoadsAndIsSane`. |

**Accesos que fallaron (reportado, no oculto).** `https://api.binance.com/api/v3/depth` y `/api/v3/trades` devuelven `{"code": 0, "msg": "Service unavailable from a restricted location..."}` (geo-bloqueo desde esta VM). `https://data.binance.vision/data/spot/daily/bookDepth/BTCUSDT/...` no existe (`NoSuchKey`): Binance Vision no publica profundidad histórica diaria. Por eso el snapshot usado es el de `data-api.binance.vision` (el espejo público de market data, que sí responde) y es del 5 dic, no del 4. Alternativa que funcionó y se usó: `https://api.binance.us/api/v3/depth` también responde, pero es el libro de Binance US, no el global; se prefirió el espejo de Binance Vision.

## 2. Reconciliación

### Replay con siembra snapshot (`outputs/replay-snapshot/`)

| Concepto | Archivo Binance | Motor | Diferencia |
|---|---|---|---|
| Trades replayados | 300,000 (ids 6,958,986,160–6,959,286,159) | 300,000 | 0 |
| Cantidad taker | 1,535.97044 BTC | 1,535.97044 BTC | 0 |
| Nocional taker | $81,459,100 aprox. (suma de quoteQty del slice) | mismo (VWAP mercado $53,034.32) | 0 |
| Fills producidos | — | 65,047 | — |
| Cantidad casada | — | 408.42951 BTC | = cantidad sembrada (213.74195 + 194.68756 = 408.42951 BTC). El libro se consumió íntegro. |
| `fills.csv` | — | 65,047 filas + cabecera; suma de qty = 408.42951 BTC | coincide con `metrics.txt` |
| Libro final | — | 0 niveles, 0 BTC | el libro quedó vacío |

### Replay con siembra warm-up (`outputs/replay-warmup/`)

| Concepto | Archivo Binance | Motor | Diferencia |
|---|---|---|---|
| Trades replayados | 300,000 | 300,000 | 0 |
| Cantidad taker | 1,535.97044 BTC | 1,535.97044 BTC | 0 |
| Fills producidos | — | 184,787 | — |
| Cantidad casada | — | 923.95070 BTC | de 974.42759 BTC sembrados; sobran 50.47689 BTC en 705 niveles ask (precios por encima del rango replayado, nunca tocados) |
| `fills.csv` | — | 184,787 filas + cabecera; suma de qty = 923.95070 BTC | coincide con `metrics.txt` |
| Libro final | — | 0 niveles bid; 705 niveles ask, 50.47689 BTC | coincide con sembrado − casado |

### Conteos de trades

- Snapshot: 63,048 llenos + 2 parciales + 236,950 sin fill = 300,000 ✓
- Warm-up: 172,514 llenos + 1 parcial + 127,485 sin fill = 300,000 ✓

### Determinismo

La prueba `replayIsDeterministic_sameInputSameFills` corre el replay dos veces sobre los mismos 2,000 trades y compara la lista completa de fills: idéntica. El matching no usa reloj ni azar; solo la latencia medida varía (y no forma parte de los fills).

## 3. Qué es real y qué es derivado

- **Real, sin tocar:** los 400,000 trades (precio, cantidad, lado taker, microsegundos), el snapshot de profundidad del 5 dic (niveles y cantidades).
- **Derivado / construido (documentado en README y en el código):**
  - El desplazamiento del snapshot: +$10,208.46 (+10,208.46 USD; shift 1,020,846 centavos) para centrar su mid en el último precio del warm-up ($52,651.10). La forma y las cantidades del libro son reales; los niveles absolutos están desplazados.
  - El libro de la siembra warm-up: niveles agregados de trades reales, no un libro observado.
  - El ancla de siembra: el último precio del warm-up ($52,651.10), no el VWAP ($52,841.85). Elegido a propósito tras detectar que anclar al VWAP dejaba el primer fill a ~$190 del precio real de mercado al inicio del replay.
  - Los ids de órdenes sembradas (-1, -2, …) y las órdenes MARKET del replay (una por trade real): son construcción del motor, no órdenes de Binance.
- **Redondeo:** `quoteQty` de Binance trae fracciones de centavo; se redondea al centavo más cercano (error < $0.005 por trade). Precios y cantidades de matching son exactos (enteros).

## 4. Limitaciones

1. **El libro no se repone.** En un mercado real entran órdenes límite nuevas continuamente. Aquí el libro es estático: se siembra una vez y solo se consume. Por eso la tasa de fills (26.59% / 60.15%) mide la profundidad sembrada, no la calidad de un motor en producción. El libro se vacía y el resto de trades queda sin fill.
2. **El snapshot es de otro día.** BTC cayó ~24% entre el 4 y el 5 de diciembre de 2026. El recentrado conserva la forma real del libro, pero la distribución de niveles de un día de caída no es la del día replayado.
3. **El slice cubre 43 minutos de un día.** 400,000 de 14,141,335 trades (2.83%). Los hallazgos valen para la ventana 00:00–00:43 UTC del 4 dic 2026; el resto del día (la caída a $42,000) no se replayó.
4. **La latencia es JVM local, sin red.** p50 60–80 ns, p99 741–811 ns: mide el matching puro en esta VM (1.5 CPU, 6 GB). No incluye red, serialización ni la cola de entrada de un exchange real.
5. **El taker es una MARKET sin límite de precio.** Cada trade real se traduce en una orden de mercado que acepta cualquier precio del libro. En la realidad, un taker con límite dejaría de casarse antes. Esto sobreestima ligeramente los fills en libros delgados.
6. **Sin comisiones ni tick size.** El motor casa al precio del maker sin comisiones; Binance cobra comisión y el tick de BTC/USDT es $0.01 (respetado en los datos, no impuesto por el motor).

## 5. Pruebas

15 pruebas JUnit 5, todas en verde (Maven Surefire, 5 dic 2026):

- `OrderBookTest` (9): prioridad de precio, prioridad de tiempo, fills parciales, límite que no cruza, cancelación (incl. doble cancelación e id inexistente), mercado contra libro vacío, mercado contra libro delgado, spread/mid, precio del fill = precio del maker.
- `BinanceDataTest` (6): slice de 400,000 trades con ids consecutivos, parseo exacto del primer trade, snapshot real sano (1,000 niveles por lado, spread $0.01), VWAP del warm-up en rango, determinismo del replay (dos corridas, fills idénticos), recentrado del snapshot al último precio del warm-up.

## 6. Qué falta (para Wembley)

1. **Crear el repo vacío en GitHub** (`Wembley003/order-book-matching-engine`, público) y subir este directorio. Nada se publicó desde aquí.
2. Opcional, si quiere ampliarlo: replay del día completo (14.1 M de trades, ~1 GB) con reposición del libro a partir de los propios trades, o un segundo día (p. ej. el 5 dic 2026, cuando se publique) para comparar la caída.

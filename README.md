# order-book-matching-engine

Motor de matching con prioridad precio-tiempo, replayado contra trades reales de Binance (BTC/USDT).

## El problema

¿Cómo casa órdenes un motor de matching con prioridad precio-tiempo, con qué latencia y con qué calidad de ejecución, sobre trades reales?

Un libro de órdenes es el corazón de cualquier mercado electrónico: las órdenes límite descansan en niveles de precio, y cada orden que llega se casa contra el mejor precio disponible, respetando el orden de llegada dentro de cada nivel. Este proyecto construye ese motor en Java y lo pone a prueba contra el flujo real de Binance, midiendo latencia, tasa de fills, slippage y spread — no contra datos inventados.

## Herramientas

- **Protagonista: Java 17** (Temurin, `~/workspace/jdk17`). El matching usa enteros exactos — precio en centavos, cantidad en satoshis — porque comparar precios con `double` fragmenta los niveles del libro.
- **Anexos:** JUnit 5 (15 pruebas) + exportación CSV (`fills.csv`, `book-final.csv`, `metrics.txt`).
- **Build:** Maven Wrapper (`./mvnw`, Maven 3.10.2) en modo offline contra el repo local `~/.m2/repository`. El jar se empaqueta con `build-jar.sh` (la herramienta `jar` del JDK) porque `maven-jar-plugin` no está en el repo local y Maven Central no es alcanzable desde esta VM.

## Datos reales

| Fuente | Contenido |
|---|---|
| `data/BTCUSDT-trades-2026-12-04.zip` (108.9 MB) | Día completo del 4 dic 2026: **14,141,335 trades** reales de BTC/USDT. Descargado de `https://data.binance.vision/data/spot/daily/trades/BTCUSDT/BTCUSDT-trades-2026-12-04.zip` |
| `data/BTCUSDT-trades-2026-12-04-slice400k.csv` (30.3 MB) | Slice replayado: los primeros **400,000 trades** del día (00:00:00–00:43:24 UTC). 100,000 de warm-up + 300,000 de replay. El día completo son 1,074 MB descomprimidos; el slice es el 2.83% del día, documentado como recorte. |
| `data/depth-snapshot-2026-12-05T1627Z.json` (64 KB) | Snapshot real de profundidad (1,000 niveles por lado, best bid $42,442.64 / best ask $42,442.65, spread $0.01). Descargado de `https://data-api.binance.vision/api/v3/depth?symbol=BTCUSDT&limit=1000` el 5 dic 2026 ~16:27 UTC. |

**Qué es real y qué es derivado.** Los trades son reales de Binance, sin tocar. El libro en reposo NO es un snapshot del 4 de diciembre: Binance Vision no publica profundidad histórica y `api.binance.com` está geo-bloqueado desde esta VM. Se siembra de dos formas, ambas documentadas:

- **`--seed snapshot` (por defecto):** el snapshot real del 5 dic, recentrado en bloque para que su mid coincida con el último precio del warm-up ($52,651.10). La forma del libro — separación entre niveles, cantidades por nivel, spread de $0.01 — es real de Binance; lo único construido es el desplazamiento absoluto de precios (+$10,208.46, porque BTC cayó ~24% entre el 4 y el 5 de diciembre). Sin recentrar, el libro quedaría a $42k y el primer trade se lo comería entero.
- **`--seed warmup`:** los 100,000 trades del warm-up agregados por nivel de precio (niveles ≤ último precio → bids, > último precio → asks, con la cantidad real negociada). Libro derivado, no observado.

Las órdenes sembradas llevan ids negativos (-1, -2, …) para distinguirlas de los trades reales. **Nunca se presentan órdenes generadas como si fueran reales.**

## Cómo correrlo

```bash
cd ~/workspace/order-book-matching-engine
export JAVA_HOME=~/workspace/jdk17
export TMPDIR=$PWD/.tmp   # /tmp es un tmpfs de 512 MB; no escribir temporales grandes ahi

# Pruebas (15, JUnit 5)
./mvnw -o -Dmaven.repo.local=/home/hatch/.m2/repository -Djava.io.tmpdir=$PWD/.tmp test

# Empaquetar el jar (corre las pruebas primero)
./build-jar.sh

# Replay con siembra desde el snapshot real (por defecto)
~/workspace/jdk17/bin/java -jar target/order-book-matching-engine-1.0.0.jar \
  --trades data/BTCUSDT-trades-2026-12-04-slice400k.csv \
  --warmup 100000 --seed snapshot \
  --depth data/depth-snapshot-2026-12-05T1627Z.json \
  --out outputs/replay-snapshot

# Replay con siembra derivada del warm-up
~/workspace/jdk17/bin/java -jar target/order-book-matching-engine-1.0.0.jar \
  --trades data/BTCUSDT-trades-2026-12-04-slice400k.csv \
  --warmup 100000 --seed warmup \
  --out outputs/replay-warmup
```

También se puede correr sin jar: `~/workspace/jdk17/bin/java -cp target/classes com.wembleyibarra.orderbook.Main --trades ...`

## Estructura

```
pom.xml                          # Java 17, JUnit 6.0.1 (test), plugins fijados a versiones del repo local
mvnw / .mvn/wrapper/             # Maven Wrapper 3.10.2 (copiado del proyecto credit-risk-scoring-api-java)
build-jar.sh                     # empaqueta el jar con la herramienta `jar` del JDK
src/main/java/com/wembleyibarra/orderbook/
  Order.java                     # orden: precio en centavos, cantidad en satoshis (enteros exactos)
  OrderBook.java                 # libro: TreeMap por lado + cola FIFO por nivel (precio-tiempo)
  MatchingEngine.java            # motor + cronometro de latencia por match (nanosegundos)
  Fill.java                      # fill: precio del maker, cantidad, trade de Binance que lo origino
  BinanceTrade.java              # parseo del CSV de trades (id, precio, qty, quoteQty, tiempo, isBuyerMaker)
  TradeCsvReader.java            # lectura en streaming del CSV
  DepthSnapshot.java             # carga del snapshot JSON de profundidad (parseo sin dependencias)
  BookSeeder.java                # siembra snapshot recentrado / warm-up agregado
  Metrics.java                   # latencias p50/p95/p99, fill rate, slippage, spread, VWAP
  ReplayRunner.java              # replay + escritura de fills.csv, book-final.csv, metrics.txt
  Main.java                      # CLI
src/test/java/com/wembleyibarra/orderbook/
  OrderBookTest.java             # 9 pruebas: prioridad precio/tiempo, parciales, cancel, libro vacio
  BinanceDataTest.java           # 6 pruebas: datos reales (slice 400k, snapshot, determinismo del replay)
data/                            # trades reales (zip dia completo + slice) y snapshot real
outputs/replay-snapshot/         # fills.csv, book-final.csv, metrics.txt (siembra snapshot)
outputs/replay-warmup/           # idem (siembra warm-up)
informe-validacion.md            # reconciliacion y limitaciones
```

## Hallazgos (cifras reales, 300,000 trades replayados, 00:15:52–00:43:24 UTC del 4 dic 2026)

El flujo taker sumó **1,535.97 BTC ($81.46 M)** en 300,000 trades. Precio en la ventana: $52,592.70–$53,506.52. VWAP de mercado: **$53,034.32**.

| Métrica | Siembra snapshot | Siembra warm-up |
|---|---|---|
| Libro sembrado | 1,000 + 1,000 niveles; 213.74 + 194.69 BTC | 1,899 + 11,100 niveles; 106.60 + 867.83 BTC |
| Fills | 65,047 | 184,787 |
| Cantidad casada | 408.43 BTC | 923.95 BTC |
| **Tasa de fills** | **26.59%** | **60.15%** |
| Trades llenos / parciales / sin fill | 63,048 / 2 / 236,950 | 172,514 / 1 / 127,485 |
| Latencia p50 / p95 / p99 | 60 / 391 / 811 ns | 80 / 330 / 741 ns |
| Slippage medio vs mid | 25.08 bps | 10.94 bps |
| Spread medio | 44.97 bps | 20.88 bps |
| VWAP ejecutado | $52,625.73 | $52,834.89 |
| Libro final | vacío (0 niveles) | 705 niveles ask, 50.48 BTC |

**Qué dicen los números.**

1. **El libro estático se agota.** Sin reposición, el flujo taker consume todo el libro sembrado: en modo snapshot los 408.43 BTC sembrados se casaron íntegros (la cantidad casada es exactamente la sembrada) y el libro quedó vacío; después de eso, 236,950 trades no encontraron contraparte. Un motor que no se alimenta muere: en un mercado real el libro se repone continuamente con órdenes nuevas.
2. **El VWAP ejecutado queda por debajo del VWAP de mercado** (-$408.59 snapshot, -$199.43 warm-up). No es un error: el mercado subió ~$445 durante la ventana y los precios en reposo son los del inicio — las órdenes maker son cotizaciones viejas que el mercado deja atrás. Es selección adversa en estado puro: el que descansa cobra el precio de ayer.
3. **La latencia es de decenas de nanosegundos en p50** (60–80 ns) y de 741–811 ns en p99. Es la latencia del matching puro en JVM (sin red, sin I/O), medida con `System.nanoTime()` alrededor de cada `submit`. El replay completo de 300,000 trades tarda ~2.5 s.
4. **El slippage y el spread crecen cuando el libro se vacía.** El spread medio (20.88–44.97 bps) es mucho mayor que el spread del snapshot real ($0.01 ≈ 0.002 bps): al consumirse los mejores niveles, el mejor bid y el mejor ask se alejan. El libro real es profundo y se repone; el nuestro no.
5. **Solo 1–2 fills parciales en 300,000 trades.** La mayoría de los trades son polvo (mediana ~0.0001 BTC): o se casan enteros contra el primer nivel o no encuentran nada. Los parciales son los dos trades que vaciaron el último nivel de cada lado.

## Limitaciones

Ver `informe-validacion.md`: el libro no se repone, el snapshot es de otro día (recentrado), el slice cubre 43 minutos de un día de 14.1 M de trades, y la latencia medida es JVM local sin red. Nada de esto se esconde: cada cifra lleva su origen.

## Licencia

Pendiente (el repo aún no existe en GitHub).

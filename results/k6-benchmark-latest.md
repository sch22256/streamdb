# StreamDB Benchmark (k6)

Mode: **bulk** · Wiederholungen: **5** · 2026-11-27T09:35:31.071Z

Werte = Mittelwert in ms (serverseitig gemessen). In Klammern: Faktor gegenüber PostgreSQL.

## Variante `plain` – 100 Filme

| Operation | postgres | embedded | referenced | Treffer |
|---|---:|---:|---:|---:|
| Insert (bulk) | 11.6 | 5.71 (0.5×) | **4.60 (0.4×)** | 100 |
| Find ohne Filter | **3.33** | 3.62 (1.1×) | 5.32 (1.6×) | 100 |
| Find mit Filter | 1.94 | **1.80 (0.9×)** | 2.35 (1.2×) | 4 |
| Find + Projektion | **0.57** | 1.68 (2.9×) | 1.71 (3.0×) | 4 |
| Find + Projektion + Sort | **0.98** | 1.86 (1.9×) | 1.87 (1.9×) | 4 |
| Aggregation $unwind (Top-Schauspieler) | 3.05 | 4.87 (1.6×) | **1.89 (0.6×)** | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **2.30** | 5.07 (2.2×) | 4.49 (2.0×) | 15 |
| Update mit Filter | 2.30 | 3.45 (1.5×) | **1.32 (0.6×)** | 22 |
| Update ohne Filter | 2.63 | 4.82 (1.8×) | **1.39 (0.5×)** | 100 |
| Update Schauspieler-Name | 1.86 | 1.45 (0.8×) | **0.70 (0.4×)** | 1 / 0 |
| Delete mit Filter | 3.31 | 2.35 (0.7×) | **1.57 (0.5×)** | 7 |

## Variante `plain` – 1 000 Filme

| Operation | postgres | embedded | referenced | Treffer |
|---|---:|---:|---:|---:|
| Insert (bulk) | 67.7 | 42.1 (0.6×) | **36.2 (0.5×)** | 1000 |
| Find ohne Filter | **7.87** | 11.0 (1.4×) | 31.7 (4.0×) | 1000 |
| Find mit Filter | 2.98 | **1.80 (0.6×)** | 2.64 (0.9×) | 43 |
| Find + Projektion | **0.79** | 3.01 (3.8×) | 1.10 (1.4×) | 43 |
| Find + Projektion + Sort | **1.00** | 4.20 (4.2×) | 1.21 (1.2×) | 43 |
| Aggregation $unwind (Top-Schauspieler) | **5.85** | 11.1 (1.9×) | 7.84 (1.3×) | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **3.19** | 3.93 (1.2×) | 28.3 (8.9×) | 15 |
| Update mit Filter | 3.70 | 4.69 (1.3×) | **2.77 (0.7×)** | 261 |
| Update ohne Filter | **6.48** | 11.3 (1.7×) | 7.74 (1.2×) | 1000 |
| Update Schauspieler-Name | 1.88 | 1.51 (0.8×) | **0.66 (0.4×)** | 1 |
| Delete mit Filter | 5.90 | **1.27 (0.2×)** | 2.51 (0.4×) | 45 |

## Variante `plain` – 100 000 Filme

| Operation | postgres | embedded | referenced | Treffer |
|---|---:|---:|---:|---:|
| Insert (bulk) | 5 849 | **3 135 (0.5×)** | 3 901 (0.7×) | 100000 |
| Find ohne Filter | **736.2** | 1 057 (1.4×) | 3 106 (4.2×) | 100000 |
| Find mit Filter | 98.7 | **79.9 (0.8×)** | 166.0 (1.7×) | 4614 |
| Find + Projektion | **13.9** | 38.4 (2.8×) | 37.4 (2.7×) | 4614 |
| Find + Projektion + Sort | **14.8** | 42.4 (2.9×) | 40.7 (2.7×) | 4614 |
| Aggregation $unwind (Top-Schauspieler) | **59.1** | 188.0 (3.2×) | 181.7 (3.1×) | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **41.2** | 193.1 (4.7×) | 2 414 (58.5×) | 15 |
| Update mit Filter | **60.9** | 214.0 (3.5×) | 177.5 (2.9×) | 26295 |
| Update ohne Filter | **212.4** | 720.1 (3.4×) | 542.4 (2.6×) | 100000 |
| Update Schauspieler-Name | **0.79** | 78.7 (99.4×) | 0.94 (1.2×) | 1 / 111 |
| Delete mit Filter | 55.2 | **37.9 (0.7×)** | 100.4 (1.8×) | 4515 |

## Variante `index` – 100 Filme

| Operation | postgres | embedded | referenced | Treffer |
|---|---:|---:|---:|---:|
| Insert (bulk) | 15.5 | 6.45 (0.4×) | **5.93 (0.4×)** | 100 |
| Find ohne Filter | 3.25 | **2.22 (0.7×)** | 5.09 (1.6×) | 100 |
| Find mit Filter | 1.86 | 1.57 (0.8×) | **1.38 (0.7×)** | 4 |
| Find + Projektion | **0.61** | 2.01 (3.3×) | 1.27 (2.1×) | 4 |
| Find + Projektion + Sort | **0.58** | 1.77 (3.0×) | 1.98 (3.4×) | 4 |
| Aggregation $unwind (Top-Schauspieler) | **1.25** | 4.60 (3.7×) | 4.39 (3.5×) | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **0.88** | 2.65 (3.0×) | 7.21 (8.2×) | 15 |
| Update mit Filter | **0.89** | 2.87 (3.2×) | 1.28 (1.4×) | 22 |
| Update ohne Filter | **0.99** | 4.74 (4.8×) | 3.15 (3.2×) | 100 |
| Update Schauspieler-Name | **1.41** | 1.61 (1.1×) | 1.57 (1.1×) | 1 / 0 |
| Delete mit Filter | **2.70** | 2.79 (1.0×) | 4.14 (1.5×) | 7 |

## Variante `index` – 1 000 Filme

| Operation | postgres | embedded | referenced | Treffer |
|---|---:|---:|---:|---:|
| Insert (bulk) | 71.7 | **39.5 (0.6×)** | 41.1 (0.6×) | 1000 |
| Find ohne Filter | **8.45** | 10.4 (1.2×) | 31.4 (3.7×) | 1000 |
| Find mit Filter | 2.75 | **1.51 (0.5×)** | 2.64 (1.0×) | 43 |
| Find + Projektion | **0.70** | 1.39 (2.0×) | 0.85 (1.2×) | 43 |
| Find + Projektion + Sort | **0.74** | 2.37 (3.2×) | 0.92 (1.2×) | 43 |
| Aggregation $unwind (Top-Schauspieler) | **3.95** | 9.41 (2.4×) | 5.45 (1.4×) | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **1.95** | 3.75 (1.9×) | 27.1 (13.9×) | 15 |
| Update mit Filter | 2.97 | 3.74 (1.3×) | **2.63 (0.9×)** | 261 |
| Update ohne Filter | **5.68** | 9.56 (1.7×) | 6.90 (1.2×) | 1000 |
| Update Schauspieler-Name | **0.65** | 0.74 (1.1×) | 0.71 (1.1×) | 1 |
| Delete mit Filter | 1.88 | **1.43 (0.8×)** | 2.54 (1.4×) | 45 |

## Variante `index` – 100 000 Filme

| Operation | postgres | embedded | referenced | Treffer |
|---|---:|---:|---:|---:|
| Insert (bulk) | 6 569 | **4 140 (0.6×)** | 4 833 (0.7×) | 100000 |
| Find ohne Filter | **696.2** | 1 062 (1.5×) | 3 148 (4.5×) | 100000 |
| Find mit Filter | 75.3 | **52.3 (0.7×)** | 150.2 (2.0×) | 4614 |
| Find + Projektion | **7.52** | 10.4 (1.4×) | 9.62 (1.3×) | 4614 |
| Find + Projektion + Sort | **9.44** | 15.4 (1.6×) | 14.2 (1.5×) | 4614 |
| Aggregation $unwind (Top-Schauspieler) | **52.6** | 190.4 (3.6×) | 181.2 (3.4×) | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **40.6** | 193.2 (4.8×) | 2 405 (59.2×) | 15 |
| Update mit Filter | **127.2** | 232.5 (1.8×) | 177.4 (1.4×) | 26295 |
| Update ohne Filter | **401.3** | 717.7 (1.8×) | 556.3 (1.4×) | 100000 |
| Update Schauspieler-Name | **0.77** | 1.95 (2.6×) | 1.04 (1.4×) | 1 / 111 |
| Delete mit Filter | 86.1 | **82.0 (1.0×)** | 158.1 (1.8×) | 4515 |

## Variante `schema` – 100 Filme

| Operation | embedded | referenced | Treffer |
|---|---:|---:|---:|
| Insert (bulk) | 6.80 | **5.75** | 100 |
| Find ohne Filter | **2.46** | 4.51 | 100 |
| Find mit Filter | **0.91** | 1.58 | 4 |
| Find + Projektion | **0.88** | 0.91 | 4 |
| Find + Projektion + Sort | **0.87** | 0.95 | 4 |
| Aggregation $unwind (Top-Schauspieler) | **1.54** | 1.71 | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **1.33** | 3.73 | 15 |
| Update mit Filter | **1.52** | 3.36 | 22 |
| Update ohne Filter | 4.09 | **3.69** | 100 |
| Update Schauspieler-Name | **0.93** | 1.36 | 0 / 1 |
| Delete mit Filter | **0.95** | 4.44 | 7 |

## Variante `schema` – 1 000 Filme

| Operation | embedded | referenced | Treffer |
|---|---:|---:|---:|
| Insert (bulk) | 52.0 | **40.1** | 1000 |
| Find ohne Filter | **10.6** | 31.5 | 1000 |
| Find mit Filter | **2.19** | 2.86 | 43 |
| Find + Projektion | 1.40 | **1.19** | 43 |
| Find + Projektion + Sort | 1.37 | **1.28** | 43 |
| Aggregation $unwind (Top-Schauspieler) | 6.98 | **5.49** | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **3.33** | 25.7 | 15 |
| Update mit Filter | 5.89 | **3.81** | 261 |
| Update ohne Filter | 15.8 | **11.1** | 1000 |
| Update Schauspieler-Name | 1.60 | **0.73** | 1 |
| Delete mit Filter | **1.18** | 2.48 | 45 |

## Variante `schema` – 100 000 Filme

| Operation | embedded | referenced | Treffer |
|---|---:|---:|---:|
| Insert (bulk) | **3 862** | 4 495 | 100000 |
| Find ohne Filter | **1 064** | 3 098 | 100000 |
| Find mit Filter | **81.9** | 164.7 | 4614 |
| Find + Projektion | 39.0 | **38.2** | 4614 |
| Find + Projektion + Sort | 44.7 | **41.2** | 4614 |
| Aggregation $unwind (Top-Schauspieler) | 189.0 | **182.8** | 10 |
| Aggregation 2× $unwind (Sterne/Genre) | **192.7** | 2 451 | 15 |
| Update mit Filter | 391.2 | **281.0** | 26295 |
| Update ohne Filter | 1 346 | **966.0** | 100000 |
| Update Schauspieler-Name | 76.7 | **0.80** | 111 / 1 |
| Delete mit Filter | **37.9** | 100.3 | 4515 |

## Index-Vergleich: plain → index (Faktor < 1 = schneller mit Index)

### 100 Filme

| Operation | postgres | embedded | referenced |
|---|---:|---:|---:|
| Insert (bulk) | 11.6 → 15.5 (1.33×) | 5.71 → 6.45 (1.13×) | 4.60 → 5.93 (1.29×) |
| Find ohne Filter | 3.33 → 3.25 (0.97×) | 3.62 → 2.22 (0.61×) | 5.32 → 5.09 (0.96×) |
| Find mit Filter | 1.94 → 1.86 (0.96×) | 1.80 → 1.57 (0.87×) | 2.35 → 1.38 (0.59×) |
| Find + Projektion | 0.57 → 0.61 (1.06×) | 1.68 → 2.01 (1.20×) | 1.71 → 1.27 (0.74×) |
| Find + Projektion + Sort | 0.98 → 0.58 (0.60×) | 1.86 → 1.77 (0.95×) | 1.87 → 1.98 (1.06×) |
| Aggregation $unwind (Top-Schauspieler) | 3.05 → 1.25 (0.41×) | 4.87 → 4.60 (0.94×) | 1.89 → 4.39 (2.33×) |
| Aggregation 2× $unwind (Sterne/Genre) | 2.30 → 0.88 (0.38×) | 5.07 → 2.65 (0.52×) | 4.49 → 7.21 (1.61×) |
| Update mit Filter | 2.30 → 0.89 (0.39×) | 3.45 → 2.87 (0.83×) | 1.32 → 1.28 (0.97×) |
| Update ohne Filter | 2.63 → 0.99 (0.38×) | 4.82 → 4.74 (0.98×) | 1.39 → 3.15 (2.27×) |
| Update Schauspieler-Name | 1.86 → 1.41 (0.75×) | 1.45 → 1.61 (1.11×) | 0.70 → 1.57 (2.24×) |
| Delete mit Filter | 3.31 → 2.70 (0.82×) | 2.35 → 2.79 (1.19×) | 1.57 → 4.14 (2.64×) |

### 1 000 Filme

| Operation | postgres | embedded | referenced |
|---|---:|---:|---:|
| Insert (bulk) | 67.7 → 71.7 (1.06×) | 42.1 → 39.5 (0.94×) | 36.2 → 41.1 (1.14×) |
| Find ohne Filter | 7.87 → 8.45 (1.07×) | 11.0 → 10.4 (0.95×) | 31.7 → 31.4 (0.99×) |
| Find mit Filter | 2.98 → 2.75 (0.92×) | 1.80 → 1.51 (0.84×) | 2.64 → 2.64 (1.00×) |
| Find + Projektion | 0.79 → 0.70 (0.89×) | 3.01 → 1.39 (0.46×) | 1.10 → 0.85 (0.77×) |
| Find + Projektion + Sort | 1.00 → 0.74 (0.74×) | 4.20 → 2.37 (0.57×) | 1.21 → 0.92 (0.76×) |
| Aggregation $unwind (Top-Schauspieler) | 5.85 → 3.95 (0.67×) | 11.1 → 9.41 (0.85×) | 7.84 → 5.45 (0.69×) |
| Aggregation 2× $unwind (Sterne/Genre) | 3.19 → 1.95 (0.61×) | 3.93 → 3.75 (0.96×) | 28.3 → 27.1 (0.96×) |
| Update mit Filter | 3.70 → 2.97 (0.80×) | 4.69 → 3.74 (0.80×) | 2.77 → 2.63 (0.95×) |
| Update ohne Filter | 6.48 → 5.68 (0.88×) | 11.3 → 9.56 (0.85×) | 7.74 → 6.90 (0.89×) |
| Update Schauspieler-Name | 1.88 → 0.65 (0.34×) | 1.51 → 0.74 (0.49×) | 0.66 → 0.71 (1.07×) |
| Delete mit Filter | 5.90 → 1.88 (0.32×) | 1.27 → 1.43 (1.13×) | 2.51 → 2.54 (1.01×) |

### 100 000 Filme

| Operation | postgres | embedded | referenced |
|---|---:|---:|---:|
| Insert (bulk) | 5 849 → 6 569 (1.12×) | 3 135 → 4 140 (1.32×) | 3 901 → 4 833 (1.24×) |
| Find ohne Filter | 736.2 → 696.2 (0.95×) | 1 057 → 1 062 (1.00×) | 3 106 → 3 148 (1.01×) |
| Find mit Filter | 98.7 → 75.3 (0.76×) | 79.9 → 52.3 (0.65×) | 166.0 → 150.2 (0.90×) |
| Find + Projektion | 13.9 → 7.52 (0.54×) | 38.4 → 10.4 (0.27×) | 37.4 → 9.62 (0.26×) |
| Find + Projektion + Sort | 14.8 → 9.44 (0.64×) | 42.4 → 15.4 (0.36×) | 40.7 → 14.2 (0.35×) |
| Aggregation $unwind (Top-Schauspieler) | 59.1 → 52.6 (0.89×) | 188.0 → 190.4 (1.01×) | 181.7 → 181.2 (1.00×) |
| Aggregation 2× $unwind (Sterne/Genre) | 41.2 → 40.6 (0.99×) | 193.1 → 193.2 (1.00×) | 2 414 → 2 405 (1.00×) |
| Update mit Filter | 60.9 → 127.2 (2.09×) | 214.0 → 232.5 (1.09×) | 177.5 → 177.4 (1.00×) |
| Update ohne Filter | 212.4 → 401.3 (1.89×) | 720.1 → 717.7 (1.00×) | 542.4 → 556.3 (1.03×) |
| Update Schauspieler-Name | 0.79 → 0.77 (0.97×) | 78.7 → 1.95 (0.02×) | 0.94 → 1.04 (1.11×) |
| Delete mit Filter | 55.2 → 86.1 (1.56×) | 37.9 → 82.0 (2.17×) | 100.4 → 158.1 (1.57×) |

## JSON-Schema-Vergleich: plain → schema (nur MongoDB)

| Skalierung | Store | Insert ohne Schema | Insert mit Schema | Faktor |
|---:|---|---:|---:|---:|
| 100 | embedded | 5.71 | 6.80 | 1.19× |
| 100 | referenced | 4.60 | 5.75 | 1.25× |
| 1000 | embedded | 42.1 | 52.0 | 1.23× |
| 1000 | referenced | 36.2 | 40.1 | 1.11× |
| 100000 | embedded | 3 135 | 3 862 | 1.23× |
| 100000 | referenced | 3 901 | 4 495 | 1.15× |


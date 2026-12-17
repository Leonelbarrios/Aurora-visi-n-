# AURORA — Presupuesto de Rendimiento y Gobernanza Low-RAM (`AURORA_PERFORMANCE_BUDGET.md`)

> **Dispositivo de referencia obligatorio:** **Samsung Galaxy A10 (`SM-A105M`)**  
> **Especificaciones de referencia:** Android 11 (API 30) · 2 GB RAM (`totalMem <= 2560 MB` detectado por `DeviceTierHelper.inspect()`) · SoC Exynos 7884 (2× Cortex-A73 + 6× Cortex-A53) · GPU Mali-G71 MP2 · Pantalla HD+ (720×1520).  
> **Objetivo operativo:** Mantener UI fluida a 60 fps (`< 16.6 ms`/cuadro), evitar cierres por `LMK` (*Low Memory Killer*) durante reproducción en segundo plano y conservar la experiencia multimedia completa sin degradar audio ni vídeo.

---

## 1. Presupuestos Duros de Recursos (Galaxy A10 / 2 GB RAM)

| Recurso | Presupuesto Máximo Objetivo | Estado Actual Verificado | Riesgo Principal | Regla de Contención |
| :--- | :--- | :--- | :--- | :--- |
| **RAM Total (PSS Foreground UI)** | **<= 115 MB** en navegación activa; **<= 145 MB** en vídeo HD | `ArtworkCache` acotado a `2048 KB` en low-RAM; `DefaultLoadControl` `2 MB`; `Room.shrinkMemory()` disponible. | Picos por decodificación simultánea de carátulas o `MediaMetadataRetriever` en scroll rápido. | Mantener `Semaphore(2)` para descodificación; `RGB_565` en listas/miniaturas; límite `targetPx` estricto por slot. |
| **RAM Servicio Background (Solo Música)** | **<= 55 MB** PSS con Activity destruida | `AuroraPlaybackService` libera artwork en `GAMING_EXTREME`, usa notificación `192–224px RGB_565`. | Que `LMK` de One UI Android 11 mate `AuroraPlaybackService` si el usuario abre un juego/navegador. | `keepServiceOnlyWhenPlaying = true`; limpiar `ArtworkCache` cuando `isUiVisible == false` en modo Equilibrado/Gaming; `onTrimMemory` agresivo. |
| **Tiempo de Cuadro (CPU + UI Thread)** | **<= 16.6 ms** (p95 <= 12 ms en scroll) | `applyGlassBackground()` muta drawables por cada `GlassCard` (57 en XML); `MainActivity` sondea cada 400/1000/1500 ms. | *Jank* al desplazar `RecyclerView` si cada fila infla borde + gradiente + sombra + font lookup. | Eliminar `GlassCard` de todas las filas de `RecyclerView` (Nivel 2 plano); caché de `Typeface`; prohibido I/O síncrono o parseo `.lrc` en `Main`. |
| **GPU / Overdraw (Mali-G71 MP2)** | **<= 2.2×** promedio en pantalla completa | `RenderEffect` deshabilitado explícitamente; fondos sólidos en modo Extremo. | Capas translúcidas superpuestas (`backdrop` + `card` + `nested card` + `aura` + `shadow`) saturan fill-rate de Mali-G71 MP2. | Cero blur dinámico; máximo 2 capas de gradiente por pantalla; `elevation = 0dp` en listas. |
| **Batería y Térmica** | **< 4 %/h** reproducción pantalla apagada; cero *wakelocks* huérfanos | EQ se libera cuando está apagado; `periodicPersistJob` cada 15 s solo mientras `isPlaying`. | Animaciones infinitas (ej. giro de vinilo) ejecutándose cuando la app está en background o pantalla apagada. | Pausar cualquier `ObjectAnimator` en `onStop` / `onHiddenChanged(true)` y desactivar si `!engineSpec.animationsEnabled`. |

---

## 2. Reglas Estrictas de Decodificación de Carátulas e Imágenes

La gestión actual de `ArtworkCache` y `ArtworkBinder` es una fortaleza de AURORA y **no debe ser reemplazada por librerías pesadas**:

1. **Caché `LruCache` acotada:**
   - Low-RAM (`DeviceTierHelper.recommendedUltraLight == true` / Galaxy A10): **`2048 KB`** máx.
   - Estándar (`> 2.5 GB RAM`): **`4096 KB`** máx.
   - `onTrimMemory(TRIM_MEMORY_RUNNING_LOW / MODERATE / UI_HIDDEN)`: vaciado parcial o total inmediato.
2. **Dimensiones máximas (`targetPx`) obligatorias por componente:**
   - Fila de canción / cola / miniaturas collage 2×2: **`96 px – 120 px`** (`RGB_565`).
   - `MiniPlayer` y Notificación / Widget `4×1`: **`120 px – 160 px`** (`RGB_565`).
   - Tarjetas de Inicio / Álbumes / Artistas (rejilla 2 col.): **`180 px – 200 px`** (`RGB_565`).
   - *Now Playing* Hero: **`240 px`** en `Equilibrado` / **`384 px`** máximo en `Calidad visual` (`ARGB_8888` solo si `!isLowRam`, `RGB_565` en Galaxy A10: `384×384×2 = 288 KB` por carátula activa).
   - Vídeo miniaturas: **`192×108 px`** en listas; **`256×144 px`** en Hero *Continuar viendo*.
3. **Concurrencia y cancelación:**
   - Conservar `Semaphore(2)` en `Dispatchers.IO` para evitar contención de E/S flash en Galaxy A10.
   - Cancelar corrutinas pendientes por `ViewHolder` / `tag` antes de reutilizar celda (`ArtworkBinder.bind` / `clear`), preservando el TTL negativo de 60 s para archivos sin portada.
4. **Cero `BitmapFactory.decodeStream` sin `inSampleSize`:** toda ruta nueva (widgets, carátula ampliada, vista de artista) debe pasar obligatoriamente por `ArtworkCache`.

---

## 3. Auditoría de Coste de Cada Propuesta Visual y Funcional

| Propuesta (Diseño / Voxtrona) | Coste RAM | Coste CPU | Coste GPU / Overdraw | Coste Batería | Veredicto para Galaxy A10 y Alternativa Ligera |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **Desaturar `GlassCard` (5 niveles de superficie)** | **-1 a -3 MB** (menos drawables mutados) | **Mejora** (-allocations en bind) | **Mejora fuerte** (-1 capa por cada fila visible) | **Mejora** | **Aprobada y prioritaria.** Mejora tanto la estética como los fps reales. |
| **Extracción de color HSV + contraste WCAG en *Now Playing*** | **~0 KB** (reutiliza bitmap `<= 384px` ya en RAM) | **< 2 ms** en `Default` al cambiar de pista | **Nulo** (1 `GradientDrawable` top aura) | **Despreciable** | **Aprobada.** Solo en `Calidad visual` (`dynamicArtworkColors == true`), cacheado por URI. |
| **Micro-transiciones (`alpha` + `translationY`, 160–220 ms)** | **0 KB** | **Muy bajo** (`RenderThread`) | **Bajo** (sin `saveLayer`) | **Despreciable** | **Aprobada.** Desactivada automáticamente en `Equilibrado` y `Alto rendimiento`. |
| **Animación de Vinilo girando en *Now Playing*** | **0 KB** | **Bajo** (interpolación hardware) | **Medio-Bajo** (1 vista en primer plano) | **Moderado si es continua** | **Aprobada con compuerta:** solo activa cuando `isPlaying && isVisible && Calidad visual` y el usuario eligió `VINYL_DISC`. |
| **Lector de letras `.lrc` / ID3 offline** | **< 120 KB** por archivo `.lrc` parseado | **< 4 ms** una sola vez al cargar pista + búsqueda binaria cada 400 ms | **Bajo** (`RecyclerView` texto plano) | **Muy bajo** | **Aprobada.** Solo abre/parsea el archivo cuando el usuario abre la vista de letras o en `Calidad visual`/`Equilibrado`. |
| **Resumen Musical / Estadísticas Room (`track_stats`)** | **< 300 KB** (top 10–25 registros) | **< 5 ms** consulta SQL agregada bajo demanda | **Bajo** | **Cero** (sin trabajo periódico) | **Aprobada.** Solo consulta cuando se visita la pantalla/sección. |
| **Widgets Android (`4×1` y `4×2`)** | **~300 KB** en `SystemUI`/`Launcher` por `RemoteViews` | **Mínimo** (actualización por evento play/pause/track) | **Nulo dentro de app** | **Despreciable** | **Aprobada.** Prohibido actualizar barra de progreso cada segundo en `AppWidget` (solo metadata + estado play/pause + portada `160px RGB_565`). |
| **Crossfade real con doble `ExoPlayer`** | **+8 a +18 MB** (2 decoders MediaCodec + buffers) | **Alto** (2 pipelines PCM simultáneos) | **Nulo** | **Medio-Alto** | **Rechazada para Galaxy A10.** Mantener *gapless* nativo de ExoPlayer; si algún día se añade crossfade, bloquearlo por defecto en `recommendedUltraLight`. |
| **Blur dinámico (`RenderEffect` / shader / blur CPU)** | **+4 a +12 MB** en bitmaps intermedios | **Alto** (si CPU) | **Crítico** (rompe `16.6 ms` en Mali-G71 MP2) | **Alto** | **Descartada.** Reemplazada por gradientes de una pasada y bordes especulares de `1dp`. |
| **Audio espacial con cámara / head-tracking** | **+25 a +50 MB** (Camera2/ML) | **Crítico** | **Medio** | **Crítico** | **Descartada.** Requiere permiso `CAMERA` y hardware inviable en 2 GB RAM. |

---

## 4. Perfiles Conceptuales de Rendimiento (Mapeo Exacto con Aurora Gaming Engine)

Para alinear el diseño visual con `AuroraGamingEngine.kt` y `GamingModeController.kt` sin alterar la arquitectura actual, AURORA define **3 Perfiles Oficiales de Rendimiento**:

| Dimensión | **1. Calidad Visual** (`PREMIUM_MODE` / `OFF`) | **2. Equilibrado** (`GAMING_BALANCED`) | **3. Alto Rendimiento** (`GAMING_EXTREME`) |
| :--- | :--- | :--- | :--- |
| **Objetivo** | Máxima identidad *Aurora Nocturne* y fluidez visual | Ahorro mientras se usan otras apps o multitarea | Mínimo consumo RAM/CPU en juego activo o batería crítica |
| **Superficies y Fondos** | Fondos Aurora/Gradiente + Nivel 3/4 con borde especular `1dp` | Colores sólidos tonales (`auroraColorCardBalanced`), sin degradados extras | Fondo sólido `#07090F` puro, bordes mínimos planos |
| **Color Dinámico de Carátula** | **Activo** (extracción HSV + aura suave WCAG AA) | **Desactivado** (usa acento estático del tema) | **Desactivado** |
| **Animaciones y Vinilo** | **Activas** (transiciones 160–220 ms, giro de vinilo visible) | **Desactivadas** (cambios instantáneos) | **Desactivadas** |
| **Decodificación de Carátulas** | Listas `120px`, Rejilla `192px`, *Now Playing* `384px` (`RGB_565` en low-RAM) | Listas `96px`, *Now Playing* `240px` (`RGB_565`); se limpia al pasar a background | **Desactivada en listas y notificación** (`artworkAllowed = false`); cache vaciada |
| **Sondeo de Barra de Progreso** | Cada `400 ms` solo con UI visible | Cada `1000 ms` | Cada `1500 ms` |
| **Escaneo en Segundo Plano** | Permitido (`allowBackgroundScan = true`) | **Pausado** (solo manual) | **Pausado** |
| **Procesamiento DSP / EQ** | Completo (EQ + BassBoost + Virtualizer + Balance + SkipSilence) | Completo (respetando preferencia usuario) | **Bypass forzado** para liberar CPU de audio (`setForcedBypass(true)`) |
| **Letras `.lrc` / Widgets** | Completos | Letras estáticas sin auto-scroll animado; widget mínimo sin carátula grande | Solo controles básicos; sin actualización de carátula en widget |

---

## 5. Criterios de Verificación de Rendimiento (Para Fases Posteriores)

1. Ninguna actualización visual de Fase 6.1+ podrá aumentar el tamaño de `ArtworkCache` por encima de `2048 KB` en dispositivos con `recommendedUltraLight == true`.
2. Todo cambio en `item_track.xml` o `item_video_list.xml` deberá reducir (nunca aumentar) el número de `View` hijas y de llamadas a `.mutate()` durante `onBindViewHolder`.
3. Toda prueba en Robolectric / unitaria verificará que `GAMING_EXTREME` mantiene `artworkAllowed == false`, `animationsEnabled == false` y `dynamicArtworkColors == false` tras los cambios de UI.

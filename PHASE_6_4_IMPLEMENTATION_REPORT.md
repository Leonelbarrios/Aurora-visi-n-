# AURORA — Informe de Implementación Fase 6.4

**Alcance:** Experiencia musical avanzada — **letras offline, estadísticas reales de escucha y evolución del ecualizador/audio** (Fase 6.4 únicamente).  
**Fecha de verificación (UTC):** `2026-12-18T17:42Z`  
**Estado técnico:** Compilación, pruebas JVM/Robolectric, Lint Debug y firma APK **aprobados**.  
**Validación física en Samsung Galaxy A10 (`SM-A105M`):** **Pendiente** (sin dispositivo físico ni ADB en este entorno).  
**Fases 6.5 y 6.6:** **NO iniciadas.**

---

## 1. Resumen ejecutivo

La Fase 6.4 incorpora letras locales offline (`.lrc` sincronizadas, `.txt` planas y etiquetas embebidas), estadísticas reales de escucha respaldadas por Room v4 con migración no destructiva `MIGRATION_3_4`, y una evolución funcional del ecualizador local (10 perfiles integrados, hasta 12 perfiles personalizados con CRUD, restauración del estado previo y aviso de headroom/clipping). Todo permanece 100% offline sobre Kotlin nativo, Android Views, XML, ViewBinding, `RecyclerView`, Media3/ExoPlayer, Room, DataStore, MediaStore y SAF — sin Compose, sin nuevas dependencias, sin segundo `ExoPlayer` y sin permiso `INTERNET`.

- **Pruebas unitarias + Robolectric (`:app:testDebugUnitTest`):** **`15/15` suites, `113/113` pruebas aprobadas** (`0` fallos, `0` errores, `0` omitidas).
- **Compilación (`:app:assembleDebug`):** `BUILD SUCCESSFUL` en `15s`.
- **Lint (`:app:lintDebug`):** `BUILD SUCCESSFUL` en `2m 5s` — **`0` errores, `557` advertencias** (`+24` respecto a la referencia de `533` advertencias de Fase 6.3).
- **APK debug:** `14,100,409` bytes (`13.45 MiB`), **`+31,313` bytes (`+0.22%`)** respecto a Fase 6.3 (`14,069,096` bytes), firmado con V2 debug (`apksigner verify`), `application-debuggable`, sin permiso `INTERNET`.

---

## 2. Copias de seguridad verificables

Se preservaron `.backups/phase_6_1/`, `.backups/phase_6_2/` y `.backups/phase_6_3/` intactas, y se creó el respaldo previo a edición en `.backups/phase_6_4/`:

- **Manifiesto:** `.backups/phase_6_4/MANIFEST_SHA256.txt`
- **Archivos respaldados:** `21`
- **Integridad verificada (SHA-256 + tamaño exacto):** **`21/21` OK, `0` fallidos**
- **Comparación frente a copia de respaldo:** `20` archivos modificados, `1` sin cambios (`Models.kt`).
- *Nota de transparencia:* `app/src/main/res/layout/activity_main.xml` recibió un añadido mínimo (`mini_lyrics_indicator` de `12dp` en `mini_meta_block`, `gone` por defecto) y no fue incluido en la lista inicial de 21 respaldos previos.

---

## 3. Dependencias y arquitectura

- **`app/build.gradle.kts` y `gradle/libs.versions.toml`:** sin cambios (marca de tiempo intacta `Dec 18 16:51`, **cero dependencias añadidas**).
- **Motor de audio:** mismo `ExoPlayer` / `MediaSessionService` existente. No se creó un segundo reproductor.
- **Permisos:** **no** se agregó `android.permission.INTERNET` (verificado en `AndroidManifest.xml` y en el APK compilado vía `aapt2 dump badging`).

---

## 4. Archivos creados (Fase 6.4)

| Archivo | Tamaño | Líneas | Propósito |
| --- | ---: | ---: | --- |
| `app/src/main/java/com/example/lyrics/LrcParser.kt` | 11,056 B | 299 | Parser `.lrc`/texto plano: marcas múltiples por línea, metadatos (`[ti:]`, `[ar:]`, `[al:]`, `[by:]`, `[offset:]`), BOM/UTF-16/ISO-8859-1, tolerancia a líneas malformadas, tope de 256 KB y búsqueda binaria `O(log N)` en `findActiveLineIndex(lines, positionMs, offsetMs)`. |
| `app/src/main/java/com/example/lyrics/EmbeddedLyricsReader.kt` | 13,148 B | 315 | Lector acotado (máx. 512 KB de cabecera) para etiquetas embebidas ID3v2.2/2.3/2.4 (`USLT`/`ULT`), FLAC Vorbis (`LYRICS`/`UNSYNCEDLYRICS`) y MP4 (`©lyr`). |
| `app/src/main/java/com/example/lyrics/OfflineLyricsRepository.kt` | 8,562 B | 206 | Caché acotada `LruCache(20)` y resolución offline en orden: URI manual `.lrc` -> sidecar `.lrc`/`.txt` -> hermano SAF en un solo nivel -> embebida -> estado vacío honesto. |
| `app/src/main/java/com/example/ui/lyrics/LyricsAdapter.kt` | 5,624 B | 139 | `RecyclerView.Adapter` plano para líneas de letra con resaltado de línea activa y salto por toque. |
| `app/src/main/java/com/example/ui/lyrics/LyricsFragment.kt` | 14,170 B | 324 | Pantalla dedicada de letras offline: sincronización automática, ajuste de escala (`A-`/`A+` persistido), búsqueda/vinculación manual de `.lrc` y estado vacío explícito. |
| `app/src/main/java/com/example/stats/ListeningSessionTracker.kt` | 8,859 B | 259 | Rastreador real con reloj monotónico: excluye pausa/buffering/seek, deduplica callbacks, heartbeat cada 20 s, distingue inicio / completada (`>= 80%` o `STATE_ENDED`) / parcial (`>= 5 s`). |
| `app/src/main/java/com/example/stats/MusicStatsAggregator.kt` | 9,776 B | 261 | Agregador por periodos (`LAST_7_DAYS`, `LAST_30_DAYS`, `LAST_90_DAYS`, `ALL_TIME`), agrupación segura de álbumes homónimos por `(albumId, album)` e indicadores honestos (`hasLegacyCountsOnly`, `hasReliableListeningTime`, `hasDailyHistory`). |
| `app/src/main/java/com/example/ui/stats/DailyActivityChartView.kt` | 3,856 B | 96 | Gráfico de barras ligero sobre `Canvas` nativo (cero librerías externas de gráficos). |
| `app/src/main/java/com/example/ui/stats/MusicStatsFragment.kt` | 11,248 B | 279 | Pantalla de estadísticas musicales reales con selector de periodo, resumen, actividad diaria y `formatListeningDuration` (`"45s"`, `"1m 5s"`, `"1h 5m"`). |
| `app/src/main/res/layout/item_lyrics_line.xml` | 1,363 B | 35 | Fila plana de letra (`0` `GlassCard`). |
| `app/src/main/res/layout/fragment_lyrics.xml` | 11,529 B | 271 | Layout de letras (`0` `GlassCard`). |
| `app/src/main/res/layout/fragment_music_stats.xml` | 14,929 B | 349 | Layout de estadísticas (`0` `GlassCard`). |
| `app/src/main/res/drawable/ic_lyrics.xml` | 446 B | 9 | Icono vectorial de letras. |
| `app/src/main/res/drawable/ic_stats.xml` | 335 B | 9 | Icono vectorial de estadísticas. |
| `app/src/test/java/com/example/Phase64LyricsStatsEqTest.kt` | 26,436 B | 595 | 9 pruebas unitarias/Robolectric de la Fase 6.4. |

---

## 5. Archivos modificados (delta frente a `.backups/phase_6_4/`)

| Archivo | Antes | Después | Delta | Cambios principales |
| --- | ---: | ---: | ---: | --- |
| `AuroraApplication.kt` | 3,967 B | 4,311 B | +344 B | Exposición de `lyricsRepository` y limpieza de caché en memoria baja. |
| `MainActivity.kt` | 48,846 B | 49,651 B | +805 B | `openLyricsScreen()`, `openMusicStatsScreen()`, inclusión de `LyricsFragment`/`MusicStatsFragment` en chrome de pantalla completa y observación de `miniLyricsIndicator`. |
| `AuroraDatabase.kt` | 16,210 B | 20,822 B | +4,612 B | Room `version = 4`, columnas incrementales en `track_stats`, nueva tabla `listening_events`, `applyListeningDelta()` transaccional y `MIGRATION_3_4`. |
| `MusicRepository.kt` | 929 B | 1,304 B | +375 B | Contratos de deltas de escucha y observación de eventos. |
| `MusicRepositoryImpl.kt` | 6,083 B | 7,140 B | +1,057 B | Implementación Room de deltas y consultas de `listening_events`. |
| `AuroraEqualizerManager.kt` | 10,047 B | 11,156 B | +1,109 B | 10 perfiles integrados (`flat`, `pop`, `rock`, `classical`, `jazz`, `bass`, `vocal`, `acoustic`, `gaming`, `electronic`), `MAX_CUSTOM_PRESETS = 12`, `hasClippingRisk`, `sanitizeCustomPresetName`. |
| `AuroraPlaybackController.kt` | 31,224 B | 33,372 B | +2,148 B | Integración de `ListeningSessionTracker` y callback `onListeningDeltaListener`. |
| `AuroraPreferences.kt` | 27,147 B | 33,462 B | +6,315 B | Persistencia DataStore de `lyricsTextScale`, `manualLyricsUris` (máx. 60) y `customEqPresets` (máx. 12 + CRUD). |
| `MainViewModel.kt` | 47,581 B | 55,285 B | +7,704 B | Estado y acciones de letras, estadísticas, restauración de EQ previo, CRUD de perfiles personalizados y limpieza de caché de letras en `GamingProfile.EXTREME`. |
| `AuroraHostNavigator.kt` | 1,211 B | 1,269 B | +58 B | `openLyricsScreen()` y `openMusicStatsScreen()`. |
| `EqualizerFragment.kt` | 12,870 B | 21,359 B | +8,489 B | Chips integrados y personalizados dinámicos, diálogos guardar/renombrar/eliminar, restaurar estado previo, aviso de headroom y bypass forzado en `GamingProfile.EXTREME`. |
| `HomeFragment.kt` | 38,062 B | 38,283 B | +221 B | Acceso rápido `chip_home_stats`. |
| `LibraryFragment.kt` | 40,496 B | 40,723 B | +227 B | Botón `btn_library_stats` (`48dp`) en cabecera. |
| `NowPlayingFragment.kt` | 53,016 B | 56,648 B | +3,632 B | `btn_np_lyrics` (`48dp`), tira compacta sincronizada `np_lyrics_preview_row`, entradas de menú «Ver letra» y «Estadísticas de la pista» y `showTrackStatsDialog`. |
| `fragment_equalizer.xml` | 8,704 B | 12,917 B | +4,213 B | `eq_headroom_warning`, fila de acciones custom (`btn_eq_save_custom`, `btn_eq_restore_prev`, `btn_eq_rename_custom`, `btn_eq_delete_custom`), scroll/chips custom y pista vacía. |
| `fragment_home.xml` | 43,668 B | 44,056 B | +388 B | Chip rápido de estadísticas. |
| `fragment_library.xml` | 15,686 B | 16,021 B | +335 B | Botón `btn_library_stats`. |
| `fragment_now_playing.xml` | 18,803 B | 20,796 B | +1,993 B | `btn_np_lyrics` y `np_lyrics_preview_row` (`gone` por defecto). |
| `strings.xml` | 8,336 B | 13,422 B | +5,086 B | Cadenas localizadas para letras, estadísticas, ecualizador, Inicio y Biblioteca. |
| `Phase4VideoAndRoomTest.kt` | 41,194 B | 41,301 B | +107 B | Inclusión de `MIGRATION_3_4` en la cadena de migraciones validada. |
| `activity_main.xml` *(no incluido en manifiesto de 21)* | — | — | — | Indicador discreto `mini_lyrics_indicator` (`12dp`, `gone` por defecto) en `mini_meta_block`. |

---

## 6. Letras offline

- **Formatos reales soportados:** `.lrc` sincronizadas (incluyendo múltiples timestamps y `[offset:]`), `.txt` planas y letras embebidas en ID3v2.2/2.3/2.4 (`USLT`/`ULT`), FLAC Vorbis (`LYRICS`/`UNSYNCEDLYRICS`) y MP4 (`©lyr`).
- **Codificaciones y robustez:** detección de BOM UTF-8/UTF-16 y respaldo ISO-8859-1; tolerancia a líneas inválidas; límites de lectura de 256 KB (`.lrc`/`.txt`) y 512 KB (cabeceras embebidas).
- **Resolución sin red:** URI manual persistida -> archivo sidecar en carpeta -> hermano SAF (un nivel) -> embebida -> estado vacío honesto (nunca se inventan letras).
- **Rendimiento:** `LruCache(20)` liberada bajo presión de memoria y al activar `GamingProfile.EXTREME`; sincronización `O(log N)` con `LrcParser.findActiveLineIndex`.

---

## 7. Estadísticas musicales reales y migración Room `v3 -> v4`

### Justificación de `MIGRATION_3_4`
El esquema v3 no almacenaba tiempo real acumulado de escucha, recuento de reproducciones completadas/parciales ni eventos diarios para filtrar por periodos (`7d`, `30d`, `90d`). Para entregar estadísticas reales sin destruir datos previos:

- **Tablas existentes intactas (`ALTER TABLE` no destructivo en `track_stats`):**
  - `totalListeningMs INTEGER NOT NULL DEFAULT 0`
  - `completedCount INTEGER NOT NULL DEFAULT 0`
  - `partialCount INTEGER NOT NULL DEFAULT 0`
- **Nueva tabla `listening_events`:** `id`, `trackUri`, `dayEpoch`, `playedAtMs`, `listenedMs`, `isStarted`, `isCompleted`, `isPartial`.
- **Actualización atómica:** `@Transaction applyListeningDelta(...)` actualiza `track_stats` e inserta en `listening_events` en una sola transacción.
- **Honestidad de datos históricos:** `MusicStatsAggregator` expone `hasLegacyCountsOnly`, `hasReliableListeningTime` y `hasDailyHistory` para no atribuir tiempo ni actividad diaria falsa a pistas previas a v4.

---

## 8. Evolución del ecualizador y perfiles de audio

- **10 perfiles integrados reales** en `AuroraEqualizerManager.kt`: `Flat`, `Pop`, `Rock`, `Clásica`, `Jazz`, `Bass Boost`, `Vocal`, `Acústica`, `Gaming Clarity` y `Electrónica`.
- **Perfiles personalizados persistidos en DataStore:** hasta `12` (`MAX_CUSTOM_PRESETS = 12`) con crear, aplicar, renombrar, eliminar y saneamiento de nombre (`sanitizeCustomPresetName`).
- **Seguridad sonora:** aviso visual de riesgo de recorte (`hasClippingRisk` / `eq_headroom_warning`) y restauración rápida del ajuste previo (`restorePreviousEqualizer`).
- **Sin promesas DSP falsas:** todo opera sobre el `Equalizer`, `BassBoost` y `Virtualizer` nativos de Android enlazados al `audioSessionId` del reproductor existente.

---

## 9. Integración con Gaming Extreme

- En `GamingProfile.EXTREME` (`AuroraEngineMode.GAMING_EXTREME`):
  - El ecualizador efectivo se desactiva y el balance se fuerza a `0f` (`MainViewModel.kt:533-534`, `EqualizerFragment.kt`).
  - `skipSilence` se fuerza a `false` (`MainViewModel.kt:834`).
  - La tira de letras en `NowPlayingFragment` se oculta y la caché de `lyricsRepository` se libera al entrar en modo `EXTREME`.

---

## 10. Integración en Now Playing, Inicio, Biblioteca y MiniPlayer

- **Now Playing:** botón `btn_np_lyrics` (`48dp`), tira de vista previa sincronizada `np_lyrics_preview_row` (`gone` cuando no hay letra o en `GAMING_EXTREME`), y acciones de menú «Ver letra» / «Estadísticas de la pista» con diálogo de estadísticas de la pista.
- **MiniPlayer:** icono sutil `mini_lyrics_indicator` (`12dp`, `gone` por defecto) que aparece solo cuando la pista actual tiene letra cargada.
- **Inicio y Biblioteca:** `chip_home_stats` en la tira rápida de Inicio y botón `btn_library_stats` (`48dp`) en la cabecera de Biblioteca.
- **Cero saturación visual nueva:** `0` instancias de `GlassCard` en `fragment_lyrics.xml`, `fragment_music_stats.xml`, `item_lyrics_line.xml`, `fragment_equalizer.xml` y `fragment_now_playing.xml`.

---

## 11. Resultados de pruebas (`:app:testDebugUnitTest`)

**Total verificado en `app/build/test-results/testDebugUnitTest/TEST-*.xml`:**  
**`15` suites, `113` pruebas, `0` fallos, `0` errores, `0` omitidas.**

| Suite | Pruebas | Fallos | Errores | Omitidas | Tiempo |
| --- | ---: | ---: | ---: | ---: | ---: |
| `AudioEnginePhase3Test` | 5 | 0 | 0 | 0 | 3.278s |
| `AuroraGamingEngineTest` | 2 | 0 | 0 | 0 | 0.077s |
| `AuroraRedesignRobolectricTest` | 22 | 0 | 0 | 0 | 21.024s |
| `AuroraUiRobolectricTest` | 4 | 0 | 0 | 0 | 2.076s |
| `ColdStartPreferencesTest` | 3 | 0 | 0 | 0 | 0.76s |
| `ExampleRobolectricTest` | 4 | 0 | 0 | 0 | 0.125s |
| `ExampleUnitTest` | 1 | 0 | 0 | 0 | 0.0s |
| `Phase4VideoAndRoomTest` | 11 | 0 | 0 | 0 | 3.638s |
| `Phase52CriticalFixesTest` | 20 | 0 | 0 | 0 | 3.551s |
| `Phase53FinalFixesTest` | 11 | 0 | 0 | 0 | 1.367s |
| `Phase5BrandAndNotificationTest` | 5 | 0 | 0 | 0 | 1.971s |
| `Phase61DesignTokensAndHierarchyTest` | 4 | 0 | 0 | 0 | 1.136s |
| `Phase62NowPlayingAndMiniPlayerTest` | 5 | 0 | 0 | 0 | 2.118s |
| `Phase63HomeLibrarySearchNavTest` | 7 | 0 | 0 | 0 | 1.144s |
| `Phase64LyricsStatsEqTest` | 9 | 0 | 0 | 0 | 14.292s |

### Cobertura nueva (`Phase64LyricsStatsEqTest`)
Parseo LRC/codificaciones/offset/búsqueda binaria, extracción embebida ID3v2.3/2.4 `USLT` / FLAC Vorbis / MP4 `©lyr`, `ListeningSessionTracker`, `MusicStatsAggregator`, migración Room `MIGRATION_3_4` con preservación de filas previas y `applyListeningDelta` atómico, perfiles/clipping/CRUD DataStore con tope de 12 del ecualizador, y pruebas de humo Robolectric para Now Playing, Letras, Estadísticas y Ecualizador.

---

## 12. Resultados de Lint (`:app:lintDebug`) y compilación

- **Resultado global:** `BUILD SUCCESSFUL` en `2m 5s` — **`0` errores, `0` fatales, `557` advertencias** (`+24` respecto a `533` en Fase 6.3).
- **Distribución por categoría:** `Internationalization` (380), `Performance` (59), `Correctness` (42), `Productivity` (40), `Usability` (15), `Usability:Icons` (10), `Correctness:Messages` (7), `Internationalization:Bidirectional Text` (3), `Security` (1).
- **Advertencia de seguridad (`1`, preexistente):** `ExportedService` en `AndroidManifest.xml:48` (`AuroraPlaybackService`, `exported="true"` requerido para `androidx.media3.session.MediaSessionService`).
- **Advertencias en archivos nuevos de Fase 6.4 (`25`):**
  - `HardcodedText` (9): textos de muestra/símbolos breves en `fragment_lyrics.xml` (`"A-"`, `"A+"`, `"0:00"`, `"--:--"`) y `fragment_music_stats.xml` (`"—"`, `"0"`).
  - `SetTextI18n` (5): formateo numérico directo en `MusicStatsFragment.kt`.
  - `UseKtx` (5): llamadas `Uri.parse(...)` en `OfflineLyricsRepository.kt`.
  - `NotifyDataSetChanged` (3): actualización completa en `LyricsAdapter.kt`.
  - `DisableBaselineAlignment` (2): `LinearLayout` en `fragment_music_stats.xml`.
  - `DrawAllocation` (1): `DailyActivityChartView.kt:91` (`Date(pt.dayEpoch * 86_400_000L)` creado dentro de `onDraw`).
- **Advertencias menores del compilador Kotlin (no bloqueantes, `3`):**
  - `AuroraApplication.kt:103`: `TRIM_MEMORY_RUNNING_LOW` obsoleta en SDK recientes (conservada por compatibilidad API 30).
  - `DailyActivityChartView.kt:28`: constructor `Locale(String)` obsoleto.
  - `DailyActivityChartView.kt:64`: `scaledDensity` obsoleta.

---

## 13. Verificación del APK generado

| Propiedad | Valor verificado |
| --- | --- |
| Ruta | `app/build/outputs/apk/debug/app-debug.apk` |
| Fecha de modificación (UTC) | `2026-12-18 17:39:20.981033061 +0000` |
| Tamaño exacto | **`14,100,409` bytes (`13.45 MiB`)** |
| Comparación vs Fase 6.3 (`14,069,096` B) | **`+31,313` bytes (`+30.58 KiB`, `+0.22%`)** |
| SHA-256 | `8a6de8a798cdd97e8af087ddc4bd34b2219b483b91e18d3d689e0eb2842534dc` |
| `applicationId` | `com.aistudio.auroramusic.k9v2qx` |
| `versionCode` / `versionName` | `1` / `1.0.0` |
| `minSdk` / `targetSdk` / `compileSdk` | `24` / `36` / `36` (`minorApiLevel = 1`) |
| Etiqueta (`application-label`) | `AURORA` |
| Compilación Debug (`application-debuggable`) | Sí |
| Firma APK (`apksigner verify`) | Válida — Scheme **v2** (`CN=Android Debug, O=Android, C=US`, SHA-256 cert `25dc44e7a0fd89fd8ce001697d49fd79f060a8409c79e62dbe7982301d9b20c9`) |
| Permiso `INTERNET` en APK / Manifest | **NO presente** (`NO_INTERNET_PERMISSION_IN_APK`, `NO_INTERNET_IN_MANIFEST`) |

### Permisos declarados en el APK (`aapt2 dump badging`)
`READ_MEDIA_AUDIO`, `READ_MEDIA_VIDEO`, `READ_EXTERNAL_STORAGE` (`maxSdkVersion='32'`), `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `ACCESS_NETWORK_STATE`, `com.aistudio.auroramusic.k9v2qx.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.

---

## 14. Accesibilidad y presupuesto de gama baja

- Botones principales nuevos (`btn_np_lyrics`, `btn_library_stats`, acciones de letras/EQ) con área táctil `48dp`.
- Textos y `contentDescription` definidos en `strings.xml`.
- Sin `RenderEffect`/blur en tiempo real, sin librerías de gráficos, sin `GlassCard` en las pantallas nuevas y caché de letras acotada (`LruCache(20)`).

---

## 15. Limitaciones y divulgaciones honestas

1. **Sin dispositivo físico Samsung Galaxy A10 (`SM-A105M`):** no existe hardware real ni ADB en este entorno. No se ha validado rendimiento térmico, consumo de RAM real en 2 GB, comportamiento real de `BassBoost`/`Virtualizer`/DSP en Exynos 7884 ni latencia real de audio en Android 11.
2. **Entorno Robolectric offline:** solo está disponible el jar de SDK 36 (`16-robolectric-13921718-i7`) en caché local; no existe jar offline de **API 30**.
3. **Advertencia de rendimiento puntual:** `DailyActivityChartView.kt:91` instancia `Date` dentro de `onDraw` (detectado por Lint como `DrawAllocation`).

---

## 16. Pendientes recomendados para Fase 6.6 (auditoría y pulido)

- Preasignar/reutilizar objeto `Date` mutable en `DailyActivityChartView` para eliminar `DrawAllocation`.
- Sustituir `notifyDataSetChanged()` en `LyricsAdapter` por `DiffUtil`/actualización puntual de la línea activa.
- Extraer a `strings.xml` las 9 cadenas literales menores (`"A-"`, `"A+"`, `"0:00"`, `"--:--"`, `"—"`, `"0"`), migrar `Uri.parse` a `.toUri()` (`UseKtx`) y aplicar `baselineAligned="false"` en `fragment_music_stats.xml`.
- Sustituir APIs obsoletas menores (`Locale.forLanguageTag`, `TypedValue` en lugar de `scaledDensity`, compatibilidad `onTrimMemory`).
- Respaldar `activity_main.xml` antes de editarlo en futuras fases.
- Ejecutar pruebas físicas reales en Samsung Galaxy A10 (`SM-A105M`, Android 11, 2 GB RAM).

---

## 17. Confirmación de alcance

- **Fase 6.4:** Implementada, compilada, probada y documentada.
- **Fases 6.5 y 6.6:** **NO iniciadas.**
- No se modificó el proyecto tras la verificación final de `assembleDebug`, `lintDebug`, `testDebugUnitTest` y `apksigner`.

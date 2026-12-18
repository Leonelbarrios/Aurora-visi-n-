# AURORA — Informe de Implementación Fase 6.3

**Alcance:** Rediseño integral de **Inicio, Biblioteca, Búsqueda y Navegación** (Fase 6.3 únicamente).  
**Fecha de verificación (UTC):** `2026-12-18T17:14Z`  
**Estado técnico:** Compilación, pruebas JVM/Robolectric, Lint Debug y firma APK **aprobados**.  
**Validación física en Samsung Galaxy A10 (`SM-A105M`):** **Pendiente** (sin dispositivo físico ni ADB en este entorno).  
**Fases 6.4, 6.5 y 6.6:** **NO iniciadas.**

---

## 1. Resumen ejecutivo

La Fase 6.3 evolucionó la experiencia principal de navegación local de AURORA manteniendo Kotlin nativo, Android Views, XML, ViewBinding, `RecyclerView`, Media3/ExoPlayer, Room v3, DataStore, MediaStore y SAF — sin añadir Compose, sin añadir dependencias nuevas, sin modificar el esquema de Room y sin agregar el permiso `INTERNET`.

- **Pruebas unitarias + Robolectric:** **14/14 suites, 104/104 pruebas aprobadas** (`0` fallos, `0` errores, `0` omitidas).
- **Compilación (`assembleDebug`):** `BUILD SUCCESSFUL` en `15s`.
- **Lint (`lintDebug`):** `BUILD SUCCESSFUL` en `2m 6s` — **`0` errores, `533` advertencias** (`-6` respecto a la referencia de 539 advertencias de Fase 6.2).
- **APK debug:** `14,069,096` bytes (`13.42 MiB`), firmado con V2 debug (`apksigner verify` `exit=0`), `application-debuggable`, sin permiso `INTERNET`.
- **Desaturación de `GlassCard`:** reducción de **`14` a `8`** instancias en los layouts objetivo de Fase 6.3 (**`-42.9%`**), eliminando el 100% de `GlassCard` en tarjetas repetitivas de listas/cuadrículas (`0dp` de elevación).

---

## 2. Copias de seguridad verificables

El espacio de trabajo no es un repositorio Git. Se preservó intacto `.backups/phase_6_1/` y `.backups/phase_6_2/`, y se creó un respaldo previo a edición en `.backups/phase_6_3/`:

- **Manifiesto:** `.backups/phase_6_3/MANIFEST_SHA256.txt`
- **Archivos respaldados:** `19`
- **Integridad verificada (SHA-256 + tamaño exacto):** **`19/19` coincidencias**

---

## 3. Archivos creados

| Archivo | Propósito |
| --- | --- |
| `app/src/main/java/com/example/core/LocalSearchEngine.kt` | Motor local offline de búsqueda y agrupación: normalización ASCII rápida + plegado de diacríticos NFD (`normalize`, `matches`), puntuación por relevancia (`scoreFields`), búsqueda unificada (`search`) con topes por categoría y totales reales (`total*`), agrupación segura de álbumes homónimos por `(albumId, album)`, `groupArtists` con `albumCount` por pares distintos `(albumId, album)`, `groupFolders` e historial (`mergeSearchHistory`, `removeFromSearchHistory`, máx. `15`, más reciente primero, deduplicación insensible a acentos/mayúsculas). |
| `app/src/main/res/layout/item_search_history.xml` | Fila plana Nivel 2 (`bg_row_flat_selector`, `0dp` de elevación, objetivo táctil `48dp` + botón eliminar `48dp`). |
| `app/src/main/java/com/example/ui/adapter/SearchHistoryAdapter.kt` | `ListAdapter<String, HistoryVH>` para consultas recientes persistidas. |
| `app/src/test/java/com/example/Phase63HomeLibrarySearchNavTest.kt` | 7 pruebas nuevas (desacoplamiento `GlassCard`, álbumes homónimos y metadatos desconocidos, búsqueda con acentos/ranking/carpetas, historial máx. 15 y persistencia DataStore, ordenaciones/filtros de Biblioteca, benchmark sintético JVM 100/1k/5k/10k y flujo UI de navegación/historial/toggle/recreación de actividad). |

---

## 4. Archivos modificados (respaldados en `.backups/phase_6_3/`)

### Código Kotlin
- `app/src/main/java/com/example/preferences/AuroraPreferences.kt` — Claves y snapshot/mutadores para `library_sort_order`, `library_albums_grid`, `library_artists_grid` y `search_history_json`.
- `app/src/main/java/com/example/ui/common/AuroraHostNavigator.kt` — `openLibraryAlbumGroup(albumName: String, albumId: Long? = null)` (retrocompatible con `NowPlayingFragment`, sin tocar Fase 6.2).
- `app/src/main/java/com/example/presentation/MainViewModel.kt` — Nuevas ordenaciones `RECENT_PLAYED` (respaldada por `recentlyPlayed` real de Room, sin cambios de esquema) y `TITLE_DESC`; `SearchResults` ampliado con `folders`, `total*` e `isEmpty`; `artists`/`albums`/`folders` y `searchResults` (en `Dispatchers.Default`) migrados a `LocalSearchEngine`; persistencia de ordenación y modos lista/cuadrícula; flujos y acciones de `searchHistory`.
- `app/src/main/java/com/example/ui/home/HomeFragment.kt` — Sección de favoritos (`take(6)`), recientes (`take(8)`), `homeScanningBar`, `homeSafRevokedBanner`, 6 chips rápidos de destino, clics seguros por `album.id` y artistas, y bloque «Seguir escuchando» honesto (reproducción activa -> `lastTrackUri`/`lastPositionMs` persistido -> `recentlyPlayed` -> oculto; eliminada la tarjeta ficticia `"SUGERENCIA"`).
- `app/src/main/java/com/example/ui/library/LibraryFragment.kt` — Toggle persistido lista/cuadrícula (`setImageResource` en `GlassIconButton`), botón limpiar búsqueda, drill-down seguro por `albumId` (`pendingGroupAlbumId`), franja de álbumes asociados del artista (`artistAlbumsAdapter`), estado de scroll `Parcelable` por pestaña (`onSaveInstanceState`), filtrado insensible a acentos y textos vacíos/conteos localizados.
- `app/src/main/java/com/example/ui/search/SearchFragment.kt` — Filtro `SearchFilter.FOLDERS`, debounce `220ms` con cancelación, `SearchHistoryAdapter` persistido en acción IME / clic en historial / clic en resultado, tope de categoría `25` en vista «Todo» con encabezados `"X de Y"` y navegación directa a álbumes (con `albumId`), artistas y carpetas.
- `app/src/main/java/com/example/MainActivity.kt` — Propagación de `libraryAlbumId: Long? = null` en `selectTopTab` y `openLibraryAlbumGroup`, preservando la barra inferior de 5 pestañas, el rail en tablets y la integridad del MiniPlayer de Fase 6.2.
- `app/src/main/java/com/example/ui/adapter/RecentCardAdapter.kt`, `HomeVideoCardAdapter.kt`, `HomeGroupCardAdapter.kt` — Cast seguro `(binding.root as? GlassCard)?.glassTier = glassTier` y cadenas localizadas en `HomeVideoCardAdapter`.

### Layouts y recursos XML
- `app/src/main/res/layout/fragment_home.xml` — Accesos rápidos principales convertidos a superficies tonales Nivel 1, añadidos `home_scanning_bar`, `home_saf_revoked_banner`, `home_continue_meta`/`home_continue_progress`, `home_quick_chips_scroll` (6 destinos), `section_favorites_header` + `rv_home_favorites`, badge `10sp -> 11sp`.
- `app/src/main/res/layout/fragment_library.xml` — Añadidos `btn_library_view_toggle` (`48dp`), `btn_library_search_clear` (`48dp`), `library_artist_albums_section` + `rv_library_artist_albums`.
- `app/src/main/res/layout/fragment_search.xml` — Añadidos `chip_search_folders`, `search_history_section` (`btn_search_history_clear`, `rv_search_history`).
- `app/src/main/res/layout/item_recent_card.xml`, `item_home_video_card.xml`, `item_group_grid.xml` — Migrados de `GlassCard` a `LinearLayout` tonal Nivel 1 (`bg_surface_group`, `selectableItemBackground`, `0dp` de elevación); `home_video_duration` actualizado a `11sp` (`Timecode`).
- `app/src/main/res/values/strings.xml` — Cadenas localizadas en español para Inicio, Biblioteca y Búsqueda.

---

## 5. Desaturación de `GlassCard` (medición real sobre XML)

| Layout | Antes (backup Fase 6.3) | Después |
| --- | ---: | ---: |
| `fragment_home.xml` | 9 | 6 |
| `fragment_library.xml` | 1 | 1 |
| `fragment_search.xml` | 1 | 1 |
| `item_recent_card.xml` | 1 | 0 |
| `item_home_video_card.xml` | 1 | 0 |
| `item_group_grid.xml` | 1 | 0 |
| `item_search_history.xml` | 0 (nuevo) | 0 |
| **Total** | **14** | **8 (-42.9%)** |

*Nota técnica:* `btn_home_favorites`, `btn_home_folders` y `btn_home_search_quick` permanecieron como `GlassCard` horizontales compactos para preservar explícitamente el contrato de pruebas existente en `AuroraRedesignRobolectricTest.kt` (líneas 804–806) sin debilitar aserciones previas.

---

## 6. Resultados de pruebas (`:app:testDebugUnitTest`)

**Total:** **`14` suites, `104` pruebas, `0` fallos, `0` errores, `0` omitidas** (ejecución completa en `1m 2s`).

| Suite | Pruebas | Fallos | Errores | Omitidas | Tiempo |
| --- | ---: | ---: | ---: | ---: | ---: |
| `AudioEnginePhase3Test` | 5 | 0 | 0 | 0 | 16.219s |
| `AuroraGamingEngineTest` | 2 | 0 | 0 | 0 | 0.076s |
| `AuroraRedesignRobolectricTest` | 22 | 0 | 0 | 0 | 22.802s |
| `AuroraUiRobolectricTest` | 4 | 0 | 0 | 0 | 2.028s |
| `ColdStartPreferencesTest` | 3 | 0 | 0 | 0 | 1.037s |
| `ExampleRobolectricTest` | 4 | 0 | 0 | 0 | 0.138s |
| `ExampleUnitTest` | 1 | 0 | 0 | 0 | 0.001s |
| `Phase4VideoAndRoomTest` | 11 | 0 | 0 | 0 | 4.392s |
| `Phase52CriticalFixesTest` | 20 | 0 | 0 | 0 | 3.963s |
| `Phase53FinalFixesTest` | 11 | 0 | 0 | 0 | 1.509s |
| `Phase5BrandAndNotificationTest` | 5 | 0 | 0 | 0 | 2.207s |
| `Phase61DesignTokensAndHierarchyTest` | 4 | 0 | 0 | 0 | 1.509s |
| `Phase62NowPlayingAndMiniPlayerTest` | 5 | 0 | 0 | 0 | 2.259s |
| `Phase63HomeLibrarySearchNavTest` | 7 | 0 | 0 | 0 | 1.525s |

### Corrección realizada durante la validación de pruebas
- `Phase63HomeLibrarySearchNavTest.kt:310`: la aserción esperada para el filtro `LibrarySourceFilter.MEDIASTORE` con `sortOrder` por defecto (`RECENT`) esperaba `[1, 3]`, mientras que la ordenación correcta por `dateAddedSec` descendente (`t3=20 > t1=10`) produce `[3, 1]`. Se corrigió la aserción del test.
- Incidente transitorio observado y diagnosticado: el primer intento de suite completa agotó el stream tras detenerse en `Phase53FinalFixesTest.kt:263` (`runBlocking`). Una ejecución aislada (`43s`) y la ejecución completa posterior (`1m 2s`) aprobaron **`11/11`** y **`104/104`** sin modificar código productivo ni pruebas existentes.

### Benchmark sintético de búsqueda (JVM únicamente)

> **Advertencia:** Mediciones obtenidas en pruebas **sintéticas sobre JVM** con `LocalSearchEngine.search`, **no** representan rendimiento medido en hardware Samsung Galaxy A10 (`Exynos 7884` / `2 GB RAM`).

| Pistas sintéticas | Tiempo medido (ejecución suite completa) | Tiempo medido (ejecución aislada previa) |
| ---: | ---: | ---: |
| 100 | `3.03 ms` | `7.03 ms` |
| 1,000 | `8.06 ms` | `6.89 ms` |
| 5,000 | `14.56 ms` | `18.40 ms` |
| 10,000 | `31.94 ms` | `42.21 ms` |

---

## 7. Resultados de Lint (`:app:lintDebug`)

- **Estado:** `BUILD SUCCESSFUL` (`2m 6s`, exit code `0`)
- **Errores / Fatales:** **`0`**
- **Advertencias totales:** **`533`** (referencia Fase 6.2: `539`, delta: **`-6`**)
- **Advertencias en archivos tocados por Fase 6.3:** `54` (`HardcodedText`: 33, `SetTextI18n`: 12, `NestedWeights`: 3, `DisableBaselineAlignment`: 2, `Autofill`: 2, `TooManyViews`: 1, `UseKtx`: 1).

| Regla | Conteo global |
| --- | ---: |
| `HardcodedText` | 254 |
| `SetTextI18n` | 112 |
| `UnusedResources` | 39 |
| `UseKtx` | 35 |
| `GradleDependency` | 18 |
| `SmallSp` | 12 |
| `DefaultLocale` | 10 |
| `PluralsCandidate` | 7 |
| `CustomViewStyleable` | 5 |
| `UseCompoundDrawables` | 5 |
| `IconLauncherShape` | 5 |
| `NewerVersionAvailable` | 4 |
| `TooManyViews` | 4 |
| `NestedWeights` | 3 |
| `Overdraw` | 1 |
| `ExportedService` | 1 |
| `PictureInPictureIssue` | 1 |

---

## 8. Verificación del APK generado

- **Ruta:** `app/build/outputs/apk/debug/app-debug.apk`
- **Tamaño exacto:** **`14,069,096` bytes (`13.42 MiB`)**
- **SHA-256:** `d305dc79f842405d5bd4d60cacb1afa8d0556e03440a17bf74d2d0f5a2d1e694`
- **Modificación (UTC):** `2026-12-18T17:12:18.514940+00:00`
- **Package / versión:** `com.aistudio.auroramusic.k9v2qx`, `versionCode='1'`, `versionName='1.0.0'`
- **SDK:** `minSdkVersion='24'`, `targetSdkVersion='36'`, `compileSdkVersion='36'`
- **Debuggable:** Sí (`application-debuggable`)
- **Firma:** `apksigner verify --print-certs` **`exit=0`** (`V2 Signer`, `CN=Android Debug, O=Android, C=US`, SHA-256 cert `25dc44e7a0fd89fd8ce001697d49fd79f060a8409c79e62dbe7982301d9b20c9`)
- **Permisos declarados (`aapt2 dump badging`):** `READ_MEDIA_AUDIO`, `READ_MEDIA_VIDEO`, `READ_EXTERNAL_STORAGE (maxSdkVersion=32)`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `POST_NOTIFICATIONS`, `WAKE_LOCK`, `ACCESS_NETWORK_STATE`, `com.aistudio.auroramusic.k9v2qx.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
- **Permiso `INTERNET`:** **Ausente** (confirmado tanto en `AndroidManifest.xml` como en `aapt2 dump badging`).

### Comparativa de tamaño del APK y discrepancia de línea base
- **Línea base real en disco antes de Fase 6.3:** `12,484,941` bytes (`sha256=5b2ffb3817451bac4e3092508aa6b0c883a4d96d0d7b1e5f0459aebe88297a1a`) → delta **`+1,584,155` bytes**.
- **Referencia textual del informe Fase 6.2:** `12,677,111` bytes (`sha256=32e0f14210640f3753e4b93e5dc0f1458b86f5f941fdaf276cd34f66456f485f`) → delta **`+1,391,985` bytes**.
- **Discrepancia documentada:** el APK presente en disco al iniciar Fase 6.3 no coincidía con el tamaño/hash registrado en el informe de Fase 6.2. Se reportan ambos valores sin omitir la diferencia.

### Desglose comprimido del ZIP del APK (`1,356` entradas)
| Componente | Tamaño comprimido |
| --- | ---: |
| `dex` (`15` shards: `classes.dex`–`classes15.dex`) | `9,860,335` bytes |
| `resources.arsc` | `1,584,028` bytes |
| `res/` | `786,528` bytes |
| `other` | `24,107` bytes |
| `lib/` | `22,900` bytes |
| `AndroidManifest.xml` | `2,304` bytes |

El incremento de tamaño en Debug es coherente con los shards incrementales de `dexBuilderDebug`/`mergeProjectDexDebug` (15 archivos `.dex`, con `classes.dex` y `classes15.dex` como shards principales) más los nuevos recursos/código de Fase 6.3.

---

## 9. Cumplimiento de restricciones y salvaguardas

- **Arquitectura preservada:** Kotlin + Android Views + XML + ViewBinding + `RecyclerView`. Sin Compose.
- **Sin streaming ni nube:** 100% offline, sin permiso `INTERNET`.
- **Sin nuevas dependencias** y **sin cambios de esquema/migraciones Room v3**.
- **Motores preservados sin alteración:** sin cambios en AudioFocus, EQ/DSP, `AuroraPlaybackService`, `VideoPlayerController`, segundo ExoPlayer ni lógica del Gaming Engine.
- **Sin `RenderEffect`/blur continuo.**
- **Fase 6.2 (`NowPlayingFragment`/MiniPlayer):** preservada intacta; `openLibraryAlbumGroup` mantiene `albumId: Long? = null` por compatibilidad.

---

## 10. Limitaciones honestas y trabajo pendiente

1. **Robolectric API 30 no disponible offline:** en este entorno solo está pre-cacheado `16-robolectric-13921718-i7` (SDK 36). Las pruebas Robolectric no se ejecutaron sobre API 30.
2. **Sin validación física en Samsung Galaxy A10 (`SM-A105M`):** no existen capturas reales, mediciones de frame time/jank, overdraw GPU ni perfil de memoria PSS en el dispositivo objetivo (2 GB RAM, Mali-G71 MP2).
3. **Advertencias preexistentes de Lint:** persisten `533` advertencias globales (`HardcodedText`, `SetTextI18n`, `SmallSp`, etc.) que no bloquean compilación y quedan fuera del alcance estrictamente necesario de Fase 6.3.
4. **Fases posteriores:** **Fase 6.4** (`.lrc`/USLT), **Fase 6.5** (estadísticas Room/widgets) y **Fase 6.6** (auditoría final) **no han sido iniciadas**.

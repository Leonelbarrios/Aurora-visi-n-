# AURORA MUSIC — Ultra Light Edition (iOS 26 Liquid Glass Redesign)
**Lema:** *Premium Sound. Zero Distractions.*

---

## 1. Investigación Técnica y Stack Final (Android Views + XML)

### 1.1 Perfil de Hardware Objetivo: Samsung Galaxy A10 (`SM-A105M`)
- **SoC:** Exynos 7884 (Octa-core: 2× Cortex-A73 @ 1.6 GHz + 6× Cortex-A53 @ 1.35 GHz).
- **GPU:** Mali-G71 MP2 (bajo ancho de banda de relleno; `RenderEffect.blur()` deshabilitado automáticamente en dispositivos Low-RAM / SDK < 31).
- **Memoria RAM:** 2 GB LPDDR4 compartida con juegos como Free Fire / PUBG Mobile / Roblox.
- **Pantalla:** 6.2" HD+ (720 × 1520 px).
- **Compatibilidad SDK:** `minSdk = 24`, `targetSdk = 36`, `compileSdk = 36.1` usando **100% Android Views + XML + ViewBinding + RecyclerView** (`AppCompat`, `Material`, `RecyclerView`, `ConstraintLayout`, `Fragment KTX`, `Room 2.7.0`, `DataStore`, `Media3 1.5.1`) sin Jetpack Compose, sin red, sin anuncios ni telemetría externa.

### 1.2 Decisiones Basadas en Android Framework & Media3
1. **AndroidX Media3 (`media3-exoplayer` + `media3-session`):**
   - Único `ExoPlayer` encapsulado dentro de `AuroraPlaybackService` (`MediaSessionService`).
   - `AuroraPlaybackController` conectado mediante `MediaController` y `SessionToken`.
   - `DefaultLoadControl` ajustado para audio local (`minBufferMs = 10_000`, `maxBufferMs = 20_000`), `setHandleAudioBecomingNoisy(true)` y `onPlaybackResumption()`.
2. **Audio Focus (Política por defecto: Ducking):**
   - `InterruptionPolicy.DUCK_VOLUME` por defecto, con opciones `PAUSE_AND_RESUME` y `PAUSE_MANUAL_RESUME` conectadas por `SessionCommand` hacia `AuroraPlaybackService`.
3. **Almacenamiento Privado y Permisos Mínimos:**
   - Sin `INTERNET`, ubicación, micrófono, contactos ni permisos invasivos de sistema.
   - `READ_MEDIA_AUDIO` (API 33+) / `READ_EXTERNAL_STORAGE` (API ≤ 32) + SAF (`OpenDocumentTree` persistible).

---

## 2. Arquitectura Modular y Sistema Visual Liquid Glass (Fases 1–8 / Etapas 1–7)

Separación bajo `com.example`:
- `core/`: `FormatUtils`, `DeviceTierHelper`, `PermissionHelper`.
- `domain/`: modelos puros (`Track`, `Playlist`, `GamingProfile`, `EqualizerState`, `MemoryTelemetry`, `AuroraRepeatMode`) e interfaz `MusicRepository`.
- `data/local/` y `data/repository/`: `AuroraDatabase` (Room 2.7.0) y `MusicRepositoryImpl`.
- `library/`: `MediaStoreScanner` (MediaStore + SAF persistente).
- `gaming/`: `AuroraGamingEngine` (`PREMIUM_MODE`, `GAMING_BALANCED`, `GAMING_EXTREME`).
- `performance/`: `ArtworkCache` (`LruCache` 2 MB low-RAM / 4 MB estándar en `RGB_565` con `evictTrack` y `clearAll`), `GamingModeController` y `MemoryMonitor`.
- `playback/` y `service/`: `AuroraPlaybackController` (incluye `shuffleUpcomingQueue`, `clearUpcomingQueue`, `moveQueueItem`, `removeQueueItem`), `AuroraEqualizerManager`, `StereoBalanceAudioProcessor` (bypass sin coste de CPU cuando está desactivado, centrado o en `GAMING_EXTREME`) y `AuroraPlaybackService`.
- `preferences/`: `AuroraPreferences` (`DataStore`, incluye `uiBrightness` interno `60%..100%`).
- `presentation/`: `MainViewModel` (`LibrarySortOrder`, `LibrarySourceFilter`, `libraryQuery`, selección múltiple, acciones por lotes y creación atómica de playlist desde cola).
- `ui/`: **100% Android Views + XML + ViewBinding**:
  - `ui/glass/`: `AuroraGlassComponents.kt` (`AuroraGlassTier`, `GlassVisualState`, `GlassMotion`, `GlassCard`, `GlassButton`, `GlassIconButton`, `GlassChip`, `GlassTab`, `GlassSlider`, `GlassSwitch`, `GlassNavigationBar`, `GlassMiniPlayer`, `GlassDialog`, `GlassSheet`) y `AuroraCompositeComponents.kt` (`AuroraArtworkView` con collage 2×2, `AuroraSectionHeader`, `AuroraTrackRow`, `AuroraPlaylistCard`).
  - `ui/control/AuroraControlCenterSheet.kt`: Aurora Control Center in-app con carátula activa, temporizador de apagado, accesos rápidos a Ecualizador/Biblioteca/Ajustes, volumen, brillo interno de interfaz (`60%..100%`) y selector de perfil Gaming.
  - `MainActivity`: cápsula flotante de **4 pestañas** (`Inicio`, `Biblioteca`, `Playlists`, `Búsqueda`) con preservación de estado (`add`/`hide`/`show`), barra lateral en tablets (`>= 840dp`), regreso automático a `Inicio` al pulsar Atrás desde pestañas secundarias y Mini Reproductor flotante con gestos.
  - `HomeFragment`: encabezado limpio (`AURORA` + badge Gaming + Centro de Control + Ajustes + gesto descendente), `«Tu música»`, buscador rápido, *Continuar escuchando*, accesos `Favoritas`/`Carpetas`, recientes, álbumes, artistas y playlists.
  - `LibraryFragment`: 6 pestañas (`Todo`, `Canciones`, `Álbumes`, `Artistas`, `Carpetas`, `Favoritos`), menú de 6 acciones por pista, búsqueda colapsable y modo selección múltiple por lotes.
  - `PlaylistsFragment` y `PlaylistDetailFragment`: cuadrícula de 2 columnas (3 en tablet) con collage 2×2 y detalle con reordenamiento mediante `ItemTouchHelper`.
  - `SearchFragment`: chips horizontales de filtro (`Todo`, `Canciones`, `Álbumes`, `Artistas`, `Playlists`) y resultados agrupados en un único `RecyclerView`.
  - `NowPlayingFragment` y `QueueBottomSheetDialogFragment`: carátula 272 dp, barra con tiempo restante (`-MM:SS`), acceso directo a Ecualizador/Temporizador/Centro de Control/Modo Gaming Extremo y Cola sincronizada con `MediaController` (arrastre `≡` y deslizamiento).
  - `EqualizerFragment`, `SettingsFragment` y `SettingsCategoryFragment`: ecualizador DSP con `FrequencyCurveView`, bypass por hardware/perfil y **10 categorías ordenadas** de Ajustes.

---

## 3. Aurora Gaming Engine (3 Modos) y Degradación Progresiva

| Capacidad | `PREMIUM_MODE` (Inicio) | `GAMING_BALANCED` | `GAMING_EXTREME` |
|---|---|---|---|
| Componentes Liquid Glass (`AuroraGlassTier`) | Gradientes translúcidos + escala táctil | Superficie compacta (`bg_glass_balanced`) | Sólido minimalista (`#06080F`) sin animaciones |
| Carátulas y tinte dinámico | Caché 2–4 MB + tinte adaptativo | Estáticas / caché reducida 50% | Desactivadas (0 KB caché) |
| DSP Ecualizador / Balance | Activo según usuario | Activo según usuario | Bypass automático (0% CPU) |
| Escaneo en segundo plano | Permitido | Bloqueado | Bloqueado |
| Polling de posición (UI visible) | 400 ms | 1000 ms | 1500 ms |
| Polling en segundo plano (en partida) | **0 ms (detenido)** | **0 ms (detenido)** | **0 ms (detenido)** |

---

## 4. Resultados Verificados en Compilación y Pruebas (Este Entorno)

- **Pruebas JVM + Robolectric (`./gradlew :app:testDebugUnitTest --rerun-tasks`):** **20 pruebas ejecutadas y aprobadas** (`0` fallos, `0` errores, `0` omitidas):
  - `AuroraGamingEngineTest` (2 pruebas): transiciones `PREMIUM_MODE`/`GAMING_BALANCED`/`GAMING_EXTREME` y tokens XML Liquid Glass (`#FF06080F`).
  - `AuroraRedesignRobolectricTest` (9 pruebas): estados/tiers de componentes Glass, `AuroraControlCenterSheet` (carátula, temporizador, perfil Gaming y brillo interno), atajos rápidos de `HomeFragment`, ordenamiento/filtros SAF/MediaStore/6 pestañas/selección múltiple en `LibraryFragment`, cuadrícula 2 columnas en `PlaylistsFragment` + filtros agrupados en `SearchFragment`, `FrequencyCurveView` + reseteo EQ, 10 categorías ordenadas + subpantallas de `SettingsCategoryFragment`, `AuroraTrackRow`/`QueueAdapter`, y persistencia `DataStore`.
  - `AuroraUiRobolectricTest` (4 pruebas): navegación entre 4 pestañas con preservación de instancia y retorno por botón Atrás, `NowPlaying` minimalista en `GAMING_EXTREME`, `EqualizerFragment`, `TrackAdapter` y bypass/atenuación PCM en `StereoBalanceAudioProcessor`.
  - `ExampleRobolectricTest` (4 pruebas): nombre de app, ausencia de permisos invasivos en `AndroidManifest.xml`, límites de recursos y presets/utilidades.
  - `ExampleUnitTest` (1 prueba): comprobación unitaria base.
- **Compilación Debug APK (`./gradlew :app:assembleDebug`):** Exitoso — `app/build/outputs/apk/debug/app-debug.apk` (**13 MB** sin minificación).
- **Verificación Release (`./gradlew :app:minifyReleaseWithR8 :app:optimizeReleaseResources :app:lintVitalRelease`):** Exitoso (R8 + optimización de recursos + Lint Vital sin errores).

---

## 5. Verificaciones Pendientes en Hardware Físico (`SM-A105M`)
- Medición real de consumo de RAM (PSS), estabilidad térmica/FPS y autonomía de batería ejecutando Free Fire + música en segundo plano.
- Comportamiento real de los efectos DSP (`Equalizer`, `BassBoost`, `Virtualizer`) y eventos reales de Audio Focus / llamadas / auriculares Bluetooth en Android 9–11 del Galaxy A10.

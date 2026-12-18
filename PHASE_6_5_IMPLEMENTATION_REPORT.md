# AURORA — FASE 6.5: Informe de Implementación

**Fase:** 6.5 — Sistema avanzado de personalización visual, temas dinámicos, perfiles y widgets Android  
**Estado:** Implementada y verificada en entorno JVM/Robolectric + compilación APK + Lint  
**Alcance respetado:** Únicamente Fase 6.5. **Fase 6.6 NO iniciada.**

---

## 1. Resumen ejecutivo

Se implementó la evolución de personalización visual de AURORA sobre la arquitectura nativa existente (Kotlin, Android Views, XML, ViewBinding, `RecyclerView`, Media3/ExoPlayer, `MediaSessionService`, Room v4 sin cambios, DataStore y Coroutines), añadiendo:

- **8 temas completos** con tokens semánticos propios y contraste WCAG AA verificado (`>= 4.5:1` texto primario y secundario sobre canvas).
- **Motor unificado de color dinámico de carátula** reutilizando `AuroraArtworkPalette` y `ArtworkCache` (sin extractores duplicados), con 4 modos (`Carátula`, `Manual`, `Del tema`, `Desactivado`) y 6 muestras de acento manual contrastadas.
- **6 perfiles visuales curados** (`Default`, `Minimal`, `Immersive`, `AMOLED`, `Dynamic`, `Gaming`) independientes del ecualizador DSP; cualquier ajuste individual pasa automáticamente al estado `Personalizado` (`CUSTOM`) sin alterar las especificaciones de fábrica.
- **Personalización granular de Now Playing y MiniPlayer** (información secundaria, vista previa de letras, modo compacto, estilo de barra de progreso, estilo de botón principal, intensidad decorativa y conmutador de animaciones sujeto al motor Gaming Extreme y a la escala del sistema).
- **2 widgets reales de Android (`4×1` y `4×2`)** basados en `RemoteViews` y guiados estrictamente por eventos (`updatePeriodMillis="0"`), conectados al único `AuroraPlaybackService` existente, con bitmaps seguros para Binder (`≤ 144 px`, `RGB_565`), `PendingIntent` inmutables y soporte seguro para estado detenido, desconectado, sin carátula y Gaming Extreme.

Durante las pruebas automatizadas se detectó y corrigió un bug real de ciclo de vida en `PersonalizationFragment`: al recrear `MainActivity` por un cambio de tema, `onViewStateRestored()` restauraba el estado previo de los `Switch`/`SeekBar` con `syncingUi == false` y sobrescribía el perfil visual recién seleccionado hacia `CUSTOM`. Se corrigió protegiendo los listeners con `viewStateRestored` hasta completar `super.onViewStateRestored()`.

---

## 2. Arquitectura preservada y restricciones verificadas

| Restricción | Estado |
|---|---|
| Kotlin nativo + Android Views + XML + ViewBinding | Preservado |
| Sin Jetpack Compose / sin `setContent` | Verificado |
| Reproductor único Media3 / ExoPlayer (`AuroraPlaybackService`) | Preservado |
| Room DB v4 sin cambios de esquema ni migraciones destructivas | Preservado |
| Sin servicios de streaming ni backend remoto | Preservado |
| Sin permiso `INTERNET` | Verificado con `aapt2 dump badging` |
| Sin dependencias Gradle nuevas | Preservado |
| Sin `RenderEffect` ni desenfoque continuo | Preservado |
| Compatibilidad `minSdk 24`, `targetSdk 36`, `compileSdk 36` | Preservado |
| Identidad `AURORA` y todos los IDs de vistas previos | Preservados |

---

## 3. Respaldo previo y seguridad de cambios

- Directorio de respaldo: `.backups/phase_6_5/` (sin modificar respaldos de Fases 6.1–6.4).
- Manifiesto de integridad: `.backups/phase_6_5/MANIFEST_SHA256.txt`.
- Verificación SHA-256 de copias de respaldo: **`21/21` intactas**.
- De los 21 archivos respaldados, 16 fueron modificados durante Fase 6.5 y 5 permanecieron sin cambios.

---

## 4. Sistema de 8 temas completos y contraste

Se añadieron y resolvieron centralizadamente mediante `AuroraThemeResolver`:

1. `AURORA_DARK` (`Theme.AuroraMusic`)
2. `AURORA_LIGHT` (`Theme.AuroraMusic.Light`)
3. `MIDNIGHT` (`Theme.AuroraMusic.Midnight`)
4. `AMOLED_BLACK` (`Theme.AuroraMusic.Amoled`)
5. `OCEAN` (`Theme.AuroraMusic.Ocean`)
6. `VIOLET` (`Theme.AuroraMusic.Violet`)
7. `EMERALD` (`Theme.AuroraMusic.Emerald`)
8. `SUNSET` (`Theme.AuroraMusic.Sunset`)

- Paletas definidas en `app/src/main/res/values/colors.xml` y estilos en `app/src/main/res/values/themes.xml` sobrescribiendo atributos Material y tokens `auroraColor*`.
- `MainActivity` y `VideoPlayerActivity` aplican el tema mediante `AuroraThemeResolver.applyThemeToActivity(...)`.
- En modo `SYSTEM`, `resolveThemeStyle` alterna entre el preset oscuro elegido y `Theme.AuroraMusic.Light`.
- Las pruebas automatizadas validaron **8 estilos distintos**, correspondencia de `isLight` y contraste WCAG AA **`>= 4.5:1`** tanto para texto primario como secundario sobre el canvas real de cada uno de los 8 temas.

---

## 5. Motor de color dinámico de carátula

- Se reutilizó `AuroraArtworkPalette` y `ArtworkCache` (`LruCache(32)`, `Semaphore(2)`, `RGB_565` en hardware de baja RAM) sin crear extractores paralelos.
- Nuevo método `AuroraArtworkPalette.buildManualAccentPalette(...)` conectado al mismo pipeline `buildCheckedPalette(...)` con verificación WCAG AA.
- Modos implementados (`DynamicColorMode`):
  - `ARTWORK_DYNAMIC`: extrae paleta real de la carátula con fallback si la imagen es nula o neutra/gris.
  - `MANUAL_ACCENT`: aplica cualquiera de las 6 muestras manuales (`MANUAL_SWATCHES`) con contraste verificado.
  - `THEME_ACCENT`: respeta el acento del tema activo sin tintar desde la carátula.
  - `DISABLED`: desactiva por completo tintes dinámicos (y se fuerza también en Gaming Extreme).

---

## 6. Perfiles visuales curados e independencia del audio/EQ

Se implementaron en `AuroraThemeResolver.specForVisualProfile(...)` y se aplican atómicamente con `AuroraPreferences.applyVisualProfile(...)`:

- `DEFAULT`, `MINIMAL`, `IMMERSIVE`, `AMOLED`, `DYNAMIC`, `GAMING` (más estado derivado `CUSTOM`).
- **Independencia verificada:** las pruebas confirman que cambiar entre los 6 perfiles visuales no modifica `eqEnabled`, `eqPresetId` ni `eqBandLevelsMb`.
- Cualquier ajuste individual de apariencia marca `visualProfile = CUSTOM` sin mutar la definición del preset original.
- El perfil `GAMING` (y el modo `GAMING_EXTREME` del motor) anula `decorativeIntensity`, oculta vistas decorativas/letras/carátulas según política y bloquea animaciones mediante `AuroraPersonalizationRuntime.effectiveAnimationsEnabled(context, engineAllows)`.

---

## 7. Personalización de Now Playing y MiniPlayer

Preferencias persistidas en DataStore (`AuroraPreferences`):

- `npShowSecondaryInfo` (muestra/oculta `npHeaderPills` y `npPlaybackStatus`).
- `npShowLyricsPreview` (habilita/oculta vista previa de letras en Now Playing).
- `npCompactLayout` (ajusta tamaño de marco/carátula entre `264/240 dp` y `208/188 dp`).
- `npProgressStyle` (`STANDARD`, `THIN`, `CAPSULE`).
- `npControlStyle` (`FILLED`, `OUTLINED`, `MINIMAL`) mediante `AuroraThemeResolver.buildControlDrawable(...)`.
- `decorativeIntensity` (`0f..1f`, controla alfa de `npArtworkAura`).
- `animationsEnabledPref` (conmutador de animaciones/transiciones combinado con `engineAllows` y animadores del sistema).
- `miniCompactMode` (oculta `miniArtist` y compacta el relleno en MiniPlayer).

---

## 8. Estudio de Personalización y Ajustes

- `fragment_personalization.xml`: se añadieron 5 secciones nuevas usando superficies planas Nivel 1 (`@drawable/bg_surface_group`, **0 `GlassCard` anidados adicionales**) y objetivos táctiles de `48 dp`:
  - Perfiles visuales (`chip_vp_*` + nota de independencia del EQ).
  - 8 temas completos (`chip_tp_*`).
  - Color dinámico (`chip_dc_*`) + fila de 6 muestras manuales con `contentDescription`.
  - Personalización del reproductor (progreso, botón principal, slider decorativo y switches).
  - Widgets de inicio (estado real detectado, switches de carátula y progreso, botón de actualización manual).
- Todos los IDs previos de `fragment_personalization.xml` fueron preservados.
- `SettingsFragment` ahora refleja `prefs.themePreset.label` y `prefs.visualProfile.label` en sus resúmenes.
- `PersonalizationFragment.onViewStateRestored(...)` protege la restauración de estado de `Switch`/`SeekBar` para impedir que una recreación por tema sobrescriba DataStore.

---

## 9. Widgets reales de Android (`4×1` y `4×2`)

### Archivos nuevos creados

- `app/src/main/java/com/example/widget/AuroraWidgetState.kt`
- `app/src/main/java/com/example/widget/AuroraWidgetRenderer.kt`
- `app/src/main/java/com/example/widget/AuroraWidgetDispatcher.kt`
- `app/src/main/java/com/example/widget/AuroraWidgetSmallProvider.kt`
- `app/src/main/java/com/example/widget/AuroraWidgetLargeProvider.kt`
- `app/src/main/res/layout/widget_aurora_4x1.xml`
- `app/src/main/res/layout/widget_aurora_4x2.xml`
- `app/src/main/res/xml/aurora_widget_4x1_info.xml`
- `app/src/main/res/xml/aurora_widget_4x2_info.xml`
- `app/src/main/res/drawable/bg_widget_dark.xml`, `bg_widget_light.xml`, `bg_widget_amoled.xml`, `bg_widget_play_btn.xml`

### Características técnicas

- `updatePeriodMillis="0"` (100% orientados a eventos; **sin polling de 1 s ni servicios adicionales**).
- `AuroraWidgetRenderer.toBinderSafeBitmap`: reduce cualquier carátula a `≤ 144 px` en formato `RGB_565` (máximo ~41 KB), evitando errores de límite Binder (`TransactionTooLargeException`).
- `PendingIntent` creados siempre con `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE`.
- Reutilización de strings existentes `cd_prev_track` y `cd_next_track` en controles de transporte (`48 dp × 48 dp`).
- En `AuroraPlaybackService`: `WeakReference` a la instancia activa (`getActiveInstance()`), `handleWidgetCommand`, restauración en frío desde DataStore cuando procede y empuje asíncrono de estado en cambios de pista, reproducción, perfil Gaming, tema y preferencias de widget, además de estado desconectado en `onDestroy()`.
- Seguridad Android 12+: si el servicio está vivo se despacha directamente; en frío solo se invoca `startForegroundService` en `ACTION_PLAY_PAUSE` si existe pista conocida (`hasKnownTrack`), con respaldo seguro abriendo `MainActivity`.

---

## 10. Archivos modificados y creados (resumen)

**Modificados:**
- `app/src/main/AndroidManifest.xml` (registro de 2 `<receiver>` de widget; sin nuevos permisos)
- `app/src/main/java/com/example/domain/model/Models.kt`
- `app/src/main/java/com/example/preferences/AuroraPreferences.kt`
- `app/src/main/java/com/example/ui/common/AuroraArtworkPalette.kt`
- `app/src/main/java/com/example/ui/common/AuroraPersonalizationRuntime.kt`
- `app/src/main/java/com/example/presentation/MainViewModel.kt`
- `app/src/main/java/com/example/MainActivity.kt`
- `app/src/main/java/com/example/ui/video/VideoPlayerActivity.kt`
- `app/src/main/java/com/example/service/AuroraPlaybackService.kt`
- `app/src/main/java/com/example/ui/player/NowPlayingFragment.kt`
- `app/src/main/java/com/example/ui/personalization/PersonalizationFragment.kt`
- `app/src/main/java/com/example/ui/settings/SettingsFragment.kt`
- `app/src/main/res/layout/fragment_personalization.xml`
- `app/src/main/res/values/colors.xml`, `themes.xml`, `strings.xml`

**Creados:**
- `app/src/main/java/com/example/ui/common/AuroraThemeResolver.kt`
- 5 clases en `app/src/main/java/com/example/widget/`
- 2 layouts de widget, 2 metadatos XML de widget, 4 drawables `bg_widget_*`
- `app/src/test/java/com/example/Phase65CustomizationThemesWidgetsTest.kt`
- `PHASE_6_5_IMPLEMENTATION_REPORT.md`

---

## 11. Resultados de pruebas automatizadas (`testDebugUnitTest`)

- Comando ejecutado: `./gradlew :app:testDebugUnitTest --console=plain`
- Resultado: **`BUILD SUCCESSFUL`** — **`16/16` suites, `122/122` pruebas superadas, `0` fallos, `0` errores, `0` omitidas.**

| Suite | Pruebas | Fallos | Errores | Omitidas |
|---|---:|---:|---:|---:|
| `AudioEnginePhase3Test` | 5 | 0 | 0 | 0 |
| `AuroraGamingEngineTest` | 2 | 0 | 0 | 0 |
| `AuroraRedesignRobolectricTest` | 22 | 0 | 0 | 0 |
| `AuroraUiRobolectricTest` | 4 | 0 | 0 | 0 |
| `ColdStartPreferencesTest` | 3 | 0 | 0 | 0 |
| `ExampleRobolectricTest` | 4 | 0 | 0 | 0 |
| `ExampleUnitTest` | 1 | 0 | 0 | 0 |
| `Phase4VideoAndRoomTest` | 11 | 0 | 0 | 0 |
| `Phase52CriticalFixesTest` | 20 | 0 | 0 | 0 |
| `Phase53FinalFixesTest` | 11 | 0 | 0 | 0 |
| `Phase5BrandAndNotificationTest` | 5 | 0 | 0 | 0 |
| `Phase61DesignTokensAndHierarchyTest` | 4 | 0 | 0 | 0 |
| `Phase62NowPlayingAndMiniPlayerTest` | 5 | 0 | 0 | 0 |
| `Phase63HomeLibrarySearchNavTest` | 7 | 0 | 0 | 0 |
| `Phase64LyricsStatsEqTest` | 9 | 0 | 0 | 0 |
| **`Phase65CustomizationThemesWidgetsTest`** | **9** | **0** | **0** | **0** |
| **TOTAL** | **122** | **0** | **0** | **0** |

**Incidentes detectados y resueltos durante verificación:**
1. En el primer enlace de recursos, `widget_aurora_4x1.xml` y `widget_aurora_4x2.xml` referenciaban `np_cd_prev`/`np_cd_next` (inexistentes); se reutilizaron `cd_prev_track` y `cd_next_track`.
2. Cuatro errores menores de compilación (`AuroraArtworkPalette` sin calificar en `MainActivity`, nulabilidad de `selectedArgb` en `PersonalizationFragment`, `androidx.appcompat.R.attr.colorPrimary` en `NowPlayingFragment`, `initialPrefs` duplicado en `VideoPlayerActivity`).
3. Bug real de ciclo de vida en `PersonalizationFragment`: la restauración de `Switch`/`SeekBar` tras `recreate()` devolvía el perfil visual a `CUSTOM`; corregido con guardia `viewStateRestored` en `onViewStateRestored()`.

---

## 12. Compilación e inspección del APK (`assembleDebug`)

- Comando ejecutado: `./gradlew :app:assembleDebug --console=plain` → **`BUILD SUCCESSFUL`** (14 s).
- Ruta: `app/build/outputs/apk/debug/app-debug.apk`.
- Tamaño: **`14,126,524` bytes (`13.47 MiB`)**.
- Comparación frente a línea base Fase 6.4 (`14,100,409` bytes): **`+26,115` bytes (`+25.50 KiB`)**.
- SHA-256: `53e6728d048eb6211fabb9caf3386a011030bed5f3f6b8caac7a7ede35c22693`.
- Firma verificada (`apksigner verify --verbose --print-certs`): **APK Signature Scheme v2 = `true`** (`CN=Android Debug, O=Android, C=US`, SHA-256 `25dc44e7a0fd89fd8ce001697d49fd79f060a8409c79e62dbe7982301d9b20c9`).
- Permisos (`aapt2 dump badging`, `package: com.aistudio.auroramusic.k9v2qx`, `versionName: 1.0.0`, `targetSdkVersion: 36`, `application-label: AURORA`):
  - `READ_MEDIA_AUDIO`
  - `READ_MEDIA_VIDEO`
  - `READ_EXTERNAL_STORAGE` (`maxSdkVersion=32`)
  - `FOREGROUND_SERVICE`
  - `FOREGROUND_SERVICE_MEDIA_PLAYBACK`
  - `POST_NOTIFICATIONS`
  - `WAKE_LOCK`
  - `ACCESS_NETWORK_STATE`
  - `com.aistudio.auroramusic.k9v2qx.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
  - **Confirmado: NO incluye `android.permission.INTERNET`.**

---

## 13. Resultados de análisis estático (`lintDebug`)

- Comando ejecutado: `./gradlew :app:lintDebug --console=plain` → **`BUILD SUCCESSFUL`**.
- **Errores:** **`0`**.
- **Advertencias:** **`571`** (`+14` respecto a la línea base de Fase 6.4 de `557`).
- Desglose por categoría: `Internationalization: 383`, `Performance: 60`, `Correctness: 48`, `Productivity: 41`, `Usability: 16`, `Usability:Icons: 10`, `Correctness:Messages: 8`, `Internationalization:Bidirectional Text: 3`, `Security: 1` (preexistente `ExportedService` en `AuroraPlaybackService`), `Usability:Typography: 1`.
- Principales advertencias en archivos tocados por Fase 6.5 (48 avisos informativos/warning no bloqueantes):
  - `UnusedAttribute` en `aurora_widget_4x1_info.xml` / `aurora_widget_4x2_info.xml` para `previewLayout`, `targetCellWidth`, `targetCellHeight` (API 31+, ignorados de forma segura en API 24–30).
  - `NestedWeights` y `SmallSp` (`10sp`) en `widget_aurora_4x2.xml`.
  - `TooManyViews` y `SmallSp`/`HardcodedText` preexistentes en `fragment_personalization.xml` (se usaron `@string/...` en todas las etiquetas nuevas de Fase 6.5).
  - `UseKtx` en `AuroraWidgetRenderer.kt` (`Bitmap.createScaledBitmap` vs KTX `scale`) y `SetTextI18n` en `PersonalizationFragment.kt`.

---

## 14. Rendimiento y presupuesto de memoria (gama baja / 2 GB RAM)

- Cero servicios en segundo plano nuevos y cero temporizadores de sondeo para widgets (`updatePeriodMillis="0"`).
- Cero `GlassCard` anidados nuevos en `fragment_personalization.xml` (se emplearon contenedores planos `@drawable/bg_surface_group`).
- Carátulas en widgets acotadas a `≤ 144 px` en `RGB_565` (~41 KB máx.), por debajo del presupuesto Binder.
- Sin `RenderEffect`, sin blur dinámico y sin dependencias nuevas (+25.5 KiB totales en APK).
- Gaming Extreme sigue desactivando efectos decorativos, animaciones, carátulas de widget y progreso en widget 4×2.

---

## 15. Accesibilidad

- Todos los nuevos controles interactivos (chips, switches, sliders, muestras manuales de color y botones de widget) respetan `48 dp × 48 dp` de área táctil.
- Las 6 muestras manuales de acento incluyen `contentDescription` (`Cian`, `Esmeralda`, `Violeta`, `Coral`, `Ámbar`, `Turquesa`).
- Los controles de transporte de widgets declaran `contentDescription` (`cd_prev_track`, `cd_next_track`, `np_cd_play`/`np_cd_pause`).
- Contraste WCAG AA (`>= 4.5:1`) comprobado mediante pruebas automáticas en los 8 temas completos.

---

## 16. Limitaciones conocidas y divulgación honesta

1. **Sin validación en hardware físico Samsung Galaxy A10 (`SM-A105M`):** No se dispone de emulador físico ni ADB en este entorno; no se midieron tiempos reales de frame, PSS en dispositivo real ni comportamiento térmico en Exynos 7884 / Mali-G71 MP2.
2. **Pruebas Robolectric ejecutadas en SDK 36:** El runtime offline no incluye el jar de Robolectric para API 30 (Android 11).
3. **Restricciones de inicio en segundo plano en Android 12+ para widgets:** Si el sistema ha terminado completamente `AuroraPlaybackService` y el usuario pulsa Play en el widget desde segundo plano, Android puede denegar `startForegroundService()` según política del SO/fabricante; el código captura esa condición y recurre de forma segura a abrir `MainActivity`.
4. **Progreso en widget `4×2` orientado a eventos:** Por diseño de ahorro de batería y CPU, la barra de progreso no hace polling cada segundo; se actualiza en transiciones de pista, cambios de estado y refrescos manuales/de preferencias.

---

## 17. Riesgos pendientes para seguimiento (sin iniciar Fase 6.6)

- Validar manualmente en Samsung Galaxy A10 (`SM-A105M`, Android 11) la fluidez de `PersonalizationFragment`, el tamaño/legibilidad de los widgets `4×1` y `4×2` en One UI Home y el arranque en frío desde widget.
- Considerar migrar los `HardcodedText` preexistentes de `fragment_personalization.xml` a `strings.xml` y evaluar una reducción de `NestedWeights` en `widget_aurora_4x2.xml` en una futura iteración de limpieza.
- Revisar el uso de `update_app_widget` en lanzadores de terceros con temas claros/oscuros.

---

## 18. Verificación de estado final de Fase 6.5

- [x] 8 temas completos operativos y contrastados (`>= 4.5:1`).
- [x] 4 modos de color dinámico + 6 muestras manuales con fallback y caché reutilizado.
- [x] 6 perfiles visuales independientes del ecualizador + estado `CUSTOM`.
- [x] Personalización de Now Playing y MiniPlayer persistida en DataStore.
- [x] Widgets `4×1` y `4×2` reales, `RemoteViews` seguros, `≤ 144 px RGB_565`, `PendingIntent` inmutables.
- [x] `16/16` suites / `122/122` tests pasando (`0` fallos).
- [x] `assembleDebug` OK (`14,126,524` bytes, v2 signed, sin `INTERNET`).
- [x] `lintDebug` OK (`0` errores, `571` warnings).
- [x] Backups `.backups/phase_6_5/` verificados `21/21`.
- [x] Bug de `onViewStateRestored` en `PersonalizationFragment` detectado y corregido.

---

## 19. Confirmación de alcance

**Fase 6.5 finalizada.** No se ha iniciado ni modificado ningún componente perteneciente a la **Fase 6.6**.

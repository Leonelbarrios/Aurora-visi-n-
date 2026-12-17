# AURORA — Hoja de Ruta de Evolución Visual y Funcional (`PHASE_6_ROADMAP.md`)

> **Estado actual:** Fase 6.0 (Investigación, auditoría y definición documental). **Ninguna subfase de implementación ha comenzado.**  
> **Principios innegociables:** Mantener Kotlin + Android Views + XML (sin Compose), 100 % offline (sin `INTERNET`), `minSdk 24` / Android 11, Room v3 con migraciones no destructivas (si hiciera falta en futuras versiones), integridad total de motores de audio/vídeo/SAF/Gaming y aprobación explícita del usuario antes de iniciar cada etapa.

---

## Visión General de Etapas (Fase 6.1 a Fase 6.6)

```text
[6.0] Diseño + Auditoría + Presupuesto (Actual — Cerrada tras aprobación)
  └─▶ [6.1] Tokens, Tipografía y Desaturación de Superficies (Base XML)
        ├─▶ [6.2] Rediseño de Now Playing, MiniPlayer y Color Adaptativo WCAG
        ├─▶ [6.3] Rediseño de Inicio, Biblioteca, Vídeos y Personalización
        └─▶ [6.4] Letras Locales Offline (.lrc / USLT) + Detalles Técnicos de Pista
              └─▶ [6.5] Resumen Musical Local (desde Room track_stats) + Widgets 4×1 / 4×2
                    └─▶ [6.6] Auditoría Final de Rendimiento, Accesibilidad y Regresión APK
```

---

## Subfase 6.1 — Sistema de Tokens, Tipografía y Jerarquía de 5 Superficies

- **Objetivo:** Materializar `AURORA_DESIGN.md` en los recursos base sin romper pantallas ni motores existentes.
- **Alcance técnico:**
  - Formalizar estilos tipográficos `TextAppearance.Aurora.*` en `themes.xml` (`Outfit` + `Plus Jakarta Sans` + `tnum` para tiempos).
  - Separar visualmente los 5 niveles de superficie: crear contenedores Nivel 1 (`bg_surface_group.xml`) y Nivel 2 (`bg_list_row_selector.xml`) para liberar las filas de lista de `GlassCard`.
  - Migrar `AuroraTrackRow` (y filas repetitivas como `item_track.xml`, `item_queue_track.xml`, `item_video_list.xml`, `item_group_row.xml`) de bordes `GlassCard` pesados a Nivel 2 limpio con estado `Playing Now`.
  - Corregir tamaños táctiles `< 48dp` en badges/controles interactivos (`np_format_badge`, `np_speed_badge`, etc.).
- **Dependencias:** Aprobación de Fase 6.0.
- **Riesgos y mitigación:** *Riesgo:* que alguna vista dependa de `itemView as? GlassCard` en adaptadores (detectado en `GroupAdapter.kt` línea 92: `itemView as? GlassCard`). *Mitigación:* actualizar los adaptadores para usar una interfaz/helper común de estado seleccionado sin requerir herencia de `GlassCard`.
- **Criterio de aceptación:** Reducción >= 60 % de usos de `GlassCard` en layouts repetitivos; 100 % de tests unitarios/Robolectric actuales pasando; compilación limpia.

---

## Subfase 6.2 — Now Playing, MiniPlayer y Colorimetría Adaptativa WCAG

- **Objetivo:** Convertir `NowPlayingFragment` y `AuroraMiniPlayer` en el referente visual de AURORA, compitiendo directamente con reproductores modernos.
- **Alcance técnico:**
  - Implementar selector cromático HSV dominante/vibrante con guardia de contraste WCAG AA dentro de `ArtworkCache` (respetando `engineSpec.dynamicArtworkColors`).
  - Aumentar resolución controlada de carátula en *Now Playing* (`384px` en `Calidad visual`, `240px` en `Equilibrado`) manteniendo `RGB_565` en dispositivos low-RAM.
  - Refinar jerarquía de `fragment_now_playing.xml` (carátula más protagonista, tiempos `tnum`, área táctil `>= 48dp`, botón Play/Pause `68–72dp`, micro-transiciones `alpha`/`translationY` gobernadas por `animationsEnabled`).
  - Pulir `AuroraMiniPlayer` (`activity_main.xml`) con progreso integrado limpio y transición suave de pista.
- **Dependencias:** Subfase 6.1.
- **Riesgos y mitigación:** *Riesgo:* contraste pobre en portadas muy claras o muy oscuras, o picos de RAM en Galaxy A10. *Mitigación:* mezclar siempre el color extraído con `auroraColorCanvas` (>= 72 % oscuro / >= 82 % claro) y añadir test unitario de contraste y caché acotada.
- **Criterio de aceptación:** Pruebas unitarias del extractor HSV + contraste; cero incremento de `LruCache` en low-RAM; UI validada en modo Oscuro, Claro y `GAMING_EXTREME`.

---

## Subfase 6.3 — Cohesión de Inicio, Biblioteca, Vídeos y Estudio de Personalización

- **Objetivo:** Aplicar la nueva jerarquía visual limpia a las pantallas principales sin perder ninguna función de audio, vídeo o SAF.
- **Alcance técnico:**
  - `HomeFragment`: limpiar densidad de cajas en `fragment_home.xml` (de 28 `GlassCard` a solo Hero *Continuar escuchando/viendo* + bloques clave Nivel 3); mejorar tarjetas horizontales.
  - `LibraryFragment` / `VideosFragment` / `PlaylistDetailFragment`: cabeceras editoriales más claras en álbum/artista/playlist/colección y rejillas (`item_group_grid.xml`, `item_video_grid.xml`) con esquinas concéntricas y sin ruido de bordes.
  - `PersonalizationFragment` y `Settings*Fragment`: agrupar opciones con superficies Nivel 1 en lugar de decenas de `GlassCard` idénticas; añadir presets curados coherentes (incluyendo sugerencia opcional de perfil EQ).
  - Paridad SAF en Audio: reflejar estado de carpetas SAF de música revocadas igual que en vídeo.
- **Dependencias:** Subfase 6.1.
- **Riesgos y mitigación:** *Riesgo:* romper `testTag`/IDs usados en adaptadores o navegación de `MainActivity`. *Mitigación:* mantener intactos los IDs funcionales de ViewBinding y lógica de `MainViewModel`.
- **Criterio de aceptación:** Todas las pantallas navegables sin regresión de `BackHandler`/backstack ni pérdida de estados de scroll o selección múltiple.

---

## Subfase 6.4 — Motor de Letras Locales Offline (`.lrc` + Embebidas) e Info de Pista

- **Objetivo:** Cubrir una de las mayores ventajas percibidas de Voxtrona de forma 100 % offline y veraz.
- **Alcance técnico:**
  - Parser puro en Kotlin para archivos `.lrc` (LRC estándar con timestamps `[mm:ss.xx]`, múltiples marcas por línea y metadatos opcionales `[offset:]`), buscando archivo hermano local por URI/SAF o `MediaStore` sin acceso a red.
  - Lectura opcional de etiquetas de letra embebida (`USLT`) cuando sea accesible vía descriptor local en IO, con caché acotada en memoria por pista activa.
  - Vista de letras integrada en `NowPlayingFragment` (conmutando suavemente sobre el área de carátula o en panel dedicado): resaltado de línea activa sincronizada con el sondeo de posición, tap-to-seek por línea, y **estado vacío honesto** (*"Esta canción no incluye archivo .lrc ni letra embebida"*).
  - Diálogo/hoja de detalles técnicos de pista (formato, tamaño, duración, origen MediaStore/SAF).
- **Dependencias:** Subfase 6.2.
- **Riesgos y mitigación:** *Riesgo:* escaneo de `.lrc` bloqueando reproducción o fallando con permisos Scoped Storage de Android 11. *Mitigación:* carga perezosa en `Dispatchers.IO` solo al abrir/mostrar pista, tolerando `SecurityException` y retornando estado vacío limpio.
- **Criterio de aceptación:** Suite de tests unitarios del parser `.lrc` (timestamps múltiples, offsets, archivos malformados, UTF-8) y verificación de cero I/O en hilo principal.

---

## Subfase 6.5 — Resumen Musical Local (Room `track_stats`) y Widgets de Inicio (`4×1`, `4×2`)

- **Objetivo:** Explotar los datos reales que AURORA ya guarda localmente y dar presencia en el launcher Android.
- **Alcance técnico:**
  - Consultas DAO de solo lectura sobre `track_stats` (`playCount`, `lastPlayedAtMs`, `isFavorite`) unidas al catálogo en `MainViewModel`: Top canciones reproducidas, Top artistas locales, total de reproducciones y favoritos destacados — **todo offline y sin alterar el esquema Room v3**.
  - Tarjeta/hoja **"Tu Resumen Musical"** accesible desde Inicio.
  - Implementar `AuroraWidgetSmallProvider` (`4×1`) y `AuroraWidgetLargeProvider` (`4×2`) con `RemoteViews`, actualizados únicamente por transiciones de `AuroraPlaybackService` (pista, play/pause, favorito) mediante `PendingIntent` seguros y carátula `160px RGB_565` (respetando `GAMING_EXTREME`).
- **Dependencias:** Subfases 6.2 y 6.3.
- **Riesgos y mitigación:** *Riesgo:* `RemoteViews` excediendo límite de tamaño de transacción `Binder` si se envía un bitmap grande. *Mitigación:* forzar escalado máximo `160×160 px RGB_565` (~50 KB) antes de `setImageViewBitmap`.
- **Criterio de aceptación:** Tests Robolectric de cálculo de resumen desde `AuroraDao` y de actualización de `RemoteViews` sin excepciones de tamaño ni fugas.

---

## Subfase 6.6 — Auditoría Final de Rendimiento, Accesibilidad y Cierre de Fase 6

- **Objetivo:** Validar que toda la evolución visual y funcional respeta el presupuesto del Samsung Galaxy A10 y no introduce regresiones sobre Fase 5.
- **Alcance técnico:**
  - Revisión de `overdraw`, profundidad de jerarquías XML, compuertas de `AuroraGamingEngine` (`Calidad visual`, `Equilibrado`, `Alto rendimiento`), áreas táctiles `>= 48dp`, contraste WCAG AA y TalkBack.
  - Ejecución completa de suite unitaria + Robolectric, compilación Debug/Release APK (`./gradlew :app:testDebugUnitTest` + `compile_applet`) e informe de verificación técnica honesto señalando pruebas pendientes en hardware físico Galaxy A10.
- **Dependencias:** Subfases 6.1–6.5.
- **Criterio de aceptación:** 100 % de pruebas automatizadas en verde, APK compilado con incremento de tamaño justificado y cero regresiones en audio, vídeo, subtítulos, EQ o SAF.

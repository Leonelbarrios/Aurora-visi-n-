# AURORA — Sistema de Diseño Visual (`AURORA_DESIGN.md`)

> **Documento normativo de diseño para Android Views + XML (Fase 6.0)**  
> **Pila objetivo:** Kotlin · Android Views · XML · Material Components 3 (`1.12.0`) · Media3 (`1.5.1`)  
> **Restricción de arquitectura:** Sin Jetpack Compose, sin blur dinámico dependiente de `RenderEffect` (API 31+), 100 % offline y optimizado para Android 11 (`minSdk 24`, dispositivo de referencia Samsung Galaxy A10 `SM-A105M`, 2 GB RAM).

---

## 1. Filosofía Visual y Principios Rectores

AURORA adopta lecciones estructurales del ecosistema `VoltAgent/awesome-design-md` (`spotify/DESIGN.md`, `apple/DESIGN.md`, `linear/DESIGN.md`) traducidas al contexto real de un reproductor **multimedia local (música y vídeo) en Android Views + XML**:

1. **Lienzo silencioso, contenido protagonista (de `spotify/DESIGN.md`):** la interfaz debe ser mayoritariamente acromática (obsidiana o grafito profundo en oscuro; porcelana fría en claro). La carátula del álbum, la miniatura del vídeo y el estado activo de reproducción aportan el color emocional; los contenedores no deben competir con el arte.
2. **Aire, tipografía y jerarquía por contraste tonal (de `apple/DESIGN.md`):** el cromado visual retrocede. Se evita rodear cada fila, cabecera y botón con cajas y bordes visibles. La jerarquía se construye mediante contraste tipográfico (`Outfit` + `Plus Jakarta Sans`), escala de espaciado y 5 niveles de superficie bien diferenciados.
3. **Precisión técnica y bordes finos (de `linear/DESIGN.md`):** en las pocas superficies que sí merecen tratamiento cristalino (*Liquid Glass* simulado sin blur en GPU), se emplea un relleno tonal sólido de una sola pasada con borde especular sutil de `1dp`, eliminando sombras pesadas o elevaciones anidadas.
4. **Identidad propia (Aurora Boreal + Cristal Nocturno):** a diferencia de reproductores genéricos de tarjetas idénticas, AURORA combina una atmósfera sutil en la parte superior del lienzo, tipografía editorial limpia, un reproductor protagonista (*Now Playing*) guiado por el acento real de la carátula (con control estricto de contraste WCAG AA) y compatibilidad completa con el motor de ahorro **Aurora Gaming Engine**.
5. **Rendimiento como estética:** una animación fluida a 60 fps en un teléfono de 2 GB de RAM transmite más calidad que un efecto translúcido que provoque *jank*. Ningún efecto visual puede romper el presupuesto de cuadro (`16.6 ms`) ni requerir APIs inexistentes en Android 11.

---

## 2. Diagnóstico del Estado Actual (Auditoría Real)

La inspección del código actual (`AuroraGlassComponents.kt`, `AuroraCompositeComponents.kt`, `colors.xml`, `themes.xml` y los 36 layouts XML) confirma una base sólida pero con un defecto estructural clave:

- **Saturación de `GlassCard`:** existen **57 usos directos** de `<com.example.ui.glass.GlassCard>`, `AuroraGlassCard`, `AuroraTrackRow` (`: GlassCard`) y `AuroraPlaylistCard` (`: GlassCard`) repartidos en 32 archivos XML. Actualmente tanto un hero de Inicio como una fila común de canción (`item_track.xml`), una barra de búsqueda o un grupo de ajustes reciben borde + drawable mutado en runtime (`applyGlassBackground()`).
- **Colorimetría de carátula rudimentaria:** `ArtworkCache.extractAccentArgb()` promedia un grid 4×4 en RGB lineal, produciendo tonos apagados o marrones en portadas complejas y sin validar luminancia/contraste frente al texto.
- **Tipografía inconsistente:** aunque `outfit.ttf` y `plus_jakarta_sans.ttf` están empaquetados y existen `AuroraDisplayTitle` y `AuroraBodyText`, muchos `TextView` declaran `fontFamily` y tamaños (`10.5sp`, `11.5sp`, `13.5sp`, `14.5sp`) de forma dispersa sin escala formal ni cifras tabulares (`tnum`) en contadores.

---

## 3. Jerarquía Semántica de Superficies (Antídoto contra el exceso de `GlassCard`)

Para eliminar la uniformidad visual y reducir la sobreimpresión (*overdraw*) en Mali-G71 MP2, toda pantalla de AURORA debe usar exactamente **5 niveles semánticos**. **`GlassCard` queda restringido exclusivamente a los Niveles 3 y 4.**

| Nivel | Nombre Semántico | Uso Exclusivo | Tratamiento Visual (Views/XML) | ¿Usa `GlassCard`? |
| :--- | :--- | :--- | :--- | :--- |
| **Nivel 0** | **Canvas Base** | Fondo raíz de `MainActivity`, `NowPlaying`, pantallas de biblioteca y ajustes. | Color sólido `?attr/auroraColorCanvas` o fondo prehorneado `bg_aurora_backdrop` (sin bordes, sin elevación). En `GAMING_EXTREME`, color sólido puro. | **No** |
| **Nivel 1** | **Grupo / Sección Empotrada** | Contenedores de ajustes agrupados, bloques de metadatos, cabecera de filtros, buscador integrado. | Fondo tonal plano sin borde pesado (`?attr/auroraColorCardBalanced` o `?attr/auroraColorCardSolid`) con radio de `16dp` y sin sombra (`elevation = 0dp`). | **No** |
| **Nivel 2** | **Fila de Lista y Tarjeta Ligera** | Filas de canciones (`item_track.xml`), cola (`item_queue_track.xml`), historial, tarjetas secundarias horizontales. | **Sin caja ni borde permanente.** Fondo transparente en reposo con `selectableItemBackground` o divisor sutil de `1dp` (`?attr/auroraColorBorderSubtle`). Estado activo/reproduciendo resaltado con tinte suave `?attr/auroraColorCardSelected` + indicador lateral o ecualizador estático. | **No** *(migrar `AuroraTrackRow` fuera de `GlassCard`)* |
| **Nivel 3** | **Tarjeta Hero / Foco Principal** | Tarjetas destacadas en Inicio (*Continuar escuchando*, *Continuar viendo*), estado vacío/permisos y tarjetas primarias de acción. | Superficie elevada `?attr/auroraColorCard` -> `?attr/auroraColorCardBottom` con borde especular `1dp` (`?attr/auroraColorBorderSpecular`), máximo **2–3 por viewport**. | **Sí** |
| **Nivel 4** | **Chrome Flotante y Modales** | `AuroraMiniPlayer`, `AuroraGlassBottomBar`, `AuroraControlCenterSheet`, `GlassDialog`, `GlassSheet`. | Superficie de mayor separación visual (`?attr/auroraColorCardNav`, `?attr/auroraColorSheet`), borde superior especular y `elevation` acotada (`4dp–8dp`). | **Sí** |

### Regla de Oro de Densidad de Superficies
En cualquier pantalla con lista desplazable (Biblioteca, Vídeos, Colecciones, Búsqueda, Detalle de Playlist), **los ítems repetitivos del `RecyclerView` NO deben ser cajas con borde**. Solo el chrome flotante inferior y un eventual banner hero superior pueden portar estética Liquid Glass.

---

## 4. Tokens de Color y Sistema de Acentos

Todos los layouts y vistas deben referenciar atributos del tema (`?attr/auroraColor*`) definidos en `attrs.xml` y resueltos mediante `themes.xml`. Nunca se deben incrustar códigos hexadecimales directamente en los layouts.

### 4.1 Paleta Base — Modo Oscuro (*Aurora Nocturne*, por defecto)

| Token (`attrs.xml`) | Color Base (`colors.xml`) | Hex | Rol Funcional | Contraste sobre Canvas |
| :--- | :--- | :--- | :--- | :--- |
| `auroraColorCanvas` | `aurora_obsidian` | `#07090F` | Fondo raíz de aplicación | — |
| `auroraColorCardSolid` | `aurora_graphite_surface` | `#121927` | Superficies Nivel 1 y fallback de carátulas | — |
| `auroraColorCardBalanced` | `aurora_glass_balanced_fill` | `#0F1522` | Grupos empotrados y modo Gaming Equilibrado | — |
| `auroraColorCard` | `aurora_dark_card_top` | `#E2182236` | Gradiente superior Nivel 3 (Hero) | — |
| `auroraColorCardBottom` | `aurora_dark_card_bottom` | `#D8101726` | Gradiente inferior Nivel 3 | — |
| `auroraColorCardElevated` | `aurora_graphite_elevated` | `#1A2336` | Controles secundarios, pistas seleccionadas | — |
| `auroraColorCardNav` | `aurora_dark_nav_top` | `#EB121B2D` | MiniPlayer y barra inferior Nivel 4 | — |
| `auroraColorSheet` | `aurora_deep_graphite` | `#0D121D` | Hojas modales (`BottomSheet`) y diálogos | — |
| `auroraColorTextPrimary` | `aurora_soft_white` | `#F4F7FC` | Títulos, pista actual, etiquetas principales | **17.4 : 1** (AAA) |
| `auroraColorTextSecondary` | `aurora_muted_silver` | `#94A3B8` | Artista, álbum, duración, metadatos | **7.7 : 1** (AAA) |
| `auroraColorBorderSubtle` | `aurora_glass_border_subtle` | `#14FFFFFF` | Divisores de lista (8 % blanco) | — |
| `auroraColorBorderSpecular` | `aurora_dark_specular` | `#3BFFFFFF` | Borde superior cristalino Nivel 3/4 (23 % blanco) | — |

### 4.2 Paleta Base — Modo Claro (*Daylight Liquid Glass*)

| Token (`attrs.xml`) | Color Base (`colors.xml`) | Hex | Rol Funcional | Contraste sobre Surface |
| :--- | :--- | :--- | :--- | :--- |
| `auroraColorCanvas` | `aurora_light_canvas` | `#F0F5FD` | Fondo raíz claro | — |
| `auroraColorCardSolid` | `aurora_light_surface` | `#EBFFFFFF` | Superficie limpia | — |
| `auroraColorCardElevated` | `aurora_light_elevated` | `#DCE6EFFC` | Controles y chips secundarios | — |
| `auroraColorSheet` | `aurora_light_sheet` | `#F5F8FCFF` | Sheets y diálogos claros | — |
| `auroraColorTextPrimary` | `aurora_light_text` | `#0F172A` | Texto principal | **15.8 : 1** (AAA) |
| `auroraColorTextSecondary` | `aurora_light_muted` | `#475569` | Metadatos y subtítulos | **6.4 : 1** (AA+) |
| `auroraColorAccent` | `aurora_light_accent` | `#0284C7` | Acento cian legible en fondo claro | **4.6 : 1** (AA) |

### 4.3 Acentos Personalizables y Estados Semánticos

- **5 Acentos Oficiales (`AuroraAccentStyle`):**
  - **Cyan (Default):** `#38BDF8` (Dark) / `#0284C7` (Light)
  - **Emerald:** `#10B981` (Dark) / `#059669` (Light)
  - **Violet:** `#A78BFA` (Dark) / `#7C3AED` (Light)
  - **Coral:** `#FB7185` (Dark) / `#E11D48` (Light)
  - **Gold:** `#FBBF24` (Dark) / `#D97706` (Light)
- **Estados Semánticos Fijos:**
  - **Reproduciendo / Activo (`Playing`):** `?attr/auroraColorAccent` en texto/icono + relleno `?attr/auroraColorCardSelected`.
  - **Éxito / Completado (`Success`):** `#10B981` (`aurora_mint_active`).
  - **Advertencia / Permiso SAF revocado (`Warning`):** `#FBBF24` (`aurora_gold_accent`) sobre contenedor oscuro `#24FBBF24`.
  - **Error de decodificación / Archivo inaccesible (`Error`):** `#F43F5E` (`aurora_error_coral`) sobre `#24F43F5E`.

### 4.4 Reglas de Color Adaptativo por Carátula (*Dynamic Artwork Tint*)

Para competir visualmente en *Now Playing* sin producir tonos grises/barrosos ni texto ilegible:

1. **Extracción vibrante acotada (sin dependencia pesada):** en reemplazo del promedio RGB lineal actual, muestrear una miniatura ya decodificada (ej. `32×32` píxeles del thumbnail en caché), convertir a HSV/HSL, filtrar píxeles casi negros (`V < 0.14`), casi blancos (`V > 0.92`, `S < 0.15`) y grises planos (`S < 0.22`), y seleccionar el clúster cromático dominante con mayor puntuación `saturación * frecuencia`. Si ninguna muestra cumple umbral, usar `?attr/auroraColorAccent`.
2. **Guardia de Contraste WCAG AA:**
   - El color extraído **solo** se usa como **halo atmosférico (`alpha 0.22–0.32`)** detrás de la carátula y tinte ambiental del fondo superior, mezclándose siempre con `auroraColorCanvas` (`>= 72 %` oscuro en Dark, `>= 82 %` claro en Light).
   - Cuando se use como tinte de botón o barra de progreso en *Now Playing*, ajustar la luminancia relativa (`L`) para garantizar contraste `>= 4.5:1` con texto o `>= 3.0:1` con iconos/barras gráficas.
3. **Gobierno de Gaming Engine:** si `engineSpec.dynamicArtworkColors == false` (`GAMING_BALANCED` o `GAMING_EXTREME`), omitir por completo el cálculo cromático y mantener el tema estático.

---

## 5. Escala Tipográfica y Reglas XML

AURORA utiliza exclusivamente las fuentes locales empaquetadas en `res/font/`:
- **Display (`@font/outfit`):** títulos editoriales, encabezados de pantalla, título de canción en *Now Playing* y tarjetas Hero.
- **UI & Cuerpo (`@font/plus_jakarta_sans`):** filas, artistas, metadatos, botones, chips, navegación y controles.

| Rol Tipográfico (Estilo XML propuesto) | Fuente | Tamaño | Line Height | Peso | Letter Spacing | Uso |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| `TextAppearance.Aurora.DisplayLarge` | `outfit` | `28sp` | `34sp` | Bold (`700`) | `-0.02em` | Título editorial de Inicio |
| `TextAppearance.Aurora.DisplayMedium` | `outfit` | `22sp` | `28sp` | Bold (`700`) | `-0.015em` | Cabeceras de Biblioteca, Vídeos, Ajustes |
| `TextAppearance.Aurora.PlayerTitle` | `outfit` | `21sp` | `26sp` | Bold (`700`) | `-0.01em` | Título de canción en *Now Playing* (`maxLines=2`) |
| `TextAppearance.Aurora.SectionTitle` | `outfit` | `18sp` | `24sp` | SemiBold/Bold | `0em` | `AuroraSectionHeader` y títulos de Hero |
| `TextAppearance.Aurora.BodyStrong` | `plus_jakarta_sans` | `15sp` | `20sp` | SemiBold (`600`) | `0em` | Títulos en filas de lista y MiniPlayer |
| `TextAppearance.Aurora.Body` | `plus_jakarta_sans` | `13.5sp` | `19sp` | Regular (`400`) | `0em` | Artista/álbum en *Now Playing*, descripciones |
| `TextAppearance.Aurora.Caption` | `plus_jakarta_sans` | `12sp` | `16sp` | Medium (`500`) | `0.01em` | Subtítulos de filas, metadatos de tarjetas |
| `TextAppearance.Aurora.MicroBadge` | `plus_jakarta_sans` | `10.5sp` | `14sp` | Bold (`700`) | `0.05em` | Badges de formato (`FLAC`, `SAF`), etiquetas nav |
| `TextAppearance.Aurora.Timecode` | `plus_jakarta_sans` | `12sp` | `16sp` | Medium (`500`) | `0.02em` | Contadores (`0:00` / `-3:45`) con `fontFeatureSettings="tnum"` |

### Reglas Tipográficas Obligatorias
- Todo contador de tiempo (`np_time_elapsed`, `np_time_remaining`, duración en lista, temporizador de sueño) debe declarar `android:fontFeatureSettings="tnum"` para evitar vibración horizontal durante la reproducción.
- Prohibido truncar títulos principales a 1 línea cuando puedan respirar en 2 líneas (`NowPlaying`, `HomeHero`, `VideoPlayer` overlay).
- Todos los contenedores deben crecer verticalmente (`wrap_content`) al aumentar la escala de fuente del sistema hasta `1.3x`.

---

## 6. Espaciado, Cuadrícula y Radios de Esquina

### 6.1 Escala de Espaciado (Base 4dp / Cuadrícula 8dp)
- `aurora_space_xxs`: `4dp` — separación entre título y subtítulo o icono y etiqueta en chips compactos.
- `aurora_space_xs`: `8dp` — separación entre chips, botones secundarios y filas densas.
- `aurora_space_sm`: `12dp` — padding interno en filas y separación icono-texto en listas.
- `aurora_space_md`: `16dp` — **margen horizontal estándar de pantalla** y padding de tarjetas Hero.
- `aurora_space_lg`: `24dp` — separación vertical entre secciones distintas en Inicio y Ajustes.
- `aurora_space_xl`: `32dp` — respiro visual entre bloque de carátula y deck de controles en *Now Playing*.

### 6.2 Jerarquía de Radios de Esquina (`AuroraCornerStyle`: `ROUNDED` por defecto)
- **Píldora / Botón circular / Tab activo:** `999dp` (50 % en `ShapeAppearance.Aurora.Circle`).
- **Carátula Hero (*Now Playing*) y tarjetas Nivel 3:** `24dp` (`26dp` actual aceptable, normalizar a `24dp`; en modo `SHARP`: `12dp`; en `PILL`: `28dp`).
- **Chrome Flotante Nivel 4 (`MiniPlayer`, `BottomBar`, `BottomSheet`):** `24dp` (esquinas superiores `24dp` en sheets).
- **Miniaturas en rejilla y carátulas de fila:** aplicar **regla de concentricidad** (`radio_interno = radio_externo - padding_interno`), ej.: tarjeta de `18dp` con `6dp` de padding -> carátula de `12dp`; fila sin caja (`Nivel 2`) -> carátula de `10dp` (`48dp × 48dp`).

---

## 7. Transparencia, Bordes Especulares, Sombras y Gradientes

En Android 11 sobre GPU Mali-G71 MP2 (Galaxy A10):
1. **Cero `RenderEffect` obligatorio:** los efectos visuales deben funcionar idénticamente en API 24–30 mediante degradados lineales sutiles (`GradientDrawable` o `<shape>` XML) de una sola capa.
2. **Bordes de `1dp`, no sombras apiladas:** las tarjetas Nivel 3 y Nivel 4 usan borde fino `1dp` (`auroraColorBorderSpecular` o `auroraColorBorderSelected`) y `elevation <= 4dp` (`0dp` en listas).
3. **Gradientes restringidos al Fondo Raíz y al Aura de Carátula:** máximo 2 capas de gradiente por pantalla visible para mantener el *overdraw* por debajo de `2.0x`.
4. **Respeto a `AuroraUiDensity` (`COMPACT`, `BALANCED`, `AIRY`):** definido centralmente en dimensiones/paddings sin inflar múltiples drawables por cada ítem del `RecyclerView`.

---

## 8. Carátulas, Placeholders y Arte Visual

- **Proporciones estrictas:**
  - Música (álbum, pista, playlist 2×2): **1 : 1**.
  - Vídeos (tarjeta horizontal, continuar viendo, rejilla): **16 : 9**.
- **Estilos en *Now Playing* (`NowPlayingArtworkStyle`):**
  - `ROUNDED_CARD`: rectángulo `24dp`, sombra suave acotada, aura ambiental detrás.
  - `IMMERSIVE_SQUARE`: mayor presencia (`288dp` máx. en compact, radio `16dp`), ideal para portadas editoriales.
  - `VINYL_DISC`: máscara circular con aro central discreto; rotación continua **únicamente** cuando `isPlaying == true`, pantalla visible y `engineSpec.animationsEnabled == true`.
- **Placeholders:** nunca dejar rectángulos vacíos. Usar `bg_artwork_frame` + icono vectorial centrado tintado al 35–45 % de `?attr/auroraColorAccent` o `?attr/auroraColorTextSecondary` (`ic_music_note`, `ic_album`, `ic_video`), y preservar los assets estáticos existentes (`ic_aurora_launcher_art`, `img_aurora_cover.webp`, `img_aurora_hero.webp`).

---

## 9. Iconografía y Ergonomía Táctil

- Estilo único: iconos vectoriales Material redondeados/limpios (`24dp` visual dentro de contenedor táctil mínimo de **`48dp × 48dp`**).
- **Regla de Oro de Accesibilidad Táctil:** ningún `ImageButton`, chip, tab, handle de slider o icono clickable puede medir menos de `48dp × 48dp` de área interactiva (verificar especialmente badges clickables en `NowPlaying` como `np_format_badge` y `np_speed_badge` que actualmente tienen `wrap_content` con `paddingVertical="4dp"` -> en Fase 6.1/6.2 ampliar `minHeight="48dp"` o envolver en contenedor táctil de `48dp`).
- Estado relleno vs contorno: iconos de acción activa (ej. Favorito marcado) usan variante rellena (`ic_favorite` + `?attr/auroraColorAccent`); inactivos usan contorno (`ic_favorite_border` + `?attr/auroraColorTextSecondary`).

---

## 10. Especificación de Componentes Clave

1. **`NowPlayingFragment` (Experiencia principal):**
   - Barra superior limpia (3 elementos táctiles de `48dp`: Minimizar, píldora de contexto/formato combinada y Opciones).
   - Carátula hero ocupando ~38–42 % de la altura útil vertical con aura adaptativa detrás.
   - Bloque de título/artista alineado a la izquierda + botón de favorito y cola a la derecha.
   - Barra de progreso táctil (`minHeight="48dp"`) con tiempos tabulares (`elapsed` y `-remaining` conmutables).
   - Deck de transporte espacioso: Shuffle (`48dp`) · Anterior (`52dp`) · **Play/Pause circular prominente (`68dp–72dp`)** · Siguiente (`52dp`) · Repetir (`48dp`).
   - Fila inferior compacta de acciones reales: Letra local (`.lrc` cuando disponible), Ecualizador, Temporizador, Control Center / Cola.
2. **`MiniPlayer` flotante (`AuroraMiniPlayer`):**
   - Altura compacta `60dp–64dp`, carátula `42dp`, título + artista en una línea cada uno, favorito (`48dp`), play/pause (`48dp`), siguiente (`48dp`), barra de progreso fina de `2dp` integrada en el borde inferior y gesto horizontal swipe prev/next.
3. **Navegación principal (`MainActivity`):**
   - Compacto (`< 840dp`): `AuroraGlassBottomBar` de 5 destinos (`Inicio`, `Música`, `Vídeos`, `Colecciones`, `Buscar`), altura `64dp`, área táctil de `48dp+` por pestaña, indicador píldora solo en la pestaña activa.
   - Tablet / Expandido (`>= 840dp`): `nav_rail_container` lateral de `76dp`.
4. **Filas de Canciones y Álbumes (`item_track.xml`, `item_group_grid.xml`):**
   - `item_track.xml` debe perder la caja con borde de `GlassCard` (Nivel 2), dejando protagonismo a la carátula (`46dp–48dp`), título bold (`15sp`), subtítulo (`12.5sp`), duración tabular (`tnum`) y botón `Más` (`48dp`).
   - Cuando la canción es la pista activa, aplicar fondo `auroraColorCardSelected` sin borde grueso y colorear título con `?attr/auroraColorAccent`.
5. **Sheets y Controles (`AuroraControlCenterSheet`, `GlassDialog`, `AuroraGlassSlider`, `AuroraGlassChip`):**
   - Mantienen tratamiento Nivel 4 con esquinas `24dp`, handle superior de `36dp × 4dp` y cierre por gesto o botón `48dp`.

---

## 11. Catálogo Completo de Estados de UI

| Estado | Comportamiento Visual y Funcional Obligatorio |
| :--- | :--- |
| **Default (Reposo)** | Contraste completo en texto primario/secundario; sin animaciones activas. |
| **Pressed / Ripple** | Ripple nativo Android (`aurora_ripple_highlight`) + micro-escala opcional `0.97f` en `80ms` solo si `animationsEnabled == true`. |
| **Selected / Active Tab** | Relleno `bg_pill_active`, icono en `auroraColorAccent`, texto en `auroraColorTextPrimary` SemiBold/Bold. |
| **Playing Now (Lista / Cola)** | Fondo sutil `auroraColorCardSelected`, título en `auroraColorAccent` y badge/indicador de pista activa (sin animación continua en listas largas). |
| **Focused (Teclado / D-Pad)** | Anillo de foco visible de `2dp` en `auroraColorAccent` (Android TV / Chromebook / accesibilidad). |
| **Disabled** | Opacidad del contenido al `0.42f`, fondo `auroraColorCardDisabled`, `isEnabled = false`. |
| **Loading / Scanning** | Barra indeterminada delgada (`3dp`) no bloqueante en cabecera; nunca bloquear la lista ya cacheada mientras escanea MediaStore/SAF. |
| **Empty State** | Tarjeta Nivel 3 centrada con icono vectorial (`48dp`), explicación clara en español y 1–2 acciones concretas (ej. *Conceder permiso*, *Elegir carpeta SAF*). |
| **Error / Permiso Revocado** | Contenedor en tono `aurora_error_fill` o `Warning`, mensaje explícito del archivo o carpeta SAF afectada y acción directa de recuperación o re-autorización. |

---

## 12. Motion y Transiciones

Todas las animaciones en AURORA deben obedecer una **compuerta única**: `engineSpec.animationsEnabled && ValueAnimator.areAnimatorsEnabled()`.

- **Curvas:** `FastOutSlowInInterpolator` para entradas/salidas; `LinearInterpolator` exclusivamente en rotación de vinilo.
- **Propiedades permitidas:** `alpha`, `translationY`, `translationX`, `scaleX`, `scaleY`, `rotation`. Prohibido animar `width`, `height`, `padding`, elevación dinámica o redraw de sombras cuadro a cuadro.
- **Duraciones:**
  - Feedback táctil (press/release): `90 ms`.
  - Cambio de icono Play/Pause o Favorito: `160 ms`.
  - Transición entre fragmentos secundarios (*Now Playing*, *Equalizer*): `220 ms` (`fade` + `translationY` leve `16dp`).
  - Cross-fade de tinte ambiental de carátula en *Now Playing*: `260 ms`.
- **Prohibiciones:** sin partículas continuas en pantallas de biblioteca, sin shimmer continuo en cientos de filas, sin rotaciones simultáneas fuera del reproductor principal visible.

---

## 13. Reglas de Implementación Android Views + XML y Guardrails

### Do's (Obligatorio)
- Usar `ViewBinding`, estilos en `themes.xml`/`styles.xml` y tokens `?attr/auroraColor*`.
- Mantener jerarquías planas (`ConstraintLayout` o `LinearLayout` simples; máximo 3–4 niveles de anidamiento en ítems de `RecyclerView`).
- Reutilizar `ArtworkCache` con `targetPx` ajustado al tamaño real del `ImageView` y cancelación automática de cargas fuera de pantalla en `ArtworkBinder`.
- Verificar funcionamiento en Android 11 (`API 30`), Modo Oscuro, Modo Claro, Tablet (`>= 840dp`) y `fontScale = 1.3f`.

### Don'ts (Prohibido)
- **No** envolver filas de `RecyclerView` en `GlassCard` ni instanciar `GradientDrawable().mutate()` en cada `onBindViewHolder`.
- **No** migrar a Jetpack Compose ni añadir dependencias de terceros pesadas (`Glide`, `Coil`, blur nativo C++).
- **No** usar `RenderEffect`, `Blurry` o `RenderScript` como requisito del diseño.
- **No** añadir elementos decorativos sin respaldo real (ej. botones de letras o streaming falsos cuando el archivo carece de datos o no existe conectividad).
- **No** reducir áreas táctiles por debajo de `48dp × 48dp` para compactar la pantalla.

---

## 14. Checklist de Accesibilidad (WCAG 2.1 AA + TalkBack)

- [ ] Contraste de texto normal >= `4.5:1` y texto grande / iconos funcionales >= `3.0:1` en los 2 temas y 5 acentos.
- [ ] Área táctil mínima de `48dp × 48dp` en cada botón, chip, badge interactivo y barra de búsqueda.
- [ ] `android:contentDescription` significativa en todo `ImageButton` e icono funcional; `null` / `importantForAccessibility="no"` en elementos puramente decorativos.
- [ ] Etiquetas `accessibilityHeading="true"` en encabezados de sección (`AuroraSectionHeader`).
- [ ] Orden lógico de navegación por teclado / TalkBack sin controles solapados cuando hay fragmentos ocultos.

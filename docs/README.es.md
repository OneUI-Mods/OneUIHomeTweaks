# One UI Home Tweaks

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · Español

Módulo Vector / LSPosed para personalizar Samsung One UI Home. Ajusta los colores de etiquetas de la pantalla de inicio y el cajón de apps, Recientes, integración con fondos animados, tema del panel de volumen y dimensiones del Panel rápido.

Obtén el último APK de lanzamiento firmado desde [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).

Requiere un dispositivo Samsung Galaxy de 64 bits (`arm64-v8a`) con Android 15 (API 35) o posterior. En dispositivos compatibles con Android 15 y 16 están disponibles la animación de desbloqueo, las notificaciones de página a fondos animados y la fecha a la izquierda del reloj (Android 16 añade animación del fondo al desbloquear); el resto de funciones requieren Android 17 o posterior.

Para los nombres de apps y el buscador Finder, el módulo analiza el brillo del fondo justo detrás de cada etiqueta y elige texto negro o blanco de forma independiente en la misma página, sin modificar la barra de estado. Desde la versión 0.21.52, los efectos de cristal se gestionan en [Galaxy Glass Tools](https://github.com/OneUI-Mods/GalaxyGlassTools). En Android 17+ también incluye **Preferir 120 Hz al tocar**, animaciones más ligeras, liberación de caché en reposo y retención de Inicio/Recientes en memoria (mejoras iniciales en [notas de 0.21.235](releases/0.21.235.md)).

## Organización de ajustes

La interfaz Material 3 reúne todas las opciones en cuatro pestañas:

| Pestaña | Qué puedes configurar |
|---|---|
| Inicio | **Colores de etiquetas y fondo**, **Animaciones y comportamiento** (volver a carpeta, omitir desenfoque al volver, desbloqueo), **Recientes** (vista en vivo y foco), **DIY Home** (alineación, guardado y diagnóstico), **Memoria y caché** (límite de capturas recientes de 2–20, por defecto 5) |
| Apariencia | **Diseño del Panel rápido**, acceso a Galaxy Glass Tools, **System UI** (panel de volumen, posición de la fecha, 120 Hz) y vista previa en **Fondo y estilo** |
| Estado | Comprobación de cada objetivo y acceso root |
| Ajustes | Tema, **Material You**, idioma, reiniciar/actualizar objetivos, restablecer protección contra fallos, licencias y ayuda |

## Idiomas compatibles

La interfaz está disponible en **10 idiomas**:

- English (`en`), 日本語 (`ja`), 한국어 (`ko`), 简体中文 (`zh-CN`), 繁體中文 (`zh-TW`), Русский (`ru`), Português (Brasil) (`pt-BR`), Bahasa Indonesia (`id`), Türkçe (`tr`) y Español (`es`).

Por defecto sigue el idioma del dispositivo. Puedes cambiar solo el idioma de esta app en el selector interno **Ajustes → Idioma** o en **Ajustes → Aplicaciones → One UI Home Tweaks → Idioma** en Android 13+.

## Funciones principales

| Función | Comportamiento |
|---|---|
| Etiquetas de Inicio, Finder y cajón | Automático por ubicación / automático por color del fondo / negro / blanco / estándar One UI; cajón: estándar, negro o blanco |
| Mantener iconos cercanos visibles y omitir desenfoque | Corrige iconos ocultados erróneamente por Home Up (activado por defecto); desactiva el desenfoque de iconos/widgets conservando el del fondo (desactivado por defecto) |
| Última app en vivo y foco en Recientes | Vista en vivo experimental de la última app con gestos en Android 17; control de pérdida de foco (suprimir requiere retención de foco de MultiStar, sin añadir juegos al ámbito) |
| Ocultar Rodear para buscar y barra de gestos | Oculta solo la tarea de búsqueda (activado por defecto) y la barra de gestos en Recientes sin afectar la navegación de 3 botones |
| Alineación y protección DIY Home | Alinea apps y carpetas a la cuadrícula manteniendo widgets y pegatinas libres, guarda la distribución, evita solapamiento con widgets y protege durante rotaciones con registros de diagnóstico |
| Retorno a carpeta y fondos animados | Elige si el gesto hacia arriba vuelve a la carpeta; notificaciones de página (incluido Home Up freestyle), vista previa en vivo y bloqueo vertical para MultiplePictureWallpaper |
| Panel rápido, panel de volumen y fecha | Fondo compartido estilo Android 16 y tamaño de barras/botones (25–200%), tema del panel de volumen (incluido Sound Assistant) y fecha a la izquierda del reloj |

## Requisitos e instalación

- Samsung Galaxy `arm64-v8a` con Android 15 (`minSdk 35`) o posterior (`targetSdk 37`; conjunto completo en Android 17 / One UI 9+).
- Entorno Xposed con soporte para libxposed API 102 (como Vector; legacy API 82 no es compatible).
- Se requiere root existente para recargar procesos o restablecer la protección contra fallos. Si migras desde One UI Live Colors, consulta la [guía de migración (japonés)](package-migration.md).

1. Instala el APK firmado desde [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o [GitHub Releases](https://github.com/OneUI-Mods/OneUIHomeTweaks/releases/latest).
2. Activa el módulo en Vector y selecciona solo los objetivos necesarios:
   - **One UI Home** (`com.sec.android.app.launcher`): desbloqueo, omitir desenfoque, 120 Hz (Inicio), colores de etiquetas, páginas del fondo, DIY Home, Recientes en vivo y ocultar barra
   - **System UI** (`com.android.systemui`): Panel rápido, panel de volumen, fecha a la izquierda del reloj, 120 Hz (panel de notificaciones)
   - **Fondo y estilo** (`com.samsung.android.app.dressroom`): vista previa de fondo animado
   - **MultiplePictureWallpaper** (`jp.kamesan.android.multiple_picture_wallpaper_2`): bloqueo vertical y correcciones de rotación (opcional)
   - **Sistema Android** (`system`): foco en Recientes, retención en memoria de Inicio/Recientes y límite de miniaturas (ver [diseño y límites (japonés)](recents-focus.md))
3. Recarga los objetivos en **Ajustes → Reiniciar o actualizar objetivos** y verifica en **Estado**.

Las compilaciones de lanzamiento incluyen solo `arm64-v8a`, usan R8, dividen los perfiles de DexKit por función y limitan los idiomas a los 10 compatibles mediante `localeFilters`. Las escalas de animación, el audio por app y la optimización de la lista de Aplicaciones corresponden a [Galaxy Settings Tools](https://github.com/OneUI-Mods/GalaxySettingsTools).

## Resolución de problemas y licencia

Ante fallos repetidos al iniciar, `CrashGuard` y `SystemServerCrashGuard` pausan los hooks del objetivo afectado (ignorando ANR en segundo plano) y se restablecen al actualizar o desde **Ajustes → Protección contra fallos → Restablecer protección contra fallos**. Reporta errores en [Issues](https://github.com/OneUI-Mods/OneUIHomeTweaks/issues).

El código original usa la [MIT License](../LICENSE); las licencias de terceros figuran en [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) y en **Ajustes → Licencias**.

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)

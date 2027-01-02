# App Battery Tools

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/app-battery-tools?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/app-battery-tools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/app-battery-tools/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/app-battery-tools/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/app-battery-tools?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/app-battery-tools/releases/latest)
![Android 15+](https://img.shields.io/badge/Android-15%2B-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | [Türkçe](README.tr.md) | **Español**

La instalación requiere un dispositivo `arm64-v8a` con Android 15 (API 35) o posterior.

Un módulo de Vector / Xposed que reduce el consumo innecesario de batería y memoria en aplicaciones seleccionadas. App Battery Tools `v0.9.28` es compatible con Android 15 a 17 (targetSdk 37), libxposed API 102 y localización completa en 10 idiomas.

Puedes instalar o actualizar la versión estable desde [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) o [GitHub Releases](https://github.com/OneUI-Mods/app-battery-tools/releases/latest).

## Inicio automático al encender el dispositivo

El inicio automático tras el arranque del dispositivo se puede activar o desactivar en los ajustes. El valor predeterminado es activado si aún no se ha guardado ninguna preferencia; una preferencia guardada como desactivada se conserva. El inicio automático solo restaura el comportamiento ya configurado y no sobrescribe el interruptor general, los permisos ni las restricciones del estado bloqueado. El interruptor se encuentra en la pestaña **Acerca de**. Aunque esté desactivado, la preparación bajo demanda sigue disponible al abrir una aplicación compatible. La preparación de los datos de configuración espera al primer desbloqueo y no añade servicios residentes ni sondeos periódicos.

## Primer desbloqueo tras el arranque

La inicialización de los hooks que necesitan ajustes o resultados de análisis en caché espera al primer desbloqueo del usuario tras el arranque del dispositivo. Un bloqueo de pantalla habitual posterior no repite la inicialización. Se mantiene el comportamiento existente de ahorro de energía y seguridad con la pantalla apagada. La notificación de desbloqueo funciona basada en eventos, sin sondeos ni nuevos servicios residentes.

## Funciones compatibles (43 aplicaciones y componentes)

| Aplicación o componente | Comportamiento conmutable de forma independiente |
| --- | --- |
| Ajuste de pantalla de Samsung | Permite que un hilo de espera dedicado quede inactivo tras usar la cámara sin depender del recolector de basura (GC) |
| Enlace a Windows (Link to Windows) | Comparte la base de datos de balizas (beacons), libera clientes rezagados tras transferencias fallidas, libera hilos Nano y sockets UDP abiertos tras desconectar, limpia candidatos sin usar, bloquea tareas de diagnóstico, almacena en caché el estado del modo Dos Teléfonos y las comprobaciones de funciones Samsung MDX, y limita los escaneos completos del almacenamiento externo |
| Keikyu App (京急アプリ) | Detiene las dos alarmas periódicas del SDK de marketing usadas para comprobar cambios de permisos y reprogramar alarmas |
| Home Assistant | Solicita actualizaciones de ubicación en segundo plano cada 5 minutos (mínimo 1 minuto) y con al menos 50 m de desplazamiento. El envío por lotes puede retrasar las actualizaciones hasta 15 minutos. Los eventos de zona, el modo de alta precisión y las solicitudes puntuales conservan sus ajustes |
| Govee Home | Detiene el descubrimiento BLE mientras no hay conexión Wi-Fi y lo reanuda al reconectar |
| Sesame (セサミ) | Pausa el escaneo BLE cuando la aplicación está oculta o la pantalla apagada y, por separado, cuando no hay Wi-Fi. El bloqueo permanente se aplica incluso con la aplicación visible (desactivado de forma predeterminada). Libera las cachés de la GPU y de glifos 1,5 segundos después de ocultarse todas las ventanas. Reduce a 16 px los espacios en blanco de 500 px y 400 px en las páginas web de ajustes del dispositivo (activado de forma predeterminada) |
| Earpiece EQ | Reutiliza cálculos para los mismos ID de dispositivo de salida y expresiones regulares de validación |
| ECOVACS HOME | Libera un bloqueo multicast dedicado tras detenerse el controlador Matter y lo vuelve a adquirir al reutilizarlo |
| Weathernews | Detiene temporizadores periódicos obsoletos al desactivar WxBeacon2 o cambiar su intervalo |
| SmartThings | Devuelve un bloqueo dedicado cuando el inicio del descubrimiento mDNS se interrumpe antes de que la limpieza tome el control |
| Tapo | Devuelve la referencia de bloqueo adquirida por una llamada de descubrimiento Matter cuando el inicio falla de forma síncrona |
| Simeji | Desactiva el registro del monitor ANR de 500 ms del SDK de diagnóstico y libera GPU, glifos, búferes fuera de pantalla, cachés de imágenes sin usar y heap nativo libre tras ocultar el teclado (incluyendo transiciones IME basadas en Insets) |
| Multiple Picture Wallpaper | Libera cachés de GPU y heap nativo libre después de que todos los motores permanezcan ocultos durante 4 segundos, y recorta la memoria temporal purgable de GPU y el heap nativo libre tras 5 segundos de inactividad mientras está visible sin afectar las texturas activas del fondo de pantalla |
| Dynamic Island (mtisland) | Carga los iconos de aplicaciones solo cuando se dibujan, limita la caché de imágenes en memoria a 16 MB y libera búferes temporales de GPU inactivos |
| Galaxy Store | Detiene el vídeo del banner de inicio y libera sus decodificadores al ocultarse la tienda; reanuda mediante la ruta de reproducción normal de la tienda |
| LANDrop | Libera el bloqueo de descubrimiento tras confirmar que el motor Flutter propietario se ha detenido |
| Continuity Service | Continúa con el resto de solicitudes de detención BLE incluso si algunas lanzan excepciones |
| Digi Police | Evita inicios innecesarios del servicio de posicionamiento mientras las notificaciones de área están desactivadas y libera los receptores del servicio al cerrarse |
| LINE | Bloquea subidas de registros, informes de uso y sincronizaciones periódicas de pruebas gratuitas y recomendaciones. Las alarmas de llamadas y mensajes, copias de seguridad de chats, indexación de búsqueda y comprobaciones de claves de cifrado no se ven afectadas |
| Otora Monitor | Reutiliza la lista de sesiones multimedia hasta 60 segundos con la pantalla apagada, 15 segundos en reposo o 2 segundos durante la reproducción; los cambios de sesión invalidan la caché de inmediato |
| MicroG (Morphe) | Con la pantalla encendida, programa los latidos (heartbeats) al menos 15 minutos después y los reintentos al menos 5 minutos después. Con la pantalla apagada, amplía esos mínimos a 30 y 15 minutos respectivamente y suprime los despertares del dispositivo. Las reconexiones y notificaciones pueden retrasarse |
| Carpeta segura (MicroG) / SystemUI | Fuerza el cierre de MicroG (Morphe) solo en Carpeta segura 4 segundos después de ocultarse todas sus ventanas o 2,5 segundos después de apagarse la pantalla. MicroG sigue activo si hay ventanas visibles en pantalla dividida o en vista emergente. El ajuste no afecta a MicroG en el perfil principal (usuario 0). Es posible que no lleguen notificaciones hasta que se vuelva a abrir una aplicación compatible. |
| DevCheck / SystemUI | Cuando DevCheck del usuario 0 está oculto y en caché, SystemUI fuerza su cierre tras 15 segundos con la pantalla encendida o 3 segundos con la pantalla apagada. También se cierra su proceso auxiliar de Shizuku. La app sigue activa mientras funcione el monitor flotante o algún servicio. |
| Threads e Instagram | Retrasa las subidas de diagnóstico al menos 6 horas y bloquea las tareas de informes. En Instagram también bloquea la precarga de Reels y comprobaciones periódicas seleccionadas de notificaciones push, y limita la reprogramación de la misma tarea de obtención en segundo plano a una vez cada 2 horas |
| Samsung Health | Impide que determinadas alarmas de informes y sincronización despierten el dispositivo y las aplaza al menos 4 horas con la pantalla apagada. Bloquea el procesamiento de registros, sugerencias de hidratación, informes de inicio y actualizaciones de insignias de comida y agua. El conteo de pasos y las tareas de sincronización de datos de salud siguen activos |
| ChatGPT | Suprime nuevas solicitudes de ubicación cuando todas las actividades están cerradas y limita los informes. Los servicios de sesión remota siguen en ejecución |
| Speedtest | Cancela informes en segundo plano y tareas de analítica ya programadas, evita nuevas reservas y retrasa las alarmas relacionadas al menos 6 horas |
| Reddit | Reduce los despertares por alarmas en segundo plano y bloquea la analítica, la sincronización de experimentos y determinadas actualizaciones de recomendaciones |
| X (Twitter) | Reduce los despertares en segundo plano y bloquea informes de uso, comprobaciones de apps instaladas y limpieza de analítica. Limita la reprogramación de la misma tarea a una vez cada 30 minutos cuando está oculta o con la pantalla apagada |
| YouTube y YouTube (Morphe) | Bloquea subidas de diagnóstico, escaneos en segundo plano de dispositivos de reproducción y descargas de sugerencias de búsqueda. El registro de notificaciones, los vídeos sin conexión y la sincronización de ajustes no se ven afectados |
| Limpieza en segundo plano de GPU y heap nativo (Sesame, LINE, Threads, Instagram, Samsung Health, ChatGPT, Speedtest, Reddit, X (Twitter), YouTube, YouTube (Morphe), Google, Samsung Capture, Ajustes, MacroDroid, Samsung Email, ECOVACS HOME, SmartThings, Tapo, Home Assistant, Govee Home, Weathernews, Keikyu App) | Libera texturas de GPU no liberadas, cachés de glifos, contextos de renderizado ocultos y heap nativo Scudo libre 1,5 segundos después de que todas las ventanas salgan de la pantalla (Google también gestiona ventanas superpuestas ocultas) |
| OneDrive, UgreenConnect, Telegram, Nature Remo, GitHub, Google Photos, Muse | Las siete aplicaciones usan las API de Android para borrar las cachés de GPU y de glifos 1,5 segundos después de ocultarse todas las ventanas. Muse (`com.facebook.aura`) sigue recibiendo notificaciones de FCM. |

DevCheck usa Pairip. En Vector, activa `com.android.systemui` y deja `flar2.devcheck` fuera del ámbito del módulo. Esta opción está activada de forma predeterminada y responde a los cambios de importancia del UID y de estado de la pantalla. Antes de forzar el cierre, SystemUI vuelve a comprobar el ajuste, el UID, su importancia y las tareas visibles. Cuando se cierra DevCheck, Shizuku o Sui finaliza el proceso auxiliar `flar2.devcheck:shzk`.

Para evitar conflictos con la protección de inicio de Govee, la preparación comienza solo después de que la aplicación termine de arrancar. Los descubrimientos iniciados antes de ese momento se verán afectados a partir de su siguiente registro.

Activar la restricción de Wi-Fi en Govee o Sesame puede impedir la detección de dispositivos BLE, el desbloqueo automático y funciones similares mientras se usan solo datos móviles. Las conexiones Bluetooth existentes no se desconectan. Los descubrimientos cancelados por la aplicación no se reinician cuando vuelve el Wi-Fi.

En dispositivos Samsung compatibles, Enlace a Windows (Link to Windows) reutiliza cada comprobación de funciones de Samsung MDX hasta 10 minutos dentro del mismo proceso. Esta opción viene activada de forma predeterminada y reduce consultas repetidas al iniciar o actualizar. Los cambios en la disponibilidad de funciones pueden tardar hasta 10 minutos en reflejarse. Las solicitudes con parámetros adicionales y los comandos que abren la pantalla de actualización se ejecutan siempre con normalidad.

Enlace a Windows también puede reutilizar el estado del modo Dos Teléfonos durante 60 segundos y limitar los escaneos completos del almacenamiento externo a una vez cada 30 minutos por proceso. Los escaneos de archivos individuales, subcarpetas o múltiples rutas siempre se ejecutan con normalidad. Las conexiones activas, la sincronización de notificaciones y los intervalos de transferencia de archivos no cambian.

Los intervalos de procesamiento de audio y comprobación de actividad de Earpiece EQ no se modifican. El bloqueo de ECOVACS solo se libera tras confirmar que su controlador se ha detenido; cerrar una pantalla no finaliza de forma incondicional las conexiones Matter.

La corrección de Weathernews entra en vigor con los cambios de configuración del sensor después de cargarse los hooks y no recupera temporizadores cuyas referencias ya se perdieron. El SDK de diagnóstico afectado de Simeji dejará de generar nuevos informes ANR; la escritura, conversión, temas y la gestión de fallos propia de Android permanecen sin cambios.

La limpieza en segundo plano de GPU y heap nativo se ejecuta únicamente cuando todas las ventanas de la aplicación objetivo están ocultas. El audio en segundo plano, Imagen en imagen (PiP), las notificaciones y el estado de la aplicación permanecen intactos. El retraso de 1,5 segundos permite completar la limpieza antes de que el congelador en segundo plano de Samsung suspenda el proceso.

Las 13 aplicaciones desde LINE hasta YouTube (Morphe) usan API estándar del framework de Android y omiten el análisis de código de la aplicación. Donde está disponible, la limpieza de GPU cuenta con un interruptor independiente.

Al activar el bloqueo de tareas, el módulo también cancela las tareas pendientes coincidentes (incluidas las tareas de WorkManager) al iniciar la aplicación. Desactivar el interruptor no restaura las tareas canceladas. Si las actualizaciones o la sincronización se retrasan, desactiva la opción afectada y reinicia la aplicación.

**Si actualizas desde la versión v0.9.18 o anterior** — Hemos retirado KWGT y Raincord para evitar cierres al iniciar provocados por Pairip / LSPatch. Si cualquiera de estas aplicaciones sigue seleccionada en Vector, desmárcala en el ámbito (scope) de App Battery Tools.

LANDrop libera recursos únicamente tras confirmar el cierre del motor perteneciente a esa pantalla, nunca durante transferencias o descubrimientos en segundo plano. La corrección de Continuity Service permite que la solicitud original de detención se ejecute hasta completarse.

No se garantiza un porcentaje fijo de ahorro de batería o memoria. Consulta el [registro de implementación y validación 0.5.0 (en japonés)](testing-0.5.0.md) para ver notas históricas de pruebas.

## Detector de procesos zombi y finalizador de tareas

La pestaña **Zombis** analiza bajo demanda en busca de servicios auxiliares de Shizuku/root duplicados y obsoletos, servicios auxiliares huérfanos cuya aplicación principal ya se cerró y procesos defunct (zombi) del sistema operativo, permitiéndote detenerlos uno por uno o todos a la vez.

- Se ejecuta únicamente al abrir o actualizar la pestaña, sin sondeos en segundo plano.
- Los demonios esenciales del sistema como `system_server`, Shizuku, Sui y Vector están siempre protegidos contra finalizaciones accidentales.
- Requiere acceso root (`su`) concedido mediante KernelSU o un gestor root compatible.

## Ajustes de Digi Police

El módulo evita que su servicio de posicionamiento se ejecute cuando **Recibir notificaciones de área (エリア通知を受信する)** está desactivado. Al finalizar el servicio de notificaciones de área, también se liberan los receptores de ubicación registrados por dicho servicio. Con el ajuste activado, los intervalos de solicitud, la precisión, los mapas y el bloqueo de llamadas mantienen su comportamiento original.

## Configuración

1. Instala la versión estable. Activa el módulo en Vector y habilita el ámbito de las aplicaciones en las que quieras usarlo.
2. Abre la pestaña **Estado** en App Battery Tools y confirma que el análisis haya finalizado.
3. Reinicia las aplicaciones objetivo. No es necesario reiniciar el sistema operativo.

La pestaña **Apps** incluye un interruptor general e interruptores individuales por aplicación. Puedes activar o desactivar de forma independiente cada una de las siete opciones de Enlace a Windows, así como el monitoreo ANR y limpieza de memoria de Simeji y las opciones de Dynamic Island. Reinicia la aplicación afectada para aplicar los cambios. Si el módulo ya está cargado en SystemUI, los ajustes de MicroG en Carpeta segura y de DevCheck se aplican de inmediato.

### Protección contra cierres inesperados (CrashGuard)

Si una aplicación objetivo se cierra inesperadamente de forma repetida poco después de abrirse, CrashGuard (`AppCrashGuard`) bloquea automáticamente el registro de hooks en el proceso afectado. La pestaña **Estado** enumera las aplicaciones con hooks bloqueados.

Una vez resuelta la causa, pulsa **Restablecer CrashGuard & caché de análisis** en **Estado** para borrar el estado de protección y la caché de descubrimiento de hooks del módulo para todas las aplicaciones objetivo y volver a iniciar el análisis. Cada aplicación objetivo conserva su propia caché de llamadores. Espera a que termine el análisis y luego reinicia las aplicaciones previamente bloqueadas.

Cuando cambia la versión del módulo, la versión de la aplicación objetivo o la compilación del sistema operativo, CrashGuard restablece automáticamente el estado de protección afectado en el siguiente inicio.

### Apariencia, idiomas y licencias

La pantalla de ajustes utiliza Material 3. En dispositivos compatibles, activa **Material You** en **Acerca de** para combinar con tu fondo de pantalla mediante Dynamic Color, o desactívalo para usar el tema azul predeterminado. Los cambios se aplican de inmediato. Los demás dispositivos usan el tema azul predeterminado.

La interfaz de la aplicación admite **10 idiomas** — español, inglés, japonés, coreano, chino simplificado, chino tradicional, ruso, portugués (Brasil), indonesio y turco — y es compatible con la configuración de idioma por aplicación de Android 13+ (`locales_config.xml`).

Abre **Licencias de código abierto** en **Acerca de** para ver la propia aplicación y sus bibliotecas de código abierto en una sola lista a pantalla completa. Puedes buscar por nombre, licencia, ID o versión y abrir cualquier entrada para copiar el texto de la licencia.

## Funcionamiento en segundo plano

La aplicación del módulo no cuenta con servicios residentes, temporizadores periódicos, alarmas ni tareas programadas. Los hooks se ejecutan dentro de las aplicaciones objetivo. Los hilos de descubrimiento inicial y de metadatos Binder se cierran un segundo después de quedar inactivos, y los escaneos de procesos zombi solo se ejecutan bajo demanda. Android puede mantener el proceso en caché, pero no realiza ningún monitoreo periódico.

Los resultados de descubrimiento de hooks de DexKit para cada aplicación objetivo, incluidos los resultados sin coincidencias, se almacenan únicamente en los datos privados del módulo. El descubrimiento se ejecuta en el primer uso y se repite tras actualizar el módulo, la aplicación objetivo o el sistema operativo, cambiar las reglas de descubrimiento o realizar un restablecimiento manual. Si se interrumpe el descubrimiento, el módulo realiza hasta tres intentos en total.

En las aplicaciones que requieren análisis de llamadores, el módulo comprueba qué métodos invocan a los métodos con hook para que las optimizaciones del compilador no los omitan. Almacena los resultados en la caché de código de la aplicación objetivo y ejecuta el análisis en un hilo separado solo cuando no puede reutilizar dichos resultados. Las llamadas normales de los hooks nunca escanean archivos DEX.

## Compatibilidad y limitaciones

Para reducir el tamaño del APK, la compilación de lanzamiento aplica compresión de código y recursos con R8, admite únicamente la ABI `arm64-v8a` e incluye solo las 10 configuraciones regionales de idioma compatibles (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

Las rutas de Digi Police se verificaron en la versión 3.7.0. DexKit valida los tipos, el significado y la unicidad de las coincidencias del servicio Java y del registro/limpieza de ubicación. Como los ajustes están implementados en Dart, la comprobación del estado desactivado solo se habilita en versiones AOT verificadas. Si el modelo de ajustes cambia, se omite la supresión de inicio y la pantalla de estado lo explica. No se utilizan ajustes obsoletos para suprimir notificaciones necesarias.

El beneficio depende de cuánto tiempo habría funcionado de otro modo el posicionamiento innecesario. No se garantiza un porcentaje uniforme de ahorro.

El código fuente está disponible en [OneUI-Mods/app-battery-tools](https://github.com/OneUI-Mods/app-battery-tools).

Información para desarrolladores: [Desarrollo (en japonés)](development.md), [Publicación (en japonés)](releasing.md) y el [índice de investigaciones](investigation/README.en.md).

[Build environment / Entorno de compilación](build-environment.md)

## Apoya el desarrollo

Si este proyecto te resulta útil, puedes apoyar mi trabajo a través de [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoya el desarrollo](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)

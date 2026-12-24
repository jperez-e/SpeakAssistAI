# Informe de pruebas

## Versión 0.2.0-preview · 24-12-2026

Francés, alemán y portugués. Comprobada por el usuario en su POCO X7 Pro el 24-12-2026, según informó, sin detallar idiomas ni mediciones.

| Comprobación | Dónde | Resultado |
|---|---|---|
| Unitarias: 71 en `core`, 14 en `app` | JVM | 0 fallos |
| Reconocer y distinguir del español: 2 frases por idioma y 1 en español, con voces de Google | Emulador Android 16, x86_64, Whisper Base | 9 de 9 en el idioma correcto; de 0 a 12 % de palabras erróneas |
| Las frases guardadas en versiones anteriores se conservan como inglés | El mismo | Correcta |
| Suite instrumentada (16) | El mismo | 15 correctas, 1 omitida, 0 fallos |
| Traducción con los textos y ejemplos de la app | PC, Qwen3.5 2B Q4_0 | Ver `BENCHMARKS.md` |

- **Sin comprobar:** una conversación completa en los idiomas nuevos dentro de la app. La voz se probó en el emulador y la traducción en la PC, por separado.
- Omitida: `conversacionBilingueConAudio`, por no tener el modelo de lenguaje ni los audios.
- En una pasada anterior falló `unFalloNativoNoCierraLaAplicacion`: la inferencia terminaba antes de que Android cerrara el proceso. Repetida a solas pasó 4 de 4. La prueba ahora encadena inferencias; sus comprobaciones no han cambiado.
- Voz sintética y sin ruido: es un caso favorable. En portugués, «trem» se oyó como «3».

## Versión 0.1.2-preview · 24-12-2026

Motivo: en el POCO X7 Pro la sugerencia tapaba la traducción y apareció «stack size 1035KB». El usuario confirmó el 24-12-2026, con la 0.2.0, que ambos fallos están resueltos en su teléfono.

| Comprobación | Dónde | Resultado |
|---|---|---|
| Unitarias, con una nueva para los efectos de audio | JVM | 0 fallos |
| Pantalla de conversación (4 nuevas): traducción completa con sugerencia larga, alternativas abiertas, letra al 130 % con aviso, y elección | Emulador Android 16, x86_64 | Correctas |
| Suite instrumentada (14) | El mismo, con Whisper Base | 12 correctas, 1 omitida, 1 fallo (nota) |

- Omitida: `conversacionBilingueConAudio`, por no tener el modelo de lenguaje ni los audios. El reconocimiento y la traducción no han cambiado.
- Fallo: `laVozSeRecuperaSiSuServicioMuere`, con el emulador saturado (carga superior a 20). Repetida a solas, pasó. Es un margen de tiempo ajustado, no descartado en un teléfono muy lento.
- El error de los efectos se dedujo del código: el emulador no ofrece esos efectos, así que no se reprodujo allí. La prueba unitaria cubre la función corregida.

## Versión 0.1.1-hotfix · 23-12-2026

### Fallo físico que la motiva
POCO X7 Pro (Dimensity 8400-Ultra, Android 16), versión 0.1.0: la app se cierra en «Inicializando» y al pulsar «Ejecutar pruebas». **Estado: ya no ocurre.** El usuario informó de que, tras actualizar el teléfono a HyperOS 4.0.2.0, la misma 0.1.0 funciona sin cambios. Eso apunta al sistema anterior y no a la app, aunque el mecanismo exacto no se conoce. La 0.1.1 no se ha probado en el teléfono.

### Qué se ha comprobado

| Comprobación | Dónde | Resultado |
|---|---|---|
| Alineación ELF de las bibliotecas (0x4000) y `zipalign -c -P 16 -v 4` | APK entregable | Correcto |
| Firma igual a la 0.1.0; `versionCode` 1 → 2 | APK entregable | Correcto |
| Actualización sobre la 0.1.0 con modelos (SHA-256 iguales) y ajustes | Emulador, APK ARM64 | Se conservan |
| Un cierre nativo provocado en la 0.1.0 aparece al abrir la 0.1.1 con señal y pila | Emulador, APK ARM64 | Correcto |
| Muerte del proceso de IA durante la inferencia: la app sigue viva y guarda etapa y señal | Emulador, APK ARM64 y x86_64 | Correcto |
| Muerte del proceso de IA en plena sesión: cierra el micrófono y lo explica | Emulador de 16 KB, x86_64 | Correcto |
| Sesión real hasta «Escuchando», con el micrófono abierto | Emulador de 16 KB, APK ARM64 entregable | Correcto; tarda minutos porque el emulador traduce ARM |
| Unitarias: 55 en `core`, 13 en `app` | JVM | 0 fallos |
| Instrumentadas (10) | Emulador Android 16 con páginas de **16 KB**, x86_64 | 10 correctas (véase la nota) |

Nota: en la última pasada completa, `conversacionBilingueConAudio` agotó su tiempo mientras se compilaba el APK en la misma PC. Repetida con la PC libre, pasó. En la pasada anterior falló `diagnosticoCompleto` por un defecto real, ya corregido: la app afirmaba que no había voz mientras el servicio de voz de Android se reconectaba.

### Intento de reproducir la causa
Las bibliotecas ARM64 de la 0.1.0 se ejecutaron con el enlazador de Android bajo QEMU, simulando un Cortex-A710 (ARMv9, SVE2 de 128 bits), parecido al Cortex-A725 del teléfono.

| Variante | Prueba | Resultado |
|---|---|---|
| `armv9.0_1` (SVE2), la que elegía el teléfono según la lógica de ggml | Whisper Base y Qwen3.5 2B | Sin fallos |
| `armv8.6_1` (i8mm), la que debe elegir la 0.1.1 | Qwen3.5 2B | Sin fallos |

**El cierre no se reprodujo**, así que la causa no está demostrada. QEMU no reproduce el núcleo, el firmware ni HyperOS del teléfono.

## Versión 0.1.0 · 23-12-2026

Lo que sigue se midió con la 0.1.0. Cada resultado indica dónde se obtuvo. **Ninguna prueba se ha hecho en un teléfono físico.**

- **JVM:** pruebas unitarias en la PC, con motores simulados y tiempo virtual.
- **Emulador:** Android 16 (API 36) x86_64, con los motores nativos y modelos reales (Whisper Base y Qwen3.5 0.8B) y voz sintética.
- **Pendiente:** requiere el teléfono. La pantalla Diagnóstico del dispositivo guía cada prueba.

## Resumen

| Conjunto | Resultado |
|---|---|
| Unitarias `core` | 55 pruebas, 0 fallos |
| Unitarias `app` (descargas y privacidad) | 8 pruebas, 0 fallos |
| Instrumentadas en el emulador | 6 de 6 correctas |
| Diagnóstico en el emulador | 15 correctas, 1 fallida, 2 omitidas |
| Variante optimizada (R8) en el emulador | Mismo diagnóstico: 15, 1 y 2 |
| **APK ARM64 entregable**, en el emulador con traducción de instrucciones | 14 correctas, 2 fallidas, 2 omitidas |

La fallida es la síntesis en español: el emulador no trae voz española sin conexión. Por eso se omite también el reconocimiento de español *dentro del diagnóstico*; ese caso se cubrió con audio externo en `conversacionBilingueConAudio`. La otra omitida es la reproducción por auriculares.

El APK entregable cargó la variante ARM con NEON, transcribió con 0 % de error, tradujo y respondió. Su segunda fallida es la ruta completa: agotó los 90 s porque el emulador traduce cada instrucción ARM a x86 (la transcripción tardó 30 s, frente a 2 s en la versión x86). Las variantes dotprod, i8mm, SVE2 y SME no se han ejecutado: solo puede hacerlo un procesador ARM real.

La barrera de compromisos en respuestas generadas está cubierta solo por pruebas unitarias.

## Los 20 escenarios obligatorios

| # | Escenario | JVM | Emulador | Teléfono |
|---|---|---|---|---|
| 1 | Conversación en inglés | ✔ | ✔ voz sintética | Pendiente |
| 2 | Conversación en español | ✔ | ✔ voz sintética | Pendiente |
| 3 | Ruido ambiental | Filtro de invenciones ✔ | — | Pendiente |
| 4 | Silencios prolongados | ✔ | ✔ 4 min 40 s en silencio, sin texto inventado | Pendiente |
| 5 | Voz por auriculares Bluetooth | — | — | Pendiente |
| 6 | Cambio al micrófono del teléfono | ✔ | — | Pendiente |
| 7 | Desconexión de auriculares | ✔ no suena sin salida privada | — | Pendiente |
| 8 | Modo avión con Bluetooth | — | ✔ sesión en modo avión, sin Bluetooth | Pendiente |
| 9 | Reinicio de la aplicación | — | ✔ conserva ajustes y modelos | Pendiente |
| 10 | Modelo ausente | ✔ | — | Pendiente |
| 11 | Modelo dañado | ✔ SHA-256 | ✔ ambos motores lo rechazan | Pendiente |
| 12 | Almacenamiento insuficiente | ✔ | — | Pendiente |
| 13 | Cancelación durante la inferencia | ✔ | ✔ 2 ms | Pendiente |
| 14 | Sesión de 30 minutos | Incluida en la de 60 | — | Pendiente |
| 15 | Sesión de 60 minutos | ✔ tiempo virtual, sin acumular turnos | — | Pendiente |
| 16 | Prevención de retroalimentación | ✔ | — | Pendiente |
| 17 | Cambio de idioma | ✔ | ✔ inglés → español → inglés | Pendiente |
| 18 | Información insuficiente | ✔ plantilla para completar | — | Pendiente |
| 19 | Usuario de nivel A1 | ✔ instrucciones por nivel | ✔ respuestas cortas | Pendiente |
| 20 | Finalización segura | ✔ | ✔ el sistema confirma la captura cerrada | Pendiente |

## Criterios de aceptación

| Criterio | Estado |
|---|---|
| Se instala y pide permiso de micrófono | Emulador ✔, incluido el APK ARM64 |
| Captura inglés por el micrófono | Micrófono abierto en el emulador, sin voz real. **Pendiente** |
| Transcribe, traduce y responde localmente | Emulador ✔ |
| Reproduce por auriculares | **Pendiente** |
| Mantiene contexto entre turnos | Emulador ✔ |
| Se detiene al instante | JVM y emulador ✔ |
| Funciona sin Internet tras la descarga | Emulador ✔ (modo avión) |
| Se recupera de errores | JVM ✔ |

## Descarga de modelos

En el emulador, con la variante optimizada: pausa y reanudación sobre Qwen3.5 2B, y descarga completa y verificada de Whisper Small (190 MB).

## Conversación de ejemplo (emulador, Qwen3.5 0.8B)

| Oído | Traducción | Sugerencia |
|---|---|---|
| I have a problem with my computer. / It has not turned on since yesterday morning. | No ha estado encendido desde mañana. ✘ (debería ser «desde ayer por la mañana») | Oh no! What happened to the computer? |
| Necesito ayuda con mi computadora porque no enciende. | I need help with my computer because it won't turn on. | La misma frase, para decirla |
| What do you do for a living? | ¿A qué te dedicas? | I work as an IT support. |

El error de la primera fila muestra por qué este modelo no es el recomendado.

## Repetir las pruebas

`scripts\build.ps1` ejecuta las unitarias. Las instrumentadas: `gradlew :app:connectedDebugAndroidTest -PemulatorAbi=1`.

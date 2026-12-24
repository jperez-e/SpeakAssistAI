# Informe de pruebas

Versión 0.1.0 · 23-12-2026. Cada resultado indica dónde se obtuvo. **Ninguna prueba se ha hecho en un teléfono físico.**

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

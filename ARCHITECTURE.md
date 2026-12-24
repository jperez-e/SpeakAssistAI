# Arquitectura

```mermaid
flowchart LR
  subgraph app["app · Android"]
    UI["Compose UI"] --> SC["SessionController + servicio en primer plano"]
    MIC["MicSource · AudioRouter"]
    TTS["SystemSpeech"]
    MS["ModelStore"]
    DB["LearningDb · SettingsStore"]
    DG["Diagnostics"]
  end
  subgraph core["core · Kotlin puro"]
    CE["ConversationEngine"] --> SEG["Segmenter"]
    CE --> UN["Clasificador · barreras de datos y decisiones"]
    CE --> PR["PromptBuilder · LabeledLines"]
    CE --> SM["SessionStateMachine"]
  end
  subgraph engine["engine · NDK, en el proceso :engine"]
    W["whisper.cpp + Silero VAD"]
    L["llama.cpp"]
    G["ggml compartido"]
    W --> G
    L --> G
  end
  SC --> CE
  CE -. AudioSource .-> MIC
  CE -. SpeechSynthesizer .-> TTS
  CE -. SpeechRecognizer / VoiceActivityDetector .-> W
  CE -. LanguageModel .-> L
```

| Módulo | Contiene | Depende de |
|---|---|---|
| `core` | Dominio, casos de uso, pipeline, prompts, aprendizaje. Sin Android: se prueba en la JVM. | — |
| `engine` | JNI y adaptadores de whisper.cpp, Silero y llama.cpp. | `core` |
| `app` | Audio, persistencia, descargas, servicios, diagnóstico e interfaz. | `core`, `engine` |

Los motores se sustituyen implementando las interfaces de `core/Contracts.kt`.

## Recorrido de una intervención

1. `MicSource` entrega bloques de 512 muestras a 16 kHz. Una cola de 64 bloques descarta los más antiguos si hay atraso.
2. Silero da la probabilidad de voz; `Segmenter` decide inicio y fin (640 ms de silencio, máximo 20 s).
3. Cada 1,5 s de habla se intenta una transcripción parcial si el reconocedor está libre.
4. Al terminar, Whisper transcribe. `TranscriptFilter` descarta las invenciones típicas ante ruido.
5. Si el texto se parece a la última sugerencia, es el usuario repitiéndola: se registra y no se responde.
6. Orden de resolución de la respuesta, de más rápido y seguro a más costoso:
   - `QuickReplies`: saludos y fórmulas frecuentes, sin inferencia.
   - `requiresDecision` / `PersonalTopics`: compromisos, invitaciones, datos personales ausentes y preguntas de sí o no sobre el usuario. Frases fijas; el modelo no contesta.
   - Modelo de lenguaje: tres peticiones cortas en orden: traducir lo oído, responder y traducir la respuesta. Cada una con gramática GBNF y su prefijo en caché.
7. La voz empieza cuando la respuesta está completa, antes de traducir su significado.
8. Una intervención nueva cancela la generación anterior.

## Aislamiento de la IA nativa

`EngineClient` (proceso de la app) habla por AIDL con `EngineService` (proceso `:engine`), el único que carga bibliotecas nativas. El audio viaja por memoria compartida, sin tocar el almacenamiento. Los identificadores de motor son propios de cada proceso: uno antiguo se rechaza en vez de usarse como puntero.

Si el proceso muere, la llamada en curso lanza `EngineCrash`, `EngineHub` olvida los motores, la sesión cierra el micrófono y `CrashReports` guarda etapa y señal. Al liberar los motores el proceso termina y devuelve toda su memoria.

## Concurrencia y ciclo de vida

- Un hilo dedicado por motor nativo. Cancelar la corrutina activa una bandera que interrumpe ggml; nunca se libera un contexto en uso.
- `EngineHub` es el único dueño de los motores; los libera cuando el sistema pide memoria y no hay sesión.
- La sesión vive en un servicio en primer plano de tipo micrófono. Cerrar la app, detener el servicio o finalizar cierra la captura.
- `SessionStateMachine` rechaza transiciones no declaradas. El indicador de micrófono depende de recibir muestras, no del estado.

## Seguridad del modelo

El habla de terceros se tokeniza sin interpretar tokens de control y viaja entre `<< >>`. El modelo no tiene herramientas ni acceso a archivos: su salida es texto con formato fijo.

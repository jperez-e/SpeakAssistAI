# Manual técnico

## Estructura

- `core/src/main/kotlin`: `ConversationEngine` (orquestación), `Segmenter`, `SessionStateMachine`, `Prompts`, `Understanding`, `PersonalTopics`, `Srs`, `ModelCatalog`.
- `engine/src/main/cpp`: `asr_jni.cpp`, `llm_jni.cpp`, `common_jni.cpp` y `third_party/`.
- `app/src/main/java`: `audio/`, `models/`, `session/`, `data/`, `diag/`, `ui/`.

## Cambios habituales

- **Añadir un modelo:** entrada en `ModelCatalog` con URL fijada a un commit, tamaño y SHA-256 (`https://huggingface.co/api/models/<repo>?blobs=true`). Comprueba licencia y plantilla de chat.
- **Cambiar el prompt:** `PromptBuilder`. El prefijo de cada tarea debe ser constante o se pierde la caché; hay una prueba que lo exige.
- **Actualizar llama.cpp o whisper.cpp:** sustituye el subconjunto de `third_party/`, actualiza `VERSIONS.txt` y las versiones de `CMakeLists.txt`. Ambos comparten el ggml de llama.cpp: compila y ejecuta el diagnóstico.
- **Funciones nativas:** no las declares `internal`: Kotlin les cambia el nombre y JNI no las encuentra. Solo se nota al ejecutar en un dispositivo o emulador.
- **Otro motor:** implementa la interfaz de `Contracts.kt` y créalo en `EngineHub`.

## Compilación nativa

Siempre en modo Release, también en depuración. `GGML_BACKEND_DL` carga las variantes de CPU con `dlopen` desde `nativeLibraryDir`, por lo que `useLegacyPackaging = true` es obligatorio. `-PemulatorAbi=1` compila x86_64 en lugar de arm64.

## Pruebas

- `gradlew :core:test :app:testDebugUnitTest`: sin dispositivo.
- `gradlew :app:connectedDebugAndroidTest -PemulatorAbi=1`: con emulador. Las pruebas de IA necesitan modelos en `no_backup/models` de la app; si faltan, se omiten.
- En el teléfono: pantalla Diagnóstico del dispositivo.

## Latencia medida por etapa

`Metrics` registra `ASR`, `TRANSLATION`, `FIRST_TOKEN`, `REPLY`, `FIRST_AUDIO`, `END_TO_END` y `TO_SPEECH`. Los tiempos de extremo a extremo empiezan cuando el segmentador cierra la frase: hay que sumar los 640 ms de silencio que la confirman.

# Avisos de terceros

| Componente | Versión | Licencia | Uso |
|---|---|---|---|
| llama.cpp / ggml | commit bbc3aab9 | MIT | Inferencia; fuentes incluidas |
| whisper.cpp | v1.9.6 | MIT | Reconocimiento; fuentes incluidas |
| Silero VAD | v6.2.0 (ggml) | MIT | Incluido en el APK |
| AndroidX, Compose, Material 3 | ver `gradle/libs.versions.toml` | Apache-2.0 | Interfaz |
| Kotlin, coroutines, serialization | 2.2.10 / 1.10.2 / 1.9.0 | Apache-2.0 | Lenguaje |
| Whisper Tiny, Base, Small | q5_1 | MIT | Descarga opcional |
| Qwen3 1.7B; Qwen3.5 0.8B, 2B, 4B | Q4_0 (Unsloth) | Apache-2.0 | Descarga opcional |

Los modelos no se redistribuyen en el APK: se descargan de Hugging Face a revisiones fijas. Las licencias se tomaron de las fichas de cada repositorio el 23-12-2026.

Los textos de licencia de llama.cpp y whisper.cpp están en `engine/src/main/cpp/third_party/*/LICENSE` y dentro de la app, en Información y licencias.

Descartados por licencia: Piper/espeak-ng (GPL-3), LFM2.5 (licencia propia con límites comerciales) y Gemma 3 (términos propios).

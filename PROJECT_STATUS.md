# Estado del proyecto

23-12-2026 · versión 0.1.0 · **pendiente de validación física**

## Dónde está
- APK de prueba ARM64: `dist/SpeakAssist-AI-0.1.0-preview.apk` (no se versiona; se genera con `scripts/build.ps1`).
- Todo el alcance de la primera versión está implementado. Detalle de lo verificado en `TEST_REPORT.md` y de lo que falta en `TASKS.md`.
- Commits solo locales, en la rama `main`. No se ha publicado nada.

## Para continuar (persona o agente)
1. Lee `ARCHITECTURE.md` y `docs/DECISIONES.md`.
2. Pide los cuatro archivos exportados por el teléfono y compáralos con `TEST_REPORT.md` y `BENCHMARKS.md`.
3. `scripts\build.ps1` ejecuta pruebas y genera el APK. Con `-Emulator`, la versión x86_64.
4. Para probar la IA en un emulador: instala la variante debug, copia los modelos a `no_backup/models` con `run-as` y ejecuta `connectedDebugAndroidTest`. `conversacionBilingueConAudio` necesita además `en1.wav`, `en2.wav` y `es2.wav` (16 kHz, mono) en `no_backup/wav`; si faltan, se omite.

## Reglas que no deben romperse
- Sin red en ejecución, salvo la descarga de modelos que pida el usuario.
- La app nunca responde por el usuario a datos personales, decisiones o compromisos.
- Lo que dicen terceros nunca se tokeniza como texto de confianza.
- Nada de audio, transcripciones, perfil ni nombres de dispositivos en los archivos exportados.
- No crear credenciales de producción, publicar ni subir código sin autorización.

## Cambios en esta PC
- Instalados en el Android SDK: NDK 30.0.16248370, CMake 4.1.2 e imagen `android-36/google_apis/x86_64`.
- Se sustituyó la plantilla inicial `com.example.speakassist_ai` y se creó el repositorio Git local.

# SpeakAssist AI

Aplicación Android que escucha una conversación entre el español y otro idioma (inglés; francés, alemán y portugués en prueba), la transcribe, la traduce y sugiere qué responder por los auriculares. Todo el procesamiento ocurre en el teléfono; Internet solo se usa para descargar los modelos.

## Descargar

**[⬇ Descargar el APK (0.1.2, 8 MB)](https://github.com/jperez-e/SpeakAssistAI/releases/download/v0.1.2/SpeakAssist-AI-0.1.2-preview.apk)** · [Notas de la versión](https://github.com/jperez-e/SpeakAssistAI/releases/tag/v0.1.2)

Versión de prueba para Android 12 o posterior con procesador ARM64. Tras instalarla, descarga los modelos desde la app (unos 1,3 GB).

## Documentación

- **Instalar y usar:** [docs/MANUAL_USUARIO.md](docs/MANUAL_USUARIO.md)
- **Estado real y próximos pasos:** [PROJECT_STATUS.md](PROJECT_STATUS.md) · [TASKS.md](TASKS.md)
- **Qué se probó y qué no:** [TEST_REPORT.md](TEST_REPORT.md) · [BENCHMARKS.md](BENCHMARKS.md) · [KNOWN_LIMITATIONS.md](KNOWN_LIMITATIONS.md)
- **Diseño:** [ARCHITECTURE.md](ARCHITECTURE.md) · [docs/MANUAL_TECNICO.md](docs/MANUAL_TECNICO.md) · [docs/DECISIONES.md](docs/DECISIONES.md)
- **Privacidad, licencias y distribución:** [docs/PRIVACIDAD.md](docs/PRIVACIDAD.md) · [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) · [docs/DISTRIBUCION.md](docs/DISTRIBUCION.md)

## Compilar

Requisitos: JDK 21 o posterior, Android SDK 37, NDK 30.0.16248370 y CMake 4.1.2. Las fuentes de llama.cpp y whisper.cpp están incluidas.

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1            # pruebas unitarias + APK de prueba en dist\
powershell -ExecutionPolicy Bypass -File scripts\build.ps1 -Emulator  # APK x86_64 para el emulador
```

La primera compilación nativa tarda varios minutos. Requiere Android 12 (API 31) o posterior y procesador ARM64.

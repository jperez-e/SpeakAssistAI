# Estado del proyecto

24-12-2026 · versión 0.2.0-preview · **añade francés, alemán y portugués; ni la 0.1.2 ni la 0.2.0 se han confirmado en el teléfono**

## Dónde está
- APK de prueba ARM64: `dist/SpeakAssist-AI-0.2.0-preview.apk` (no se versiona; se genera con `scripts/build.ps1`).
- Todo el alcance de la primera versión está implementado. Detalle de lo verificado en `TEST_REPORT.md` y de lo que falta en `TASKS.md`.
- Repositorio público en GitHub, con la 0.1.0 y la 0.1.2 en Releases como versiones de prueba. La 0.2.0 no se ha subido; pedir permiso antes de subir cambios.

- Símbolos nativos para interpretar volcados: `dist/simbolos-0.1.0`, `dist/simbolos-0.1.1`, `dist/simbolos-0.1.2` y `dist/simbolos-0.2.0` (no se versionan; conservar para interpretar cierres futuros).

## Cierre en el POCO X7 Pro: ya no ocurre con HyperOS 4.0.2.0
- Hecho: la 0.1.0 se cierra en «Inicializando» y en «Ejecutar pruebas». Lo común a ambos es la capa nativa.
- Descartado con pruebas: alineación de 16 KB, firma, arquitectura y, bajo QEMU, instrucciones SVE2 e i8mm.
- El usuario actualizó el sistema y la misma 0.1.0 funcionó. Apunta al sistema anterior; el mecanismo exacto no se conoce.
- Si interesa aclararlo: al abrir la 0.1.1, `Registro-Errores.txt` debe incluir la señal y la pila del cierre de la 0.1.0. Interpretarla con los símbolos (ver `docs/MANUAL_TECNICO.md`) es el siguiente paso.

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
- Instalados en el Android SDK: NDK 30.0.16248370, CMake 4.1.2 e imágenes de emulador `android-36/google_apis/x86_64` y `android-36/google_apis_ps16k/x86_64`.
- Se sustituyó la plantilla inicial `com.example.speakassist_ai` y se creó el repositorio Git local.

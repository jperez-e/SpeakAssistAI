# Tareas

## Siguiente, por prioridad
1. Mejorar la traducción de francés, alemán y portugués. Hy-MT3 1.8B se evaluó y se descartó (decisión 18); queda por probar Qwen3.5 4B.
1. Criollo haitiano (pedido por el usuario): Whisper Base y Small no lo reconocen de forma útil; evaluar un modelo entrenado, su licencia y la traducción. Sin voz garantizada en Android.
2. Validación física completa: ejecutar pruebas y rendimiento, marcar las manuales y compartir los cuatro archivos.
3. Con esos datos: ajustar hilos por perfil (`Cpu.threads`), confirmar el modelo por defecto y decidir si Vulkan merece la pena.
4. Evaluar Whisper Small frente a Base con voces reales y ruido.
5. Evaluar Qwen3.5 4B para el perfil de máxima calidad.
6. Ampliar las barreras con las formulaciones que fallen en uso real.

## Antes de publicar
- Canal para denunciar respuestas inadecuadas (política de Google Play).
- Textos en `strings.xml` para poder traducir la interfaz.
- Firma de producción e identificador definitivo: decisión del usuario.

## Hecho
Núcleo, motores nativos, audio, sesión en primer plano, modelos, aprendizaje, pronunciación, emergencia, diagnóstico, exportación, pruebas unitarias e instrumentadas, documentación y APK de prueba.

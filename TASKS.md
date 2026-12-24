# Tareas

## Siguiente, por prioridad
1. **Confirmar la 0.1.1 en el POCO X7 Pro** y leer el volcado del cierre de la 0.1.0 en `Registro-Errores.txt`. El fallo sigue abierto hasta entonces.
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

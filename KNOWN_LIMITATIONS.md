# Limitaciones conocidas

## Sin comprobar
- **La 0.1.0 se cerró en el POCO X7 Pro** al iniciar una conversación y al ejecutar las pruebas. Dejó de ocurrir al actualizar a HyperOS 4.0.2.0, sin cambiar la app. Podría repetirse en teléfonos con el sistema anterior. La 0.1.1 y la 0.1.2 no se han probado en el teléfono.
- **0.1.0 y 0.1.1:** con «Reducción de ruido y eco» activada, el micrófono puede fallar con «stack size 1035KB». Se evita desactivando ese ajuste; corregido en la 0.1.2.
- El resto sigue sin comprobar en un teléfono: Bluetooth, latencia, temperatura, batería, HyperOS y calidad con voces reales están pendientes. La app incluye las pruebas para medirlos.
- No hay comparación con el valor histórico de 4,63 tokens/s: las mediciones de la PC y el emulador no son equiparables al POCO X7 Pro.

## Calidad de la IA
- **Francés, alemán y portugués traducen peor que el inglés.** Se entiende la idea general, pero en las pruebas de escritorio hubo cambios de persona («¿Podría enviarme…?» → «¿Podría enviarte…?»), de tiempo («llego» → «he llegado»), modismos literales y fallos de género. Hay ejemplos en `BENCHMARKS.md`. No los uses para asuntos médicos, legales o de dinero sin comprobarlo.
- El aviso de cifras y días no detecta otros errores de sentido.
- En alemán no se detectan nombres inventados, porque todos los sustantivos llevan mayúscula.
- El portugués es el de Brasil; el de Portugal se reconoce, pero las respuestas suenan brasileñas.
- Los modelos pequeños se equivocan. Pueden traducir mal un modismo o sugerir una frase poco natural. La app avisa cuando una respuesta contiene datos que no están en la conversación, pero no detecta todos los errores.
- Qwen3.5 0.8B solo sirve para probar. Qwen3.5 4B y Whisper Small no se han evaluado.
- Las barreras (datos personales, invitaciones, compromisos) usan patrones en inglés y español: una formulación inusual puede escapar. El usuario siempre decide qué decir.
- Whisper se degrada con ruido, varias voces a la vez o frases de menos de un segundo.
- La detección automática de idioma puede fallar con frases muy cortas. Se puede fijar el idioma en Inicio.

## Funcionamiento
- **No distingue a las personas.** El inglés se atribuye a la otra persona y el español al usuario, salvo que toque «Voy a hablar yo».
- **No es simultánea:** espera 640 ms de silencio para dar por terminada una frase.
- Un altavoz Bluetooth se presenta a Android igual que unos auriculares; la app no puede distinguirlos.
- El micrófono de los auriculares Bluetooth usa el canal de llamada, con menos calidad de audio.
- La práctica de pronunciación compara las palabras reconocidas. No evalúa fonemas ni acento.
- La voz depende de las voces sin conexión instaladas en Android. Sin voz en español no hay audio en ese idioma.
- La corrección gramatical muestra qué cambió, no explica la regla.
- Solo CPU: Vulkan y NPU no están integrados ni evaluados.
- Interfaz solo en español; una conversación es siempre entre dos idiomas.

- El proceso de IA no recibe de Android la misma prioridad que la pantalla activa; su efecto en la latencia está sin medir en el teléfono.
- Android puede no conservar el volcado nativo de un cierre. En ese caso quedan la etapa y la señal que registra la propia app.

## Distribución
- El APK de prueba está firmado con la clave de depuración de esta PC. No sirve para publicar.
- Faltan los requisitos de Google Play indicados en `docs/DISTRIBUCION.md`.

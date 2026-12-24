# Cambios

## 0.2.0 — 24-12-2026

Francés, alemán y portugués (de Brasil), además del inglés. Comprobada por el usuario en su POCO X7 Pro el 24-12-2026, según informó, sin detallar idiomas ni mediciones.

- Se elige en Inicio, en «Conversación en». Cada idioma tiene sus respuestas rápidas, frases de emergencia, voz y ejemplos.
- Las protecciones (datos personales, dinero, contratos, salud, invitaciones y compromisos) funcionan en los tres idiomas.
- La detección automática elige solo entre los dos idiomas de la conversación, para no confundir el español con el portugués. Además, la primera frase ya no espera a analizar 30 s de audio.
- Las cifras escritas con letras se pasan a números antes de traducir, y la app avisa si una cifra o un día se pierde en la traducción. También en inglés.
- Las frases guardadas se separan por idioma. Las existentes se conservan como inglés.

## 0.1.2 — 24-12-2026

A partir del uso real en el POCO X7 Pro. Incluye todo lo de la 0.1.1. Sus dos correcciones se comprobaron en el teléfono con la 0.2.0.

- La sugerencia ya no tapa la traducción: cada una tiene su espacio y la ayuda ocupa como mucho la mitad, con desplazamiento propio.
- De la otra persona se destaca la traducción; el original queda encima, más pequeño.
- La lista baja también cuando llega la traducción, no solo cuando llega una frase nueva.
- Las alternativas se abren con «Otras formas». Las opciones entre las que hay que elegir se ven siempre.
- Corregido el error «stack size 1035KB»: al activarse la reducción de ruido o eco del teléfono, la función que la preparaba se llamaba a sí misma sin fin y el micrófono no llegaba a abrirse. Presente en 0.1.0 y 0.1.1.

## 0.1.1-hotfix — 23-12-2026

Respuesta al primer fallo en un teléfono real (POCO X7 Pro): cierre forzado al iniciar una conversación y al ejecutar las pruebas. El cierre desapareció al actualizar el teléfono a HyperOS 4.0.2.0, también con la 0.1.0. **Esta versión no se ha probado en ese teléfono.**

- La IA nativa se ejecuta en un proceso separado. Si falla, la aplicación sigue abierta, cierra el micrófono y explica qué ocurrió.
- Se retiran las variantes de cálculo SVE2/SME, que solo se usaban en procesadores ARMv9 como el del teléfono y no se habían ejecutado antes. Tras un fallo nativo se elige automáticamente una variante más conservadora.
- Diario de etapas escrito antes de cada paso, que sobrevive a la muerte del proceso.
- Al reabrir tras un cierre inesperado se ve la etapa, la señal y la pila, también de cierres ocurridos con la 0.1.0. Se incluye en los archivos exportados.
- Diagnóstico por componentes: micrófono, voz, Bluetooth, biblioteca nativa, Whisper, traducción y modelo conversacional, uno a uno. Abrir el diagnóstico o exportar ya no carga la IA.
- Los modelos descargados y los ajustes se conservan al actualizar.

## 0.1.0 — 23-12-2026

Primera versión de prueba.

- Escucha continua o por pulsación, con detección de voz, transcripción y detección de idioma locales.
- Traducción, respuesta sugerida y lectura privada por auriculares.
- Siete modos, cinco niveles de ayuda, niveles CEFR y contextos profesionales.
- Barreras para datos personales, preguntas sobre el usuario, invitaciones y compromisos.
- Frases guardadas, repetición espaciada, práctica de pronunciación y progreso.
- Gestor de modelos con pausa, reanudación y verificación SHA-256.
- Pantalla de diagnóstico con pruebas, medición de rendimiento y exportación.

Correcciones durante la validación en emulador:

- Los motores nativos no cargaban porque Kotlin altera el nombre de las funciones `internal`.
- La prueba de «modelo dañado» aceptaba cualquier error como válido.
- El nombre de los auriculares Bluetooth podía aparecer en los resultados exportados.
- Whisper Tiny podía repetir una frase en bucle: se limita la longitud y se colapsan las repeticiones.
- Traducir y responder en una sola petición confundía a los modelos: ahora son tareas separadas.
- Con teclado físico, escribir en la sesión podía activar «Finalizar».

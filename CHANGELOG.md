# Cambios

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

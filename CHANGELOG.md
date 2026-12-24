# Cambios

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

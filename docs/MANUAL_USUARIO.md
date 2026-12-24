# Manual de usuario

## Instalar

1. En el teléfono, descarga [`SpeakAssist-AI-0.2.0-preview.apk`](https://github.com/jperez-e/SpeakAssistAI/releases/download/v0.2.0/SpeakAssist-AI-0.2.0-preview.apk) y ábrelo.
2. Android pedirá permitir la instalación desde esa aplicación. En HyperOS puede aparecer además un aviso de seguridad con cuenta atrás.
3. Abre SpeakAssist AI, lee el aviso inicial y acéptalo.

## Descargar los modelos

En **Modelos**, toca **Descargar los recomendados** (unos 1,3 GB, mejor con Wi-Fi). Puedes pausar y reanudar. Cada archivo se comprueba antes de usarse. Después la app funciona sin Internet.

En **Ajustes → Instalar voces en Android**, descarga la voz de español y la del idioma que vayas a usar para usarlas sin conexión.

## Elegir idioma

En **Inicio → Conversación en**, elige inglés, francés, alemán o portugués. La app reconoce ese idioma y el español. No hay que descargar otro modelo, solo la voz en Android.

Francés, alemán y portugués están **en prueba**: traducen peor que el inglés. Si aparece **«Traducción dudosa»**, una cifra o un día no coincide con lo que se dijo; pide que lo repitan o lo escriban.

## Primer uso recomendado

1. En **Ajustes**, completa tu perfil. Solo se usan en las respuestas los datos que marques como autorizados.
2. En **Ajustes → Diagnóstico del dispositivo**, ejecuta las pruebas.
3. Conecta los auriculares y, en **Inicio**, elige **Copiloto** e inicia la conversación.

## Modos

| Modo | Qué hace |
|---|---|
| Intérprete | Traduce lo que oyes y te lo lee en español |
| Copiloto | Traduce, sugiere una respuesta y te la susurra. Si hablas en español, te da la frase en el otro idioma |
| Traductor inverso | Conviertes lo que dices o escribes en español en una frase en el otro idioma |
| Aprendizaje | Como Copiloto; además corrige lo que digas tras tocar **Voy a hablar yo** |
| Profesional | Copiloto con un contexto: soporte, entrevista, reunión, viajes… |
| Pronunciar (en **Aprender**) | Dices una frase y ves qué palabras se reconocieron |
| Emergencia | Frases fijas, sin modelos |

## Durante la conversación

- **Punto rojo:** el micrófono está abierto. **Finalizar** lo cierra al instante, también desde la notificación.
- **Repetir:** vuelve a leer la sugerencia. **Sugerir:** pide ayuda aunque tu nivel la oculte.
- **Voy a hablar yo:** indica que la próxima voz es la tuya; la app no distingue a las personas.
- **«I'm from ___»:** falta un dato. Dilo tú o añádelo en Ajustes.
- **«Esta respuesta la decides tú»:** compromisos, dinero o datos delicados.
- Sin auriculares verás el texto, pero no sonará nada salvo que permitas el altavoz.

Con ruido, activa **Pulsar para escuchar**.

## Enviar resultados de prueba

En **Diagnóstico del dispositivo**: **Ejecutar pruebas**, **Medir rendimiento**, marca las pruebas manuales y toca **Compartir resultados**. Los cuatro archivos no contienen audio, conversaciones ni datos de tu perfil.

## Si la aplicación se cierra

Comprueba primero si hay una actualización del sistema: en un POCO X7 Pro, el cierre al iniciar una conversación desapareció al pasar a HyperOS 4.0.2.0.

La app ayuda además a encontrar la causa:

1. Ábrela de nuevo: en Inicio aparecerá «La aplicación se cerró de forma inesperada».
2. Toca **Ver diagnóstico** y después **Guardar en Descargas** o **Compartir resultados**.
3. En esa misma pantalla, «Probar por partes» carga cada componente por separado y dice cuál falla. Prueba de arriba abajo.

La IA funciona en un proceso aparte: si falla, verás el error sin que se cierre la aplicación y podrás reintentarlo.

## Problemas frecuentes

- **No suena la voz:** conecta auriculares e instala voces sin conexión.
- **Memoria insuficiente:** cierra aplicaciones o usa un modelo menor.
- **HyperOS cierra la sesión:** en Ajustes de Android → Aplicaciones → SpeakAssist AI → Batería, elige «Sin restricciones».
- **Transcripción imprecisa:** acerca el teléfono a quien habla o usa Whisper Small.

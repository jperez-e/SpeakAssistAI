# Registro de decisiones

**1. whisper.cpp y llama.cpp con un solo ggml.** Ambos son MIT y comparten la misma biblioteca, lo que reduce tamaño y evita símbolos duplicados. Se descartó sherpa-onnx porque su paquete con voz incluye espeak-ng (GPL-3), incompatible con una distribución comercial cerrada.

**2. Voz del sistema (Android TextToSpeech), no Piper.** Piper depende de espeak-ng (GPL-3). La app solo acepta voces marcadas como sin conexión. Se sintetiza a memoria y se reproduce con `AudioTrack` para elegir y comprobar la salida antes de emitir la primera palabra.

**3. Un solo modelo, una tarea por petición.** Dos modelos duplicarían la memoria. La primera versión pedía traducción y respuesta en una sola generación; en las pruebas, los modelos de 0.8B y 2B confundían ambas (contestaban la pregunta en vez de traducirla). Con peticiones separadas y ejemplos en formato de conversación, el modelo de 2B mejoró con claridad. El coste es evaluar algo más de texto.

**4. Prefijos fijos en caché, uno por tarea.** Instrucciones y ejemplos se evalúan una vez y se copian por secuencia. Así funciona también en Qwen3.5, cuya memoria híbrida no admite recortes parciales. Si no caben todos, se descarta el menos usado.

**5. Barreras deterministas antes del modelo.** En las pruebas, los modelos de 0.8B y 2B inventaron un país de origen y el estado civil, y el de 0.8B aceptó una invitación, pese a las instrucciones. Los datos personales ausentes, las preguntas de sí o no sobre el usuario, las invitaciones y los compromisos se resuelven con frases fijas entre las que el usuario elige.

**6. Variantes de CPU en tiempo de ejecución.** Se empaquetan siete variantes ARM de ggml y se carga la adecuada (dotprod, i8mm, SVE2, SME). Obliga a extraer las bibliotecas al instalar.

**7. Solo CPU.** Vulkan y NPU no se integraron: sin acceso al teléfono no se podría medir si ayudan ni si son estables. No se afirma nada sobre su rendimiento.

**8. minSdk 31.** `setCommunicationDevice` es la API vigente para micrófonos Bluetooth y evita mantener la ruta antigua.

**9. Micrófono automático = el del teléfono.** Capta mejor a la otra persona y permite que los auriculares sigan en A2DP. Con el micrófono Bluetooth, Android cambia al canal de llamada y baja la calidad.

**10. SQLite directo y contenedor manual en vez de Room y Hilt.** Cinco tablas y unas doce dependencias no justifican procesadores de anotaciones.

**11. Sin permiso BLUETOOTH_CONNECT.** Los nombres y tipos de los dispositivos de audio se obtienen sin él.

**12. Identificador `com.speakassist.ai`.** La plantilla usaba `com.example`, que Google Play rechaza. Conviene confirmarlo antes de publicar: después no se puede cambiar.

**13. IA nativa en un proceso aparte (0.1.1).** El primer teléfono real cerró la app en los dos recorridos que cargan código nativo. Una señal nativa no se puede capturar con `try/catch`; aislarla es la única forma de que la interfaz sobreviva y lo explique. Coste: una llamada Binder por fragmento generado y por bloque de voz, despreciable frente a la inferencia.

**14. Sin variantes SVE2/SME (0.1.1).** El Cortex-A725 del teléfono elegía `armv9.0_1`, que nunca se había ejecutado en un equipo real. Hay además un informe público de que en núcleos móviles de 128 bits SVE2 rinde peor que i8mm ([llama.cpp #29884](https://github.com/ggml-org/llama.cpp/issues/29884)). Es una mitigación, no una causa demostrada: con QEMU (Cortex-A710, SVE2 de 128 bits) la variante retirada transcribió y generó sin fallar.

**15. Registro propio de señales además de `ApplicationExitInfo` (0.1.1).** Los fabricantes pueden no conservar el volcado. El manejador solo escribe señal, dirección y mapas afectados, y devuelve el control a Android.

**16. Cifras y días por regla, no por modelo (0.2.0).** Qwen3.5 2B tradujo «quatre-vingt-quinze» (95) como 45 y «quinta-feira» (jueves) como viernes. Son listas cerradas: se convierten antes de traducir y se comprueba que lleguen a la traducción.

**17. Protecciones escritas por idioma (0.2.0).** Cada `LanguagePack` lleva sus patrones de datos personales, decisiones e invitaciones. Sin ellos la app contestaría por el usuario, así que un idioma no se ofrece hasta tenerlos y probarlos.

**18. Hy-MT3 1.8B, evaluado y descartado (24-12-2026).** Es un modelo de solo traducción (Apache 2.0, Q4_K_M, 1,35 GB) que se probó en el PC con 91 frases. Mejora varias frases del español al francés y al portugués, y no cambia «¿me podría ayudar?» por «¿puedo ayudarle?». Pero invierte sentidos: «Tu me manques» → «Me echas de menos», «Der Zug … fällt aus» (cancelado) → «El tren … sale». También falla cifras y horas: 95 → 85 en francés y → 590 en alemán, y «halb zehn» (9:30) → «las diez en punto». Las cifras se corregirían con la regla 16; los sentidos invertidos no. No compensa sumar 1,35 GB. La comparación con Qwen es directa solo en 39 frases y se probó sin las reglas de la app. En criollo haitiano al español acertó como mucho una de seis frases.

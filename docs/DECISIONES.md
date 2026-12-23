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

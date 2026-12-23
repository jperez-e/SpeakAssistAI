# Distribución

## APK de prueba

`scripts\build.ps1` genera la variante `preview`: optimizada como release y firmada con la clave de depuración de esta PC. Sirve para instalar a mano, no para publicar. Una compilación hecha en otra PC tendrá otra firma y obligará a desinstalar antes.

## Firma de producción

No se ha creado ninguna credencial. Cuando decidas publicar:

1. `keytool -genkeypair -v -keystore speakassist.jks -alias speakassist -keyalg RSA -keysize 4096 -validity 10000`
2. Guarda el archivo y su contraseña fuera del repositorio, con copia de seguridad.
3. Crea `keystore.properties` en la raíz (ya está en `.gitignore`):
   ```
   storeFile=C:/ruta/speakassist.jks
   storePassword=...
   keyAlias=speakassist
   keyPassword=...
   ```
4. `.\gradlew :app:bundleRelease` genera el App Bundle; `:app:assembleRelease`, el APK.

## Antes de Google Play

- Confirmar el identificador `com.speakassist.ai` y el nombre: comprobar marcas registradas.
- Publicar la política de privacidad en una URL y completar «Seguridad de los datos».
- Declarar los servicios en primer plano `microphone` y `dataSync`, con vídeo de demostración.
- Aplicar la política de contenido generado por IA: hace falta un modo de denunciar respuestas inadecuadas dentro de la app. **Pendiente.**
- Revisión legal del consentimiento para captar conversaciones en cada país.
- Validación en varios teléfonos: hasta ahora no se ha probado en ninguno físico.

## Plan de evolución comercial

1. **Validar** con los resultados del POCO X7 Pro: latencia, errores y comodidad. Sin esto no conviene invertir en lo demás.
2. **Piloto cerrado** con 10–20 estudiantes hispanohablantes de nivel A1–B1.
3. **Más idiomas:** ampliar `Language`, las frases rápidas, las barreras de datos y los ejemplos del prompt.
4. **Modelos:** nuevas entradas en `ModelCatalog`; alojamiento propio para no depender de Hugging Face.
5. **Funciones de pago posibles:** paquetes profesionales, planes de estudio, panel para academias y gestión empresarial de modelos. Las emergencias y la privacidad deberían seguir siendo gratuitas.

Licencias actuales: todas permiten uso comercial (ver `THIRD_PARTY_NOTICES.md`). No hay pagos, cuentas ni nube implementados.

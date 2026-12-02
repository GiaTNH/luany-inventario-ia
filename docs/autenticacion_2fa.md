# Autenticación en dos pasos

El inicio de sesión requiere contraseña y un código de seis dígitos enviado al correo de la cuenta. El código vence en cinco minutos, permite hasta cinco intentos y puede reenviarse una vez transcurridos 60 segundos. Los códigos se guardan mediante BCrypt, se invalidan al reenviar y quedan ligados al usuario, a la sesión pendiente y al proceso de autenticación.

## Endpoints

- `POST /api/auth/login`: valida las credenciales y envía el código; solo devuelve el correo enmascarado y los tiempos de vigencia/espera.
- `POST /api/auth/otp/verificar`: verifica el código y crea la sesión autenticada.
- `POST /api/auth/otp/reenviar`: emite un código nuevo si se cumplió el intervalo.
- `POST /api/auth/otp/cancelar`: cancela el reto pendiente de la sesión.
- `GET /api/auth/otp/pendiente`: restaura el estado del reto en la interfaz tras recargar la página.

Las solicitudes `POST` siguen requiriendo el token CSRF de `/api/auth/csrf`. Antes de desplegar, aplicar manualmente [`migracion_2fa_otp.sql`](./migracion_2fa_otp.sql) a la base de datos de la aplicación; no cambiar `ddl-auto=validate` ni aplicar esta migración a producción desde la aplicación.

La URL incluida en correos usa `RENDER_EXTERNAL_URL` cuando se ejecuta en Render. En entornos locales, el valor predeterminado es `http://localhost:8080`, por lo que las pruebas no envían enlaces al sitio de producción.

La aplicación procesa encabezados reenviados para obtener el esquema y la IP originales. El proxy de entrada debe eliminar o sobrescribir los encabezados `Forwarded` y `X-Forwarded-*` recibidos del cliente; esa condición debe verificarse en la infraestructura antes de desplegar.

Si Brevo rechaza un envío OTP, no se invalida el código vigente. El intento fallido queda limitado por 60 segundos; si Brevo acepta un reenvío, el código anterior se invalida al persistir el nuevo.

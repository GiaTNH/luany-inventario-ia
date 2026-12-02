# Sistema Inteligente Integrador para la Gestión de Inventario — Empresa LUANY

Sistema web desarrollado con Java y Spring Boot para gestionar el inventario de la empresa LUANY. Permite administrar productos, categorías, proveedores, movimientos de inventario, alertas de stock y usuarios. También incorpora un asistente inteligente integrado con Google Gemini para realizar consultas relacionadas con la información del inventario.

**Aplicación en producción:** https://luany-inventario-ia.onrender.com/

**Repositorio:** https://github.com/GiaTNH/luany-inventario-ia

## 1. Tecnologías utilizadas

| Tecnología | Versión o componente | Función |
|---|---|---|
| Java | 17 | Lenguaje de programación. |
| Spring Boot | 4.1.1 | Framework principal del backend. |
| Spring Web MVC | Spring Boot | Desarrollo de servicios y endpoints REST. |
| Spring Data JPA | Spring Boot | Acceso y persistencia de datos. |
| Hibernate | ORM | Mapeo de entidades Java con MySQL. |
| MySQL | Base de datos relacional | Almacenamiento de información. |
| Maven | Maven Wrapper | Administración de dependencias y compilación. |
| Spring Security | Spring Boot | Protección de la aplicación. |
| Spring Security Crypto | Módulo de seguridad | Protección criptográfica de contraseñas. |
| Google Gemini API | gemini-3.5-flash-lite | Integración del asistente inteligente. |
| Lombok | Dependencia del proyecto | Reducción de código repetitivo. |
| Apache POI | 5.4.1 | Procesamiento de archivos Office. |
| OpenPDF | 1.3.39 | Generación de documentos PDF. |
| H2 | Dependencia de prueba | Base de datos para pruebas. |

## 2. Arquitectura del proyecto

El backend utiliza una arquitectura organizada por capas para separar las responsabilidades y facilitar el mantenimiento.

```text
src/
├── main/
│   ├── java/com/luany/inventory/
│   │   ├── controller/
│   │   ├── model/
│   │   ├── repository/
│   │   ├── service/
│   │   └── InventoryApplication.java
│   └── resources/
│       ├── application.properties
│       └── static/
└── test/
```

Descripción de las capas:

- **Controller:** recibe las solicitudes HTTP y gestiona los endpoints.
- **Model:** contiene las entidades y modelos del sistema.
- **Repository:** administra el acceso a la base de datos.
- **Service:** contiene la lógica de negocio y la integración con servicios externos.
- **Resources:** contiene la configuración y los archivos estáticos de la aplicación.

## 3. Requisitos previos

Para ejecutar el proyecto localmente se necesita:

- Java JDK 17.
- MySQL Server.
- Git.
- Visual Studio Code u otro editor de código.
- Conexión a Internet para descargar dependencias y utilizar los servicios externos.

No es necesario instalar Maven por separado, porque el proyecto incluye Maven Wrapper.

## 4. Instalación del proyecto

Clonar el repositorio:

```bash
git clone https://github.com/GiaTNH/luany-inventario-ia.git
```

Ingresar a la carpeta:

```bash
cd luany-inventario-ia
```

## 5. Configuración del entorno

Antes de iniciar la aplicación, se debe disponer de una base de datos MySQL y configurar las variables de entorno necesarias.

| Variable | Descripción |
|---|---|
| `DB_URL` | URL JDBC de conexión a MySQL. |
| `DB_USER` | Usuario de la base de datos. |
| `DB_PASSWORD` | Contraseña de la base de datos. |
| `DB_CONNECTION_INIT_SQL` | Sentencia opcional de inicialización de conexión. |
| `GEMINI_API_KEY` | Clave de acceso a Google Gemini. |
| `BREVO_API_KEY` | Clave del servicio de correo Brevo. |
| `BREVO_SENDER_EMAIL` | Dirección de correo remitente. |
| `BREVO_SENDER_NAME` | Nombre del remitente. |
| `SECURITY_CORS_ALLOWED_ORIGINS` | Orígenes autorizados para solicitudes CORS. |
| `SESSION_COOKIE_SECURE` | Configuración de seguridad de las cookies de sesión. |
| `SECURITY_ADMIN_EMAIL` | Correo administrativo para notificaciones de seguridad. |
| `SECURITY_LOGIN_WINDOW_MINUTES` | Ventana de tiempo para controlar intentos de inicio de sesión. |
| `SECURITY_LOGIN_BLOCK_AT` | Cantidad de intentos para activar el bloqueo. |
| `SECURITY_LOGIN_ALERT_AT` | Cantidad de intentos para generar una alerta. |
| `SECURITY_LOGIN_ALERT_COOLDOWN_MINUTES` | Intervalo entre alertas de seguridad. |

Las variables deben configurarse en el entorno local o en la plataforma de despliegue.

**Importante:** las contraseñas, claves API y credenciales no deben escribirse directamente en el código fuente ni publicarse en GitHub.

## 6. Configuración de la base de datos

El sistema utiliza MySQL como gestor de base de datos relacional.

El archivo SQL de referencia se encuentra en:

```text
docs/luany_inventario.sql
```

La configuración de Hibernate utiliza:

```properties
spring.jpa.hibernate.ddl-auto=validate
```

Esto significa que Hibernate valida la correspondencia entre las entidades y la estructura de la base de datos existente. No crea ni actualiza automáticamente las tablas.

Los scripts SQL disponibles en `docs` deben revisarse antes de ejecutarse y utilizarse de acuerdo con su finalidad. No se deben ejecutar migraciones sobre una base de datos de producción sin verificar previamente su contenido y los cambios que realizan.

## 7. Ejecución local

Para iniciar la aplicación en Windows:

```powershell
.\mvnw.cmd spring-boot:run
```

El servidor utiliza el puerto `8080` de manera predeterminada.

Dirección local:

http://localhost:8080

## 8. Ejecución mediante Docker

El proyecto incluye un `Dockerfile` que permite construir y ejecutar la aplicación en un contenedor.

Construir la imagen:

```bash
docker build -t luany-inventario-ia .
```

Ejecutar el contenedor:

```bash
docker run -p 8080:8080 luany-inventario-ia
```

La aplicación necesita las variables de entorno correspondientes para conectarse a MySQL y utilizar los servicios externos.

Estas variables deben proporcionarse al contenedor durante su ejecución. El `Dockerfile` utiliza Java 17 y Maven para construir el proyecto.

## 9. Funcionalidades principales

El sistema contempla las siguientes funcionalidades:

- Administración de productos.
- Gestión de categorías.
- Registro y administración de proveedores.
- Registro y consulta de movimientos de inventario.
- Seguimiento de existencias y alertas de stock.
- Gestión de usuarios y permisos según roles.
- Autenticación mediante contraseña y código de verificación por correo.
- Recuperación de contraseñas.
- Controles de seguridad y auditoría.
- Asistente inteligente integrado con Google Gemini.
- Consultas contextuales relacionadas con el inventario.

## 10. Seguridad

El proyecto incorpora diferentes mecanismos para proteger el acceso y la información del sistema:

- Protección de contraseñas mediante BCrypt.
- Control de acceso según roles de usuario.
- Autenticación de dos factores mediante códigos OTP enviados por correo.
- Recuperación de contraseñas mediante enlaces temporales.
- Protección contra intentos repetidos de inicio de sesión.
- Bloqueo temporal por dirección IP.
- Protección CSRF.
- Administración de sesiones.
- Cookies con atributos de seguridad.
- Configuración de orígenes autorizados mediante CORS.
- Uso de consultas parametrizadas para las operaciones de acceso a datos.
- Registro de eventos relacionados con la seguridad.

## 11. Despliegue en producción

La aplicación se encuentra desplegada mediante Render y utiliza una base de datos MySQL alojada en Aiven.

**Aplicación web:**

https://luany-inventario-ia.onrender.com/

**Repositorio de GitHub:**

https://github.com/GiaTNH/luany-inventario-ia

La configuración de producción utiliza variables de entorno para gestionar las credenciales de la base de datos, el servicio de correo, la integración con Gemini y los parámetros de seguridad.

## 12. Documentación adicional

La carpeta `docs` contiene documentación técnica y material de referencia del proyecto.

| Archivo | Contenido |
|---|---|
| `tecnologias.md` | Tecnologías utilizadas. |
| `estructura_proyecto.md` | Organización del código fuente. |
| `autenticacion_2fa.md` | Documentación de autenticación de dos factores. |
| `alertas_stock.md` | Funcionamiento de las alertas de inventario. |
| `casos_de_prueba.md` | Casos de prueba del sistema. |
| `pruebas_api.md` | Documentación de pruebas de la API. |
| `seguridad_sql.md` | Aspectos de seguridad relacionados con SQL. |
| `usuarios_login.md` | Documentación de usuarios e inicio de sesión. |
| `metricas.md` | Métricas del sistema. |

Las capturas de funcionamiento se encuentran en:

```text
docs/captura/
```

## 13. Control de versiones

El código fuente se administra mediante Git y se encuentra alojado en GitHub.

El repositorio permite mantener un historial de cambios, consultar las versiones desarrolladas y facilitar el trabajo colaborativo durante el desarrollo del sistema.

## 14. Autoría del proyecto

**Proyecto:** Sistema Inteligente Integrador para la Gestión de Inventario.

**Empresa:** LUANY.

**Tecnologías principales:** Java, Spring Boot, MySQL y Google Gemini.

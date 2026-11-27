# Control de equipos, cupos y strikes: implementación local

Estado: código y migración preparados localmente. No acredita migración aplicada, hardware homologado ni activación en producción. Se conservan las [reglas del propietario](ACCESS_RULES_2026-10-30.md).

## Alcance

- Identidad estable de PC y autorización individual del usuario. Una PC admite varios usuarios; el cupo normal por usuario es uno, ampliable expresamente de 1 a 100 por un administrador autorizado y con motivo.
- El cambio de cupo no revoca automáticamente autorizaciones. Reducirlo por debajo del número de asignaciones vigentes se rechaza; primero se retiran las autorizaciones elegidas.
- Las escrituras de asignaciones y cupos se serializan mediante la fila del usuario en PostgreSQL, también mediante triggers para escritores SQL que no pasen por el servicio. No se sustituye un traslado explícito por una copia de certificado.
- Un strike procede únicamente de una decisión del flujo de credenciales comprobadas y PC no autorizada. No existe endpoint público para solicitar strikes ni se atribuyen al nombre de usuario de un intento con contraseña incorrecta.
- La ciudad estimada no origina strikes. La comprobación de certificado propio vencido o una incidencia de instalación tampoco debe llamar automáticamente al registro de PC no autorizada.
- Un equipo ACTIVE y una asignación existente son metadatos de autorización. El servicio de certificados debe comprobar además TLS auténtico, identidad, posesión, vigencia, revocación y la aceptación del equipo. Este módulo no acredita que una clave sea físicamente intransferible.

## Configuración y ciclos

Propiedades del constructor, sin conexión ni consulta de tablas en autenticación cuando el módulo está apagado:

```yaml
security:
  access-control:
    enabled: false
    strike-threshold: 3
    incident-cooldown-seconds: 60
```

El umbral se limita a 1–100 y la agrupación de reintentos a 1–3600 segundos. Una configuración inválida impide iniciar con una regla silenciosamente diferente. La duración de bloqueo comienza en un mes y queda en PostgreSQL, editable desde la pantalla con permiso. Se permiten 1–120 meses. Un mes se calcula desde la fecha y hora del incidente en America/Lima, ajustando al último día válido del mes de destino.

Los strikes no vencen por antigüedad o cambio de mes. Al alcanzar el umbral se guarda el vencimiento aplicado en esa ocasión. Cambiar la configuración no reescribe los bloqueos existentes. Al observar su vencimiento o al desbloquear administrativamente se abre otro ciclo con contador cero y se conserva el historial. No se vuelven a sancionar los mismos incidentes. Un cambio de umbral se aplica a la evaluación del próximo incidente; no constituye una sanción retroactiva.

Cada intento lógico requiere un UUID generado o autenticado por el servidor/proxy confiable. No debe proceder de un encabezado libre ni de localStorage. Se conserva un recibo durable por usuario e intento, incluso si se agrupa como reintento. Además, se agrupan intentos del mismo usuario, PC verificada —o desconocida— y origen confiable durante 60 segundos por defecto, contados desde el incidente que generó el strike. Los intentos agrupados siguen denegados; no consumen otro strike. `originKey` es un SHA-256/HMAC hexadecimal de contexto confiable o null; no contiene IP sin procesar, no es evidencia física y no se devuelve en la API.

Una cuenta bloqueada se rechaza en nuevas comprobaciones de acceso. La integración debe invocar `checkAccount(User)` antes de crear sesión, renovar y aceptar peticiones protegidas. No cancela transacciones comerciales ya confirmadas ni acredita detener operaciones que ya están en curso. Las conexiones abiertas requieren la revalidación de su propio ciclo de vida. El historial y estado de restricciones necesitan la protección durable externa del frente de recuperación; restaurar una copia antigua no demuestra que las revocaciones actuales estén preservadas.

## Integración Java

`AccessControlService` ofrece:

- `checkAccount(User)`; si está desactivado no consulta la base. Si está activado y la consulta falla, lanza indisponibilidad.
- `isDeviceAuthorized(User, UUID)`; solo consulta PC ACTIVE y asignación vigente, sin sustituir la validación de certificado.
- `rejectUnauthorizedDevice(User, UUID trustedDeviceId, UUID trustedAttemptId, String originKey)`; registra y decide dentro de una transacción independiente REQUIRES_NEW, confirma esa transacción y después lanza la denegación. Evita que una excepción de rechazo revierta el strike. No invocarlo desde una transacción exterior que ya retenga la fila del usuario: el login llama antes de registrar la sesión y sin ese bloqueo exterior. El overload sin `originKey` agrupa el origen como desconocido.
- Estado, consultas y operaciones administrativas descritas en el controlador.

`AccessControlException.Code` distingue `ACCESS_ACCOUNT_BLOCKED`, `ACCESS_DEVICE_NOT_AUTHORIZED`, `ACCESS_CONTROL_DISABLED`, `ACCESS_CONTROL_UNAVAILABLE`, `ACCESS_CONTROL_INVALID_REQUEST`, `ACCESS_CONTROL_NOT_FOUND`, `ACCESS_DEVICE_QUOTA_EXCEEDED` y `ACCESS_DEVICE_NOT_ACTIVE`. Los adaptadores de autenticación deben traducirlos a su contrato de error sin exponer SQL ni datos internos.

## API privada administrativa

Base relativa a la API del ERP: `/security/access-control`. Todas las respuestas privadas usan `Cache-Control: no-store`. No se conceden permisos automáticamente, ni siquiera por nombre de rol.

| Método y ruta | Permisos adicionales a VIEW_SECURITY_CONTROL | Contrato |
| --- | --- | --- |
| GET /status | Ninguno | enabled, strikeThreshold, defaultDeviceQuota, blockMonths, timezone |
| GET /users?search=&page=0&size=25 | Ninguno | Page de UserControl |
| GET /users/{userId} | Ninguno | UserControl |
| GET /devices?search=&page=0&size=25 | Ninguno | Page de DeviceRow |
| GET /users/{userId}/bindings | Ninguno | Lista de asignaciones vigentes, como máximo el cupo; antecedentes en history |
| GET /users/{userId}/strikes?page=0&size=25 | Ninguno | Page de Strike, todos los ciclos |
| GET /users/{userId}/history?page=0&size=25 | Ninguno | Page de Change, incluidos cambios globales de duración |
| PUT /settings | MANAGE_SECURITY_BLOCKS | blockMonths, reason; devuelve Status |
| PUT /users/{userId}/quota | MANAGE_SECURITY_DEVICES | deviceQuota, reason; devuelve UserControl |
| POST /users/{userId}/bindings | MANAGE_SECURITY_DEVICES | deviceId, reason; devuelve lista vigente |
| DELETE /users/{userId}/bindings/{bindingId} | MANAGE_SECURITY_DEVICES | body reason; devuelve 204 |
| POST /users/{userId}/unblock | MANAGE_SECURITY_BLOCKS | reason; devuelve UserControl |

Páginas entre 1 y 100 filas y búsquedas de hasta 120 caracteres; los comodines de búsqueda se tratan como texto literal. Motivo obligatorio de 5–300 caracteres, normalizado sin saltos ni caracteres de control. `UserControl` muestra identificador, username, rol, enabled, cupo, asignaciones vigentes, contador y ciclo actuales, vencimiento y si existe bloqueo vigente. Strike no expone el intento ni la clave interna de origen. Un evento global usa userId=0 en su DTO; el usuario actor conserva identificador interno y snapshot del nombre en el historial de base.

## Migración y operación

Aplicar manualmente y ensayar antes `20261029_device_access_foundation.sql` y después `20261030_access_control.sql`. La segunda migración reemplaza la unicidad antigua de una sola PC por unicidad de pareja usuario–PC y comprobación transaccional del cupo. No reaplicar después la primera migración sobre datos con excepciones: el índice anterior no admite varias PC por usuario.

No activa políticas, no crea certificados, no concede permisos y no cambia ventas, caja, stock ni SUNAT. La activación exige integración de sesión/política, permisos explícitos, respaldo, comprobación de migración y los ensayos de la entrega. La migración es compatible con reaplicar su propio archivo; el retorno del JAR debe considerar que la aplicación anterior solo conoce una PC por usuario.

No se incluye eliminación automática de strikes ni recibos de idempotencia: eliminarlos sin un contrato de antigüedad y protección de replay permitiría volver a contar intentos antiguos. Debe medirse crecimiento del historial y programar retención compatible con las decisiones de seguridad y recuperación.

## Comprobaciones preparadas

Pruebas unitarias del servicio y de permisos HTTP. Integración contra PostgreSQL aislado, habilitada exclusivamente con `ACCESS_CONTROL_TEST_JDBC_URL` que apunte a 127.0.0.1 y base `access_control_test`; cada caso crea y elimina su propio esquema aleatorio. No se cargan perfiles de aplicación ni credenciales de producción. La integración cubre cupos, PC compartida, concurrencia por servicio y SQL directo, deduplicación, duración por calendario, bloqueo individual, vencimiento, desbloqueo, historial y rollback atómico.

Los resultados realmente ejecutados se informan en el cierre de la tarea; este documento no acredita por sí mismo que una prueba haya pasado.

Ejecución del 30 de octubre de 2026: Maven con Java 21, 33 pruebas correctas (11 de servicio, 7 HTTP y 15 con PostgreSQL 18.6 aislado), ninguna omitida. Un primer ensayo de la fixture sin pool encontró agotamiento de sockets de Windows; se sustituyó por un pool acotado que se cierra por caso y se repitió correctamente la selección completa. Se comprobó además que una transacción exterior revertida no elimina un strike confirmado en REQUIRES_NEW. El contenedor propio de pruebas se eliminó al finalizar; no se tocaron las bases/contenedores existentes del usuario.

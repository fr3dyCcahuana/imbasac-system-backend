# Diagnóstico de accesos: usuario, certificado y sesión

La auditoría distingue los intentos de login de las peticiones de una sesión ya creada. Un evento «Sesión no aceptada» no significa que alguien haya escrito un usuario y una contraseña en ese momento.

## Qué verá el administrador

- Categorías y motivos en castellano: credenciales, certificado, autorización de computadora, bloqueo de cuenta, sesión, permisos, disponibilidad y consultas de auditoría.
- Filtro de categoría aplicado en el servidor a todo el período, con paginación y exportación coherentes; no filtra únicamente las filas cargadas.
- Usuario escrito en los logins fallidos, aunque la cuenta no exista. Se mantiene separado de la identidad verificada.
- Identidad de la sesión rechazada cuando un token firmado y válido permite verificarla. Un token inválido o vencido no se utiliza para inventar una identidad.
- Contraseña con un marcador fijo `********` para los eventos de login, exitosos o fallidos. No se guarda la contraseña ni su longitud y no existe una opción para revelarla. Los eventos de sesión no simulan un envío de contraseña.
- Certificado ausente, información del canal no acreditada, certificado no registrado, vencido, revocado, PC inactiva o sin aprobación y PC no autorizada para esa cuenta, según las comprobaciones que realmente se pudieron efectuar.
- Estado del certificado recibido, huella y serie públicas, y nombre/ID de la PC registrada para ese certificado. El nombre se conserva como una instantánea del evento.
- Bloqueo de cuenta como decisión principal; el motivo que originó el rechazo queda separado cuando se conserva el contexto. Las repeticiones de un evento no se presentan como número de strikes.

Las reglas de acceso y strikes siguen siendo las actuales. Una ciudad no identifica una PC. Un certificado recibido o una PC registrada no prueban por sí solos una homologación física nueva.

## Instalación de esta mejora

1. Aplicar únicamente `src/main/resources/db/scripts/20261116_access_audit_diagnostics.sql` en la base realmente utilizada por el ERP. Agrega una columna JSONB opcional; no modifica usuarios, autorizaciones, certificados, sesiones ni strikes. Es repetible y tiene espera de bloqueo limitada a cinco segundos.
2. Generar y publicar el JAR y el frontend con el procedimiento habitual. No cambia los perfiles, secretos, servicios ni configuración de Nginx.
3. Revisar Seguridad → Accesos. Si falta la migración, el backend conserva el login y las consultas compatibles con la base anterior; la pantalla informa que aún no se guarda el detalle de certificados. La capacidad se vuelve a comprobar como máximo cada minuto.

El desarrollo y las pruebas no publican cambios ni aplican SQL en producción. El retorno a la versión anterior puede conservar la columna nueva; no necesita restaurar la base ni borrar historial.

## Límites del diagnóstico

- No se reconstruyen certificados o causas exactas de eventos antiguos. Un dato no capturado se muestra como tal, nunca como «certificado ausente» por defecto.
- Se confía en el certificado informado por el proxy autenticado, no en headers enviados directamente por el navegador ni en una huella declarada por Angular.
- Un rechazo del handshake TLS que Nginx resuelva antes de contactar con el backend necesita los registros de Nginx; esta mejora no inventa un evento de login para ese caso.
- La identidad proveniente de un token firmado no concede acceso: siguen vigentes todas las comprobaciones de cuenta, sesión, política, certificado y autorización.
- Ante alto volumen se conserva la política existente de agrupación/reducción del detalle de rechazos.
- Un intento fallido puede contener una contraseña válida, por ejemplo si lo rechazó el certificado o un bloqueo. Por eso nunca se guarda en texto plano, cifrada para consulta, ni como un nuevo hash de auditoría.

## Verificación local

Las pruebas cubren esquema anterior, migración repetida, captura de certificado ausente, separación de contextos en la agrupación, instantánea de la PC, categorías, identidad de sesión reemplazada, usuario inexistente y ausencia de credenciales en el registro. También se conservan pruebas de requerido/exento, diferentes roles, autorización individual y equipo compartido. Las pruebas de PostgreSQL usan bases efímeras locales; nunca la base de producción.

Resultados del 16/11/2026:

- Backend: 108 pruebas seleccionadas, sin errores ni omisiones; incluyen 42 pruebas de integración con PostgreSQL 18 local (37 de certificados y 5 del diagnóstico nuevo).
- Frontend: 26 pruebas de auditoría correctas con ChromeHeadless.
- Compilación de producción de Angular correcta y JAR ejecutable generado por Maven `package` con las pruebas anteriores.
- No se ejecutó una publicación ni se aplicó la migración en producción. Las pruebas no simulan una nueva homologación física de laptops.

Archivos generados: `imbasac-system-backend/target/pos-system-backend-2.0.0-SNAPSHOT.jar` y el contenido de `imbasac-system-frontend/dist/imbasac-system-frontend/browser/`. Al publicar el frontend se utiliza el contenido de `browser`, donde queda `index.html` directamente.

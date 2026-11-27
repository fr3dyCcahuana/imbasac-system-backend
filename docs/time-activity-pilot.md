# Tiempo y actividad: backend del piloto

**Referencia histórica de la primera fase.** La [guía vigente](time-activity-guide.md) incluye operación individual, administración, múltiples periodos y retención, y reemplaza las instrucciones y pendientes descritos a continuación.

El módulo ya está integrado en este repositorio, bajo `src/main/java/com/paulfernandosr/possystembackend/timeactivity`. No es necesario aplicar otra vez el parche de la copia aislada.

## Estado y alcance

La función está desactivada por defecto. Mientras no se habilite `imbasac.time-activity.enabled`, Spring no crea su servicio ni registra sus endpoints. No agrega filtros globales, tareas periódicas, cambios de sesión ni escrituras en ventas, proformas, caja, stock o SUNAT.

Esta primera fase registra observaciones de primer plano por módulo y permite consultar Equipo, Mi actividad, Operaciones y la política vigente. Configuración es de consulta; la inscripción de personas y los alcances de equipo se preparan de forma explícita en la base. La medición de las etapas y reintentos de cada operación individual pertenece a la siguiente fase.

Los resultados comerciales son una consulta opcional de solo lectura. No son un nuevo journal de ventas ni modifican la idempotencia existente. Una venta con varias entradas confirmadas para el mismo `sale_id` se cuenta una sola vez. Una respuesta perdida, una impresión solicitada o un enlace a WhatsApp no se convierten en operaciones confirmadas.

## Activación local o en una base de pruebas

1. Ejecutar **únicamente** `src/main/resources/db/scripts/20261118_time_activity_pilot.sql` en una base aislada del ERP. El script crea tres tablas propias y registra tres permisos sin asignarlos a usuarios o roles. Es repetible; no ejecutar todo el historial de scripts.
2. Inscribir las cuentas internas del piloto y definir el equipo de cada responsable. Los usuarios con rol `CLIENTE` quedan fuera, incluso si se los inscribe por error.
3. Asignar `VIEW_TIME_SELF` a quienes consultarán su actividad. Un responsable requiere también `VIEW_TIME_TEAM` y un vínculo explícito con cada integrante. `MANAGE_TIME_SETTINGS` permite ver la pestaña de política. Utilizar la administración habitual de permisos del ERP.
4. Iniciar el backend con `--imbasac.time-activity.enabled=true`, manteniendo el perfil y la conexión de pruebas elegidos. También está soportada la variable `IMBASAC_TIME_ACTIVITY_ENABLED=true`. No es necesario cambiar autenticación, certificados ni el perfil de producción.
5. En el frontend hermano, habilitar `timeActivityEnabled` en el entorno de pruebas y compilarlo. Su valor actual sigue siendo `false`; incorporar el backend no activa el piloto automáticamente.
6. Revisar primero la captura y los reportes con un grupo pequeño. Solo después de conciliar el esquema y los resultados se puede habilitar `--imbasac.time-activity.read-commercial-results=true`.

Configuración equivalente, para incorporar explícitamente al YAML del entorno elegido si se desea:

```yaml
imbasac:
  time-activity:
    enabled: false
    idle-minutes: 10
    policy-version: 1
    read-commercial-results: false
```

El código no modifica los archivos `application*.yml`. Al cambiar el umbral, incrementar `policy-version` y recargar las pestañas del piloto. Las observaciones anteriores conservan su umbral y versión originales.

### Preparación explícita de participantes

Ejemplo para una **base de pruebas**: sustituir los dos nombres de ejemplo y comprobar primero los usuarios encontrados. Los comandos siguientes no asignan permisos.

```sql
SELECT u.id, u.username, r.name AS rol
FROM users u JOIN roles r ON r.id = u.role_id
WHERE u.username IN ('OPERADOR_PILOTO', 'RESPONSABLE_PILOTO');

BEGIN;
INSERT INTO time_activity_enrollment(user_id, enabled, enabled_since)
SELECT u.id, true, CURRENT_TIMESTAMP
FROM users u JOIN roles r ON r.id = u.role_id
WHERE u.username = 'OPERADOR_PILOTO' AND u.enabled
  AND r.name::text IN ('ADMINISTRATOR', 'CASHIER', 'WHOLESALER', 'WAREHOUSE')
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO time_activity_team_scope(viewer_user_id, member_user_id)
SELECT viewer.id, member.id
FROM users viewer CROSS JOIN users member
WHERE viewer.username = 'RESPONSABLE_PILOTO'
  AND member.username = 'OPERADOR_PILOTO'
  AND viewer.enabled AND member.enabled
ON CONFLICT DO NOTHING;
COMMIT;
```

Para detener la captura de una persona, actualizar juntos `enabled=false` y `disabled_at=CURRENT_TIMESTAMP` en su inscripción. No cambiar `enabled_since` de una inscripción existente para corregir un reporte: el piloto conserva una sola ventana comercial de inscripción por persona. Acordar la gestión de múltiples períodos históricos antes de ampliar el alcance.

## Contrato con el frontend existente

Todos los endpoints requieren la identidad y la sesión exacta que acredita el filtro JWT existente. Un `userId` enviado por el navegador no reemplaza esa identidad.

| Endpoint, relativo a la API | Función |
|---|---|
| `GET /time-activity/context` | Inscripción de la cuenta actual, identificador de contexto no reutilizable entre sesiones, hora del servidor y política. |
| `POST /time-activity/events/batch` | Hasta 60 observaciones y 64 KiB por petición. Cada observación admite hasta 45 segundos; la recepción es idempotente por UUID. |
| `GET /time-activity/summary` | Resumen de un día de Lima por persona, rol y módulo, con alcance propio o equipo asignado. |
| `GET /time-activity/timeline` | Intervalos de una sola persona y huecos internos de cobertura. |
| `GET /time-activity/operations` | Hasta 100 resultados comerciales confirmados y sus familias de cobertura disponibles. |

Los reportes admiten un día de los últimos 31 días, incluido hoy, y hasta 50 integrantes asignados por responsable. Se consultan hasta 80.000 segmentos antes de rechazar una consulta demasiado grande. Captura y reportes tienen límites de concurrencia separados; una saturación devuelve `429` al módulo.

Los errores del módulo conservan su estado HTTP y una explicación en castellano. Un problema de almacenamiento devuelve `503`, sin exponer consultas ni credenciales y sin presentar un reporte vacío como si fuera válido. El frontend ya utiliza un canal que no inicia renovaciones ni cierra la sesión del ERP por un error de captura.

## Interpretación correcta

- Los intervalos de pestañas simultáneas se consolidan por persona **antes** de filtrar por módulo, evitando sumar dos veces el mismo tiempo.
- Se prioriza el intervalo con la interacción declarada más reciente. Una señal inicial ausente se muestra como `UNCLASSIFIED`, no como inactividad.
- Diez minutos desde la última interacción observada producen `QUIET`, mostrado como «Sin interacción detectada». Puede haber lectura, atención presencial o trabajo fuera de la aplicación: no demuestra improductividad.
- Los huecos de cobertura quedan fuera de los totales. No se inventa tiempo antes de la primera observación ni después de la última.
- Son observaciones del navegador, no una prueba independiente de presencia física ni una evaluación automática de rendimiento.
- No se guardan pulsaciones, texto de formularios, contraseñas, JWT ni credenciales de sesión en las observaciones.
- La consulta comercial requiere además el permiso de historial del módulo de origen. Si faltan tablas/columnas compatibles, no anuncia esa familia como cubierta. Los timestamps comerciales sin zona se interpretan como hora de Lima; los que tienen zona conservan su instante.
- Los resultados comerciales se consultan sin filtro de rol: el journal no conserva el rol histórico del actor. Con ese filtro aplicado se informa cobertura comercial no disponible, en lugar de atribuir una operación a un rol que no puede acreditarse.
- No se consulta una sesión de caja como si fuera una sesión de acceso o una operación comercial.

## Comprobación y publicación

Las pruebas usan un PostgreSQL efímero local con base `time_activity_test`; la prueba de integración solo se habilita con una URL local que coincida con ese nombre. No se utilizan conexiones de producción.

Verificado el 18/11/2026: 52 pruebas seleccionadas del backend correctas, sin omisiones (24 del nuevo módulo, incluidas siete de PostgreSQL, y 28 de regresión de ventas idempotentes, sesiones y JWT); dos pruebas de Angular con ChromeHeadless correctas. El catálogo de 33 rutas/permisos del capturador coincide con el backend.

Comando de las pruebas del backend:

```text
mvn -Dtest=TimeActivityPilotTest,TimeActivityWebTest,TimeActivityPostgresIntegrationTest,CreateIdempotentSaleV2ServiceTest,SessionSecurityTest,SecurityAuthFilterTest,JsonWebTokenUtilsTest test
```

Las siete pruebas de PostgreSQL requieren `TIME_ACTIVITY_TEST_JDBC_URL=jdbc:postgresql://127.0.0.1:PUERTO/time_activity_test` y `TIME_ACTIVITY_TEST_PASSWORD` para una base desechable. Sin esas variables se omiten; una ejecución así no valida la migración ni las consultas SQL.

Antes de producción quedan la activación explícita, la elección de participantes y responsables, la política de retención y una medición de carga representativa. Este cambio local no publica archivos, aplica SQL en producción ni activa la captura.

# Dashboard de accesos: implementación local

29 de octubre de 2026. Backend y frontend preparados y comprobados localmente. No se publicó, no se aplicó SQL en el VPS y el registro está desactivado por defecto.

## Lo que incluye

La nueva sección **Seguridad · Accesos**, ruta Angular `#/security/access`, contiene resumen, historial y sesiones. No reemplaza el dashboard comercial.

- Resumen por día y distribución horaria en America/Lima: cuentas distintas, sesiones concedidas e ingresos rechazados. Los usuarios distintos se cuentan por ID estable, conservando el username y rol de cada evento, también si la cuenta cambia de nombre.
- Filtros de fecha, username exacto sin distinguir mayúsculas, rol al ocurrir, evento y resultado; detalle y paginación en servidor.
- Historial de concesión/rechazo del login, salida confirmada, sustitución, invalidación/revocación y vencimiento observado; denegaciones de permisos/política y sesión no aceptada. Las consultas y exportaciones de auditoría también dejan eventos.
- Sesiones con inicio, última petición autenticada observada, vencimiento y final conocido. Una sesión vencida se calcula como tal aunque aún no se haya materializado su evento de expiración.
- Exportación CSV de hasta 5000 filas filtradas, hora de Lima, sin truncamiento silencioso y con neutralización de fórmulas/contenido de celdas. Se registra la preparación; no se afirma que el navegador recibió el archivo.
- Revocación por referencia opaca, motivo de 10–300 caracteres y confirmación en pantalla. Invalida la referencia exacta en Redis y registra la restricción en PostgreSQL. Una revocación repetida de una sesión ya cerrada no crea otro evento ni afecta la siguiente sesión.
- Avisos informativos por varios rechazos y acceso fuera de 07:00–21:00. No constituyen un bloqueo horario ni un envío de mensajes externos.
- Limpieza y cancelación de consultas, detalle, exportación pendiente y datos de la pantalla al cambiar de identidad o perder el permiso visible.

El backend usa `accessaudit/domain`, `application` e `infrastructure`, puertos, JDBC y transacciones; no se añadió JPA ni se cambió el contrato JSON existente de tokens. Los otros cambios locales de mapas y seguridad se conservaron.

## Qué significa cada dato

**Sesión concedida:** el backend aceptó credenciales, reglas vigentes y creación de sesión. Con el registro activado, el evento y la sesión observada deben persistir antes de responder con tokens. Esto no demuestra que el navegador completó la validación heredada de hash ni que la persona vio la pantalla.

**Validación del navegador:** el frontend informa éxito/rechazo de su validación posterior mediante `POST /auth/client-validation`, autenticado con el token específico de ese intento. La fuente siempre es BROWSER y se identifica como declaración no confiable. No concede sesión, permiso, PC ni certificado. Un fallo de esta telemetría no deshace el login ni elimina la sesión del siguiente usuario. El interceptor conserva ese token explícito y no renueva/reemplaza credenciales por un reporte tardío.

**Vigencias registradas:** registros de PostgreSQL con estado ACTIVE y plazo vigente. La autorización también exige el índice exacto de Redis, usuario actual y política. La pérdida de Redis puede dejar una vigencia registrada que ya no sea utilizable. El dashboard no la llama presencia real. La tarjeta actual ignora fechas/tipo/resultado y filtra solo por username y rol; la tabla incluye los inicios del período y las vigencias actuales anteriores a él.

**Última actividad:** petición autenticada observada, con persistencia acotada a una actualización por minuto. Puede incluir consultas automáticas o peticiones finalmente denegadas por permisos; no mide horas trabajadas. Cerrar el navegador o perder Internet no confirma logout. Las operaciones y SSE ya en curso no se cancelan automáticamente por esta revocación.

**IP:** dirección de la conexión original al contenedor servlet, retirando wrappers de encabezados reenviados. `application-prod.yml` declara `forward-headers-strategy: framework`; por ello no basta con ignorar X-Forwarded-For y después leer el valor del wrapper. Se prueba que un wrapper reenviado no suplante la dirección guardada. Con el proxy actual normalmente será loopback. Queda pendiente comprobar y autenticar el contrato Nginx–backend antes de registrar una IP externa como confiable. El navegador/SO procede del User-Agent declarado; no identifica hardware.

**Historia disponible:** empieza al activar la captura; no reconstruye sesiones Redis antiguas. Los primeros eventos disponibles se informan en el estado del módulo. Rechazos, lecturas y declaraciones del navegador son captura de mejor esfuerzo: si la base falla pueden faltar eventos y se emite un aviso técnico acotado. No se declara un historial completo durante una caída de su almacenamiento.

## Permisos y API

El backend exige VIEW_SECURITY_AUDIT para toda consulta. Exportación y revocación exigen además su permiso específico. La verificación está en la cadena de seguridad y en los casos HTTP del módulo; menú/guards Angular solamente reflejan esos permisos.

| Permiso | Alcance |
| --- | --- |
| `VIEW_SECURITY_AUDIT` | Estado, resumen, historial, detalle y sesiones de todas las cuentas. No se concede por tener MANAGE_DASHBOARD o MANAGE_USERS. |
| `EXPORT_SECURITY_AUDIT` | Exportar, junto con el permiso de lectura. |
| `REVOKE_SECURITY_SESSIONS` | Revocar una sesión, junto con lectura. No cierra caja ni modifica operaciones confirmadas. |

Base API relativa: `/api/security/access-audit` en el navegador; Nginx conserva su reescritura existente hacia `/security/access-audit` en Java.

| Método/ruta Java | Operación |
| --- | --- |
| GET `/status` | Activación, zona, primer evento disponible y límites. |
| GET `/summary` | Resumen, días y horas. |
| GET `/events` | Historial paginado. |
| GET `/events/{id}` | Detalle del evento por referencia opaca. |
| GET `/events/export` | CSV filtrado. |
| GET `/sessions` | Registros de sesiones y filtro opcional state. |
| POST `/sessions/{id}/revoke` | Motivo y revocación; respuesta 204 cuando termina sin error. |

Las consultas requieren `from` y `to` ISO, entre uno y 31 días inclusivos; admiten `username`, `role`, `type`, `outcome`, `page` y `size`. Página de 0 a 1000, tamaño de 1 a 100 (la UI utiliza 25). Orden fijo por fecha y UUID. El estado, campos de filtro y rangos se validan en servidor, con parámetros SQL y límites de transacción. Los errores de almacenamiento del módulo se responden como indisponibilidad, sin devolver SQL, conexiones o credenciales, y no como un historial vacío. La respuesta de datos usa no-store.

## Persistencia, consistencia y límites de operación

Migración manual independiente de la base de certificados: [20261029_access_audit.sql](../../src/main/resources/db/scripts/20261029_access_audit.sql). Crea `security_access_session`, `security_access_event`, índices y catálogo de tres permisos. No asigna permisos a personas o roles automáticamente. No elimina ventas, sesiones de caja, reservas, archivos ni registros comerciales. Su presencia no prueba que esté aplicada en el VPS.

Al activar `security.access-audit.enabled`, un decorador de SessionRepository combina la comprobación de Redis con la sesión observada en PostgreSQL. Una sesión revocada, vencida o sin registro no autoriza nuevas peticiones ni renovaciones. Los logins concurrentes se serializan y un índice único sobre ID de usuario impide dos registros ACTIVE. Una salida del usuario y una invalidación técnica son hechos diferentes.

PostgreSQL y Redis no forman una transacción distribuida. La creación/cierre/renovación usa transacción PostgreSQL y referencias Redis exactas. Un fallo posterior a escribir Redis puede dejar una referencia huérfana o una vigencia no utilizable; no permite saltarse la doble validación. La revocación no se anuncia como confirmada si su transacción o invalidación falla. Una respuesta perdida puede dejar resultado desconocido: reintentar la misma referencia de sesión no revoca otra.

No registrar contraseñas, tokens de acceso/refresh, cookies, PFX, claves de CA ni cuerpos de solicitudes. La referencia pública de auditoría es UUID independiente; `session_key` se mantiene interno y no se incluye en DTO/CSV. Los certificados y dispositivos no se rellenan con el hash del navegador.

Los rechazos repetidos se agrupan por minuto. Por defecto se conservan hasta 100 detalles de rechazo por minuto en cada proceso; el exceso conserva cantidades agrupadas por tipo y fuente, sin atribuirlas a una cuenta o IP individual. Este límite puede configurarse entre 1 y 1000. No reemplaza límites de peticiones en Nginx. El aviso de fallo de captura se limita a uno por minuto y omite detalles sensibles.

Propiedades preparadas, sin editar los YAML existentes:

| Propiedad | Predeterminado |
| --- | --- |
| `security.access-audit.enabled` | false |
| `security.access-audit.denial-details-per-minute` | 100 |
| `security.access-audit.failure-alert-threshold` | 5 rechazos en la consulta seleccionada |

No hay purga automática ni política de conservación inventada. Antes de habilitar producción se debe acordar retención, preparar mantenimiento acotado y alertas de disco, medir volumen y revisar permisos de base y copia externa. El historial no es inviolable frente a un propietario/superusuario de PostgreSQL o del VPS. La réplica/diario externo y protección frente a restaurar revocaciones antiguas siguen pendientes del plan general; este módulo no acredita RPO cero.

## Habilitación y retorno preparados, sin ejecutar

1. Ensayar con esquema equivalente y respaldos/restauración comprobados. Revisar tipos/índices/permisos reales: CREATE IF NOT EXISTS no certifica estructuras previas. No ejecutar todo el historial de scripts.
2. Aplicar únicamente la migración de auditoría que se haya revisado, con el módulo aún desactivado. No requiere activar CA, mTLS ni la política nueva de dispositivos.
3. Publicar backend y frontend compatibles con el registro aún desactivado, verificar salud, permisos y hash actual. Asignar los permisos necesarios a cuentas administrativas concretas mediante la administración existente; el catálogo por sí solo no habilita el menú. Verificar un administrador de recuperación sin volver público el módulo.
4. Acordar conservación y operación, límites de entrada y confianza de proxy. Medir consultas/captura en los recursos reales y verificar cierre/renovación/caja, descargas, SSE y soporte.
5. Fuera de 07:00–21:00 Lima, dentro de la hora de intervención acordada, habilitar la propiedad y reiniciar bajo el procedimiento de despliegue. Las sesiones anteriores no tienen registro: deben volver a iniciar sesión; no se borran movimientos ni el journal para forzarlo. Desde ese momento se registra la historia.
6. Probar roles, lectura/exportación/revocación separadas, PC compartida, login/reintento y respuesta perdida. Confirmar que la API SUNAT permanece privada. No se modificaron Nginx ni el puerto 8093 al implementar este módulo.

No deshabilitar la comprobación de sesión observada ni volver a un JAR que la ignore como retorno habitual después de activarla. Conservar una versión mínima compatible. Si fuese indispensable un cambio de frontera de sesión, invalidar de forma comprobada las credenciales de autenticación afectadas, con acceso administrativo y recuperación preparados; no rehabilitar referencias antiguas ni restaurar una base anterior para deshacer código.

## Evidencia local

| Comprobación | Resultado |
| --- | --- |
| AccessAuditServiceTest | 9 correctas: límites, Lima, modo apagado, fuente declarada, CSV y rechazos agrupados |
| AccessAuditWebTest | 11 correctas: permisos, 503 saneado, fechas, proxy reenviado, captura de lectura y no duplicar fallos |
| PostgresAccessAuditIntegrationTest | 17 correctas, sin omisiones, con PostgreSQL 18.6 y Redis 7.4 desechables |
| Cadena real de SecurityConfig y política/JWT/sesión | 40 correctas en las clases seleccionadas, incluida la separación de permisos y guest 401 |
| Frontend test:access-audit | 13 correctas, plantilla CoreUI real en ChromeHeadless y aislamiento entre personas |
| Frontend test:security | 30 correctas, incluida la telemetría sin refresh/logout ajeno |
| Frontend build | Correcto |

Total de esta verificación: 77 pruebas backend y 43 frontend. Las integraciones cubren dos logins concurrentes, revocación frente a refresh ya iniciado, salida tardía, conservación de la nueva sesión, fallo de Redis con rollback, ID estable al renombrar, límites de día Lima y rechazo real de exportación de más de 5000 filas.

No se inició la aplicación con perfiles reales ni @SpringBootTest. Los contenedores de laboratorio no contienen datos del VPS; no se consultó producción. La comprobación de plantilla/compilación no sustituye un ensayo integrado de despliegue, carga y operación en el entorno real.

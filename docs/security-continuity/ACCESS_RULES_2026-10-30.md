# Reglas de acceso y strikes: aclaraciones del 30 de octubre de 2026

Registro de decisiones del propietario y su implementación local del 30 de octubre. No representa migración aplicada ni activación en producción. Complementa el [checklist pendiente](REMAINING_WORK_CHECKLIST_2026-10-29.md) y el [informe de implementación](IMPLEMENTATION_REPORT_2026-10-30.md).

## Decisiones expresas del propietario

| Aspecto | Decisión |
| --- | --- |
| Objetivo | Rechazar el acceso de un cliente desde una PC que no tenga su autorización, y escalar restricciones por reincidencia. |
| Umbral inicial | Tres strikes; configurable por `security.access-control.strike-threshold`, implementada localmente con valor inicial 3. |
| Acumulación | Los strikes se conservan sin vencimiento hasta acumular tres, aunque pasen varios meses. No hay reinicio mensual. Esta última aclaración reemplaza la propuesta anterior de ventana móvil. |
| Bloqueo inicial | Un mes; duración configurable por administrador desde pantalla. |
| Recuperación administrativa | El administrador puede desbloquear antes de que termine el plazo. Registrar actor, momento y motivo. |
| Alcance de la sanción | El cliente concreto. No suspender automáticamente la PC ni a sus otros usuarios autorizados. |
| Cantidad de equipos | Una PC por cliente como valor normal; se admiten excepciones aprobadas por un administrador. Varios clientes pueden estar autorizados en una PC, con login individual. Cada PC adicional requiere su propia identidad y certificado; la excepción no permite copiar la credencial de otra PC. |
| Primera etapa | CLIENTE, Windows y Mac. Móviles y certificado personal quedan para otra etapa. |

La aclaración posterior permite excepciones administrativas y prevalece sobre el diseño anterior. AGENTS.md de ambas aplicaciones y la migración `20261030_access_control.sql` ya reflejan cupo normal de una PC y excepciones explícitas. La migración no se ha aplicado al VPS.

## Criterio implementado localmente para atribuir un strike

| Situación | Tratamiento |
| --- | --- |
| Credenciales comprobadas y PC sin autorización válida | Denegar desde el primer intento y registrar un strike individual por intento lógico. No esperar al tercero para rechazar esa PC. |
| PC autorizada y certificado verificado, pero ciudad estimada distinta | Conservar validaciones normales, registrar y mostrar aviso de ubicación; la ciudad sola no origina un strike. |
| Contraseña incorrecta o usuario no comprobado | Rechazo, registro y protección frente a fuerza bruta. No consumir automáticamente el contador individual de strikes por PC. |
| Conexión TLS rechazada antes de conocer al usuario | Registrar/limitar el origen cuando sea observable; no inventar una identidad ni sancionar al username de otra petición. |
| Certificado propio vencido o incidencia de instalación | Denegar si falta una validación obligatoria y ofrecer diagnóstico/renovación. No equiparar automáticamente un fallo técnico a uso malicioso de otra PC. |
| Reenvío automático o duplicado del mismo intento | Una sola consecuencia. El registro y decisión necesitan idempotencia y concurrencia controladas. |

El escenario Trujillo/Lima se resuelve por autorización del equipo, no por el nombre de ciudad. Una PC no autorizada en la misma ciudad también se rechaza. Una PC autorizada puede desplazarse o aparecer en otra ciudad por su proveedor o VPN. [Limitaciones de GeoIP](https://support.maxmind.com/knowledge-base/articles/maxmind-geolocation-accuracy).

El certificado debe utilizar una clave con protección y evidencia verificables para sostener el requisito de PC física. Copiar un archivo PFX o enviar un identificador desde Angular no prueba exclusividad de equipo. Windows/Mac y navegadores requieren homologación real.

## Dos plazos y un ciclo de sanción

1. **Antigüedad de los strikes:** confirmado por el propietario: se conservan sin vencimiento hasta acumular tres. No se eliminan del contador por cambio de mes ni por antigüedad. No habilitar la propuesta anterior de uno/dos/tres/doce meses como ventana de sanción por defecto.
2. **Plazo del bloqueo:** empieza al alcanzar el umbral y dura inicialmente un mes, con desbloqueo automático al vencimiento salvo otra restricción vigente. La duración futura es editable con permiso administrativo; registrar la regla y vencimiento aplicados a cada bloqueo. Cambiar el valor general no debe reescribir silenciosamente bloqueos existentes. Interpretar el mes de bloqueo desde su fecha y hora de inicio en America/Lima, ajustando al último día del mes de destino si falta el día equivalente.
3. **Nuevo ciclo:** al concluir o levantar el bloqueo, cerrar ese ciclo y no volver a sancionar por los mismos tres strikes. Conservar todo el historial y distinguirlo del contador del nuevo ciclo. No borrar incidentes para desbloquear. Implementado y probado localmente, incluyendo invalidación de sesiones anteriores.

La deduplicación, el nuevo ciclo y el cupo atómico se implementaron y probaron en PostgreSQL aislado. Cada excepción requiere límite explícito por cliente, permiso, motivo e historial. La nueva migración sustituye el índice anterior de una única PC por control de cupos y unicidad de cada par usuario–PC activo. Antes de activar faltan ensayo con el esquema real y aceptación en equipos/navegadores reales.

## Inventario y recuperación: dos frentes distintos

### Preparación de esta publicación

- Aprovechar el inventario ya recibido; confirmar solo versiones/configuración desplegadas, esquema/migraciones, rutas, permisos y componentes afectados. Ejemplo: la migración necesita comprobar si ya existen tablas/índices; Nginx necesita las rutas reales de API y SUNAT. No repetir una auditoría completa por cada cambio local.
- Ensayar localmente con versiones/configuración comparables y una copia protegida o datos saneados del esquema real. Una prueba local no acredita equivalencia de producción.
- Preparar respaldo recuperable de PostgreSQL, archivos esenciales y configuración antes de modificar producción, y comprobar restauración en entorno aislado. Conservar una copia fuera del VPS; no requiere contratar otro VPS.
- Para una copia del cierre comercial, detener o drenar todas las escrituras, incluyendo jobs e integraciones, y verificar que no quedan operaciones en curso. Que no haya personas conectadas no demuestra ausencia de escrituras.
- Preparar artefactos/configuración de retorno compatibles. Volver a un JAR no implica restaurar una base anterior ni eliminar ventas.
- Ejecutar fuera de 07:00–21:00 America/Lima y ensayar que publicación, comprobaciones y retorno caben en una hora.

El respaldo protege los datos históricos ya guardados, aunque no se registren ventas durante el cambio. Una copia consistente tomada después de detener escrituras cubre ese punto de corte; hay que preservar/reconciliar cualquier escritura posterior antes de pensar en restaurarla. [Respaldo y recuperación PostgreSQL](https://www.postgresql.org/docs/18/backup.html).

### Continuidad ante pérdida total del VPS

El requisito anterior de recuperar hasta la última venta confirmada también cubre fallas durante la jornada de los días siguientes. Requiere persistencia durable independiente antes de confirmar el éxito y ensayos de recuperación. Un backup del cierre no cubre automáticamente las ventas posteriores. [Replicación síncrona PostgreSQL](https://www.postgresql.org/docs/18/warm-standby.html#SYNCHRONOUS-REPLICATION).

Este frente se conserva abierto, sin contratar servicios ni declarar la garantía cumplida. No bloquea el diseño, programación ni pruebas locales de certificados. La decisión de continuidad y su estado deben informarse por separado al preparar una publicación; no convertir la provisión de una réplica en requisito para cada tarea de seguridad.

## Estado posterior de la preparación local

1. Implementados localmente políticas, cupos, strikes, ciclos, bloqueo y pantallas administrativas; propiedades desactivadas por defecto.
2. Implementados canal interno mTLS con pin del proxy, IP confiable, validación de certificado público, CSR, firma mediante proceso CA separado y cola durable de revocación. Ensayos con TLS, Nginx y PostgreSQL aislados; sin activar en el VPS.
3. Implementada ubicación informativa mediante MMDB local y detalle histórico inmutable. Sin archivo geográfico real instalado; no se consulta un servicio externo durante el login.
4. Preparadas herramientas de generación/homologación Windows/Mac y custodia de CA. La exclusividad física sigue sin acreditarse; Mac puede necesitar integración adicional de atestación. Una aprobación manual no equivale a atestación remota.
5. Preparados respaldo cifrado, restauración aislada y secuencia de publicación. La copia real del ERP, su ensayo integrado y la publicación siguen pendientes. Ver [acciones del operador](OPERATOR_ACTIONS_2026-10-30.md).

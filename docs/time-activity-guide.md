# Tiempo y actividad: guía vigente

Actualizado el 25/11/2026. Módulo integrado en el ERP Angular y en el mismo JAR Spring Boot.

## Funcionamiento acordado

- Seguimiento automático de todas las cuentas habilitadas: ADMINISTRATOR, CASHIER, WHOLESALER, WAREHOUSE y CLIENTE, incluidos clientes externos.
- No hay que incluir personas ni asignar integrantes. Las cuentas nuevas empiezan a generar mediciones al usar la versión actual del ERP.
- El permiso de entrada existente, VIEW_TIME_SELF, permite consultar la actividad propia y la de todas las cuentas. Su nombre se conserva por compatibilidad; ya no significa consulta exclusivamente propia. VIEW_TIME_TEAM no es un requisito adicional.
- MANAGE_TIME_SETTINGS continúa siendo necesario para cambiar la política. EXPORT_TIME_ACTIVITY y la opción global de exportación son necesarios para descargar CSV.
- Medir una cuenta no le concede acceso al panel. No modifica certificados, sesiones, permisos de otros módulos, caja ni operaciones comerciales.

La captura no califica automáticamente el rendimiento laboral. La interacción observada, la cobertura y los resultados confirmados son indicadores distintos. Leer, atender presencialmente o trabajar fuera de pantalla puede no generar interacción.

## Pantallas

| Vista | Uso |
|---|---|
| Vista general | Todas las cuentas, incluso sin mediciones; indicadores de cobertura, tiempo observado, interacción y registros confirmados. Gráfico por hora, distribución del tiempo, tabla por persona y tiempo por módulo. |
| Mi actividad | Jornada propia. Desde Ver jornada se consulta otra cuenta. Incluye línea de tiempo y notas de contexto. |
| Operaciones | Preparación estimada, espera, envíos, confirmación del servidor y detalle de cada intento. |
| Configuración | Política global, exportación, retención, estado del registro e historial administrativo. Sin controles de inclusión o asignación individual. |

Los filtros de fecha, módulo y rol afectan la consulta. La búsqueda por nombre filtra solo la tabla de personas; no cambia las sumas ni los gráficos. Puede ordenarse por nombre, tiempo observado o registros confirmados. La primera y última señal son límites observados, no una hora contractual de entrada/salida ni un indicador de conexión actual. Pulsa Actualizar vista para refrescar.

## Primera comprobación del operador

1. Publicar el JAR y el frontend actuales por el procedimiento habitual y reiniciar el backend con su perfil prod.
2. Recargar el ERP en las sesiones abiertas para que carguen el nuevo código.
3. Entrar con una cuenta que tenga VIEW_TIME_SELF. Vista general lista automáticamente las cuentas de todos los roles.
4. Usar el ERP durante uno o dos minutos con una cuenta de prueba. No es necesario crear una venta.
5. Consultar la fecha actual de Lima. Revisar su tiempo y abrir Ver jornada.
6. Probar una cuenta sin permiso del módulo: su uso se mide, pero no debe poder abrir el panel.
7. Opcionalmente ajustar el umbral, conservación o exportación desde Configuración, con motivo de 10 a 300 caracteres.

No se requiere un instalador adicional para este seguimiento. Los certificados conservan su flujo de instalación independiente.

## Cómo se registran los tiempos

Solo se observan módulos autorizados, con la página visible y con foco. Clics, teclado y desplazamiento acreditan interacción, sin guardar su contenido. El capturador envía lotes aproximadamente cada 30 segundos y conserva una cola limitada por sesión.

- Interacción reciente: todavía no vence el umbral desde la última interacción.
- Sin interacción: transcurrió ese umbral; inicialmente 10 minutos, configurable entre 1 y 60.
- Sin señal inicial: hay cobertura visible, pero aún no una primera interacción.
- Sin cobertura: no existen intervalos observados; no equivale a inactividad laboral.

Se consolidan intervalos solapados por persona antes de aplicar los filtros. Una misma persona no suma dos veces el mismo intervalo por abrir dos pestañas. Las horas de Vista general se acumulan entre personas, por lo que pueden superar 24.

Al iniciar una sesión o recibir su primera operación verificada, el servidor registra automáticamente el comienzo de su captura. Se conserva el historial anterior y los periodos antiguos; no se fabrica actividad previa ni se interpreta una lista de asignaciones antigua como límite de acceso. Los endpoints antiguos de inclusión individual y asignación devuelven 410 y no modifican cuentas.

## Resultados y operaciones

El panel diferencia los tiempos del navegador de las confirmaciones del servidor. Los registros confirmados se cuentan por persona y por tipo e identificador, sin duplicar reintentos. Las acciones aceptadas sin identificador y los envíos rechazados se muestran separados.

Cobertura: ventas v2, proformas, compras, ajustes de stock, ventanilla, contratos y abonos, guías, clientes, cuentas por cobrar y apertura/cierre de caja. Una guía registrada no prueba aceptación de SUNAT. Las consultas, impresiones solicitadas y acciones fuera del catálogo no se convierten en operaciones confirmadas.

La preparación estima tiempo observado en un módulo antes del envío; no acredita trabajo exclusivo en un formulario. Una respuesta perdida queda por verificar. El panel no reenvía ventas ni pagos y no altera el journal de recuperación.

Conciliación complementaria de ventas/proformas: opcional mediante imbasac.time-activity.read-commercial-results=true. Mantiene los permisos de historial comercial originales. Sus cantidades no deben sumarse a las confirmaciones del panel. Sin cobertura complementaria no significa cero ventas.

## Notas, conservación y límites

Las notas propias tienen hasta 240 caracteres y pueden explicar intervalos ya transcurridos desde el comienzo de la captura. Solo el autor puede modificarlas o eliminarlas; los lectores del módulo pueden consultarlas. No cambian los tiempos observados. No introducir datos personales, contraseñas ni contenido comercial sensible.

Conservación inicial de mediciones: 90 días, configurable entre 31 y 365. La pantalla consulta un día de los últimos 31 días. La retención procesa lotes limitados automáticamente y permite ejecución administrativa. Conserva el historial de configuración y las tablas comerciales.

Los contadores de salud son desde el último arranque. La medición tiene capacidad limitada y puede perder observaciones por cierre de navegador, falta de conexión, saturación o fallos de almacenamiento. El resultado comercial no depende de que se guarde su medición. No se presenta como una auditoría sin pérdidas ni como una garantía de recuperación.

Consultas acotadas: hasta 5.000 cuentas, 80.000 segmentos diarios y 10.000 eventos de operación por consulta. El exceso se rechaza; no se muestran sumas parciales como completas. Contextos y respuestas están ligados a la sesión autenticada; no aceptan identidades declaradas por el navegador. Los datos se limpian al cambiar de cuenta.

## Base, compilación y publicación

Se reutilizan las ocho tablas de las dos migraciones existentes, aplicadas en orden:
1. src/main/resources/db/scripts/20261118_time_activity_pilot.sql
2. src/main/resources/db/scripts/20261118_time_activity_complete.sql

Si ambas ya fueron aplicadas, este rediseño no requiere otra migración. No ejecutar el historial completo de scripts.

Frontend: ng build --configuration production. Salida: dist/imbasac-system-frontend/browser. Publicar su contenido en la raíz habitual del frontend. No utilizar la antigua carpeta dist/time-activity-enabled.

Backend: Maven clean install con Java 21. JAR: target/pos-system-backend-2.0.0-SNAPSHOT.jar. Conservar el perfil prod. application-prod.yml habilita el módulo mediante IMBASAC_TIME_ACTIVITY_ENABLED, cuyo valor predeterminado es true. Revisar cualquier valor externo que lo fuerce a false.

Para desarrollo local: npm run start:time-activity y backend con imbasac.time-activity.enabled=true, usando una base aislada. La compilación normal de producción incluye el módulo; no se recompila por cada persona.

Para detener la medición, apagar la propiedad del backend y reiniciar. Para retirar la entrada al panel, quitar VIEW_TIME_SELF a las cuentas correspondientes. Conservar las tablas y no restaurar una base anterior para deshacer el JAR.

Las verificaciones de desarrollo se hacen en PostgreSQL local desechable, sin acceso al VPS ni datos reales. La revisión visual utiliza información ficticia.


Verificación del rediseño, 25/11/2026: 45 pruebas del backend (incluidas integraciones con PostgreSQL 18 aislado), 21 del frontend en ChromeHeadless, compilación de producción y revisión visual a 1536 y 412 px. No se publicaron cambios en el VPS.

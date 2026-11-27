# Dashboard de accesos y auditoría de seguridad

Alcance incorporado el 29 de octubre de 2026 a petición del propietario. Es trabajo pendiente: el dashboard comercial existente no constituye este módulo y las correcciones locales de sesión/política no incorporan todavía un historial durable de accesos.

Actualización posterior: [la primera implementación local](ACCESS_DASHBOARD_IMPLEMENTATION_2026-10-29.md) ya incorpora captura, dashboard, sesiones, exportación y revocación. Este documento conserva el alcance objetivo; el estado actual y las tareas de CA, despliegue, retención y operación están separados en el informe de implementación. No se ha activado producción.

## Resultado para el administrador

Crear la sección **Seguridad > Accesos**, con tres vistas: resumen del período, historial de eventos y sesiones. El administrador podrá seleccionar un día o intervalo, conocer quién ingresó y a qué hora, consultar rechazos y revisar las sesiones vigentes. La primera versión puede implementarse antes de la CA usando autenticación actual; después se incorporarán los eventos y datos verificados de certificados.

| Vista | Información prevista |
| --- | --- |
| Resumen diario | Usuarios distintos con acceso concedido, logins concedidos, intentos rechazados, sesiones vigentes y distribución horaria. Cada indicador tendrá una definición y un origen claros. |
| Historial | Fecha/hora, tipo de evento, usuario identificado o cuenta intentada cuando corresponda, rol al ocurrir, resultado, motivo normalizado y correlación de diagnóstico. |
| Contexto | Dispositivo autorizado y certificado cuando se verifiquen; IP observada desde el proxy confiable y navegador/sistema como información declarada, no como prueba de PC física. |
| Sesiones | Usuario, inicio, última actividad observada por el servidor, vencimiento previsto y cierre/revocación conocidos. No exponer credenciales de sesión. |
| Certificados y equipos | Equipo compartido y usuarios autorizados, vencimientos próximos, deshabilitaciones, renovaciones y revocaciones, cuando esos ciclos estén implementados. |
| Cambios administrativos | Quién cambió una política, aprobó un equipo, reasignó un usuario o revocó un acceso; fecha, motivo y referencias antes/después sin secretos. |
| Avisos dentro del dashboard | Intentos fallidos repetidos, certificados próximos a vencer y accesos fuera de 07:00–21:00 Lima, con umbrales configurables. Un aviso de horario no bloquea automáticamente el acceso. No incluye envío de correos o mensajes externos. |

Filtros: día/intervalo, usuario, rol al momento del evento, tipo, resultado, motivo y equipo/certificado cuando exista. Tabla paginada y orden estable desde el servidor; detalle y exportación autorizados, acotados al filtro y registrados. No descargar toda la auditoría al navegador para filtrarla allí.

Las fechas se almacenarán como instantes UTC y se mostrarán y agruparán por **America/Lima**, incluyendo los límites del día y exportaciones. Para el filtro de rol del historial se conservará el rol al producirse el evento; no se reescribirá el pasado usando solamente el rol actual.

## Eventos que deben alimentar el módulo

- Acceso concedido por el backend y acceso rechazado, con motivos públicos genéricos en login y motivos internos acotados en auditoría. Si el rechazo ocurre antes de autenticar, la cuenta intentada no se presenta como una persona identificada.
- Validación del frontend completada/rechazada mientras exista el hash heredado. Será evidencia declarada por el cliente, separada de la concesión de sesión del backend. El estado actual permite crear una sesión antes de esa validación: no contarlo como entrada comprobada a la interfaz ni como validación física.
- Logout confirmado por el servidor, revocación, sustitución de sesión por otro login y expiración. Si se detecta una expiración posteriormente, distinguir momento previsto de vencimiento y momento de detección; no inventar una notificación de cierre que Redis no genera de forma durable.
- Denegación por usuario deshabilitado, política, sesión o permisos; agregar y limitar la repetición para no llenar disco ni crear una fila por cada recurso solicitado.
- Enrolamiento, aprobación, asignación/traslado, emisión/renovación/revocación de certificado y cambios de política cuando se implementen esos flujos.
- Fallos de certificado durante TLS desde Nginx. Pueden ocurrir antes de llegar al backend o antes de conocer el usuario; se mostrarán con la identidad y los datos realmente disponibles, sin asignarlos a una persona por su IP.

## Límites que debe mostrar la interfaz

Una sesión vigente no demuestra que la persona está mirando la pantalla. La última actividad proviene de peticiones observadas por el servidor, con actualización acotada para reducir carga; procesos automáticos pueden generar actividad. No mostrar “horas trabajadas” ni presencia exacta a partir de esos datos.

Cerrar el navegador o perder Internet no equivale a un logout confirmado. Se podrá mostrar sesión vigente, vencida, revocada o cierre confirmado, indicando cuando el final exacto sea desconocido. La IP no identifica una computadora ni demuestra domicilio o sede.

El historial será confiable desde que se active su captura. No se puede reconstruir el pasado completo desde sesiones Redis ya vencidas ni prometer acceso a días sin registros. Los logs existentes podrían complementar datos únicamente después de revisar su contenido y alcance.

## Persistencia, permisos y operación

El backend generará y conservará los hechos de autorización y cambios administrativos; PostgreSQL almacenará el historial. Redis no será su único soporte. Los eventos del navegador se identificarán como tales y no podrán conceder acceso ni sobrescribir hechos del servidor. El identificador de correlación será independiente de JWT, refresh y cualquier credencial reutilizable.

El módulo requiere permisos propios para **ver auditoría**, **exportar** y **revocar sesiones**. Sus nombres definitivos se incorporarán a la base y a los contratos existentes durante la implementación. Ser administrador de un módulo comercial o disponer de MANAGE_DASHBOARD no concederá automáticamente acceso a los registros de todos los usuarios. Angular reflejará los permisos en menú, rutas y controles; el backend los impondrá en cada consulta, detalle, exportación y acción. No se habilita acceso a esta información para CLIENTE por defecto.

No registrar contraseñas, JWT, refresh, cookies, claves privadas, PFX, cuerpos de login ni parámetros completos de URLs que puedan contener tokens. Usar listas de campos permitidos, límites de tamaño, motivos normalizados, consultas parametrizadas y salida escapada; neutralizar fórmulas al exportar CSV/hojas de cálculo. La IP se obtiene de la cadena de proxy verificada, no de encabezados aportados libremente por el cliente.

Definir retención de eventos detallados, agregados y exportaciones antes de activar producción, midiendo volumen en el VPS de dos CPU y 8 GB. Las consultas tendrán índices, paginación, límites de rango y de exportación. Separar la disponibilidad del dashboard de los flujos comerciales; acordar y probar qué ocurre si falla la escritura de auditoría o su almacenamiento. Las acciones restrictivas de seguridad necesitan coherencia transaccional y diario durable; no aparentar éxito de una revocación que no se pudo persistir.

Restringir la modificación y eliminación del historial a funciones de mantenimiento separadas y auditar su acceso. Una tabla de solo anexado por permisos no es inviolable frente al superusuario del VPS. La copia externa y protección de retención siguen siendo dependencias pendientes; no se acredita integridad frente al compromiso del servidor por tener este dashboard.

La revocación desde la pantalla, cuando se implemente, requerirá permiso propio, motivo y confirmación de la persona operadora; invalidará acceso de autenticación según el contrato vigente. No cierra caja ni borra ventas, pagos o reservas confirmadas. La API PHP SUNAT seguirá siendo exclusivamente del backend.

## Orden de implementación y aceptación

1. Definir catálogo y semántica de eventos, esquema/índices, retención, permisos, identidad de sesión no reutilizable como credencial y comportamiento ante fallos de captura. Mantener separados intentos, concesión del backend y validación heredada del frontend.
2. Añadir captura en login, logout, renovación y denegaciones relevantes, sin registrar cada refresh como un nuevo ingreso. Correlacionar reemplazo/vencimiento de sesión. Probar persistencia y concurrencia con base aislada.
3. Implementar consultas del resumen, historial, detalle y sesiones, con autorización y filtros efectivos en servidor. Separar permisos de lectura, exportación y revocación.
4. Crear la pantalla Angular y sus rutas, menú, servicios/modelos y estados vacío, carga, error e información todavía no disponible. Mantener el estilo CoreUI existente.
5. Incorporar los eventos de Nginx/CA/dispositivos conforme estén disponibles. No rellenar identificadores de PC/certificado con hashes del navegador para aparentar integración.
6. Ensayar administrador autorizado, usuario sin permiso y CLIENTE ajeno; cambio de persona en PC compartida; límites de día Lima; filtros y paginación; exportación segura; cuenta inexistente; rechazo de política; cierre sin logout; expiración/sustitución concurrentes; caída del almacenamiento de auditoría y carga acotada. La consulta/exportación no debe afectar las ventas.

La entrega deberá estar operativa y comprobada antes del piloto de certificados. No se ejecutaron migraciones, no se añadieron permisos ni se publicó una pantalla al documentar este alcance.

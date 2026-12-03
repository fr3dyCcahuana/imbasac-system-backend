# Proformas convertidas y rechazo SUNAT — 03/12/2026

Una proforma que originó una venta permanece CONVERTIDA aunque SUNAT rechace definitivamente su comprobante. La venta queda ANULADA y conserva el rechazo, XML/CDR y referencia a la proforma. Se mantiene la devolución única del stock, incluidas las líneas de obsequio e internas que correspondan. Un error de comunicación o validación previa al envío no equivale a rechazo definitivo.

No se cambia la restricción `ux_sale_source_proforma_id`: una proforma no origina dos ventas. Antes de registrar se comprueba también si una proforma PENDIENTE conserva una venta anterior por el flujo antiguo. La respuesta es un mensaje de negocio, con la confirmación de reversión y clave del intento cuando corresponda; no un 500 con SQL. Se conserva el orden de bloqueos e idempotencia del registro existente.

## Operación

1. En el historial, una proforma convertida conserva su comprobante y muestra Comprobante rechazado cuando corresponde.
2. Copiar abre un borrador nuevo en el registro de proformas. Conserva productos, cantidades y referencias, consulta disponibilidad actual y requiere volver a confirmar Amazonía. No copia identificadores, estado convertido, pagos, correlativos, reservas ni unidades serializadas asignadas. El operador revisa y guarda expresamente; stock y reglas comerciales se validan nuevamente.
3. Un conflicto de registro que el servidor confirma como revertido desbloquea el carrito y conserva sus datos. Un error ambiguo conserva la clave y pedido exactos: el modal permite comprobar/reintentar el mismo pedido. Cerrarlo o navegar no borra ese intento. No borrar almacenamiento ni claves manualmente.
4. Los detalles SQL quedan en el registro técnico. El operador recibe los mensajes y acciones en modal; el acceso a un registro pendiente permanece disponible fuera del formulario bloqueado.

## Reparación puntual de la proforma 3157

Archivo: `src/main/resources/db/scripts/20261203_repair_proforma_3157_after_sunat_rejection.sql`.

Está preparado para P001-3180, vinculada a la venta 7042 / factura F003-1300, cliente 20608363166, anulada por rechazo 3283 y total cero. No es una migración general ni debe ejecutarse sobre todo el historial.

Después de instalar el backend corregido, verificar la base destino y contar con respaldo. Ejecutar el archivo completo en una única conexión. La transacción bloquea los registros y comprueba identidad de los documentos, referencias, devolución previa de stock, ausencia de pagos/deuda y reservas activas. Si algo no coincide, aborta sin modificar la proforma: revisar la condición informada en lugar de retirar las comprobaciones.

Solo restablece CONVERTIDA, su venta original y metadatos de conversión. Recupera la fecha de importación histórica y el creador de la venta cuando el flujo anterior los dejó vacíos. Conserva las salidas de consulta antes/después como evidencia. Es repetible sin alterar nuevamente una proforma ya corregida. No devuelve stock ni modifica la venta, CDR, pagos, series, referencias históricas o registros idempotentes.

El script se deja preparado, **no ejecutado**. No demuestra por sí mismo el estado de producción. Antes de aplicarlo se debe verificar el esquema y atender cualquier condición que lo haga abortar.

Para recuperar la pestaña que quedó bloqueada: con el frontend/backend actualizados, usar Comprobar / reintentar el mismo pedido. Una venta ya registrada recupera su comprobante; un intento no registrado que trate de reconvertir esta proforma recibe rechazo confirmado y desbloquea el carrito. Luego utilizar Copiar desde el historial para preparar la nueva proforma.

## Entrega

Se actualizan Angular y backend. Esta entrega no modifica PHP ni requiere otra tabla, índice o migración de esquema. No ejecutar nuevamente los scripts históricos. Si se vuelve a un JAR anterior que reabre proformas, reaparecería la inconsistencia: mantener la versión corregida.

Las verificaciones de código cubren devolución única, retención de proforma, conflictos, conservación de pendientes, copia sin guardar y disponibilidad actual. Las pruebas con repositorios simulados no sustituyen la comprobación de los movimientos de producción. El script de reparación no se ejecuta durante estas verificaciones.

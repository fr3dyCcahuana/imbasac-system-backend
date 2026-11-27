# Corrección del guardado y recuperación de series de compras

## Caso confirmado

La compra 61 contiene una línea de 48 motos BRAZUKA (ítem 7607, línea 186) y una de 39 motos de 150 cc (ítem 7608, línea 187). Ambas aparecen `LOADED` y tienen cero filas en `product_serial_unit` asociadas a su línea. Esto acredita la ausencia de identidades; el saldo físico y su conciliación se verifican por separado.

El alta de compras con ingreso inmediato llamaba al cargador de stock antes de insertar las series. El cargador releía cabecera y detalles desde la base, donde las series todavía no existían, y podía marcar el ingreso como completado. Después la edición normal rechazaba cambiar la cantidad de series guardadas de cero a la cantidad enviada.

## Cambios

- El alta persiste primero todas las series como `PENDIENTE_INGRESO`. Después carga el stock y cambia esas mismas unidades a `EN_ALMACEN`. Las compras futuras también devuelven sus series persistidas con IDs.
- El cargador comprueba todas las líneas serializadas antes de cualquier movimiento. Una lista incompleta impide marcar la compra como ingresada.
- La edición normal conserva sus restricciones de cantidad, costos, IDs y unidades utilizadas. Los errores de cantidad muestran línea y conteos concretos.
- Se agregó recuperación explícita por línea: `POST /purchases/{purchaseId}/items/{itemId}/recover-serials`. Requiere sesión válida y `MANAGE_PURSCHASES`, el mismo permiso de la pantalla de compras.
- La recuperación no actualiza cabecera financiera, costos, cantidades, referencias de costo ni movimientos de stock. Inserta solo las identidades faltantes y registra antes/después y actor en el historial existente.
- La misma recuperación puede repetirse con los mismos datos ante una respuesta perdida. Devuelve el resultado existente sin duplicar unidades ni historial. Otra lista diferente no reemplaza series ya guardadas.

## Comprobaciones antes de recuperar

El backend bloquea la compra y el saldo del producto durante la transacción. Exige compra activa, stock ya ingresado, línea perteneciente a ella, cantidad original vigente y control por serie de producto físico. Solo admite listas completas de 1 a 2.000 unidades, con identificadores válidos y sin duplicados internos o en otra compra.

La recuperación automática exige un único ingreso `IN_PURCHASE` trazable a esa línea por la cantidad original, sin ajustes de esa línea ni salidas posteriores del producto, y saldo sin identificar suficiente después de descontar otras identidades físicas registradas. Si hay salidas, diferencias o falta el ingreso trazable, devuelve `SERIAL_RECOVERY_RECONCILIATION_REQUIRED`: requiere revisión de inventario; no se debe retirar esa comprobación para forzar el guardado.

La consulta `ops/readiness/diagnose-purchase-serial-recovery.sql` permite revisar estos datos de la compra 61 sin escribir. La presencia de `LOADED` por sí sola no demuestra saldo disponible.

## Pasos en la pantalla

1. Publicar juntos backend y frontend corregidos, siguiendo el procedimiento habitual. Este cambio no crea tablas ni exige una migración nueva; utiliza el historial y kardex ya existentes.
2. Abrir la compra en **Compras → Editar**. Las líneas afectadas mostrarán **Series faltantes**.
3. Abrir con el lápiz la línea de las 48 BRAZUKA. La cantidad y costo originales se conservan.
4. Adjuntar el archivo de recuperación JSON preparado a partir del request enviado, o completar sus 48 filas manualmente. El archivo solo llena el formulario; todavía no modifica la base.
5. Revisar las series, escribir un motivo de 5 a 200 caracteres y pulsar **Recuperar series de esta línea**. El servidor verifica inventario, duplicados y pertenencia antes de guardar.
6. Comprobar que la línea muestra sus 48 identidades con ID. La otra línea seguirá pendiente; puede recuperarse después con sus 39 series reales. No se generan identificadores ficticios.
7. Para guardar otros cambios normales de una compra con estas inconsistencias, completar primero sus líneas faltantes.

Los cambios de cabecera que estén en borrador en la pantalla se conservan; recuperar series no los envía al servidor. Si se pierde la respuesta, consultar nuevamente la compra. Repetir la recuperación con la misma lista conserva las mismas unidades. No registrar otra compra ni volver a ingresar su stock para resolver una respuesta incierta.

## Archivo de recuperación

Objeto JSON con `purchaseId`, `purchaseItemId`, `productId`, `quantity` y `serialUnits`. Cada unidad contiene VIN, chasis, motor, color, año, DUA y su ítem. La pantalla rechaza archivos de otra compra/línea/producto/cantidad y limita su tamaño a 256 KB. Los IDs del archivo no se utilizan para sustituir unidades existentes.

El archivo específico de las 48 BRAZUKA se generó en **Descargas**, fuera de los repositorios y de los assets públicos. No contiene las 39 series de la otra línea, que no fueron proporcionadas.

## Verificación local

Pruebas de backend: `PurchaseSerialPersistenceTest`, `PurchaseSerialRecoveryTest`, `PurchaseSerialRecoveryWebTest` y `PurchaseSerialRecoveryPostgresTest`. Las integraciones requieren `PURCHASE_SERIAL_TEST_JDBC_URL=jdbc:postgresql://127.0.0.1:PUERTO/purchase_serial_test` y `PURCHASE_SERIAL_TEST_PASSWORD` de una base desechable. No se ejecutan sobre producción.

Frontend: `npm run test:purchase-serials`. La compilación normal continúa siendo `ng build --configuration production`; backend: `mvn clean install`. El perfil de producción no cambia.

Resultado local del 24/11/2026: 27 pruebas de backend aprobadas (incluidas cinco sobre PostgreSQL 18 aislado) y ocho de frontend aprobadas en ChromeHeadless. Cubren persistencia antes del ingreso, prevención de movimientos con series incompletas, recuperación por línea, permisos, concurrencia, reversión transaccional, repetición sin duplicar, respuesta incierta, cambio de usuario y adjunto de archivos. No constituyen una recuperación ni una validación del inventario de producción.

# Obsequios en proformas, facturas y boletas

Actualizado el 02/12/2026. Contabilidad confirmó que la empresa emisora cumple los requisitos del beneficio de Amazonía. El operador sigue comprobando el destino real de cada entrega.

## Reglas del sistema

Se conserva el selector general **Gravada / No gravada**.

| Documento nuevo | Productos cobrados | Obsequios | ¿Solo obsequios? |
| --- | --- | --- | --- |
| Gravada | 10, tratamiento habitual | 31, bonificación por venta | No: requiere un bien facturable cobrado |
| No gravada, entrega y consumo íntegro en Amazonía confirmados | 20, tratamiento habitual | 21, transferencia gratuita exonerada | Sí: total a pagar 0.00 |
| Sin obsequios | Tratamiento habitual | No corresponde | No cambia el flujo actual |

La categoría no activa estas reglas. **Permite obsequio** habilita **Agregar obsequio**; agregar normalmente el producto sigue siendo una venta a su precio. El obsequio fiscal también requiere **Facturable SUNAT**, movimiento de inventario y ausencia de serie/VIN. Un mismo SKU puede cobrarse y bonificarse en líneas separadas.

Se admiten factura y boleta al contado o a crédito, directas o desde proforma, con obsequios 21/31 junto con bienes cobrados. Una entrega exclusivamente gratuita 21 permanece Sin cobro / Contado y no genera cuenta por cobrar. No se habilitan productos con serie, regalos independientes fuera de la exoneración ni clasificación automática como retiro gravado 13. Las bonificaciones 31 anteriores, incluidas las guardadas junto con líneas 20, conservan su tratamiento. No se recalifican comprobantes emitidos.

## Pasos del operador

1. Elegir el cliente y **Gravada** o **No gravada**, según la operación revisada con Contabilidad.
2. Agregar los productos cobrados, si los hay. Pulsar **Agregar obsequio** en los gratuitos.
3. Indicar cantidad positiva, motivo y **valor referencial unitario sin IGV**, en la moneda del documento, con hasta seis decimales. En ventas y edición, pulsar el valor referencial abre un diálogo para ingresarlo o corregirlo; Aplicar valor lo conserva y Cancelar deja el anterior. Ese valor no se cobra.
4. Para **No gravada**, completar la dirección real de entrega, seleccionar departamento, provincia y distrito, y confirmar la entrega y consumo íntegro en Amazonía. **Usar dirección seleccionada del cliente** copia la dirección como ayuda; no confirma automáticamente la operación.
5. Revisar el total. Solo obsequios 21: **Sin cobro**, total 0.00 y sin medio de pago. Bonificaciones 31: debe existir una venta de bienes con importe positivo.
6. Guardar la proforma o registrar la venta. La carga en ventas y la conversión conservan el distrito, la dirección y la confirmación de Amazonía guardados, incluso después de consultar nuevamente al cliente. Antes de registrar la venta, el operador puede agregar o retirar productos y obsequios, ajustar cantidades y completar o corregir el destino. El pedido final se valida nuevamente según Gravada/No gravada; al cambiar la condición tributaria se solicita una nueva declaración de Amazonía cuando corresponda. Se conserva la proforma original y su vínculo con la venta, sin sobrescribir sus líneas ni su declaración. Las reservas y el stock se validan con las cantidades finales, incluyendo los productos internos existentes. Una venta pendiente de confirmar por un corte de comunicación conserva su pedido exacto y su clave de reintento; no permite modificarlo hasta conciliar el resultado.
7. Emitir con la acción habitual y revisar SUNAT. Ante comunicación incierta, consultar o reintentar el mismo comprobante, sin crear otra venta.

Ejemplos: base gravada 100.00 + IGV 18.00 + obsequio 31 de referencia 30.00 cobra 118.00. Dos obsequios 21 de referencia unitaria 30.00 informan 60.00 gratuitos y cobran 0.00. Ambos descuentan el inventario correspondiente.

## Errores y correcciones

Los errores de registro/edición de proformas y del flujo de obsequios se presentan en **modal**, conservando el carrito. Los diálogos existentes de stock y conciliación se mantienen.

| Situación | Corrección |
| --- | --- |
| Exoneración no habilitada | Administración revisa la propiedad de la empresa y el acceso a ventas. |
| Falta confirmación, dirección o distrito | Completar el destino real y confirmar entrega y consumo íntegro. Cambiar la condición tributaria requiere confirmar nuevamente. |
| Ubigeo de entrega inválido | Seleccionar un distrito existente y confirmar el destino real; el operador determina si corresponde el beneficio. |
| Catálogo de destinos no disponible | Reabrir o volver a seleccionar departamento/provincia según el modal. |
| Referencia vacía, cero o con demasiados decimales | Valor positivo sin IGV, hasta seis decimales. Cantidad por referencia debe redondear al menos a 0.01. |
| Producto sin requisitos | Corregir sus indicadores o elegir un producto de almacén sin serie. |
| Bonificación 31 sin venta cobrada | Agregar un bien facturable con importe positivo. |
| Comprobante 21 sin cobro con línea normal a cero | Retirar esa línea o agregarla expresamente como obsequio si cumple requisitos. |
| Crédito con obsequios | Seleccionar un cliente registrado, días positivos y vencimiento coherente. La deuda incluye solo lo cobrado. Una entrega 21 de total cero debe quedar Sin cobro / Contado. |
| Diferencias con la proforma | Recargar o corregir primero la proforma de origen. |
| Stock insuficiente | Corregir cantidades mediante el diálogo de disponibilidad. Se suman unidades cobradas y gratuitas por producto. |

El PHP privado valida de nuevo antes de generar XML. Un error de línea devuelve GIFT_VALIDATION_FAILED con explicación. Catálogo ausente devuelve SUNAT_CATALOG_UNAVAILABLE y sent_to_sunat=false: Administración revisa el archivo y se reemite la misma venta. Un error sin evidencia de que no se envió conserva el tratamiento incierto. La edición antes de SUNAT admite agregar o retirar líneas, ajustar el valor referencial, elegir la dirección del cliente y cambiar Contado/Crédito. Copiar otra dirección requiere confirmar nuevamente Amazonía para 21; 31 no solicita esa declaración. No se editan ventas con abonos ni con envío SUNAT pendiente de resolver. Cambiar el pago ajusta la caja original y la cuenta por cobrar en la misma transacción; si la caja necesaria está cerrada, se rechaza sin guardar cambios. Una respuesta perdida exige volver a consultar la venta antes de editarla otra vez. Las notas de crédito conservan su restricción existente.

## Instalación coordinada

Esta entrega modifica código y prepara scripts. **No aplica migraciones en la base del ERP ni publica en el VPS.**

1. Conservar respaldo y versiones anteriores de los tres componentes.
2. Comprobar que ya se aplicó src/main/resources/db/scripts/20261126_fiscal_gift.sql. Después aplicar **src/main/resources/db/scripts/20261128_amazon_fiscal_gifts.sql** en la base objetivo, antes del nuevo JAR. Agrega gift_context JSONB en proforma y sale sin recalificar filas anteriores. No ejecutar todo el historial.
3. Si se instaló el antiguo permiso independiente, la limpieza opcional es 20261127_remove_fiscal_gift_permission.sql. No se requiere REGISTER_FISCAL_GIFT: continúa MANAGE_SALES.
4. Actualizar **post.php** y **libraries/BonificacionVenta.php** en el PHP privado. Conservar catalogos/sunat-catalog-25-codes.txt legible y no vacío. No exponer Apache ni sus operaciones al navegador.
5. Compilar y publicar frontend y backend con el proceso habitual. Revisar la configuración **efectivamente cargada**: una configuración externa puede sobrescribir application-prod.yml.
6. Probar factura y boleta mixtas y gratuitas 21 en el entorno SUNAT de pruebas. Conservar XML y CDR antes del uso operativo.

Configuración incorporada en application-local.yml y application-prod.yml del código fuente, integrada sin duplicar claves:

~~~yaml
imbasac:
  sales:
    fiscal-gifts:
      enabled: true
      amazon-exemption-enabled: true
~~~

Las dos habilitaciones tienen valor predeterminado false. El operador evalúa la procedencia de la exoneración y confirma expresamente la entrega y el consumo íntegro en Amazonía. El backend exige No gravada, ubigeo distrital de seis dígitos existente en el catálogo y dirección real; no clasifica el beneficio mediante una lista adicional de departamentos o distritos. Las propiedades anteriores `amazon-departments` y `amazon-districts` dejan de utilizarse. La selección de un distrito válido por sí sola no confirma la procedencia del beneficio. IP, ciudad estimada o solo domicilio fiscal no acreditan el beneficio.

Corrección 02/12/2026: Ollachea (210308) y otros distritos de departamentos parcialmente comprendidos pueden registrarse con la confirmación del operador, sin mantenimiento de una lista fiscal paralela. El mismo control se aplica en proformas, ventas y edición de ventas. No requiere migración de base; requiere actualizar el backend. Se conservan las reglas 21/31, importes, stock y pagos. Referencia del ámbito de Ollachea: artículo 3 de la Ley 27037 (https://cdn.www.gob.pe/uploads/document/file/5977126/5136617-ley-n-27037.pdf?v=1709667397).

GET /sales/v2/gift-policy informa la habilitación general y de Amazonía según propiedad y permiso de ventas.

### Arranque local del JAR

El empaquetado excluye application-local.yml. Con PostgreSQL y Redis locales iniciados y migraciones aplicadas en imbasac_prod_local, ejecutar desde el backend, con Java 21:

~~~powershell
& "$env:JAVA_HOME\bin\java.exe" -jar '.\target\pos-system-backend-2.0.0-SNAPSHOT.jar' --spring.profiles.active=local --spring.config.additional-location=file:./src/main/resources/application-local.yml
~~~

## Persistencia y reintentos

giftContext conserva afectación, confirmación y destino; las líneas guardan motivo, referencia y gift_affectation_code 21/31. La emisión utiliza ese registro, no cambios posteriores en producto o cliente.

Solo obsequios 21: venta y salida de stock en la transacción existente, **sin pago, cuenta por cobrar ni ingreso de caja**. Las mixtas cobran únicamente las líneas normales. Se conserva la misma clave idempotente y journal ante pérdida de respuesta. Restaurar una gratuita tampoco inventa un pago; una venta cobrada sigue requiriéndolo.

XML: referencia tipo 02, cobro cero, afectación 21/31 y tributo 9996/GRA/FRE. Las bases gratuitas se redondean a dos decimales y se excluyen del total a pagar. La leyenda 1002 identifica un nuevo comprobante íntegramente gratuito; 2001 identifica bienes transferidos en Amazonía. El contrato PHP anterior sin nueva referencia conserva su procesamiento.

El PDF del cliente muestra una nota breve resaltada en la descripción: «Transferencia gratuita por bonificación.» (31) o «Transferencia gratuita exonerada.» (21). No repite cobro cero ni valor referencial unitario dentro de la línea, y conserva los motivos particulares ingresados por el operador. En factura/boleta se mantiene únicamente el total de operaciones gratuitas en el resumen, rotulado «Total op. gratuitas (no se cobra)», separado del total a pagar. La proforma PDF omite los valores referenciales impresos. La venta 21 sin importe muestra SIN COBRO. Se conservan las columnas actuales.

Este ajuste es de presentación del PDF: los valores fiscales, XML, validaciones, pagos y stock no cambian. HTML y ticket conservan su presentación anterior. El total gratuito se mantiene en los comprobantes conforme al campo 37 del [anexo de factura electrónica](https://www.sunat.gob.pe/legislacion/superin/2019/anexoI-114-2019.pdf) y al campo 28 del [anexo de boleta](https://www.sunat.gob.pe/legislacion/superin/2017/anexoII-117-2017.pdf).

Deshabilitar la función impide nuevas entregas y conserva documentos guardados. Un retorno de versión no debe eliminar columnas ni restaurar una base antigua sobre ventas posteriores; revisar primero documentos gratuitos pendientes.

## Verificación realizada

- Compilación Angular de producción y Java 21.
- 27 pruebas frontend de obsequios, modales y compatibilidad; 48 de stock, journal y envío idempotente.
- 43 pruebas Java seleccionadas: ventas/proformas normales, 21/31, factura/boleta, conversión, pagos, stock, política e idempotencia.
- Una prueba JDBC real en PostgreSQL local con **tablas temporales únicamente**: migración dos veces, filas anteriores intactas, creación/actualización de proforma y persistencia del contexto de venta. No modifica tablas comerciales.
- 103 comprobaciones PHP sin firma ni envío HTTP. 60 variantes XML del contrato anterior equivalentes tras normalizar espacios y saltos de línea.
- PDF generados desde los servicios del frontend; revisadas visualmente venta gratuita 21, mixta 31 y proforma gratuita.

Las pruebas unitarias del registro usan repositorios simulados. La prueba JDBC cubre persistencia, no emisión remota completa. **La aceptación del código 21 mediante CDR de SUNAT sigue pendiente**; compilar o construir XML no acredita esa aceptación.

## Referencias oficiales

- [SUNAT: Informe 026-2012, retiro de bienes y Amazonía](https://www.sunat.gob.pe/legislacion/oficios/2012/informe-oficios/i026-2012.pdf).
- [SUNAT: Informe 022-2001, bonificación por venta](https://www.sunat.gob.pe/legislacion/oficios/2001/oficios/i0222001.htm).
- [SUNAT: catálogos, afectaciones 21 y 31](https://www.sunat.gob.pe/legislacion/superin/2015/anexoB-255-2015.pdf).
- [SUNAT: guía XML de boleta UBL 2.1](https://cpe.sunat.gob.pe/sites/default/files/inline-files/guia%2Bxml%2Bboleta%2Bversion%202-1%2B1%2B0_0_0%20%282%29.pdf).


### Cambio de pago y referencia — 02/12/2026

Esta corrección requiere actualizar Angular, el JAR y `libraries/BonificacionVenta.php` del PHP privado. No agrega columnas ni exige una migración nueva. El contrato Java→PHP ahora informa crédito, vencimiento y una cuota por el importe total cobrado, conforme al único vencimiento que registra este flujo. Los valores referenciales nunca se suman a esa cuota. Contado conserva su contrato habitual sin cuotas. Validar XML/CDR en pruebas antes de utilizar la emisión operativa.

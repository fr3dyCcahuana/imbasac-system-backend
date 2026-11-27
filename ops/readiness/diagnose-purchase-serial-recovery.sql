-- Read-only evidence for purchase 61. It does not insert serials or modify stock.
BEGIN READ ONLY;
SET LOCAL statement_timeout='5s';
WITH lines AS (
 SELECT pi.id,pi.line_number,pi.product_id,pi.quantity,p.stock_entry_status,
        pr.manage_by_serial,pr.affects_stock
 FROM purchase_item pi JOIN purchase p ON p.id=pi.purchase_id JOIN product pr ON pr.id=pi.product_id
 WHERE p.id=61 AND pi.id IN (7607,7608)
), original AS (
 SELECT l.id,count(m.id) inbound_count,COALESCE(sum(m.quantity_in),0) inbound_quantity,min(m.id) first_id
 FROM lines l LEFT JOIN product_stock_movement m ON m.source_table='purchase_item'
   AND m.source_id=l.id AND m.product_id=l.product_id AND m.movement_type='IN_PURCHASE' AND m.quantity_in>0
 GROUP BY l.id
)
SELECT l.*,COALESCE(ps.quantity_on_hand,0) AS stock_actual,o.inbound_count,o.inbound_quantity,
 (SELECT count(*) FROM product_serial_unit s WHERE s.purchase_item_id=l.id) AS series_de_linea,
 (SELECT count(*) FROM product_serial_unit s WHERE s.product_id=l.product_id
  AND s.status NOT IN ('BAJA','PENDIENTE_INGRESO','VENDIDO')) AS identidades_fisicas_ya_registradas,
 (SELECT count(*) FROM product_stock_movement m WHERE m.product_id=l.product_id AND m.quantity_out>0 AND m.id>o.first_id) AS salidas_posteriores
FROM lines l JOIN original o ON o.id=l.id LEFT JOIN product_stock ps ON ps.product_id=l.product_id
ORDER BY l.line_number;
SELECT to_regclass('purchase_edit_history') IS NOT NULL AS historial_disponible;
COMMIT;

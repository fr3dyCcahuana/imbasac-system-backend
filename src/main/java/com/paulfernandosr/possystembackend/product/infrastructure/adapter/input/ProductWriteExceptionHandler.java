package com.paulfernandosr.possystembackend.product.infrastructure.adapter.input;

import com.paulfernandosr.possystembackend.product.domain.exception.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.Locale;
import java.util.Map;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = ProductRestController.class)
public class ProductWriteExceptionHandler {
    @ExceptionHandler(ProductWriteException.class)
    public ResponseEntity<?> productWrite(ProductWriteException error) {
        return response(error.getStatus(), error.getCode(), error.getMessage());
    }

    @ExceptionHandler(ProductNotFoundException.class)
    public ResponseEntity<?> notFound(ProductNotFoundException error) {
        return response(404, "PRODUCT_NOT_FOUND", "El producto ya no está disponible. Actualiza el listado.");
    }

    @ExceptionHandler(InvalidProductException.class)
    public ResponseEntity<?> invalid(InvalidProductException error) {
        return response(422, "INVALID_PRODUCT", error.getMessage());
    }

    @ExceptionHandler({org.springframework.http.converter.HttpMessageNotReadableException.class,
            org.springframework.web.bind.MethodArgumentNotValidException.class})
    public ResponseEntity<?> malformed(Exception error) {
        return response(422, "INVALID_PRODUCT_REQUEST", "No se pudieron interpretar los datos del producto. Revisa el formulario y vuelve a enviarlo.");
    }

    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<?> busy(PessimisticLockingFailureException error) {
        return response(409, "PRODUCT_BUSY", "Otra operación está modificando el producto. Espera unos segundos y consulta su estado antes de guardar.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<?> integrity(DataIntegrityViolationException error) {
        SQLException sql = null;
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 20; depth++, cause = cause.getCause()) {
            if (cause instanceof SQLException found) { sql = found; break; }
        }
        String state = sql == null ? "" : sql.getSQLState();
        if ("23505".equals(state)) {
            var constraint = java.util.regex.Pattern.compile("(?i)constraint\\s+\"([^\"]+)\"").matcher(String.valueOf(sql.getMessage()));
            String detail = constraint.find() ? constraint.group(1).toLowerCase(Locale.ROOT) : "";
            if (detail.contains("sku") || detail.contains("barcode") || detail.contains("factory_code")) {
                return response(409, "DUPLICATE_PRODUCT_CODE", "El código ya está usado por otro producto como SKU, código de barras o código de fábrica. Elige uno diferente.");
            }
            if (detail.contains("name")) return response(409, "DUPLICATE_PRODUCT_NAME", "Ya existe un producto con ese nombre. Revisa el producto existente.");
            return response(409, "PRODUCT_DATA_CONFLICT", "Los datos coinciden con otro registro. Revisa los códigos y el nombre del producto.");
        }
        if ("22001".equals(state)) return response(422, "PRODUCT_STORAGE_LIMIT", "Un campo supera el tamaño admitido por el servidor. Si el código tiene hasta 100 caracteres, pide al administrador que revise la ampliación de los campos.");
        if ("23503".equals(state)) return response(409, "PRODUCT_REFERENCE_CHANGED", "Un dato relacionado cambió o ya no está disponible. Recarga el producto y sus opciones.");
        return response(422, "INVALID_PRODUCT_DATA", "Los datos no cumplen las reglas del producto. Revisa los campos obligatorios y los valores ingresados.");
    }

    private static ResponseEntity<?> response(int status, String code, String message) {
        return ResponseEntity.status(status).body(Map.of("status", status, "code", code, "message", message, "error", message));
    }
}

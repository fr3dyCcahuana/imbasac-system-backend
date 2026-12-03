package com.paulfernandosr.possystembackend.guideremission.application;

import com.paulfernandosr.possystembackend.guideremission.domain.*;
import com.paulfernandosr.possystembackend.guideremission.domain.exception.InvalidGuideRemissionException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Objects;

public final class ManualDriverLicenseReviewValidator {
    private ManualDriverLicenseReviewValidator() {}
    public static void validate(GuideRemissionData guide) {
        var review = guide.getDriverLicenseManualReview();
        if (review == null) return;
        require("02".equals(guide.getGuiaModalidadTraslado()), "La revisión manual solo corresponde al conductor de transporte privado.");
        require(review.isConfirmed(), "Confirma que revisaste la licencia en el portal oficial del MTC.");
        require(Objects.equals(review.getDocumentNumber(), guide.getConductorDni()) && Objects.equals(review.getLicenseNumber(), guide.getConductorLicencia()), "El documento o la licencia cambiaron. Vuelve a realizar la revisión manual.");
        require(text(review.getLicenseNumber(), 30), "Registra un número de licencia válido, de hasta 30 caracteres.");
        // Estos datos son opcionales de la revisión interna, no campos de la GRE.
        require(review.getCategory() == null || review.getCategory().length() <= 30, "La categoría admite hasta 30 caracteres.");
        require(review.getStatus() == null || review.getStatus().isBlank() || "VIGENTE".equals(review.getStatus()), "La licencia revisada manualmente debe figurar VIGENTE para continuar.");
        require(review.getPoints() == null || (review.getPoints() >= 0 && review.getPoints() < 100), "Los puntos registrados deben estar entre 0 y 99 para continuar.");
        require((review.getRestrictions() == null || review.getRestrictions().length() <= 500) && (review.getNotes() == null || review.getNotes().length() <= 1000), "Las restricciones admiten hasta 500 caracteres y la referencia hasta 1000.");
        if (review.getValidUntil() != null && !review.getValidUntil().isBlank()) {
            try {
                var expiration = LocalDate.parse(review.getValidUntil());
                require(!expiration.isBefore(LocalDate.now(java.time.ZoneId.of("America/Lima"))) && !expiration.isBefore(LocalDate.parse(guide.getFechaTraslado())), "La licencia revisada vence antes de hoy o de la fecha de traslado. Revisa las fechas.");
            } catch (DateTimeParseException | NullPointerException e) {
                throw new InvalidGuideRemissionException("El vencimiento registrado no es válido. Corrige la fecha indicada.");
            }
        }
    }

    private static boolean text(String value, int max) { return value != null && !value.isBlank() && value.length() <= max; }
    private static void require(boolean ok, String message) { if (!ok) throw new InvalidGuideRemissionException(message); }
}

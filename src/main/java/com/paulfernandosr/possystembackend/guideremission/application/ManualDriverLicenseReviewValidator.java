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
        require(text(review.getLicenseNumber(), 30) && text(review.getCategory(), 30), "Registra la licencia y su categoría para la revisión manual.");
        require("VIGENTE".equals(review.getStatus()), "La licencia revisada manualmente debe figurar VIGENTE para continuar.");
        require(review.getPoints() != null && review.getPoints() >= 0 && review.getPoints() < 100, "Registra los puntos firmes consultados: deben ser entre 0 y 99 para continuar.");
        require(text(review.getRestrictions(), 500) && text(review.getNotes(), 1000), "Registra las restricciones (o Sin restricciones) y una referencia de la revisión, con hasta 500 y 1000 caracteres respectivamente.");
        try {
            var expiration = LocalDate.parse(review.getValidUntil());
            require(!expiration.isBefore(LocalDate.now(java.time.ZoneId.of("America/Lima"))) && !expiration.isBefore(LocalDate.parse(guide.getFechaTraslado())), "La licencia revisada vence antes de hoy o de la fecha de traslado. Revisa las fechas.");
        } catch (DateTimeParseException | NullPointerException e) {
            throw new InvalidGuideRemissionException("Indica una fecha de vencimiento válida para la licencia revisada manualmente.");
        }
    }
    private static boolean text(String value, int max) { return value != null && !value.isBlank() && value.length() <= max; }
    private static void require(boolean ok, String message) { if (!ok) throw new InvalidGuideRemissionException(message); }
}

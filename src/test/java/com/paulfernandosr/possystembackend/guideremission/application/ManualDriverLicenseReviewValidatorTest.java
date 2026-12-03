package com.paulfernandosr.possystembackend.guideremission.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.paulfernandosr.possystembackend.guideremission.domain.*;
import com.paulfernandosr.possystembackend.guideremission.domain.exception.InvalidGuideRemissionException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ManualDriverLicenseReviewValidatorTest {
    private GuideRemissionData guide() {
        var r = new ManualDriverLicenseReview("00000000", "ABC123", "A I", "VIGENTE", "2099-01-01", 0, "Sin restricciones", "Portal oficial revisado", true, "forged", "2000-01-01");
        return GuideRemissionData.builder().conductorDni("00000000").conductorLicencia("ABC123").guiaModalidadTraslado("02").fechaTraslado("2090-01-01").driverLicenseManualReview(r).build();
    }
    @Test void acceptsManualAndPreservesLegacyWithoutReview() {
        assertDoesNotThrow(() -> ManualDriverLicenseReviewValidator.validate(guide()));
        assertDoesNotThrow(() -> ManualDriverLicenseReviewValidator.validate(GuideRemissionData.builder().build()));
    }
    @Test void rejectsChangedDocumentLicensePublicTransportAndMissingConfirmation() {
        var g = guide(); g.setConductorDni("11111111"); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(g));
        var changedLicense = guide(); changedLicense.setConductorLicencia("OTHER"); final var license = changedLicense; assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(license));
        var publicGuide = guide(); publicGuide.setGuiaModalidadTraslado("01"); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(publicGuide));
        var unconfirmed = guide(); unconfirmed.getDriverLicenseManualReview().setConfirmed(false); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(unconfirmed));
    }
    @Test void rejectsBlockedExpiredAndIncompleteReviews() {
        var g = guide(); g.getDriverLicenseManualReview().setPoints(100); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(g));
        var expired = guide(); expired.getDriverLicenseManualReview().setValidUntil("2020-01-01"); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(expired));
        var suspended = guide(); suspended.getDriverLicenseManualReview().setStatus("SUSPENDIDA"); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(suspended));
        var missing = guide(); missing.getDriverLicenseManualReview().setLicenseNumber(" "); assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(missing));
    }
    @Test void acceptsTheMinimalDeclarationWithoutInventingMtcDetails() {
        var g = guide(); var r = g.getDriverLicenseManualReview();
        r.setCategory(null); r.setStatus(null); r.setValidUntil(null); r.setPoints(null); r.setRestrictions(null); r.setNotes(null);
        assertDoesNotThrow(() -> ManualDriverLicenseReviewValidator.validate(g));
        assertNull(r.getPoints()); assertNull(r.getStatus()); assertNull(r.getValidUntil());
    }
    @Test void rejectsMalformedProvidedDatesAndOversizedOptionalDetails() {
        var invalid = guide(); invalid.getDriverLicenseManualReview().setValidUntil("2099-02-31");
        assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(invalid));
        var oversized = guide(); oversized.getDriverLicenseManualReview().setNotes("x".repeat(1001));
        assertThrows(InvalidGuideRemissionException.class, () -> ManualDriverLicenseReviewValidator.validate(oversized));
    }
    @Test void readsManualInputButNeverSerializesInternalReviewToSunat() throws Exception {
        var mapper = new ObjectMapper();
        var json = mapper.writeValueAsString(guide());
        assertFalse(json.contains("driver_license_manual_review")); assertFalse(json.contains("Portal oficial revisado"));
        var input = mapper.readValue("{\"driver_license_manual_review\":{\"document_number\":\"00000000\",\"confirmed\":true}}", GuideRemissionData.class);
        assertTrue(input.getDriverLicenseManualReview().isConfirmed());
        var document = GuideRemissionDocument.builder().driverLicenseManualReview(guide().getDriverLicenseManualReview()).build();
        assertTrue(mapper.writeValueAsString(document).contains("driver_license_manual_review"));
    }
}

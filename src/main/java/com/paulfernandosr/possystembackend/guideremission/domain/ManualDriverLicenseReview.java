package com.paulfernandosr.possystembackend.guideremission.domain;

import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import com.fasterxml.jackson.databind.annotation.JsonNaming;
import lombok.*;

@Getter @Setter @NoArgsConstructor @AllArgsConstructor
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
public class ManualDriverLicenseReview {
    private String documentNumber;
    private String licenseNumber;
    private String category;
    private String status;
    private String validUntil;
    private Integer points;
    private String restrictions;
    private String notes;
    private boolean confirmed;
    private String recordedBy;
    private String recordedAt;
}

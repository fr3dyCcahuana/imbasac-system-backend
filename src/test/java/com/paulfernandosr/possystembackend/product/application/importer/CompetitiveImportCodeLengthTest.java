package com.paulfernandosr.possystembackend.product.application.importer;

import com.paulfernandosr.possystembackend.product.domain.ProductCompetitiveImportResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CompetitiveImportCodeLengthTest {
    @ParameterizedTest
    @ValueSource(ints = {21, 50, 51, 100})
    void acceptsCodesUpToOneHundredAndPreservesThemInAllThreeFields(int length) {
        String code = "X".repeat(length);
        var result = new ProductCompetitiveImportResult();
        var output = build(List.of(row(2, code)), result);

        assertThat(result.getErrors()).isEmpty();
        assertThat(output.commands()).singleElement().satisfies(product -> {
            assertThat(product.getSku()).isEqualTo(code);
            assertThat(product.getBarcode()).isEqualTo(code);
            assertThat(product.getFactoryCode()).isEqualTo(code);
        });
    }

    @Test
    void rejectsAOneHundredAndOneCharacterCodeWithoutTruncatingIt() {
        var result = new ProductCompetitiveImportResult();
        var output = build(List.of(row(2, "X".repeat(101))), result);

        assertThat(output.commands()).isEmpty();
        assertThat(result.getErrors()).singleElement().satisfies(error -> {
            assertThat(error.getCode()).isEqualTo("TOO_LONG");
            assertThat(error.getMessage()).contains("100");
        });
    }

    @Test
    void stillRejectsDuplicateOneHundredCharacterCodesInTheSameWorkbook() {
        String code = "X".repeat(100);
        var result = new ProductCompetitiveImportResult();
        var output = build(List.of(row(2, code), row(3, code)), result);

        assertThat(output.commands()).hasSize(1);
        assertThat(result.getErrors()).singleElement()
                .satisfies(error -> assertThat(error.getCode()).isEqualTo("DUPLICATE_IN_FILE"));
    }

    private static CompetitiveImportBuildOutput build(List<CompetitiveImportRow> rows, ProductCompetitiveImportResult result) {
        return CompetitiveImportBuilder.validateAndBuild(CompetitiveImportWorkbook.builder().rows(rows).build(),
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, result);
    }

    private static CompetitiveImportRow row(int number, String code) {
        return CompetitiveImportRow.builder().rowNumber(number).sku(code).name("Producto de prueba")
                .priceA(BigDecimal.TEN).priceB(BigDecimal.TEN).priceC(BigDecimal.TEN).priceD(BigDecimal.TEN).build();
    }
}

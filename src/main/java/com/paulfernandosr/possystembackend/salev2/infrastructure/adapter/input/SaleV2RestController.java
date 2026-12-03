package com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input;

import com.paulfernandosr.possystembackend.common.infrastructure.response.SuccessResponse;
import com.paulfernandosr.possystembackend.salev2.application.CreateIdempotentSaleV2Service;
import com.paulfernandosr.possystembackend.salev2.domain.model.VoidSaleV2Response;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.AdminEditSaleV2BeforeSunatUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.CreateCreditNoteUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.GetSaleCreditNotesUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.GetSaleV2UseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.GetSalesV2PageUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.EmitSaleV2ToSunatUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.EmitSaleV2SunatWithCounterSalesUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.PreviewSaleV2SunatWithCounterSalesUseCase;
import com.paulfernandosr.possystembackend.salev2.domain.port.input.VoidSaleV2UseCase;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.PageResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.CreditNoteCreateRequest;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.CreditNoteResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2AdminEditRequest;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2ComposeSunatEmitResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2ComposeSunatPreviewResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2ComposeSunatRequest;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2CreateRequest;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2DetailResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2DocumentResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2SummaryResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.SaleV2SunatEmissionResponse;
import com.paulfernandosr.possystembackend.salev2.infrastructure.adapter.input.dto.VoidSaleV2Request;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/sales/v2")
@RequiredArgsConstructor
public class SaleV2RestController {

    private final CreateIdempotentSaleV2Service createSaleV2UseCase;
    private final AdminEditSaleV2BeforeSunatUseCase adminEditSaleV2BeforeSunatUseCase;
    private final VoidSaleV2UseCase voidSaleV2UseCase;
    private final GetSalesV2PageUseCase getSalesV2PageUseCase;
    private final GetSaleV2UseCase getSaleV2UseCase;
    private final EmitSaleV2ToSunatUseCase emitSaleV2ToSunatUseCase;
    private final PreviewSaleV2SunatWithCounterSalesUseCase previewSaleV2SunatWithCounterSalesUseCase;
    private final EmitSaleV2SunatWithCounterSalesUseCase emitSaleV2SunatWithCounterSalesUseCase;
    private final CreateCreditNoteUseCase createCreditNoteUseCase;
    private final GetSaleCreditNotesUseCase getSaleCreditNotesUseCase;
    private final SunatFilePublicUrlService sunatFilePublicUrlService;

    private final com.paulfernandosr.possystembackend.salev2.application.FiscalGiftPolicy fiscalGiftPolicy;

    @GetMapping("/gift-policy")
    public java.util.Map<String, Boolean> giftPolicy() {
        return java.util.Map.of("enabled", fiscalGiftPolicy.isEnabled(), "amazonEnabled", fiscalGiftPolicy.isAmazonEnabled());
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<SaleV2DocumentResponse>> create(@RequestBody SaleV2CreateRequest request,
                                                                          Principal principal) {
        SaleV2DocumentResponse document = createSaleV2UseCase.create(request, principal.getName());
        return ResponseEntity
                .created(URI.create("/sales/v2/" + document.getSaleId()))
                .body(SuccessResponse.ok(document));
    }

    /**
     * Edición administrativa previa a SUNAT.
     * - Solo aplica a ventas ya registradas y todavía no enviadas a SUNAT.
     * - Reversa stock/seriales de los ítems anteriores y vuelve a grabar el detalle.
     * - No toca acumulados de caja ni sale_session.
     */
    @PatchMapping("/{saleId}/admin-edit-before-sunat")
    public ResponseEntity<SuccessResponse<SaleV2DocumentResponse>> adminEditBeforeSunat(@PathVariable Long saleId,
                                                                                         @RequestBody SaleV2AdminEditRequest request,
                                                                                         Principal principal) {
        SaleV2DocumentResponse response = adminEditSaleV2BeforeSunatUseCase.edit(saleId, request, principal.getName());
        return ResponseEntity.ok(SuccessResponse.ok(response));
    }

    /**
     * Anulación de venta con reversa de stock/kardex/seriales y ajuste de CxC.
     * Regla clave: si es serial, el status queda en DEVUELTO.
     */
    @PostMapping("/{saleId}/void")
    public ResponseEntity<SuccessResponse<VoidSaleV2Response>> voidSale(@PathVariable Long saleId,
                                                                        @RequestBody(required = false) VoidSaleV2Request request,
                                                                        Principal principal) {
        String reason = request == null ? null : request.getReason();
        VoidSaleV2Response response = voidSaleV2UseCase.voidSale(saleId, reason, principal.getName());
        return ResponseEntity.ok(SuccessResponse.ok(response));
    }

    @GetMapping
    public ResponseEntity<SuccessResponse<PageResponse<SaleV2SummaryResponse>>> findPage(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String query,
            @RequestParam(required = false) String docType,
            @RequestParam(required = false) String series,
            @RequestParam(required = false) Long number,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sunatStatus,
            @RequestParam(required = false) String editStatus,
            @RequestParam(required = false) String paymentType,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dateTo
    ) {
        return ResponseEntity.ok(SuccessResponse.ok(
                getSalesV2PageUseCase.findPage(query, docType, series, number, status, sunatStatus, editStatus, paymentType, dateFrom, dateTo, page, size)
        ));
    }

    @GetMapping("/{id}")
    public ResponseEntity<SuccessResponse<SaleV2DetailResponse>> getById(@PathVariable("id") Long saleId) {
        SaleV2DetailResponse response = getSaleV2UseCase.getById(saleId);
        sunatFilePublicUrlService.enrich(response.getSunat());
        return ResponseEntity.ok(SuccessResponse.ok(response));
    }

    @PostMapping("/{saleId}/emit-sunat")
    public ResponseEntity<SuccessResponse<SaleV2SunatEmissionResponse>> emitSunat(@PathVariable Long saleId) {
        SaleV2SunatEmissionResponse response = emitSaleV2ToSunatUseCase.emit(saleId);
        sunatFilePublicUrlService.enrich(response);
        return ResponseEntity.ok(SuccessResponse.ok(response));
    }

    @PostMapping("/{saleId}/credit-notes")
    public ResponseEntity<SuccessResponse<CreditNoteResponse>> createCreditNote(@PathVariable Long saleId,
                                                                                @RequestBody CreditNoteCreateRequest request,
                                                                                Principal principal) {
        CreditNoteResponse response = createCreditNoteUseCase.create(saleId, request, principal.getName());
        sunatFilePublicUrlService.enrich(response);
        return ResponseEntity.ok(SuccessResponse.ok(response));
    }

    @GetMapping("/{saleId}/credit-notes")
    public ResponseEntity<SuccessResponse<List<CreditNoteResponse>>> getCreditNotes(@PathVariable Long saleId) {
        List<CreditNoteResponse> response = getSaleCreditNotesUseCase.getBySaleId(saleId);
        response.forEach(sunatFilePublicUrlService::enrich);
        return ResponseEntity.ok(SuccessResponse.ok(response));
    }

    @PostMapping("/{saleId}/sunat-counter-sales/preview")
    public ResponseEntity<SuccessResponse<SaleV2ComposeSunatPreviewResponse>> previewComposeSunat(@PathVariable Long saleId,
                                                                                                   @RequestBody SaleV2ComposeSunatRequest request) {
        return ResponseEntity.ok(SuccessResponse.ok(
                previewSaleV2SunatWithCounterSalesUseCase.preview(saleId, request)
        ));
    }

    @PostMapping("/{saleId}/sunat-counter-sales/emit")
    public ResponseEntity<SuccessResponse<SaleV2ComposeSunatEmitResponse>> emitComposeSunat(@PathVariable Long saleId,
                                                                                            @RequestBody SaleV2ComposeSunatRequest request,
                                                                                            Principal principal) {
        SaleV2ComposeSunatEmitResponse response =
                emitSaleV2SunatWithCounterSalesUseCase.emit(saleId, request, principal.getName());

        sunatFilePublicUrlService.enrich(response.getEmission());

        return ResponseEntity.ok(SuccessResponse.ok(response));
    }


}

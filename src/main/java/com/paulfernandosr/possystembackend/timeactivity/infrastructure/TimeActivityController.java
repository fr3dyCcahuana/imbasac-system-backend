package com.paulfernandosr.possystembackend.timeactivity.infrastructure;

import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService;
import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService.Identity;
import com.paulfernandosr.possystembackend.timeactivity.application.TimeActivityService.Query;
import com.paulfernandosr.possystembackend.timeactivity.domain.TimeActivity.*;
import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.*;
import com.paulfernandosr.possystembackend.timeactivity.application.ActivityManagementService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.CacheControl;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/time-activity")
@ConditionalOnProperty(prefix = "imbasac.time-activity", name = "enabled", havingValue = "true")
public class TimeActivityController {
    private final TimeActivityService service;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ActivityManagementService management;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ActivityOperationObserver observer;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private ActivityRetentionJob retention;
    private static final int MAX_BATCH_BYTES=64*1024;
    private final Semaphore reports = new Semaphore(2);
    private final Semaphore capture = new Semaphore(2);

    public TimeActivityController(TimeActivityService service) { this(service,new com.fasterxml.jackson.databind.ObjectMapper()); }
    @org.springframework.beans.factory.annotation.Autowired
    public TimeActivityController(TimeActivityService service,com.fasterxml.jackson.databind.ObjectMapper json) {
        this.service=service;this.json=json;
    }

    @ModelAttribute
    void privateResponse(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/context")
    public Context context(Authentication auth, HttpServletRequest request) {
        return limited(capture, () -> service.context(identity(auth, request)));
    }

    @PostMapping("/events/batch")
    public BatchReceipt ingest(Authentication auth, HttpServletRequest request) {
        return limited(capture, () -> {
            Identity identity=identity(auth,request);
            if(request.getContentLengthLong()>MAX_BATCH_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
            try {
                byte[] body=request.getInputStream().readNBytes(MAX_BATCH_BYTES+1);
                if(body.length>MAX_BATCH_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
                Batch batch=json.readerFor(Batch.class).with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(body);
                return service.ingest(identity,batch);
            } catch(IOException error) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
        });
    }

    @GetMapping("/summary")
    public Summary summary(Authentication auth, HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "self") String scope, @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String module, @RequestParam(required = false) String role) {
        return limited(reports, () -> service.summary(identity(auth, request), new Query(date, scope, userId, module, role)));
    }

    @GetMapping("/overview")
    public Overview overview(Authentication auth, HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue="team") String scope,@RequestParam(required=false) Long userId,
            @RequestParam(required=false) String module,@RequestParam(required=false) String role) {
        return limited(reports,()->service.overview(identity(auth,request),new Query(date,scope,userId,module,role)));
    }

    @GetMapping("/timeline")
    public List<Interval> timeline(Authentication auth, HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required = false) Long userId, @RequestParam(required = false) String module) {
        return limited(reports, () -> service.timeline(identity(auth, request), new Query(date, "self", userId, module, null)));
    }

    @GetMapping("/operations")
    public Operations operations(Authentication auth, HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "self") String scope, @RequestParam(required = false) Long userId,
            @RequestParam(required = false) String module, @RequestParam(required = false) String role) {
        return limited(reports, () -> service.operations(identity(auth, request), new Query(date, scope, userId, module, role)));
    }

    @GetMapping("/admin")
    public AdminState admin(Authentication auth,HttpServletRequest request,@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="0") int page) {
        return limited(reports,()->management.admin(identity(auth,request),search,page));
    }
    @GetMapping("/admin/health")
    public Map<String,Map<String,Long>> health(Authentication auth,HttpServletRequest request) {
        return limited(reports,()->{ management.admin(identity(auth,request),"",0);
            return Map.of("operations",observer.health(),"retention",retention.health()); });
    }
    @PostMapping("/admin/policy")
    public Map<String,Boolean> policy(Authentication auth,HttpServletRequest request) {
        return limited(capture,()->{ var who=identity(auth,request); management.policy(who,body(request,PolicyInput.class)); return Map.of("saved",true); });
    }
    @PostMapping("/admin/enrollment/{id}")
    public Map<String,Boolean> enroll(Authentication auth,HttpServletRequest request,@PathVariable long id) {
        return limited(capture,()->{ var who=identity(auth,request); management.enroll(who,id,body(request,EnrollmentInput.class)); return Map.of("saved",true); });
    }
    @PostMapping("/admin/team")
    public Map<String,Boolean> team(Authentication auth,HttpServletRequest request) {
        return limited(capture,()->{ var who=identity(auth,request); management.team(who,body(request,TeamInput.class)); return Map.of("saved",true); });
    }
    @GetMapping("/workflow")
    public WorkflowPage workflows(Authentication auth,HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue="self") String scope,@RequestParam(required=false) Long userId,
            @RequestParam(required=false) String module,@RequestParam(required=false) String role) {
        return limited(reports,()->management.workflows(identity(auth,request),new Query(date,scope,userId,module,role)));
    }
    @PostMapping("/workflow/batch")
    public BatchReceipt workflows(Authentication auth,HttpServletRequest request) {
        return limited(capture,()->{ var who=identity(auth,request); return management.workflow(who,body(request,WorkflowBatch.class)); });
    }
    @GetMapping("/notes")
    public List<Note> notes(Authentication auth,HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(required=false) Long userId) {
        return limited(reports,()->management.notes(identity(auth,request),new Query(date,"self",userId,null,null)));
    }
    @PostMapping("/notes")
    public Map<String,Boolean> note(Authentication auth,HttpServletRequest request) {
        return limited(capture,()->{ var who=identity(auth,request); management.note(who,body(request,NoteInput.class)); return Map.of("saved",true); });
    }
    @PostMapping("/notes/{id}/delete")
    public Map<String,Boolean> deleteNote(Authentication auth,HttpServletRequest request,@PathVariable java.util.UUID id) {
        return limited(capture,()->{ management.deleteNote(identity(auth,request),id); return Map.of("saved",true); });
    }
    public record PurgeInput(String reason) {}
    @PostMapping("/admin/purge")
    public Map<String,Integer> purge(Authentication auth,HttpServletRequest request) {
        return limited(capture,()->{ var who=identity(auth,request); return Map.of("deleted",management.purge(who,body(request,PurgeInput.class).reason())); });
    }
    @GetMapping(value="/export",produces="text/csv;charset=UTF-8")
    public ResponseEntity<String> export(Authentication auth,HttpServletRequest request,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue="self") String scope,@RequestParam(required=false) Long userId,
            @RequestParam(required=false) String module,@RequestParam(required=false) String role) {
        return limited(reports,()->ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .header("Content-Disposition","attachment; filename=actividad-"+date+".csv")
            .body(management.export(identity(auth,request),new Query(date,scope,userId,module,role))));
    }
    private <T> T body(HttpServletRequest request,Class<T> type) {
        if(request.getContentLengthLong()>MAX_BATCH_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        try {
            byte[] bytes=request.getInputStream().readNBytes(MAX_BATCH_BYTES+1);
            if(bytes.length>MAX_BATCH_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
            T value=json.readerFor(type).with(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).readValue(bytes);
            if(value==null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            return value;
        } catch(IOException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST); }
    }

    private static Identity identity(Authentication auth, HttpServletRequest request) {
        // Attributes are supplied by the existing JWT filter after validating the exact session.
        Object session = request.getAttribute("imbasac.accessSessionKey");
        Object username = request.getAttribute("imbasac.authenticatedUsername");
        if (auth == null || !auth.isAuthenticated() || !(session instanceof String key) || key.isBlank()
                || !auth.getName().equals(username)) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var permissions = auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
        return new Identity(auth.getName(), key, permissions);
    }

    private static <T> T limited(Semaphore slots, Supplier<T> work) {
        if (!slots.tryAcquire()) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        try { return work.get(); } finally { slots.release(); }
    }

    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> rejected(ResponseStatusException error) {
        int status=error.getStatusCode().value();
        String message=switch(status) {
            case 401 -> "La sesión no es válida para esta consulta.";
            case 403 -> "No tienes acceso a esa actividad o no estás incluido en la captura.";
            case 409 -> "El contexto, la política o el identificador de la observación cambió. Vuelve a abrir el módulo.";
            case 413 -> "El lote de observaciones supera el tamaño permitido.";
            case 422 -> "Consulta un día de los últimos 31 días y un alcance dentro de los límites del piloto.";
            case 429 -> "El módulo está atendiendo otras consultas. Intenta nuevamente en unos segundos.";
            default -> "Revisa los filtros o las observaciones enviadas.";
        };
        return failure(status,message);
    }
    @ExceptionHandler({org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class,
            org.springframework.web.bind.MissingServletRequestParameterException.class,
            org.springframework.http.converter.HttpMessageNotReadableException.class})
    ResponseEntity<?> invalidRequest() { return failure(400,"Revisa la fecha y los datos enviados al módulo."); }

    @ExceptionHandler({org.springframework.dao.DataAccessException.class,org.springframework.transaction.TransactionException.class})
    ResponseEntity<?> unavailable() { return failure(503,"La medición de actividad no está disponible. Intenta nuevamente más tarde."); }

    private static ResponseEntity<?> failure(int status,String message) {
        return ResponseEntity.status(status).contentType(org.springframework.http.MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore()).body(Map.of("status",status,"error",message));
    }
}

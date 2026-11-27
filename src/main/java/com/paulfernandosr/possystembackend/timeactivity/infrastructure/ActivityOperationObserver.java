package com.paulfernandosr.possystembackend.timeactivity.infrastructure;

import com.paulfernandosr.possystembackend.timeactivity.domain.ActivityManagement.WorkflowEvent;
import com.paulfernandosr.possystembackend.timeactivity.domain.OperationCatalog;
import com.paulfernandosr.possystembackend.common.infrastructure.response.SuccessResponse;
import jakarta.servlet.http.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import jakarta.annotation.PreDestroy;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Best-effort observation after the business transaction. It never changes the response or retries business work. */
@Configuration(proxyBeanMethods=false)
@ControllerAdvice
@ConditionalOnProperty(prefix="imbasac.time-activity",name="enabled",havingValue="true")
public class ActivityOperationObserver implements WebMvcConfigurer, HandlerInterceptor, ResponseBodyAdvice<Object> {
    private static final String ATTRIBUTE=ActivityOperationObserver.class.getName();
    private final TimeActivityStore actors;
    private final ActivityManagementStore store;
    private final TransactionTemplate tx;
    private final ThreadPoolExecutor executor;
    private final AtomicLong dropped=new AtomicLong(), failed=new AtomicLong(), saved=new AtomicLong();
    private static final class Pending {
        final OperationCatalog.Entry operation; final String username; final UUID operationId,attemptId;
        final long started=System.currentTimeMillis(); String reference;
        Pending(OperationCatalog.Entry operation,String username,UUID operationId,UUID attemptId) {
            this.operation=operation;this.username=username;this.operationId=operationId;this.attemptId=attemptId;
        }
    }
    public ActivityOperationObserver(JdbcClient jdbc,PlatformTransactionManager manager) {
        actors=new TimeActivityStore(jdbc);store=new ActivityManagementStore(jdbc);
        tx=new TransactionTemplate(manager);tx.setTimeout(2);tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        executor=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(128),r->{
            Thread t=new Thread(r,"imbasac-activity-results");t.setDaemon(true);t.setPriority(Thread.MIN_PRIORITY);return t;
        },new ThreadPoolExecutor.AbortPolicy());
    }
    public Map<String,Long> health() { return Map.of("saved",saved.get(),"dropped",dropped.get(),"failed",failed.get(),"queued",(long)executor.getQueue().size()); }
    @Override public void addInterceptors(InterceptorRegistry registry) { registry.addInterceptor(this); }
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
        try {
            String path=request.getRequestURI().substring(request.getContextPath().length());
            var entry=OperationCatalog.match(request.getMethod(),path);
            Object name=request.getAttribute("imbasac.authenticatedUsername");
            var auth=SecurityContextHolder.getContext().getAuthentication();
            if(entry.isPresent() && name instanceof String username && request.getAttribute("imbasac.accessSessionKey") instanceof String
                && auth!=null && auth.isAuthenticated() && username.equals(auth.getName())) {
                request.setAttribute(ATTRIBUTE,new Pending(entry.get(),username,uuid(request.getHeader("X-Imbasac-Activity-Operation")),uuid(request.getHeader("X-Imbasac-Activity-Attempt"))));
            }
        } catch(RuntimeException ignored) { failed.incrementAndGet(); }
        return true;
    }
    @Override public boolean supports(MethodParameter type,Class<? extends HttpMessageConverter<?>> converter) { return true; }
    @Override public Object beforeBodyWrite(Object body,MethodParameter type,MediaType media,Class<? extends HttpMessageConverter<?>> converter,ServerHttpRequest request,ServerHttpResponse response) {
        if(request instanceof ServletServerHttpRequest servlet && servlet.getServletRequest().getAttribute(ATTRIBUTE) instanceof Pending pending) {
            try { pending.reference=reference(pending.operation,body); } catch(ReflectiveOperationException | RuntimeException ignored) { /* No ID: accepted, never a fabricated confirmation. */ }
        }
        return body;
    }
    @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception exception) {
        if(!(request.getAttribute(ATTRIBUTE) instanceof Pending pending)) return;
        boolean success=exception==null && response.getStatus()>=200 && response.getStatus()<300;
        Runnable enqueue=()->enqueue(pending,success);
        try {
            if(TransactionSynchronizationManager.isActualTransactionActive() && TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCommit() { enqueue.run(); }
                });
            } else enqueue.run();
        } catch(RuntimeException ignored) { failed.incrementAndGet(); }
    }
    private void enqueue(Pending p,boolean success) {
        long completed=System.currentTimeMillis();
        try { executor.execute(()->{
            try { tx.executeWithoutResult(status->actors.actor(p.username).filter(a->
                Set.of("ADMINISTRATOR","CASHIER","WHOLESALER","WAREHOUSE","CLIENTE").contains(a.role())).ifPresent(a->{
                    if(a.enrolledSince()==null) actors.enrollAutomatically(a.userId(),java.time.Instant.ofEpochMilli(p.started));
                    // A lost HTTP response cannot undo a business result already returned after commit.
                    String phase=p.reference!=null?"CONFIRMED":success?"SERVER_ACCEPTED":"SERVER_REJECTED";
                    store.event(new WorkflowEvent(UUID.randomUUID(),p.operationId,p.attemptId,a.userId(),a.username(),a.role(),p.operation.module(),p.operation.kind(),phase,completed,0,
                        Math.min(3600000,Math.max(0,completed-p.started)),p.reference,"SERVER")); saved.incrementAndGet();
                }));
            } catch(RuntimeException ignored) { failed.incrementAndGet(); }
        }); } catch(RejectedExecutionException ignored) { dropped.incrementAndGet(); }
    }
    static UUID uuid(String value) {
        return value!=null && value.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")?UUID.fromString(value):UUID.randomUUID();
    }
    static String reference(OperationCatalog.Entry entry,Object body) throws ReflectiveOperationException {
        Object payload=body instanceof SuccessResponse<?> envelope?envelope.getPayload():body;
        if(payload==null || entry.idGetter().equals("none")) return null;
        Object value;
        if(entry.idGetter().equals("guide")) {
            Object guide=payload.getClass().getMethod("getGuideRemission").invoke(payload);
            value=guide==null?null:guide.getClass().getMethod("getId").invoke(guide);
        } else value=payload.getClass().getMethod(entry.idGetter()).invoke(payload);
        // Only scalar internal identifiers, never an arbitrary response/body serialization.
        return value instanceof Number n && n.longValue()>0 ? String.valueOf(n.longValue()):null;
    }
    @PreDestroy public void close() { executor.shutdown(); }
}

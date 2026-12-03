package com.paulfernandosr.possystembackend.driverlicense.assisted;

import com.sun.net.httpserver.HttpServer;
import com.paulfernandosr.possystembackend.driverlicense.infrastructure.config.MtcLicenseProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the real adapter on our own fixture; never solves a challenge on the MTC. */
@EnabledIfEnvironmentVariable(named = "MTC_BROWSER_TESTS", matches = "true")
class MtcAssistedBrowserTest {
    @Test void reportsInitialLoadTimeoutWithoutExposingTheDocument() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = "<html><body>Loading</body></html>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            var properties = new MtcAssistedProperties(); properties.setSearchUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var network = new MtcLicenseProperties(); network.setTimeoutMs(500);
            try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
                var error = assertThrows(MtcAssistedException.class, () -> browser.open("DNI", "00000000"));
                assertEquals("MTC_CHALLENGE_LOAD_FAILED", error.code());
                assertEquals(503, error.status());
                assertFalse(error.getMessage().contains("00000000"));
            }
        } finally { server.stop(0); }
    }

    @Test void completesHumanSelectionAndReadsBothViewsUsingRealChromium() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = fixture().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            var properties = new MtcAssistedProperties(); properties.setSearchUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var network = new MtcLicenseProperties(); network.setTimeoutMs(10000);
            try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
                var challenge = browser.open("DNI", "00000000");
                assertEquals(2, challenge.options().size());
                assertTrue(challenge.options().getFirst().image().startsWith("data:image/png;base64,"));
                var result = browser.submit(1, true);
                var parser = new MtcAssistedParser();
                assertEquals("00000000", parser.field(result.identity(), "Número de documento"));
                assertEquals("TEST00000000", parser.license(result.licenses().getFirst()).number());
                assertEquals(5, parser.points(result.pointsText()));
            }
        } finally { server.stop(0); }
    }


    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "CLICK,CLICK_CHALLENGE,abrir",
            "DIALOG,WAIT_CHALLENGE_DIALOG,cuadro",
            "IMAGES,WAIT_CHALLENGE_IMAGES,imágenes"
    })
    void identifiesWhereTheChallengeLoadStoppedWithoutLeakingRequestData(
            String failure, String expectedStep, String operatorHint) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/blocked.png", exchange -> {
            exchange.sendResponseHeaders(403, -1); exchange.close();
        });
        String trigger = "CLICK".equals(failure) ? "" : """
                <button onclick="document.getElementById('challenge').hidden=false">No soy un robot</button>
                """;
        String dialog = "DIALOG".equals(failure) ? "" :
                "<div role='dialog' id='challenge' hidden><p>Verificación de prueba</p>" +
                "<img src='/blocked.png?document=00000000&amp;token=PRIVATE_TEST_VALUE'/>" +
                "<img src='/blocked.png?document=00000000&amp;token=PRIVATE_TEST_VALUE'/></div>";
        byte[] html = ("<html><meta charset='utf-8'><body><label>Documento de identidad<input></label>" +
                trigger + dialog + "</body></html>").getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, html.length); exchange.getResponseBody().write(html); exchange.close();
        });
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(
                MtcAssistedBrowserFactory.class.getName() + "$BrowserSession");
        var logs = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        logs.start(); logger.addAppender(logs);
        server.start();
        try {
            var properties = new MtcAssistedProperties();
            properties.setSearchUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var network = new MtcLicenseProperties(); network.setTimeoutMs(800);
            try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
                var error = assertThrows(MtcAssistedException.class, () -> browser.open("DNI", "00000000"));
                assertEquals("MTC_CHALLENGE_LOAD_FAILED", error.code());
                assertEquals(503, error.status());
                assertTrue(error.getMessage().contains(operatorHint));
                String diagnostic = logs.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                        .filter(line -> line.startsWith("MTC assisted browser failed:"))
                        .reduce((a,b) -> b).orElseThrow();
                assertTrue(diagnostic.contains("step=" + expectedStep), diagnostic);
                assertTrue(diagnostic.contains("reason=" + ("IMAGES".equals(failure) ? "image_load_failed" : "timeout")), diagnostic);
                assertTrue(diagnostic.contains("proxyUsed=false"), diagnostic);
                assertFalse(diagnostic.contains("00000000"));
                assertFalse(diagnostic.contains("PRIVATE_TEST_VALUE"));
                assertFalse(diagnostic.contains("/blocked.png"));
                if ("IMAGES".equals(failure)) {
                    assertFalse(diagnostic.contains("deniedResponses=0"), diagnostic);
                    assertTrue(diagnostic.contains("lastForbiddenHost=127.0.0.1"), diagnostic);
                    assertTrue(diagnostic.contains("lastForbiddenType=image"), diagnostic);
                }
            }
        } finally {
            server.stop(0);
            logger.detachAppender(logs); logs.stop();
        }
    }


    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void waitsForSlowValidImagesButStopsEarlyOnAnActualDownloadFailure(boolean broken) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        byte[] html = fixture().replaceAll("data:image/png;base64,[A-Za-z0-9+/=]+", "/image.png").getBytes(StandardCharsets.UTF_8);
        server.createContext("/image.png", exchange -> {
            if (broken) {
                exchange.getResponseHeaders().set("cf-mitigated", "challenge");
                exchange.sendResponseHeaders(403, -1);
            } else {
                try { Thread.sleep(600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                byte[] image = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l9sAAAAASUVORK5CYII=");
                exchange.getResponseHeaders().set("Content-Type", "image/png");
                exchange.sendResponseHeaders(200, image.length); exchange.getResponseBody().write(image);
            }
            exchange.close();
        });
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, html.length); exchange.getResponseBody().write(html); exchange.close();
        });
        server.start();
        try {
            var properties = new MtcAssistedProperties();
            properties.setSearchUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var network = new MtcLicenseProperties(); network.setTimeoutMs(10000);
            try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
                long started = System.nanoTime();
                if (broken) {
                    var error = assertThrows(MtcAssistedException.class, () -> browser.open("DNI", "00000000"));
                    assertEquals("MTC_CHALLENGE_LOAD_FAILED", error.code());
                    assertTrue(error.getMessage().contains("verificación adicional"));
                    assertTrue(java.time.Duration.ofNanos(System.nanoTime() - started).toMillis() < 6000,
                            "An explicit failed image must not use the 10-second timeout.");
                } else {
                    var challenge = browser.open("DNI", "00000000");
                    assertEquals(2, challenge.options().size());
                    assertTrue(challenge.options().stream().allMatch(option -> option.image().startsWith("data:image/png;base64,")));
                }
            }
        } finally { server.stop(0); }
    }


    @Test void readsTheVisibleChallengeInsteadOfAnEarlierHiddenDialog() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/optional.png", exchange -> { exchange.sendResponseHeaders(401, -1); exchange.close(); });
        byte[] html = fixture().replace("<body>",
                "<div role='dialog' hidden><img src='/optional.png'/></div><section id='form'>")
                .getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, html.length); exchange.getResponseBody().write(html); exchange.close();
        });
        server.start();
        try {
            var properties = new MtcAssistedProperties();
            properties.setSearchUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var network = new MtcLicenseProperties(); network.setTimeoutMs(3000);
            try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
                var challenge = browser.open("DNI", "00000000");
                assertEquals(2, challenge.options().size());
            }
        } finally { server.stop(0); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"false,false", "true,false", "false,true"})
    void exposesTheSameClosedShadowFrameAndWaitsForAnExplicitHumanPointer(boolean delayed, boolean needsRetry) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String html = fixture()
                .replace("<p>Consigna de prueba</p>", "<div id='verificationHost' style='padding:24px'></div>"
                        + "<button id='retry' hidden onclick=\"window.syntheticRetries++;this.hidden=true\">Reintentar</button>"
                        + "<button id='otherControl'>Cerrar</button><div id='choices' hidden><p>Consigna de prueba</p>")
                .replace("<button>Cerrar</button></div>", "<button>Cerrar</button></div></div>")
                .replace("</body>", """
                    <script>
                    const root=document.getElementById('verificationHost').attachShadow({mode:'closed'});
                    root.innerHTML='<iframe style="width:300px;height:90px" src="https://challenges.cloudflare.com/synthetic-test"></iframe>';
                    window.syntheticClicks=0; window.syntheticRetries=0;
                    addEventListener('message', event=> {
                      if(event.origin==='https://challenges.cloudflare.com' && event.data==='synthetic-human-choice') {
                        window.syntheticClicks++;
                        if (%s && window.syntheticClicks===1) {
                          document.getElementById('retry').hidden=false;
                          return;
                        }
                        document.getElementById('verificationHost').hidden=true;
                        setTimeout(()=>document.getElementById('choices').hidden=false, %d);
                      }
                    });
                    </script></body>
                    """.formatted(needsRetry, delayed ? 800 : 0));
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start();
        try {
            var properties = new MtcAssistedProperties(); properties.setSearchUrl("http://127.0.0.1:" + server.getAddress().getPort());
            var network = new MtcLicenseProperties(); network.setTimeoutMs(5000);
            try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
                var field=browser.getClass().getDeclaredField("page"); field.setAccessible(true);
                var page=(com.microsoft.playwright.Page)field.get(browser);
                // Fulfilled locally: no real provider CAPTCHA or verification is loaded or answered by this test.
                page.route("https://challenges.cloudflare.com/synthetic-test", route -> route.fulfill(
                        new com.microsoft.playwright.Route.FulfillOptions().setContentType("text/html")
                        .setBody("<button onclick=\"parent.postMessage('synthetic-human-choice','*')\">Verificación sintética</button>")));
                var first=browser.open("DNI", "00000000");
                assertNotNull(first.verification()); assertTrue(first.options().isEmpty());
                assertTrue(first.verification().interactive());
                assertEquals(0, ((Number)page.evaluate("window.syntheticClicks")).intValue());
                var outside=assertThrows(MtcAssistedException.class, () -> browser.clickVerification(0,0));
                assertEquals("MTC_VERIFICATION_CLICK_OUTSIDE", outside.code());
                var closeBox=page.locator("#otherControl").boundingBox();
                var initialBox=page.getByRole(com.microsoft.playwright.options.AriaRole.DIALOG).boundingBox();
                assertEquals("MTC_VERIFICATION_CLICK_OUTSIDE", assertThrows(MtcAssistedException.class, () ->
                        browser.clickVerification((int)(closeBox.x-initialBox.x+5),(int)(closeBox.y-initialBox.y+5))).code());
                page.evaluate("document.getElementById('challenge').style.transform='translateY(10px)'");
                assertEquals("MTC_VERIFICATION_CHANGED", assertThrows(MtcAssistedException.class, () -> browser.clickVerification(35,20)).code());
                browser.refresh();
                var dialog=page.getByRole(com.microsoft.playwright.options.AriaRole.DIALOG).boundingBox();
                var frame=page.frames().stream().filter(f -> f.url().contains("synthetic-test")).findFirst().orElseThrow();
                var element=frame.frameElement();
                var box=element.boundingBox(); element.dispose();
                var current=browser.clickVerification((int)(box.x-dialog.x+35),(int)(box.y-dialog.y+20));
                assertEquals(1, ((Number)page.evaluate("window.syntheticClicks")).intValue());
                if (needsRetry) {
                    assertNotNull(current.verification());
                    assertEquals(0, ((Number)page.evaluate("window.syntheticRetries")).intValue());
                    var retry=page.locator("#retry").boundingBox();
                    var currentBox=page.getByRole(com.microsoft.playwright.options.AriaRole.DIALOG).boundingBox();
                    browser.clickVerification((int)(retry.x-currentBox.x+5),(int)(retry.y-currentBox.y+5));
                    assertEquals(1, ((Number)page.evaluate("window.syntheticRetries")).intValue());
                    var newBox=page.getByRole(com.microsoft.playwright.options.AriaRole.DIALOG).boundingBox();
                    var frameElement=frame.frameElement(); var frameBox=frameElement.boundingBox(); frameElement.dispose();
                    current=browser.clickVerification((int)(frameBox.x-newBox.x+35),(int)(frameBox.y-newBox.y+20));
                    assertEquals(2, ((Number)page.evaluate("window.syntheticClicks")).intValue());
                }
                if (delayed) {
                    assertNotNull(current.verification());
                    page.waitForTimeout(900);
                    current=browser.refresh();
                }
                assertNull(current.verification()); assertEquals(2,current.options().size());
                assertFalse(browser.submit(1,true).licenses().isEmpty());
            }
        } finally { server.stop(0); }
    }

    @Test void capturesOnlyPublishedErrorCodesWithoutLoggingConsoleData() throws Exception {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(MtcAssistedBrowserFactory.class.getName() + "$BrowserSession");
        var logs = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        logs.start(); logger.addAppender(logs);
        var properties = new MtcAssistedProperties();
        var network = new MtcLicenseProperties(); network.setTimeoutMs(3000);
        try (var browser = new MtcAssistedBrowserFactory(properties, network).create()) {
            var field = browser.getClass().getDeclaredField("page"); field.setAccessible(true);
            var page = (com.microsoft.playwright.Page) field.get(browser);
            page.evaluate("""
                () => {
                  console.warn('[Cloudflare Turnstile] Error: 600010. document=00000000 token=PRIVATE_TEST_VALUE');
                  console.error('[Cloudflare Turnstile] Error: 600010. repeated');
                  console.warn('[Cloudflare Turnstile] Error: 12345678');
                  console.warn('Unrelated console content 999999 PRIVATE_TEST_VALUE');
                  setTimeout(() => { throw new Error('[Cloudflare Turnstile] Error: 110600. PRIVATE_TEST_VALUE'); }, 0);
                }
                """);
            page.waitForTimeout(200);
            var messages = logs.list.stream().map(ch.qos.logback.classic.spi.ILoggingEvent::getFormattedMessage)
                    .filter(s -> s.startsWith("MTC portal verification error:")).toList();
            assertEquals(2, messages.size());
            assertTrue(messages.stream().anyMatch(s -> s.contains("code=600010")));
            assertTrue(messages.stream().anyMatch(s -> s.contains("code=110600")));
            assertFalse(String.join(" ", messages).contains("00000000"));
            assertFalse(String.join(" ", messages).contains("PRIVATE_TEST_VALUE"));
            assertFalse(String.join(" ", messages).contains("123456"));
        } finally { logger.detachAppender(logs); logs.stop(); }
    }

    private String fixture() {
        String image = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l9sAAAAASUVORK5CYII=";
        return """
            <!doctype html><html lang="es"><head><meta charset="utf-8"><style>img{width:90px;height:90px}mat-form-field{display:block;margin:12px}.card{padding:24px}.consent-input{position:absolute;width:1px;height:1px;clip:rect(0,0,0,0);overflow:hidden}</style></head><body>
            <section id="form"><label>Documento de identidad<input></label>
            <label><input type="checkbox" id="robot" onclick="document.getElementById('challenge').hidden=false">No soy un robot</label>
            <label for="privacy"><span><input type="checkbox" id="privacy" class="consent-input"></span><span>Si, acepto</span></label>
            <button onclick="if(document.getElementById('privacy').checked){document.getElementById('form').hidden=true;document.getElementById('result').hidden=false}"><span>search</span>Buscar</button></section>
            <div role="dialog" id="challenge" hidden><p>Consigna de prueba</p>
            <img src="%s" onclick="choose()"><img src="%s" onclick="choose()"><button>Cerrar</button></div>
            <section id="result" hidden><h2>Datos del conductor</h2>
            <mat-form-field><label>Número de documento</label><input value="00000000" readonly></mat-form-field>
            <mat-form-field><label>Nombres</label><input value="PERSONA" readonly></mat-form-field>
            <mat-form-field><label>Apellidos</label><input value="DE PRUEBA" readonly></mat-form-field>
            <button role="tab" onclick="document.getElementById('licenses').hidden=false;document.getElementById('points').hidden=true"><span>badge</span>Licencias</button>
            <button role="tab" onclick="document.getElementById('licenses').hidden=true;document.getElementById('points').hidden=false"><span>bubble_chart</span>Puntos</button>
            <div id="licenses" class="card"><h3>Licencia: A I - Vigente</h3>
            <mat-form-field><label>Número de licencia</label><input value="TEST00000000" readonly></mat-form-field>
            <mat-form-field><label>Clase y categoría</label><input value="A I" readonly></mat-form-field>
            <mat-form-field><label>Vigente hasta</label><input value="17/11/2033" readonly></mat-form-field></div>
            <div id="points" hidden><div>Puntos acumulados <span>info</span></div><span>bubble_chart</span><p>5 puntos</p><p>De acumular 95 puntos adicionales, le corresponderá una sanción</p></div></section>
            <script>function choose(){document.getElementById('robot').checked=true;document.getElementById('challenge').hidden=true}</script>
            </body></html>
            """.formatted(image, image);
    }
}

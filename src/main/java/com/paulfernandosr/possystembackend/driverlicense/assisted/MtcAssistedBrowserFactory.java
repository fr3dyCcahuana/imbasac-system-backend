package com.paulfernandosr.possystembackend.driverlicense.assisted;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import com.paulfernandosr.possystembackend.driverlicense.infrastructure.config.MtcLicenseProperties;
import org.springframework.stereotype.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.*;
import java.util.regex.Pattern;
import static com.paulfernandosr.possystembackend.driverlicense.assisted.MtcAssistedDtos.*;

@Component
public class MtcAssistedBrowserFactory {
    private final MtcAssistedProperties assisted;
    private final MtcLicenseProperties network;
    public MtcAssistedBrowserFactory(MtcAssistedProperties assisted, MtcLicenseProperties network) {
        this.assisted = assisted;
        this.network = network;
    }

    public MtcAssistedBrowser create() { return new BrowserSession(assisted, network); }

    private static final class BrowserSession implements MtcAssistedBrowser {
        private static final Logger log = LoggerFactory.getLogger(BrowserSession.class);
        private final MtcAssistedProperties properties;
        private final double challengeTimeoutMs;
        private Playwright playwright;
        private Browser browser;
        private Page page;
        private String question;
        private List<String> optionSources;
        private ChallengeView imageChallenge;
        private boolean awaitingVerification;
        private com.microsoft.playwright.options.BoundingBox verificationBounds;
        private List<com.microsoft.playwright.options.BoundingBox> verificationFrames = List.of();
        private int verificationWidth;
        private int verificationHeight;
        private String step;
        private boolean proxyUsed;
        private int deniedResponses;
        private int serverErrors;
        private int forbiddenResponses;
        private int cloudflareImageChallenges;
        private String lastForbiddenHost = "none";
        private String lastForbiddenType = "none";
        private String lastNetworkType = "none";
        private int failedRequests;
        private String lastFailureHost = "none";
        private String lastNetworkFailure = "none";
        private String lastTurnstileError = "none";
        private static final Pattern ROBOT = Pattern.compile("No soy un robot", Pattern.CASE_INSENSITIVE);
        private static final Pattern TURNSTILE_ERROR = Pattern.compile(
                "(?:\\[Cloudflare Turnstile\\]\\s*(?:Error:\\s*)?|Turnstile error(?: occurred)?:\\s*)([0-9]{6})(?![0-9])");
        private static final String FIELDS_SCRIPT = """
            root => {
              const result = {};
              for (const f of root.querySelectorAll('mat-form-field, .mat-form-field')) {
                const label = f.querySelector('mat-label, .mat-form-field-label, label');
                const input = f.querySelector('input, textarea, select');
                if (label && input) result[label.textContent.trim()] = input.value.trim();
              }
              for (const input of root.querySelectorAll('input[aria-label]')) {
                if (input.value) result[input.getAttribute('aria-label')] = input.value.trim();
              }
              return result;
            }
            """;

        BrowserSession(MtcAssistedProperties properties, MtcLicenseProperties network) {
            this.properties = properties;
            this.challengeTimeoutMs = network.getTimeoutMs();
            try {
                playwright = Playwright.create();
                var launch = new BrowserType.LaunchOptions().setHeadless(true).setTimeout(Math.max(10000, network.getTimeoutMs()))
                        .setArgs(List.of("--disable-dev-shm-usage"));
                if (network.isProxyEnabled() && network.getProxyServer() != null && !network.getProxyServer().isBlank()) {
                    var proxy = new Proxy(network.getProxyServer());
                    if (network.getProxyUsername() != null) proxy.setUsername(network.getProxyUsername());
                    if (network.getProxyPassword() != null) proxy.setPassword(network.getProxyPassword());
                    if (network.getProxyBypass() != null) proxy.setBypass(network.getProxyBypass());
                    launch.setProxy(proxy);
                    proxyUsed = true;
                }
                browser = playwright.chromium().launch(launch);
                var context = browser.newContext(new Browser.NewContextOptions().setLocale("es-PE")
                        .setTimezoneId("America/Lima").setViewportSize(1366, 1000));
                page = context.newPage();
                page.onConsoleMessage(message -> {
                    if (Set.of("warning", "error").contains(message.type())) recordTurnstileError(message.text());
                });
                page.onPageError(this::recordTurnstileError);
                // Only counts, status categories and host names: never URLs, queries, bodies or document numbers.
                page.onResponse(response -> {
                    if ("image".equals(response.request().resourceType())
                            && "challenge".equalsIgnoreCase(response.headers().get("cf-mitigated"))) {
                        cloudflareImageChallenges++;
                    }
                    if (response.status() == 401 || response.status() == 403) {
                        deniedResponses++;
                        lastFailureHost = safeHost(response.url());
                        if (response.status() == 403) {
                            forbiddenResponses++;
                            lastForbiddenHost = lastFailureHost;
                            lastForbiddenType = resourceType(response.request().resourceType());
                        }
                    } else if (response.status() >= 500) {
                        serverErrors++;
                        lastFailureHost = safeHost(response.url());
                    }
                });
                page.onRequestFailed(request -> {
                    failedRequests++;
                    lastFailureHost = safeHost(request.url());
                    lastNetworkFailure = networkFailureCategory(request.failure());
                    lastNetworkType = resourceType(request.resourceType());
                });
                page.setDefaultTimeout(network.getTimeoutMs());
                page.setDefaultNavigationTimeout(network.getTimeoutMs());
            } catch (RuntimeException e) { close(); throw e; }
        }

        @Override public ChallengeView open(String documentType, String documentNumber) {
            try { return openChallenge(documentType, documentNumber); }
            catch (PlaywrightException e) { throw portalFailure(e); }
        }

        private ChallengeView openChallenge(String documentType, String documentNumber) {
            step = "OPEN_PORTAL";
            page.navigate(properties.getSearchUrl(), new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
            step = "ENTER_DOCUMENT";
            if (!"DNI".equals(documentType)) {
                page.getByRole(AriaRole.SWITCH, new Page.GetByRoleOptions().setName("Búsqueda avanzada")).check();
                page.getByRole(AriaRole.COMBOBOX, new Page.GetByRoleOptions().setName("Tipo de documento de identidad")).click();
                page.getByRole(AriaRole.OPTION, new Page.GetByRoleOptions().setName(documentLabel(documentType)).setExact(true)).click();
            }
            page.getByRole(AriaRole.TEXTBOX, new Page.GetByRoleOptions().setName("Documento de identidad").setExact(true)).fill(documentNumber);
            step = "CLICK_CHALLENGE";
            page.getByText("No soy un robot", new Page.GetByTextOptions().setExact(true)).click();
            Locator dialog = page.getByRole(AriaRole.DIALOG);
            step = "WAIT_CHALLENGE_DIALOG";
            dialog.waitFor();
            step = "WAIT_CHALLENGE_IMAGES";
            return readChallenge(challengeTimeoutMs);
        }

        @Override public ChallengeView refresh() {
            try { return readChallenge(250); }
            catch (PlaywrightException e) { throw portalFailure(e); }
        }

        @Override public ChallengeView clickVerification(int x, int y) {
            try {
                Locator dialog = page.getByRole(AriaRole.DIALOG);
                var current = dialog.boundingBox();
                var previous = verificationBounds;
                if (!awaitingVerification || previous == null || current == null
                        || Math.abs(current.x - previous.x) > 2 || Math.abs(current.y - previous.y) > 2
                        || Math.abs(current.width - previous.width) > 2 || Math.abs(current.height - previous.height) > 2) {
                    throw new MtcAssistedException(409, "MTC_VERIFICATION_CHANGED", "La verificación cambió. Actualiza el cuadro antes de volver a pulsar.");
                }
                double px = current.x + x, py = current.y + y;
                if (x < 0 || y < 0 || x >= verificationWidth || y >= verificationHeight
                        || verificationFrames.stream().noneMatch(b -> px >= b.x && py >= b.y && px < b.x + b.width && py < b.y + b.height)
                        || verificationActionBounds(dialog).stream().noneMatch(b -> px >= b.x && py >= b.y && px < b.x + b.width && py < b.y + b.height)) {
                    throw new MtcAssistedException(400, "MTC_VERIFICATION_CLICK_OUTSIDE", "Pulsa dentro del recuadro de verificación o en «Reintentar» del MTC. Los otros controles de la imagen no están habilitados.");
                }
                verificationBounds = null; // A captured view authorizes at most one explicit human pointer action.
                page.mouse().click(px, py);
                page.waitForTimeout(200);
                return readChallenge(250);
            } catch (PlaywrightException e) { throw portalFailure(e); }
        }

        private ChallengeView readChallenge(double timeoutMs) {
            if (imageChallenge != null) return imageChallenge;
            Locator dialog = page.getByRole(AriaRole.DIALOG);
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos((long) timeoutMs);
            while (true) {
                String imageState = (String) dialog.evaluate("""
                d => {
                  const imgs = [...(d?.querySelectorAll('img') || [])].filter(i => {
                    const rect=i.getBoundingClientRect();
                    return rect.width>0 && rect.height>0 && getComputedStyle(i).visibility !== 'hidden';
                  });
                  if (!imgs.length) return 'empty';
                  if (imgs.some(i => i.getAttribute('src') && i.complete && i.naturalWidth === 0)) return 'failed';
                  return imgs.every(i => i.complete && i.naturalWidth > 0) ? 'loaded' : 'loading';
                }
                """);
                if ("loaded".equals(imageState)) return captureImages(dialog);
                if ("failed".equals(imageState)) {
                    logFailure("image_load_failed");
                    String message = cloudflareImageChallenges > 0
                            ? "El portal del MTC exige una verificación adicional para mostrar las imágenes. La validación no se completó; avisa a administración o realiza la consulta en el portal oficial."
                            : "Una o más imágenes de la verificación del MTC no se pudieron descargar. Obtén un nuevo desafío; si continúa, avisa a administración para revisar la conexión del servidor.";
                    throw new MtcAssistedException(503, "MTC_CHALLENGE_LOAD_FAILED", message);
                }
                if (!verificationFrameBounds(dialog).isEmpty()) {
                    awaitingVerification = true;
                    step = "WAIT_PORTAL_VERIFICATION";
                    return captureVerification(dialog);
                }
                if (System.nanoTime() >= deadline) {
                    if (awaitingVerification) return captureVerification(dialog);
                    throw new TimeoutError("Challenge not ready");
                }
                page.waitForTimeout(100);
            }
        }

        private ChallengeView captureImages(Locator dialog) {
            question = dialog.innerText().replaceAll("(?m)^\\s*Cerrar\\s*$", "").trim();
            Locator images = dialog.locator("img:visible");
            if (images.count() < 2 || images.count() > 16 || question.isBlank()) {
                throw new MtcAssistedException(502, "MTC_CHALLENGE_CHANGED", "El formato del desafío MTC cambió. Vuelve a intentar la consulta.");
            }
            List<Option> options = new ArrayList<>();
            optionSources = new ArrayList<>();
            step = "CAPTURE_CHALLENGE";
            for (int i = 0; i < images.count(); i++) {
                optionSources.add(images.nth(i).getAttribute("src"));
                options.add(new Option(i, "data:image/png;base64," + Base64.getEncoder().encodeToString(images.nth(i).screenshot())));
            }
            awaitingVerification = false;
            verificationBounds = null;
            verificationFrames = List.of();
            imageChallenge = new ChallengeView(question, List.copyOf(options));
            return imageChallenge;
        }

        private ChallengeView captureVerification(Locator dialog) {
            byte[] png = dialog.screenshot(new Locator.ScreenshotOptions().setTimeout(3000));
            try {
                var image = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png));
                if (image == null || image.getWidth() > 1366 || image.getHeight() > 1000 || png.length > 1_000_000) {
                    throw new java.io.IOException("Unsupported dimensions");
                }
                verificationWidth = image.getWidth();
                verificationHeight = image.getHeight();
            } catch (java.io.IOException e) {
                throw new MtcAssistedException(502, "MTC_VERIFICATION_UNAVAILABLE", "No se pudo mostrar el cuadro de verificación del portal. Cierra esta consulta y vuelve a intentarlo.");
            }
            verificationBounds = dialog.boundingBox();
            verificationFrames = verificationActionBounds(dialog);
            return new ChallengeView("Completa la verificación del portal y espera a que aparezcan las imágenes del MTC.", List.of(),
                    new VerificationView("data:image/png;base64," + Base64.getEncoder().encodeToString(png),
                            verificationWidth, verificationHeight, !verificationFrames.isEmpty()));
        }

        private List<com.microsoft.playwright.options.BoundingBox> verificationFrameBounds(Locator dialog) {
            var bounds = dialog.boundingBox();
            if (bounds == null) return List.of();
            var result = new ArrayList<com.microsoft.playwright.options.BoundingBox>();
            for (Frame frame : page.frames()) {
                if (!"challenges.cloudflare.com".equals(safeHost(frame.url()))) continue;
                ElementHandle element = null;
                try {
                    element = frame.frameElement();
                    var box = element.boundingBox();
                    if (box != null && box.width > 0 && box.height > 0
                            && box.x >= bounds.x && box.y >= bounds.y
                            && box.x + box.width <= bounds.x + bounds.width + 1
                            && box.y + box.height <= bounds.y + bounds.height + 1) result.add(box);
                } catch (PlaywrightException ignored) { /* Frames can detach while the portal finishes verification. */ }
                finally { if (element != null) try { element.dispose(); } catch (PlaywrightException ignored) {} }
            }
            return List.copyOf(result);
        }

        private List<com.microsoft.playwright.options.BoundingBox> verificationActionBounds(Locator dialog) {
            var allowed = new ArrayList<>(verificationFrameBounds(dialog));
            // Only a human pointer may use the portal's explicit retry control. Never retry it automatically.
            Locator retry = dialog.locator("button").filter(new Locator.FilterOptions()
                    .setHasText(Pattern.compile("^\\s*Reintentar\\s*$")));
            if (retry.count() == 1 && retry.isVisible() && retry.isEnabled()) {
                var box = retry.boundingBox();
                var bounds = dialog.boundingBox();
                if (box != null && bounds != null && box.x >= bounds.x && box.y >= bounds.y
                        && box.x + box.width <= bounds.x + bounds.width + 1
                        && box.y + box.height <= bounds.y + bounds.height + 1) allowed.add(box);
            }
            return List.copyOf(allowed);
        }

        @Override public Observation submit(int imageIndex, boolean privacyAccepted) {
            try { return submitChoice(imageIndex, privacyAccepted); }
            catch (PlaywrightException e) { throw portalFailure(e); }
        }

        private Observation submitChoice(int imageIndex, boolean privacyAccepted) {
            step = "CHECK_CHALLENGE";
            if (!privacyAccepted) throw new MtcAssistedException(400, "MTC_PRIVACY_REQUIRED", "Debes aceptar expresamente la política del MTC.");
            Locator dialog = page.getByRole(AriaRole.DIALOG);
            Locator images = dialog.locator("img:visible");
            if (!dialog.isVisible() || imageIndex < 0 || imageIndex >= optionSources.size() || images.count() != optionSources.size()) {
                throw new MtcAssistedException(409, "MTC_CHALLENGE_CHANGED", "El desafío ya no está disponible. Genera una nueva consulta.");
            }
            for (int i = 0; i < images.count(); i++) {
                if (!Objects.equals(optionSources.get(i), images.nth(i).getAttribute("src"))) {
                    throw new MtcAssistedException(409, "MTC_CHALLENGE_CHANGED", "Las imágenes del desafío cambiaron. Genera una nueva consulta.");
                }
            }
            // This index comes only from the person's explicit selection; no image classification or token injection.
            step = "SEND_CHOICE";
            images.nth(imageIndex).click();
            step = "CONFIRM_CHOICE";
            Locator robot = page.getByRole(AriaRole.CHECKBOX, new Page.GetByRoleOptions().setName(ROBOT));
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < deadline && !robot.isChecked()) page.waitForTimeout(150);
            if (!robot.isChecked()) throw new MtcAssistedException(422, "MTC_CAPTCHA_INVALIDO", "El MTC no aceptó la imagen elegida. Genera un nuevo desafío.");
            step = "ACCEPT_PRIVACY";
            Locator privacy = page.getByRole(AriaRole.CHECKBOX, new Page.GetByRoleOptions().setName("Si, acepto").setExact(true));
            // Angular Material clips the native input to 1px. Click its visible label instead.
            if (!privacy.isChecked()) page.getByText("Si, acepto", new Page.GetByTextOptions().setExact(true)).click();
            long privacyDeadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            while (System.nanoTime() < privacyDeadline && !privacy.isChecked()) page.waitForTimeout(100);
            if (!privacy.isChecked()) throw new MtcAssistedException(502, "MTC_PRIVACY_NOT_CONFIRMED",
                    "El MTC no confirmó la aceptación de su política. Inicia otra consulta.");
            step = "SEARCH";
            page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName(Pattern.compile("Buscar\\s*$"))).click();
            step = "WAIT_RESULT";
            page.getByText("Datos del conductor", new Page.GetByTextOptions().setExact(true)).waitFor();
            step = "READ_LICENSES";
            selectTab("Licencias");
            Map<String, String> identity = fields(page.locator("body"));
            List<Map<String, String>> licenses = licenseCards();
            String pointsText = null;
            List<String> warnings = new ArrayList<>();
            try {
                step = "READ_POINTS";
                selectTab("Puntos");
                // Wait for a real numeric total; a tab label alone does not mean its data finished loading.
                page.waitForFunction("() => /Puntos\\s+acumulados\\s*(?:(?:info(?:_outline)?|help_outline|bubble_chart)\\s*)*\\d{1,4}\\s+puntos?/iu.test(document.body.innerText)", null,
                        new Page.WaitForFunctionOptions().setTimeout(10000));
                pointsText = page.locator("body").innerText();
            } catch (PlaywrightException e) {
                warnings.add("No se pudo obtener el total de puntos. El resultado queda incompleto.");
            }
            return new Observation(identity, licenses, pointsText, List.copyOf(warnings));
        }

        private MtcAssistedException portalFailure(PlaywrightException error) {
            String detail = Objects.toString(error.getMessage(), "");
            String reason = error instanceof TimeoutError ? "timeout"
                    : detail.contains("strict mode violation") ? "ambiguous_control"
                    : detail.contains("did not change its state") ? "checkbox_state"
                    : detail.contains("net::") ? "network" : "browser_error";
            // Playwright exception messages can contain document numbers and page content.
            // Keep diagnostics limited to fixed step names and failure categories.
            logFailure(reason);
            if (Set.of("OPEN_PORTAL", "ENTER_DOCUMENT", "CLICK_CHALLENGE", "WAIT_CHALLENGE_DIALOG",
                    "WAIT_CHALLENGE_IMAGES", "CAPTURE_CHALLENGE").contains(step)
                    && Set.of("timeout", "network").contains(reason)) {
                String message = switch (step) {
                    case "WAIT_CHALLENGE_IMAGES" -> "El MTC abrió la verificación, pero sus imágenes no terminaron de cargar. Intenta obtener un nuevo desafío; si continúa, avisa a administración para revisar la conexión del servidor.";
                    case "WAIT_CHALLENGE_DIALOG" -> "El portal del MTC no mostró el cuadro de verificación. Intenta obtener un nuevo desafío; si continúa, avisa a administración.";
                    case "CLICK_CHALLENGE" -> "No se pudo abrir la verificación visual del MTC. Intenta obtener un nuevo desafío; si continúa, avisa a administración.";
                    default -> "El MTC no terminó de cargar el desafío visual. Intenta otra vez en unos momentos.";
                };
                return new MtcAssistedException(503, "MTC_CHALLENGE_LOAD_FAILED", message);
            }
            String message = switch (Objects.toString(step, "")) {
                case "WAIT_PORTAL_VERIFICATION" -> "No se pudo actualizar la verificación previa del portal. La consulta no quedó confirmada. Cierra esta consulta e inicia otra.";
                case "OPEN_PORTAL" -> "No se pudo abrir el portal del MTC. Revisa la conexión y vuelve a intentar.";
                case "ENTER_DOCUMENT" -> "No se pudo introducir el documento en el portal del MTC. Inicia otra consulta.";
                case "CLICK_CHALLENGE", "WAIT_CHALLENGE_DIALOG", "WAIT_CHALLENGE_IMAGES", "CAPTURE_CHALLENGE" -> "No se pudo obtener el desafío visual del MTC. Inicia otra consulta.";
                case "CHECK_CHALLENGE", "SEND_CHOICE", "CONFIRM_CHOICE" -> "No se pudo confirmar la imagen elegida en el MTC. Genera un nuevo desafío.";
                case "ACCEPT_PRIVACY" -> "No se pudo registrar tu aceptación de la política en el portal del MTC. Inicia otra consulta.";
                case "SEARCH", "WAIT_RESULT" -> "El MTC no mostró el resultado de la consulta. Inicia otra consulta.";
                default -> "No se pudieron leer las licencias del resultado del MTC. Inicia otra consulta.";
            };
            return new MtcAssistedException(502, "MTC_" + step + "_FAILED", message);
        }

        private void logFailure(String reason) {
            log.warn("MTC assisted browser failed: step={}, reason={}, proxyUsed={}, deniedResponses={}, forbiddenResponses={}, lastForbiddenHost={}, lastForbiddenType={}, cloudflareImageChallenges={}, serverErrors={}, failedRequests={}, lastFailureHost={}, networkFailure={}, networkType={}, turnstileErrorCode={}",
                    step, reason, proxyUsed, deniedResponses, forbiddenResponses, lastForbiddenHost, lastForbiddenType,
                    cloudflareImageChallenges, serverErrors, failedRequests, lastFailureHost, lastNetworkFailure, lastNetworkType, lastTurnstileError);
        }

        private void recordTurnstileError(String message) {
            // Observe only a published numeric error; never replace callbacks or log browser console content.
            var match = TURNSTILE_ERROR.matcher(Objects.toString(message, ""));
            if (match.find() && !match.group(1).equals(lastTurnstileError)) {
                lastTurnstileError = match.group(1);
                log.warn("MTC portal verification error: code={}, proxyUsed={}", lastTurnstileError, proxyUsed);
            }
        }

        private static String resourceType(String value) {
            return value != null && Set.of("document", "stylesheet", "image", "media", "font", "script", "texttrack",
                    "xhr", "fetch", "eventsource", "websocket", "manifest", "other").contains(value) ? value : "other";
        }

        private static String safeHost(String url) {
            try {
                String host = java.net.URI.create(url).getHost();
                return host != null && host.matches("[A-Za-z0-9.-]{1,253}") ? host : "unavailable";
            } catch (IllegalArgumentException ignored) { return "unavailable"; }
        }

        private static String networkFailureCategory(String failure) {
            String value = Objects.toString(failure, "");
            for (String category : List.of("ERR_PROXY_CONNECTION_FAILED", "ERR_SOCKS_CONNECTION_FAILED",
                    "ERR_TUNNEL_CONNECTION_FAILED", "ERR_NAME_NOT_RESOLVED", "ERR_CONNECTION_RESET",
                    "ERR_CONNECTION_TIMED_OUT", "ERR_CERT_AUTHORITY_INVALID", "ERR_ABORTED")) {
                if (value.contains(category)) return category;
            }
            return "request_failed";
        }

        private void selectTab(String name) {
            // Names are our own fixed "Licencias" / "Puntos" constants. Java \Q quoting is not a JS RegExp feature.
            page.getByRole(AriaRole.TAB, new Page.GetByRoleOptions().setName(Pattern.compile(name + "\\s*$"))).click();
        }
        @SuppressWarnings("unchecked") private List<Map<String, String>> licenseCards() {
            // The current portal uses plain divs for license cards. Find each card by its labeled field,
            // keeping separate records instead of overwriting values when multiple licenses are present.
            String script = "root => { const read = (" + FIELDS_SCRIPT + ");" + """
              const norm = s => (s || '').normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/[^a-z0-9]/gi,'').toUpperCase();
              const isNumber = f => ['NUMERODELICENCIA','NRODELICENCIA'].includes(norm(f.querySelector('mat-label,.mat-form-field-label,label')?.textContent));
              const numbers = [...root.querySelectorAll('mat-form-field,.mat-form-field')].filter(isNumber);
              const cards = [];
              for (const field of numbers) {
                let node = field.parentElement;
                while (node) {
                  const count = [...node.querySelectorAll('mat-form-field,.mat-form-field')].filter(isNumber).length;
                  if (count > 1) break;
                  if (count === 1 && /Licencia\\s*:/iu.test(node.innerText)) {
                    cards.push({...read(node), __text: node.innerText});
                    break;
                  }
                  node = node.parentElement;
                }
              }
              return cards;
            }
            """;
            return (List<Map<String, String>>) page.locator("body").evaluate(script);
        }
        @SuppressWarnings("unchecked") private Map<String, String> fields(Locator root) {
            return new LinkedHashMap<>((Map<String, String>) root.evaluate(FIELDS_SCRIPT));
        }
        private static String documentLabel(String type) {
            return switch (type) {
                case "CE" -> "CARNÉ DE EXTRANJERÍA";
                case "CS" -> "CARNÉ DE SOLICITANTE DE REFUGIO";
                case "PAS" -> "PASAPORTE";
                case "TI" -> "TARJETA DE IDENTIDAD";
                case "CPP" -> "PTP/CPP";
                default -> throw new MtcAssistedException(400, "MTC_DOCUMENT_TYPE", "Tipo de documento no admitido por la consulta del MTC.");
            };
        }
        @Override public void close() {
            try { if (browser != null) browser.close(); } catch (RuntimeException ignored) {}
            try { if (playwright != null) playwright.close(); } catch (RuntimeException ignored) {}
        }
    }
}

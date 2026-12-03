import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import com.paulfernandosr.possystembackend.driverlicense.assisted.*;
import com.paulfernandosr.possystembackend.driverlicense.infrastructure.config.MtcLicenseProperties;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.*;

/**
 * Standalone read-only MTC diagnosis. Uses the installed ERP's factory and Playwright,
 * opens only a challenge with synthetic document 00000000, and never answers or searches.
 * No Spring context, database, credentials, page HTML or personal data.
 * Optional screenshots contain only the synthetic-document dialog, never the full page.
 */
public final class ImbasacMtcProbe {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String READY = """
        d => {
          if (!d?.isConnected) return 'detached';
          const imgs = [...d.querySelectorAll('img')];
          if (!imgs.length) return false;
          if (imgs.some(i => i.getAttribute('src') && i.complete && i.naturalWidth === 0)) return 'failed';
          return imgs.every(i => i.complete && i.naturalWidth > 0) ? 'loaded' : false;
        }
        """;
    private static final String STATE = """
        () => {
          const state = d => {
            const rect = d.getBoundingClientRect();
            const imgs = [...d.querySelectorAll('img')];
            return { connected:d.isConnected, visible:!!(rect.width && rect.height && getComputedStyle(d).visibility !== 'hidden'),
              width:Math.round(rect.width),height:Math.round(rect.height),images:imgs.map(i => {
                const src=i.getAttribute('src')||'';
                const match=src.match(/(?:^|\\/)assets\\/captcha\\/(\\d+\\.png)(?:\\?|$)/);
                return {asset:match ? match[1] : src.startsWith('data:') ? 'inline' : src.startsWith('blob:') ? 'blob' : src ? 'other' : 'empty',
                  complete:i.complete,naturalWidth:i.naturalWidth,naturalHeight:i.naturalHeight,loading:i.loading};
              })};
          };
          return {visibility:document.visibilityState,dialogs:[...document.querySelectorAll('[role="dialog"]')].map(state),
            iframeCount:document.querySelectorAll('iframe').length};
        }
        """;

    public static void main(String[] args) throws Exception {
        var assisted = new MtcAssistedProperties();
        var network = new MtcLicenseProperties();
        network.setTimeoutMs(30000);
        network.setProxyEnabled(true);
        network.setProxyServer("socks5://127.0.0.1:1080");
        // Local fixture support for verification only. Production always uses the official URL.
        if (args.length != 0) {
            URI fixture = URI.create(args[0]);
            if (!"http".equals(fixture.getScheme()) || !"127.0.0.1".equals(fixture.getHost()))
                throw new IllegalArgumentException("Only a loopback fixture is accepted as an argument.");
            assisted.setSearchUrl(fixture.toString());
            network.setProxyEnabled(false);
            network.setTimeoutMs(1500);
        }
        System.out.println("MTC_PROBE_VERSION=20261128-3");
        System.out.println("PROXY=" + (network.isProxyEnabled() ? "SOCKS_LOCAL_1080" : "FIXTURE"));
        System.out.println("NO_LICENSE_SEARCH_NO_CAPTCHA_ANSWER");
        try (var session = new MtcAssistedBrowserFactory(assisted, network).create()) {
            long started = System.nanoTime();
            boolean initialLoadFailed = false;
            Page page = (Page) field(session,"page");
            List<String> observations = new ArrayList<>();
            page.onRequestFailed(request -> {
                if (observations.size()<100) observations.add("NETWORK_FAILURE host=" + host(request.url())
                    + " type=" + type(request.resourceType()) + " category=" + failure(request.failure()));
            });
            page.onResponse(response -> {
                if (observations.size()>=100) return;
                if (response.status()>=400 || "image".equals(response.request().resourceType())) {
                    boolean challenged = "challenge".equalsIgnoreCase(response.headers().get("cf-mitigated"));
                    observations.add("HTTP host=" + host(response.url()) + " type=" + type(response.request().resourceType())
                        + " status=" + response.status() + " cloudflareChallenge=" + challenged);
                }
            });
            try {
                var challenge = session.open("DNI","00000000");
                System.out.println("CHALLENGE_OK options=" + challenge.options().size());
            } catch (MtcAssistedException error) {
                initialLoadFailed = true;
                System.out.println("CHALLENGE_ERROR code=" + error.code() + " status=" + error.status()
                    + " stage=" + field(session,"step"));
            } catch (PlaywrightException error) {
                System.out.println("BROWSER_ERROR type=" + error.getClass().getSimpleName());
            }
            if (!page.isClosed()) {
                captureDialog(page,"mtc-cuadro-inicial.png");
                System.out.println("DOM_STATE=" + JSON.writeValueAsString(page.evaluate(STATE)));
                Locator dialog = page.getByRole(AriaRole.DIALOG);
                System.out.println("VISIBLE_DIALOGS=" + dialog.count());
                if (dialog.count()==1) {
                    System.out.println("DIALOG_SUMMARY=" + JSON.writeValueAsString(dialog.evaluate("""
                        d => {
                          const redact = s => (s || '').replace(/https?:\\/\\/\\S+/g,'[url]')
                            .replace(/[0-9]{6,}/g,'[dato]').replace(/[A-Za-z0-9_-]{18,}/g,'[identificador]').slice(0,500);
                          return {text:redact(d.innerText),tags:[...new Set([...d.querySelectorAll('*')].map(e=>e.tagName.toLowerCase()))],
                            shadowRootCount:[...d.querySelectorAll('*')].filter(e=>e.shadowRoot).length};
                        }
                        """)));
                    System.out.println("PIERCED_IMAGES=" + dialog.locator("img").count());
                    System.out.println("PIERCED_IFRAMES=" + dialog.locator("iframe").count());
                    System.out.println("DIRECT_READINESS=" + JSON.writeValueAsString(dialog.evaluate(READY)));
                    polling(page, dialog, "RAF", null);
                    polling(page, dialog, "INTERVAL_200MS", 200.0);
                }
                if (initialLoadFailed && "WAIT_CHALLENGE_IMAGES".equals(field(session,"step"))) {
                    // Observe the same browser without retrying, clicking, answering or changing its settings.
                    observeSameSession(page, started, args.length == 0 ? 40000 : 6000);
                    captureDialog(page,"mtc-cuadro-final.png");
                }
            }
            for (Frame frame : page.frames()) {
                String frameHost = host(frame.url());
                System.out.println("FRAME host=" + frameHost);
                if ("challenges.cloudflare.com".equals(frameHost)) {
                    try {
                        String text = frame.locator("body").innerText(new Locator.InnerTextOptions().setTimeout(1500));
                        String redacted = text.replaceAll("https?://\\S+", "[url]").replaceAll("[0-9]{6,}", "[dato]")
                                .replaceAll("[A-Za-z0-9_-]{18,}", "[identificador]");
                        System.out.println("FRAME_TEXT=" + JSON.writeValueAsString(redacted.substring(0,Math.min(redacted.length(),300))));
                    } catch (RuntimeException ignored) { System.out.println("FRAME_TEXT=unavailable"); }
                }
            }
            observations.forEach(System.out::println);
        } catch (RuntimeException error) {
            // Raw messages can contain URLs or sensitive data; report only a controlled class name.
            System.out.println("PROBE_STOPPED type=" + error.getClass().getSimpleName());
        }
        System.out.println("MTC_PROBE_FINISHED");
    }
    private static void observeSameSession(Page page,long started,long extraMs) throws Exception {
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(extraMs);
        System.out.println("OBSERVE_SAME_SESSION extraSeconds="+(extraMs/1000));
        long nextReport=0;
        while (!page.isClosed()) {
            Object state=page.evaluate("""
                () => {
                  const dialogs=[...document.querySelectorAll('[role="dialog"]')].filter(d=> {
                    const r=d.getBoundingClientRect();
                    return r.width && r.height && getComputedStyle(d).visibility !== 'hidden';
                  });
                  const imgs=dialogs.length===1 ? [...dialogs[0].querySelectorAll('img')] : [];
                  const loaded=imgs.filter(i=>i.complete && i.naturalWidth>0).length;
                  return {visibleDialogs:dialogs.length,images:imgs.length,loadedImages:loaded,
                    ready:dialogs.length===1 && imgs.length>=2 && imgs.length<=16 && loaded===imgs.length};
                }
                """);
            var observation=JSON.valueToTree(state);
            long elapsed=java.util.concurrent.TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()-started);
            if (elapsed>=nextReport || observation.path("ready").asBoolean()) {
                System.out.println("OBSERVATION elapsedSeconds="+elapsed+" state="+JSON.writeValueAsString(state));
                nextReport=elapsed+10;
            }
            if (observation.path("ready").asBoolean()) {
                System.out.println("LATE_IMAGES_READY elapsedSeconds="+elapsed);
                return;
            }
            if (System.nanoTime()>=deadline) break;
            page.waitForTimeout(500);
        }
        System.out.println("LATE_IMAGES_NOT_READY");
    }
    private static void captureDialog(Page page,String filename) {
        String directory=System.getProperty("mtc.probe.output-dir","");
        if (directory.isBlank()) return;
        try {
            var target=java.nio.file.Path.of(directory).toRealPath();
            if (!java.nio.file.Files.isDirectory(target)) throw new IllegalArgumentException();
            Locator dialog=page.getByRole(AriaRole.DIALOG);
            if (dialog.count()!=1 || !dialog.isVisible()) {
                System.out.println("DIALOG_CAPTURE_UNAVAILABLE file="+filename);
                return;
            }
            byte[] png=dialog.screenshot(new Locator.ScreenshotOptions().setTimeout(3000));
            java.nio.file.Files.write(target.resolve(filename),png,java.nio.file.StandardOpenOption.CREATE_NEW);
            System.out.println("DIALOG_CAPTURE_OK file="+filename);
        } catch (Exception ignored) {
            System.out.println("DIALOG_CAPTURE_UNAVAILABLE file="+filename);
        }
    }
    private static Object field(Object object,String name) throws Exception {
        var field=object.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(object);
    }
    private static void polling(Page page,Locator dialog,String label,Double interval) {
        var options = new Page.WaitForFunctionOptions().setTimeout(2000);
        if (interval!=null) options.setPollingInterval(interval);
        ElementHandle handle = null;
        JSHandle value = null;
        try {
            handle = dialog.elementHandle();
            value = page.waitForFunction(READY,handle,options);
            System.out.println("POLL_"+label+"="+value.jsonValue());
        } catch (TimeoutError error) {
            System.out.println("POLL_"+label+"=timeout");
        } catch (PlaywrightException error) {
            System.out.println("POLL_"+label+"=browser_error");
        } finally {
            try { if(value!=null)value.dispose(); } catch(PlaywrightException ignored) {}
            try { if(handle!=null)handle.dispose(); } catch(PlaywrightException ignored) {}
        }
    }
    private static String host(String url) {
        try {String host=URI.create(url).getHost();return host!=null&&host.matches("[A-Za-z0-9.-]{1,253}")?host:"other";}
        catch(IllegalArgumentException e){return "other";}
    }
    private static String type(String value) {
        return value!=null&&Set.of("document","stylesheet","image","media","font","script","texttrack",
            "xhr","fetch","eventsource","websocket","manifest","other").contains(value)?value:"other";
    }
    private static String failure(String value) {
        for(String known:List.of("ERR_SOCKS_CONNECTION_FAILED","ERR_PROXY_CONNECTION_FAILED","ERR_NAME_NOT_RESOLVED",
            "ERR_CONNECTION_RESET","ERR_CONNECTION_TIMED_OUT","ERR_ABORTED"))
            if(Objects.toString(value,"").contains(known))return known;
        return "other";
    }
}

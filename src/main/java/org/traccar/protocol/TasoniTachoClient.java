package org.traccar.protocol;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Client of the card reader server, port of the TachoServer TachoClient. */
public class TasoniTachoClient implements TasoniTachoDownload.CardReader {

    private static final Logger LOGGER = LoggerFactory.getLogger(TasoniTachoClient.class);

    /** The .NET HttpClient default. */
    private static final Duration TIMEOUT = Duration.ofSeconds(100);

    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    private final String url;

    /** The base address, ending with "/". */
    public TasoniTachoClient(String url) {
        this.url = url.endsWith("/") ? url : url + "/";
    }

    public static class ReaderInfo {
        private String name;
        private boolean hasCard;
        private String icc;
        private String error;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public boolean getHasCard() {
            return hasCard;
        }

        public void setHasCard(boolean hasCard) {
            this.hasCard = hasCard;
        }

        public String getIcc() {
            return icc;
        }

        public void setIcc(String icc) {
            this.icc = icc;
        }

        public String getError() {
            return error;
        }

        public void setError(String error) {
            this.error = error;
        }
    }

    /**
     * GET, as HttpClient.GetAsync + EnsureSuccessStatusCode. The query is not encoded, as in the C# (the icc is
     * base64): only the characters not allowed in an address are escaped, as .NET does.
     */
    private String get(String path, String query) throws IOException, InterruptedException, URISyntaxException {
        URI base = URI.create(url);
        URI uri = new URI(base.getScheme(), base.getAuthority(), base.getPath() + path, query, null);
        HttpRequest request = HttpRequest.newBuilder(uri).timeout(TIMEOUT).GET().build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() > 299) {
            throw new IOException("Response status code does not indicate success: " + response.statusCode()
                    + " (" + reason(response.statusCode()) + ").");
        }
        return response.body();
    }

    /** The reason phrases .NET writes in the error. */
    private static String reason(int code) {
        switch (code) {
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 409:
                return "Conflict";
            case 500:
                return "Internal Server Error";
            case 502:
                return "Bad Gateway";
            case 503:
                return "Service Unavailable";
            case 504:
                return "Gateway Timeout";
            default:
                return "";
        }
    }

    public boolean healthCheck() {
        try {
            get("", null);
            return true;
        } catch (Exception e) {
            LOGGER.error("HealthCheck failed. error:{}", e.getMessage());
            return false;
        }
    }

    @Override
    public String lock(String icc) throws Exception {
        try {
            String result = get("lock", "icc=" + icc);
            LOGGER.info("[{}] Lock icc:{} -> ok", result, icc);
            return result;
        } catch (Exception e) {
            LOGGER.error("Lock failed icc:{}. error:{}", icc, e.getMessage());
            throw e;
        }
    }

    @Override
    public byte[] getAtr(String sessionId) throws Exception {
        try {
            String bytes = get("getatr", "sessionid=" + sessionId);
            LOGGER.info("[{}] GetAtr -> {}", sessionId, bytes);
            return TasoniTachoMessage.fromHex(bytes);
        } catch (Exception e) {
            LOGGER.error("[{}] GetAtr failed. error:{}", sessionId, e.getMessage());
            throw e;
        }
    }

    @Override
    public byte[] apdu(String sessionId, byte[] apdu) throws Exception {
        String apduString = TasoniTachoMessage.hex(apdu);
        try {
            String bytes = get("apdu", "sessionid=" + sessionId + "&apdu=" + apduString);
            LOGGER.info("[{}] Apdu {} -> {}", sessionId, apduString, bytes);
            return TasoniTachoMessage.fromHex(bytes);
        } catch (Exception e) {
            LOGGER.error("[{}] Apdu failed apdu:{}. error:{}", sessionId, apduString, e.getMessage());
            throw e;
        }
    }

    @Override
    public void unlock(String sessionId) throws Exception {
        try {
            get("unlock", "sessionid=" + sessionId);
            LOGGER.info("[{}] Unlock -> ok", sessionId);
        } catch (Exception e) {
            LOGGER.error("[{}] Unlock failed. error:{}", sessionId, e.getMessage());
            throw e;
        }
    }

    public ReaderInfo[] readers() throws Exception {
        try {
            ReaderInfo[] readers = MAPPER.readValue(get("readers", null), ReaderInfo[].class);
            return readers != null ? readers : new ReaderInfo[0];
        } catch (Exception e) {
            LOGGER.error("Readers failed. error:{}", e.getMessage());
            throw e;
        }
    }

}

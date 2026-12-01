package com.beta.loyalty.service.receipt.fiscal;

import com.beta.loyalty.exception.ExternalServiceException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;

/**
 * Fetches a fiscal receipt from the Tax Administration's public verification service - the
 * page the receipt's QR code links to. Asked for JSON (Accept header) it returns the receipt
 * data in structured form, so there is no HTML to scrape.
 *
 * Only the vl parameter of the scanned link is used; the request URL is always rebuilt
 * against the fixed SUF host, so a crafted "QR code" can't make the backend call anything else.
 */
@Slf4j
@Service
public class SufFiscalReceiptClient {

    static final String SUF_HOST = "suf.purs.gov.rs";
    private static final String VERIFY_URL = "https://" + SUF_HOST + "/v/?vl=";

    private final RestClient restClient;

    @Autowired
    public SufFiscalReceiptClient(RestClient.Builder builder) {
        this(builder.requestFactory(requestFactory()).build());
    }

    // Test seam: lets tests bind a mock server to the client.
    SufFiscalReceiptClient(RestClient restClient) {
        this.restClient = restClient;
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(10));
        return factory;
    }

    /** True if the scanned text is a SUF verification link (as opposed to anything else). */
    public static boolean isSufLink(String scanned) {
        return extractVl(scanned) != null;
    }

    /**
     * @throws IllegalArgumentException  not a SUF link, or SUF doesn't know the receipt (400)
     * @throws ExternalServiceException  SUF is unreachable or answered something unusable (502)
     */
    public FiscalReceipt fetch(String scannedLink) {
        String vl = extractVl(scannedLink);
        if (vl == null) {
            throw new IllegalArgumentException("Not a fiscal receipt QR code");
        }

        SufResponse resp;
        try {
            resp = restClient.get()
                    .uri(URI.create(VERIFY_URL + vl))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(SufResponse.class);
        } catch (RestClientResponseException e) {
            if (e.getStatusCode().is4xxClientError()) {
                throw new IllegalArgumentException("Receipt not recognized by the Tax Administration");
            }
            log.warn("SUF receipt verification failed: HTTP {}", e.getStatusCode().value());
            throw new ExternalServiceException("Receipt verification service is unavailable, try again later");
        } catch (Exception e) {
            log.warn("SUF receipt verification failed: {}", e.getMessage());
            throw new ExternalServiceException("Receipt verification service is unavailable, try again later");
        }

        if (resp == null || resp.invoiceRequest() == null || resp.invoiceResult() == null) {
            log.warn("SUF receipt verification returned an unexpected body");
            throw new ExternalServiceException("Receipt verification service returned an unexpected response");
        }
        return toFiscalReceipt(resp);
    }

    // Returns the (still percent-encoded) vl value, or null if this is not a SUF verification link.
    static String extractVl(String scanned) {
        if (scanned == null || scanned.isBlank()) return null;
        URI uri;
        try {
            uri = new URI(scanned.trim());
        } catch (URISyntaxException e) {
            return null;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !scheme.equals("http")) return null;
        if (uri.getHost() == null || !uri.getHost().equalsIgnoreCase(SUF_HOST)) return null;
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        if (!path.equals("/v") && !path.equals("/v/")) return null;
        String query = uri.getRawQuery();
        if (query == null) return null;
        for (String param : query.split("&")) {
            if (param.startsWith("vl=") && param.length() > 3) {
                String vl = param.substring(3);
                // base64 + percent-encoding only; anything else is not a genuine SUF code
                return vl.matches("[A-Za-z0-9%+/=_-]+") ? vl : null;
            }
        }
        return null;
    }

    private static FiscalReceipt toFiscalReceipt(SufResponse resp) {
        var req = resp.invoiceRequest();
        var res = resp.invoiceResult();
        List<FiscalReceipt.Item> items = req.items() == null ? List.of() : req.items().stream()
                .map(i -> new FiscalReceipt.Item(i.name(), i.quantity(), i.unitPrice(), i.totalPrice(), i.gtin()))
                .toList();
        return new FiscalReceipt(
                Boolean.TRUE.equals(resp.isValid()),
                trim(req.taxId()),
                trim(req.businessName()),
                trim(req.locationName()),
                trim(req.address()),
                trim(req.city()),
                trim(res.invoiceNumber()),
                res.sdcTime(),
                res.totalAmount(),
                req.invoiceType() == null ? -1 : req.invoiceType(),
                req.transactionType() == null ? -1 : req.transactionType(),
                items
        );
    }

    private static String trim(String s) {
        return s == null ? null : s.trim();
    }

    // Minimal shape of the SUF JSON response - only the fields we need.
    record SufResponse(InvoiceRequest invoiceRequest, InvoiceResult invoiceResult, Boolean isValid) {}

    record InvoiceRequest(String taxId, String businessName, String locationName, String address, String city,
                          Integer invoiceType, Integer transactionType, List<Item> items) {}

    record InvoiceResult(BigDecimal totalAmount, String invoiceNumber, OffsetDateTime sdcTime) {}

    record Item(String name, BigDecimal quantity, BigDecimal unitPrice, BigDecimal totalPrice, String gtin) {}
}

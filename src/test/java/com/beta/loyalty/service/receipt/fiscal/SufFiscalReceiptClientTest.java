package com.beta.loyalty.service.receipt.fiscal;

import com.beta.loyalty.exception.ExternalServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Runs against a recorded SUF response (src/test/resources/fiscal/suf-receipt.json, a real
 * receipt) instead of the live service.
 */
class SufFiscalReceiptClientTest {

    private static final String LINK = "https://suf.purs.gov.rs/v/?vl=AzNYN1ZON1gy%2BInfo%2FlqrY%3D";

    private MockRestServiceServer server;
    private SufFiscalReceiptClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new SufFiscalReceiptClient(builder.build());
    }

    private static String fixture() throws IOException {
        try (InputStream in = SufFiscalReceiptClientTest.class.getResourceAsStream("/fiscal/suf-receipt.json")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void fetch_asksSufForJson_andMapsTheReceipt() throws IOException {
        server.expect(requestTo(LINK))
                .andExpect(header("Accept", MediaType.APPLICATION_JSON_VALUE))
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));

        FiscalReceipt r = client.fetch(LINK);

        server.verify();
        assertThat(r.valid()).isTrue();
        assertThat(r.isNormalSale()).isTrue();
        assertThat(r.pib()).isEqualTo("103915893");
        assertThat(r.businessName()).isEqualTo("MOJ KIOSK DOO BEOGRAD");
        assertThat(r.locationName()).isEqualTo("1289007-BG287");
        assertThat(r.invoiceNumber()).isEqualTo("3X7VN7X2-3X7VN7X2-2485");
        assertThat(r.issuedAt()).isEqualTo(OffsetDateTime.parse("2026-12-01T11:01:38Z"));
        assertThat(r.totalAmount()).isEqualByComparingTo("110");
        assertThat(r.items()).singleElement().satisfies(item -> {
            assertThat(item.name()).startsWith("SOK COCA COLA");
            assertThat(item.quantity()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(item.gtin()).isEqualTo("5000112609455");
        });
    }

    @Test
    void fetch_rebuildsTheUrlFromVlOnly() throws IOException {
        // Extra parameters / different scheme in the scanned text never reach the outbound request.
        server.expect(requestTo("https://suf.purs.gov.rs/v/?vl=ABC%2B1%3D"))
                .andRespond(withSuccess(fixture(), MediaType.APPLICATION_JSON));

        client.fetch("  http://SUF.purs.gov.rs/v/?foo=bar&vl=ABC%2B1%3D  ");

        server.verify();
    }

    @Test
    void fetch_unknownReceipt_isABadRequest() {
        server.expect(requestTo(LINK)).andRespond(withStatus(HttpStatus.BAD_REQUEST));

        assertThatThrownBy(() -> client.fetch(LINK))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not recognized");
    }

    @Test
    void fetch_sufDown_isAnExternalServiceError() {
        server.expect(requestTo(LINK)).andRespond(withServerError());

        assertThatThrownBy(() -> client.fetch(LINK)).isInstanceOf(ExternalServiceException.class);
    }

    @Test
    void fetch_unexpectedBody_isAnExternalServiceError() {
        server.expect(requestTo(LINK)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.fetch(LINK)).isInstanceOf(ExternalServiceException.class);
    }

    @Test
    void onlyGenuineSufLinksAreAccepted() {
        assertThat(SufFiscalReceiptClient.isSufLink(LINK)).isTrue();
        assertThat(SufFiscalReceiptClient.isSufLink("https://suf.purs.gov.rs/v?vl=ABC")).isTrue();

        assertThat(SufFiscalReceiptClient.isSufLink(null)).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("not a url")).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("https://suf.purs.gov.rs.evil.com/v/?vl=ABC")).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("https://evil.com/v/?vl=ABC&x=suf.purs.gov.rs")).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("https://suf.purs.gov.rs/other/?vl=ABC")).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("https://suf.purs.gov.rs/v/")).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("https://suf.purs.gov.rs/v/?vl=ABC%26next%3D")).isTrue();
        assertThat(SufFiscalReceiptClient.isSufLink("https://suf.purs.gov.rs/v/?vl=<script>")).isFalse();
        assertThat(SufFiscalReceiptClient.isSufLink("ftp://suf.purs.gov.rs/v/?vl=ABC")).isFalse();

        assertThatThrownBy(() -> client.fetch("https://evil.com/v/?vl=ABC"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

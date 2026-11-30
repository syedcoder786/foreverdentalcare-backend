package com.clinic.payment;

import com.clinic.entity.PaymentSettings;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/** Minimal Razorpay REST client (orders, refunds, credential check) and signature checks. Amounts are in paise. */
@Slf4j
@Component
public class RazorpayClient {

    private final RestClient restClient;

    public RazorpayClient() {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(10));
        requestFactory.setReadTimeout(Duration.ofSeconds(15));
        this.restClient = RestClient.builder()
                .baseUrl("https://api.razorpay.com/v1")
                .requestFactory(requestFactory)
                .build();
    }

    /** Razorpay rejected the request or could not be reached. The message is safe to show to admins. */
    public static class RazorpayException extends RuntimeException {
        public RazorpayException(String message) {
            super(message);
        }
    }

    /** Creates an order and returns its id (order_...). */
    public String createOrder(PaymentSettings s, long amountPaise, String receipt, Map<String, String> notes) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("amount", amountPaise);
        body.put("currency", "INR");
        body.put("receipt", receipt);
        body.put("notes", notes);
        JsonNode response = call(() -> restClient.post().uri("/orders")
                .header(HttpHeaders.AUTHORIZATION, basicAuth(s))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(JsonNode.class));
        String id = response == null ? null : response.path("id").asText(null);
        if (id == null) {
            throw new RazorpayException("Razorpay did not return an order id");
        }
        return id;
    }

    /** Refunds a captured payment in full. */
    public void refund(PaymentSettings s, String paymentId, long amountPaise) {
        call(() -> restClient.post().uri("/payments/{id}/refund", paymentId)
                .header(HttpHeaders.AUTHORIZATION, basicAuth(s))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amountPaise))
                .retrieve()
                .body(JsonNode.class));
    }

    /**
     * Checks the keys by creating a Rs 1 order, the same call booking makes. Listing orders is not enough: it succeeds
     * for live accounts that can't take payments yet (activation / KYC pending). An order is never charged by itself;
     * unpaid it simply expires.
     */
    public void checkCredentials(PaymentSettings s) {
        createOrder(s, 100, "key_check", Map.of("purpose", "credential check"));
    }

    /** Checkout handler signature: HMAC-SHA256(order_id + "|" + payment_id, key_secret), hex. */
    public static boolean validPaymentSignature(String orderId, String paymentId, String signature, String keySecret) {
        return matches(hmacHex(orderId + "|" + paymentId, keySecret), signature);
    }

    /** Webhook signature (X-Razorpay-Signature): HMAC-SHA256(raw body, webhook secret), hex. */
    public static boolean validWebhookSignature(String rawBody, String signature, String webhookSecret) {
        return matches(hmacHex(rawBody, webhookSecret), signature);
    }

    private static boolean matches(String expected, String given) {
        return given != null
                && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.trim().getBytes(StandardCharsets.UTF_8));
    }

    private static String hmacHex(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.trim().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static String basicAuth(PaymentSettings s) {
        String raw = s.getRazorpayKeyId().trim() + ":" + s.getRazorpayKeySecret().trim();
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private static JsonNode call(Supplier<JsonNode> call) {
        try {
            return call.get();
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            log.warn("Razorpay error {}: {}", status, ex.getResponseBodyAsString());
            if (status == 401) {
                throw new RazorpayException("Razorpay rejected the key id / key secret");
            }
            String description = extractDescription(ex.getResponseBodyAsString());
            throw new RazorpayException("Razorpay error " + status + (description == null ? "" : ": " + description));
        } catch (RestClientException ex) {
            log.warn("Razorpay unreachable: {}", ex.getMessage());
            throw new RazorpayException("Could not reach Razorpay. Please try again.");
        }
    }

    private static String extractDescription(String body) {
        String marker = "\"description\":\"";
        int i = body == null ? -1 : body.indexOf(marker);
        if (i < 0) {
            return null;
        }
        int start = i + marker.length();
        int end = body.indexOf('"', start);
        return end > start ? body.substring(start, Math.min(end, start + 200)) : null;
    }
}

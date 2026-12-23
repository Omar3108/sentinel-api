package com.sentinelapi.service;

import com.sentinelapi.model.Alert;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

@Service
public class TelegramNotificationService {

    private static final Logger log = LoggerFactory.getLogger(TelegramNotificationService.class);

    private final RestClient restClient;
    private final boolean enabled;
    private final String botToken;
    private final String chatId;

    public TelegramNotificationService(
            @Value("${sentinel.telegram.enabled:true}") boolean enabled,
            @Value("${sentinel.telegram.bot-token:}") String botToken,
            @Value("${sentinel.telegram.chat-id:}") String chatId,
            @Value("${sentinel.telegram.base-url:https://api.telegram.org}") String baseUrl) {
        this.enabled = enabled;
        this.botToken = botToken;
        this.chatId = chatId;
        this.restClient = RestClient.builder().baseUrl(baseUrl).build();
    }

    public boolean sendAlert(Alert alert) {
        if (!enabled || botToken == null || botToken.isBlank() || chatId == null || chatId.isBlank()) {
            log.info("Telegram notifications disabled or credentials empty; skipping alertId={}", alert.getId());
            return false;
        }

        String text = formatMessage(alert);
        try {
            restClient.post()
                    .uri("/bot{token}/sendMessage", botToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "chat_id", chatId,
                            "text", text,
                            "disable_web_page_preview", true
                    ))
                    .retrieve()
                    .toBodilessEntity();
            log.info("Sent Telegram notification for alertId={} severity={}", alert.getId(), alert.getSeverity());
            return true;
        } catch (Exception ex) {
            log.error("Failed to send Telegram notification for alertId={}", alert.getId(), ex);
            return false;
        }
    }

    public String formatMessage(Alert alert) {
        String effectiveUrl = (alert.getTargetUrl() != null && !alert.getTargetUrl().isBlank())
                ? alert.getTargetUrl()
                : alert.getSource().getUrl();

        if ("JOB_MATCH".equalsIgnoreCase(alert.getCategory())) {
            return """
                    🎯 [SentinelAPI] Nueva Vacante para Ti (%s)
                    Portal: %s
                    Aplicar aquí: %s

                    Resumen: %s
                    Evidencia verificada: "%s"
                    """.formatted(
                    alert.getSeverity(),
                    alert.getSource().getName(),
                    effectiveUrl,
                    alert.getSummary(),
                    alert.getEvidenceQuote()
            ).trim();
        }

        return """
                🚨 [SentinelAPI] Alerta %s (%s)
                Fuente: %s
                URL: %s

                Resumen: %s
                Evidencia verificada: "%s"
                """.formatted(
                alert.getSeverity(),
                alert.getCategory(),
                alert.getSource().getName(),
                effectiveUrl,
                alert.getSummary(),
                alert.getEvidenceQuote()
        ).trim();
    }
}

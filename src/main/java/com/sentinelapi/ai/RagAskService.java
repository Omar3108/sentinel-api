package com.sentinelapi.ai;

import com.sentinelapi.model.dto.AskRequest;
import com.sentinelapi.model.dto.AskResponse;
import com.sentinelapi.model.dto.RetrievedAlertHit;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Service;

@Service
public class RagAskService {

    private static final String RAG_SYSTEM_PROMPT = """
            Eres el asistente de memoria histórica de SentinelAPI.
            Responde la pregunta del usuario en español basándote ÚNICAMENTE en las alertas históricas recuperadas en <retrieved_alerts>.
            - Cita siempre el nombre de la fuente y la evidencia textual relevante.
            - Si las alertas en <retrieved_alerts> no contienen información suficiente para responder, dilo claramente sin inventar datos.
            """;

    private final AlertVectorStoreService vectorStoreService;
    private final ChatClient chatClient;

    public RagAskService(AlertVectorStoreService vectorStoreService, ChatModel chatModel) {
        this.vectorStoreService = vectorStoreService;
        this.chatClient = ChatClient.builder(chatModel).build();
    }

    public AskResponse ask(AskRequest request) {
        int topK = request.topK() != null ? request.topK() : 5;
        List<RetrievedAlertHit> hits = vectorStoreService.searchHybrid(request.question(), topK);

        if (hits.isEmpty()) {
            return new AskResponse(
                    request.question(),
                    "No se encontraron alertas históricas registradas para responder tu consulta.",
                    List.of());
        }

        String contextBlock = hits.stream()
                .map(hit -> "- [%s | %s | %s] Fuente: %s (%s) | Resumen: %s | Evidencia: \"%s\"".formatted(
                        hit.createdAt(),
                        hit.severity(),
                        hit.category(),
                        hit.sourceName(),
                        hit.sourceUrl(),
                        hit.summary(),
                        hit.evidenceQuote()))
                .collect(Collectors.joining("\n"));

        String userPrompt = """
                <retrieved_alerts>
                %s
                </retrieved_alerts>

                Pregunta: %s
                """.formatted(contextBlock, request.question());

        String answer = chatClient.prompt()
                .system(RAG_SYSTEM_PROMPT)
                .user(userPrompt)
                .call()
                .content();

        return new AskResponse(request.question(), answer, hits);
    }
}

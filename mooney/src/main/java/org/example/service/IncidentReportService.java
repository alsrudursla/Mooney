package org.example.service;

import org.example.dto.gemini.Candidate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.dto.gemini.GeminiResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.*;

/**
 * 서킷 브레이커 상태 전환(OPEN / CLOSED)에 맞춰
 * Gemini AI 요약과 GitHub Issue(ITSM 티켓) 라이프사이클을 자동 처리하는 서비스
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class IncidentReportService {
    // 장애가 짧게 반복될 때 이슈가 도배되는 것을 막기 위한 5분 쿨다운
    private static final long COOLDOWN_MS = 5 * 60 * 1000L;
    private static final DateTimeFormatter KST = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Seoul"));

    private final GitHubIssueClient gitHubIssueClient;
    private final RestClient geminiClient = createGeminiClient();

    private static RestClient createGeminiClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    @Value("${gemini.api.key}")
    private String geminiApiKey;

    @Value("${gemini.api.url}")
    private String geminiApiUrl;

    // 마지막 이슈 생성 시각(ms)과 현재 열린 장애 티켓 정보(이슈 번호 + 발생 시각)
    private final AtomicLong lastOpenedAt = new AtomicLong(0L);
    private final AtomicReference<ActiveIncident> activeIncident = new AtomicReference<>();

    private record ActiveIncident(int issueNumber, Instant openedAt) {}

    /**
     * 서킷 OPEN 시 별도 스레드(@Async)에서 AI 장애 요약을 생성해 GitHub Issue 자동 발행
     */
    @Async
    public void handleCircuitOpened(String cbName, float failureRate, long blocked) {
        long now = System.currentTimeMillis();
        long prev = lastOpenedAt.get();

        // 5분 쿨다운 이내이거나 다른 스레드가 먼저 갱신했으면 중복 발행 스킵
        if (now - prev < COOLDOWN_MS || !lastOpenedAt.compareAndSet(prev, now)) {
            return;
        }

        Instant openedAt = Instant.now();
        String prompt = "백엔드 SRE로서 서킷 장애 티켓 본문을 한국어 마크다운으로 간결히 작성"
                + "(1.장애요약 2.추정원인 3.체크리스트 3개):\n"
                + cbName + " / " + KST.format(openedAt)
                + " / 실패율 " + String.format("%.1f%%", failureRate) + " / 차단 " + blocked + "건";

        // Gemini 호출이 실패하더라도 기본 장애 티켓 본문으로 안전하게 대체
        String fallbackBody = "### 장애 요약\n- `" + cbName + "` 서킷 `OPEN` (실패율 "
                + String.format("%.1f%%", failureRate) + ")";
        String aiBody = callGeminiOrFallback(prompt, fallbackBody);
        String body = aiBody + "\n\n---\n- **발생 시각(KST)**: `" + KST.format(openedAt) + "`\n- **상태**: `OPEN`";

        try {
            Integer issueNumber = gitHubIssueClient.createIssue(
                    "[Incident] " + cbName + " 서킷 OPEN 감지", body, List.of("incident"));
            if (issueNumber != null) {
                activeIncident.set(new ActiveIncident(issueNumber, openedAt));
            }
        } catch (Exception e) {
            log.error("❌ Issue 생성 실패", e);
        }
    }

    /**
     * 서킷이 HALF_OPEN -> CLOSED로 복구되면 총 장애 시간(MTTR) 댓글을 달고 이슈를 자동 종료
     */
    @Async
    public void handleCircuitClosed(String cbName, long blocked) {
        // 열린 이슈 정보를 꺼내면서 비움(중복 종료 방지)
        ActiveIncident incident = activeIncident.getAndSet(null);
        if (incident == null) {
            return;
        }

        Instant closedAt = Instant.now();
        long mttrSeconds = Duration.between(incident.openedAt(), closedAt).toSeconds();

        String prompt = "백엔드 SRE로서 서킷 복구 리포트 댓글을 한국어 마크다운 3줄 이내로 작성:\n"
                + cbName + " / MTTR " + mttrSeconds + "초 / 누적 차단 " + blocked + "건";
        String aiSummary = callGeminiOrFallback(prompt, "- `" + cbName + "` 서킷 정상 복구 (`CLOSED`)");

        String comment = "### ✅ 서킷 정상 복구 (`CLOSED`)\n" + aiSummary
                + "\n\n- **발생**: `" + KST.format(incident.openedAt()) + "`"
                + "\n- **복구**: `" + KST.format(closedAt) + "`"
                + "\n- **MTTR**: **" + mttrSeconds + "초** / **차단**: **" + blocked + "건**";

        try {
            gitHubIssueClient.addComment(incident.issueNumber(), comment);
            gitHubIssueClient.closeIssue(incident.issueNumber());
        } catch (Exception e) {
            log.error("❌ Issue 복구 종료 실패 #{}", incident.issueNumber(), e);
        }
    }

    /**
     * Gemini API를 호출해 요약 텍스트를 받고, 장애/타임아웃 시 fallback 문자열 반환
     */
    private String callGeminiOrFallback(String prompt, String fallback) {
        try {
            Map<String, Object> requestBody = Map.of(
                    "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))));
            GeminiResponse response = geminiClient.post()
                    .uri(geminiApiUrl + "?key=" + geminiApiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestBody)
                    .retrieve()
                    .body(GeminiResponse.class);

            if (response != null && response.candidates() != null && !response.candidates().isEmpty()) {
                Candidate candidate = response.candidates().get(0);
                if (candidate.content() != null && candidate.content().parts() != null
                        && !candidate.content().parts().isEmpty()) {
                    return candidate.content().parts().get(0).text();
                }
            }
        } catch (Exception e) {
            log.warn("⚠️ Gemini 실패 - 기본 템플릿 사용: {}", e.getMessage());
        }
        return fallback;
    }
}

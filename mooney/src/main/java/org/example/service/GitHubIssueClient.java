package org.example.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * GitHub REST API와 통신해 장애(Incident) 이슈를 자동 생성·댓글·종료하는 클라이언트
 */
@Component
@Slf4j
public class GitHubIssueClient {
    private final RestClient restClient;
    private final String owner;
    private final String repo;

    public GitHubIssueClient(
            @Value("${github.token}") String token,
            @Value("${github.owner}") String owner,
            @Value("${github.repo}") String repo) {
        this.owner = owner;
        this.repo = repo;

        // 외부 API 응답 지연 시 스레드 무한 대기 방지 (연결 3초, 응답 5초)
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(Duration.ofSeconds(5));

        // 모든 GitHub API 요청에 인증 토큰과 API 버전을 기본 헤더로 고정
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl("https://api.github.com")
                .defaultHeader("Authorization", "Bearer " + token)
                .defaultHeader("Accept", "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    /**
     * 새로운 GitHub Issue를 생성하고 생성된 이슈 번호(#N)를 반환
     */
    public Integer createIssue(String title, String body, List<String> labels) {
        Map<String, Object> res = restClient.post()
                .uri("/repos/{owner}/{repo}/issues", owner, repo)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("title", title, "body", body, "labels", labels))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        if (res != null && res.get("number") instanceof Number n) {
            log.info("📌 [GitHub Issue 생성] #{}", n.intValue());
            return n.intValue();
        }
        return null;
    }

    /**
     * 기존 이슈에 복구 리포트 등 댓글을 추가
     */
    public void addComment(int issueNumber, String body) {
        restClient.post()
                .uri("/repos/{owner}/{repo}/issues/{n}/comments", owner, repo, issueNumber)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("body", body))
                .retrieve().toBodilessEntity();
    }

    /**
     * 장애가 복구되면 해당 이슈 상태를 closed로 자동 종료
     */
    public void closeIssue(int issueNumber) {
        restClient.patch()
                .uri("/repos/{owner}/{repo}/issues/{n}", owner, repo, issueNumber)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("state", "closed"))
                .retrieve().toBodilessEntity();
        log.info("✅ [GitHub Issue 종료] #{}", issueNumber);
    }
}

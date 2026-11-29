package org.example.config;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.service.IncidentReportService;
import org.springframework.context.annotation.Configuration;

/**
 * Resilience4j 서킷 브레이커의 상태 전환 이벤트를 감지해 로그 기록 및 AI 장애 티켓 워크플로를 트리거하는 설정
 */
@Configuration
@RequiredArgsConstructor
@Slf4j
public class CircuitBreakerEventConfig {

    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final IncidentReportService incidentReportService;

    @PostConstruct
    public void registerEventListeners() {
        CircuitBreaker kafkaCB = circuitBreakerRegistry.circuitBreaker("kafkaCB");

        kafkaCB.getEventPublisher().onStateTransition(event -> {
            CircuitBreaker.StateTransition transition = event.getStateTransition();
            log.warn("🔄 [CircuitBreaker 상태 전환] {} -> {}",
                    transition.getFromState(), transition.getToState());

            // 서킷이 OPEN으로 열리면 비동기 AI 장애 이슈 생성
            if (transition.getToState() == CircuitBreaker.State.OPEN) {
                CircuitBreaker.Metrics metrics = kafkaCB.getMetrics();
                incidentReportService.handleCircuitOpened(
                        "kafkaCB", metrics.getFailureRate(), metrics.getNumberOfNotPermittedCalls());
                // HALF_OPEN 검증을 통과해 CLOSED로 복구되면 MTTR 댓글 + 이슈 자동 종료
            } else if (transition.getFromState() == CircuitBreaker.State.HALF_OPEN
                    && transition.getToState() == CircuitBreaker.State.CLOSED) {
                incidentReportService.handleCircuitClosed(
                        "kafkaCB", kafkaCB.getMetrics().getNumberOfNotPermittedCalls());
            }
        });
    }
}
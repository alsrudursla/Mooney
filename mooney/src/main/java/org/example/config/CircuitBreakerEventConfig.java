package org.example.config;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Configuration;

/*
 * 서킷 상태가 CLOSED → OPEN → HALF_OPEN → CLOSED로 자동 전환될 때마다
 * 서버 콘솔에 시간순으로 로그를 찍어주는 설정
 */

@Configuration
@RequiredArgsConstructor
@Slf4j
public class CircuitBreakerEventConfig {

    private final CircuitBreakerRegistry circuitBreakerRegistry;

    @PostConstruct
    public void registerEventListeners() {
        // application.yml에 등록한 "kafkaCB" 인스턴스의 상태 전환 이벤트를 구독
        circuitBreakerRegistry.circuitBreaker("kafkaCB")
                .getEventPublisher()
                .onStateTransition(event -> log.warn(
                        "🔄 [CircuitBreaker 상태 전환] {} -> {}",
                        event.getStateTransition().getFromState(),
                        event.getStateTransition().getToState()
                ));
    }
}
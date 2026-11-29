package org.example.service;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.dto.OfferDto;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class OfferKafkaProducer {

    private final KafkaTemplate<String, OfferDto> kafkaTemplate;

    /**
     * Kafka로 주문 메시지를 발행합니다.
     * - 서킷이 CLOSED일 때: Kafka 전송 후 최대 2초 내 응답을 확인하고 true 반환
     * - 연속 실패(50% 이상)로 서킷이 OPEN되면: Kafka를 호출하지 않고 즉시 sendFallback() 실행 (Fail-Fast)
     */
    @CircuitBreaker(name = "kafkaCB", fallbackMethod = "sendFallback")
    public boolean sendOffer(OfferDto dto) throws Exception {
        // 비동기 send()만 호출하면 장애 시 예외를 바로 못 잡으므로 .get(2초)로 전송 성공 여부를 확인
        kafkaTemplate.send("order-request", dto).get(2, TimeUnit.SECONDS);
        log.debug("📤 메세지 발행 : {} {} {} {}",
                dto.getStockCode(), dto.getOfferPrice(), dto.getOfferCnt(), dto.getOfferSide());
        return true;
    }

    /**
     * 서킷 브레이커 Fallback 메서드
     * - 주의: 원본 메서드와 파라미터 타입(OfferDto)이 같아야 하고, 마지막에 Throwable을 받아야 합니다.
     */
    public boolean sendFallback(OfferDto dto, Throwable t) {
        log.debug("🚨 Kafka 장애 감지 / 서킷 OPEN Fallback 동작: stockCode={}, reason={}",
                dto.getStockCode(), t.getMessage());
        return false;
    }
}
import http from 'k6/http';
import { check } from 'k6';

export const options = {
  scenarios: {
    circuit_breaker_test: {
      executor: 'constant-arrival-rate',
      rate: 50,               // 유량 제어(250 RPS)에 걸리지 않도록 50 RPS로 고정
      timeUnit: '1s',
      duration: '90s',        // 90초 동안 Kafka 껐다 켜면서 상태 전환 확인
      preAllocatedVUs: 50,
      maxVUs: 200,
    },
  },
};

export default () => {
  const payload = {
    stockCode: '005930',
    offerPrice: 70000,
    offerCnt: 10,
    offerSide: 'BUY',
  };

  const headers = { 'Content-Type': 'application/x-www-form-urlencoded' };
  const BASE_URL = __ENV.BASE_URL || 'http://localhost:8080';
  const res = http.post(`${BASE_URL}/offer`, payload, { headers });

  check(res, {
    '201 Created (정상)': (r) => r.status === 201,
    '503 Service Unavailable (서킷 OPEN)': (r) => r.status === 503,
  });
};
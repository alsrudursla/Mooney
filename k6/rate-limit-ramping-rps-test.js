import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

// 구간별 201 / 429 카운터 (테스트 종료 후 터미널 요약에 출력됨)
const s1_100_201 = new Counter('stage1_100rps_201');
const s1_100_429 = new Counter('stage1_100rps_429');
const s2_300_201 = new Counter('stage2_300rps_201');
const s2_300_429 = new Counter('stage2_300rps_429');
const s3_500_201 = new Counter('stage3_500rps_201');
const s3_500_429 = new Counter('stage3_500rps_429');
const s4_100_201 = new Counter('stage4_recover100_201');
const s4_100_429 = new Counter('stage4_recover100_429');

export const options = {
  scenarios: {
    rate_limit_test: {
      executor: 'ramping-arrival-rate',
      startRate: 100,
      timeUnit: '1s',
      preAllocatedVUs: 500,
      maxVUs: 1000,
      stages: [
        { target: 100, duration: '30s' }, // 0~30초: 정상 구간 (100 RPS)
        { target: 300, duration: '30s' }, // 30~60초: 경계 진입 (100 -> 300 RPS)
        { target: 500, duration: '30s' },  // 60~90초: 폭주 구간 (300 -> 500 RPS)
        { target: 100, duration: '30s' }, // 90~120초: 복구 구간 (500 -> 100 RPS)
      ],
    },
  },
};

export function setup() {
  return { startTime: Date.now() };
}

export default (data) => {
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
    '201 Created': (r) => r.status === 201,
    '429 Too Many Requests': (r) => r.status === 429,
  });

  const elapsed = (Date.now() - data.startTime) / 1000;
  const is201 = res.status === 201;
  const is429 = res.status === 429;

  if (elapsed < 30) {
    if (is201) s1_100_201.add(1);
    if (is429) s1_100_429.add(1);
  } else if (elapsed < 60) {
    if (is201) s2_300_201.add(1);
    if (is429) s2_300_429.add(1);
  } else if (elapsed < 90) {
    if (is201) s3_500_201.add(1);
    if (is429) s3_500_429.add(1);
  } else {
    if (is201) s4_100_201.add(1);
    if (is429) s4_100_429.add(1);
  }
};